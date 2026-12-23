#!/usr/bin/env python3
"""Convert a Qingjian dictionary TSV export into libime pinyin dictionary text.

Input (Qingjian ``Dictionary::write_tsv`` / ``qingjian.dict`` export):

    词<TAB>音节 音节<TAB>词频

Lines starting with ``#`` are metadata/comments and are ignored.  The pinyin
field uses spaces between syllables and may carry a trailing tone digit
(``ni3 hao3``).

Output (libime ``PinyinDictionary`` text format consumed by
``libime_pinyindict``):

    <escaped-word> <syllable>'<syllable> <weight>

The conversion mirrors the v0.4.1 pipeline:

* trailing tone digits are removed and syllables are joined with ``'``;
* entries whose pinyin contains a syllable rejected by libime's full-pinyin
  encoder are skipped (for example ``B股 b'gu``, 11 entries in the 1.0.1
  dictionary);
* word text is escaped like libime's ``escapeForValue``;
* duplicate ``(word, pinyin)`` rows keep the highest frequency, first
  occurrence order wins ties.

Weight modes:

* ``zero`` - every weight is ``0.0``.  This is the default and the v0.4.1
  baseline used by the bundled asset.
* ``log``  - experimental: ``weight = -ln(freq + 1)``, rounded to 6 decimal
  places, with frequency 0 written as ``0.0``.  This is the dictionary cost
  that libime adds to the language-model score.  Fixed-set A/B evaluation
  found the full log weighting regressed typo correction, so it is opt-in
  only via ``--weight-mode log``.
"""

from __future__ import annotations

import argparse
import math
import sys
from pathlib import Path

WEIGHT_MODE_ZERO = "zero"
WEIGHT_MODE_LOG = "log"
WEIGHT_MODES = (WEIGHT_MODE_ZERO, WEIGHT_MODE_LOG)

# Pinyin syllables accepted by the libime build that produces the asset.
# loadTextImpl() calls PinyinEncoder::encodeFullPinyinWithFlags(...,
# PinyinFuzzyFlag::VE_UE), so the bundled libime 1.1.16 map accepts every
# `PinyinFuzzyFlag::None` entry of getPinyinMapV2()'s base map plus the two
# VE_UE variants `lue` and `nue` (450 syllables).  The libime_pinyindict 1.1.10
# generator used for this asset rejects 26 uppercase single letters and
# bong/din/wong, so this table keeps the 421-syllable subset accepted by both.
# None of the removed syllables occurs in the Qingjian 1.0.1 source TSV, and
# the `zero` mode reproduces the v0.4.1 asset hash exactly.
# Derived from lib/libime/src/main/cpp/libime/src/libime/pinyin/pinyindata.cpp;
# keep in sync when the bundled libime or the generator is updated.
LIBIME_VALID_SYLLABLES = frozenset(
    """
    a ai an ang ao ba bai ban bang bao bei ben beng bi bian biang biao bie bin bing bo bu ca cai can
    cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan
    chuang chui chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia
    dian diao die ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao
    fo fou fu ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo ha hai
    han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao
    jie jin jing jiong jiu ju juan jue jun ka kai kan kang kao ke kei ken keng kong kou ku kua kuai
    kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu
    lo long lou lu luan lue lun luo lv lve m ma mai man mang mao me mei men meng mi mian miao mie
    min ming miu mo mou mu n na nai nan nang nao ne nei nen neng ng ni nia nian niang niao nie nin
    ning niu nong nou nu nuan nue nun nuo nv nve o ou pa pai pan pang pao pei pen peng pi pian piao
    pie pin ping po pou pu qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun r ran rang
    rao re ren reng ri rong rou ru rua ruan rui run ruo sa sai san sang sao se sen seng sha shai
    shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song
    sou su suan sui sun suo ta tai tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan
    tui tun tuo wa wai wan wang wei wen weng wo wu xi xia xian xiang xiao xie xin xing xiong xiu xu
    xuan xue xun ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze
    zei zen zeng zha zhai zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan
    zhuang zhui zhun zhuo zi zong zou zu zuan zui zun zuo
    """.split()
)

# libime's stringutils::escapeForValue(): quote and escape when any of these
# bytes occurs; the escape map is the same one used by libime's text format.
_ESCAPE_MAP = {
    "\\": "\\\\",
    '"': '\\"',
    "\n": "\\n",
    "\f": "\\f",
    "\r": "\\r",
    "\t": "\\t",
    "\v": "\\v",
}
_NEEDS_QUOTE = frozenset('\f\r\t\v "\\\n')


class ConversionResult:
    """Converted libime text plus accounting for the source TSV.

    Plain class (no dataclass/NamedTuple) so the script can be loaded with the
    importlib pattern used by the other scripts tests without registering the
    module in ``sys.modules``.
    """

    __slots__ = (
        "text",
        "entries_read",
        "entries_written",
        "skipped_invalid_pinyin",
        "skipped_duplicates",
    )

    def __init__(
        self,
        text: str,
        entries_read: int,
        entries_written: int,
        skipped_invalid_pinyin: int,
        skipped_duplicates: int,
    ) -> None:
        self.text = text
        self.entries_read = entries_read
        self.entries_written = entries_written
        self.skipped_invalid_pinyin = skipped_invalid_pinyin
        self.skipped_duplicates = skipped_duplicates

    def __eq__(self, other: object) -> bool:
        if not isinstance(other, ConversionResult):
            return NotImplemented
        return all(
            getattr(self, name) == getattr(other, name) for name in self.__slots__
        )

    def __repr__(self) -> str:
        fields = ", ".join(f"{name}={getattr(self, name)!r}" for name in self.__slots__)
        return f"ConversionResult({fields})"


def strip_tone(syllable: str) -> str:
    """Drop one trailing Qingjian tone digit (``0``-``5``) from a syllable."""
    if syllable and syllable[-1] in "012345":
        return syllable[:-1]
    return syllable


def escape_word(text: str) -> str:
    """Escape a word exactly like libime's ``stringutils::escapeForValue``."""
    if not any(char in _NEEDS_QUOTE for char in text):
        return text
    escaped = []
    for char in text:
        escaped.append(_ESCAPE_MAP.get(char, char))
    return '"' + "".join(escaped) + '"'


def is_valid_syllable(syllable: str) -> bool:
    """Return whether libime's full-pinyin encoder accepts this syllable."""
    return syllable in LIBIME_VALID_SYLLABLES


def format_weight(frequency: int, weight_mode: str) -> str:
    """Format the dictionary weight for a non-negative source frequency."""
    if weight_mode not in WEIGHT_MODES:
        raise ValueError(f"unknown weight mode: {weight_mode!r}")
    if frequency < 0:
        raise ValueError(f"frequency must be non-negative: {frequency}")
    if weight_mode == WEIGHT_MODE_ZERO or frequency == 0:
        return "0.0"
    return f"{-math.log(frequency + 1):.6f}"


def convert_text(source: str, *, weight_mode: str = WEIGHT_MODE_ZERO) -> ConversionResult:
    """Convert Qingjian TSV text to libime pinyin dictionary text."""
    if weight_mode not in WEIGHT_MODES:
        raise ValueError(f"unknown weight mode: {weight_mode!r}")
    if source.startswith("\ufeff"):
        source = source[1:]

    entries_read = 0
    skipped_invalid_pinyin = 0
    skipped_duplicates = 0
    # Insertion-ordered; duplicate keys keep the first position but the best
    # (highest) frequency.
    entries: dict[tuple[str, tuple[str, ...]], tuple[str, tuple[str, ...], int]] = {}

    for line_number, raw_line in enumerate(source.split("\n"), start=1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        entries_read += 1
        fields = line.split("\t")
        if len(fields) != 3:
            raise ValueError(
                f"line {line_number}: expected 3 tab-separated fields "
                f"(word, pinyin, frequency), got {len(fields)}"
            )
        word, pinyin_field, frequency_field = fields
        if not word:
            raise ValueError(f"line {line_number}: missing word")
        if not pinyin_field:
            raise ValueError(f"line {line_number}: missing pinyin")
        try:
            frequency = int(frequency_field)
        except ValueError:
            raise ValueError(
                f"line {line_number}: frequency is not a non-negative integer: "
                f"{frequency_field!r}"
            ) from None
        if frequency < 0:
            raise ValueError(
                f"line {line_number}: frequency is not a non-negative integer: "
                f"{frequency_field!r}"
            )

        syllables = [strip_tone(syllable) for syllable in pinyin_field.split()]
        if not syllables:
            raise ValueError(f"line {line_number}: missing pinyin")
        if not all(is_valid_syllable(syllable) for syllable in syllables):
            skipped_invalid_pinyin += 1
            continue

        key = (word, tuple(syllables))
        previous = entries.get(key)
        if previous is not None:
            skipped_duplicates += 1
            if frequency > previous[2]:
                entries[key] = (word, tuple(syllables), frequency)
            continue
        entries[key] = (word, tuple(syllables), frequency)

    lines = []
    for word, syllables, frequency in entries.values():
        pinyin = "'".join(syllables)
        lines.append(f"{escape_word(word)} {pinyin} {format_weight(frequency, weight_mode)}")
    text = "".join(f"{line}\n" for line in lines)
    return ConversionResult(
        text=text,
        entries_read=entries_read,
        entries_written=len(lines),
        skipped_invalid_pinyin=skipped_invalid_pinyin,
        skipped_duplicates=skipped_duplicates,
    )


def convert_file(
    source: Path, output: Path, *, weight_mode: str = WEIGHT_MODE_ZERO
) -> ConversionResult:
    """Convert a Qingjian TSV file into a libime text dictionary file."""
    source_text = Path(source).read_text(encoding="utf-8-sig")
    result = convert_text(source_text, weight_mode=weight_mode)
    with Path(output).open("w", encoding="utf-8", newline="\n") as handle:
        handle.write(result.text)
    return result


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument(
        "source",
        type=Path,
        help="Qingjian TSV source (word<TAB>syllables<TAB>frequency)",
    )
    parser.add_argument(
        "output",
        type=Path,
        help="libime pinyin dictionary text to write (for libime_pinyindict)",
    )
    parser.add_argument(
        "--weight-mode",
        choices=WEIGHT_MODES,
        default=WEIGHT_MODE_ZERO,
        help=(
            "weight strategy: zero (default, v0.4.1 baseline) or "
            "log (experimental, -ln(freq + 1))"
        ),
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        result = convert_file(args.source, args.output, weight_mode=args.weight_mode)
    except (OSError, ValueError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 1
    print(
        f"weight_mode={args.weight_mode} read={result.entries_read} "
        f"written={result.entries_written} "
        f"skipped_invalid_pinyin={result.skipped_invalid_pinyin} "
        f"skipped_duplicates={result.skipped_duplicates}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
