#!/usr/bin/env python3
"""Unit tests for scripts/convert_qingjian_tsv.py (stdlib unittest)."""

from __future__ import annotations

import importlib.util
import io
import math
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "convert_qingjian_tsv.py"
spec = importlib.util.spec_from_file_location("convert_qingjian_tsv", SCRIPT)
convert = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(convert)


class WeightTests(unittest.TestCase):
    def test_zero_mode_uses_zero_cost(self):
        for frequency in (0, 1, 344_871, 10_000_000):
            self.assertEqual(convert.format_weight(frequency, "zero"), "0.0")

    def test_log_mode_is_negative_log_frequency_plus_one(self):
        self.assertEqual(convert.format_weight(0, "log"), "0.0")
        self.assertEqual(convert.format_weight(1, "log"), "-0.693147")
        self.assertEqual(convert.format_weight(9, "log"), "-2.302585")
        self.assertEqual(convert.format_weight(99, "log"), "-4.605170")
        self.assertEqual(
            convert.format_weight(10_189_451, "log"),
            f"{-math.log(10_189_452):.6f}",
        )

    def test_default_mode_is_zero_baseline(self):
        result = convert.convert_text("的\tde\t100\n")
        self.assertEqual(result.text, "的 de 0.0\n")

    def test_log_weight_gets_lower_as_frequency_grows(self):
        weights = [float(convert.format_weight(f, "log")) for f in (0, 1, 100, 10_000)]
        self.assertEqual(weights, sorted(weights, reverse=True))
        self.assertLess(weights[-1], weights[0])

    def test_negative_frequency_and_unknown_mode_are_rejected(self):
        with self.assertRaises(ValueError):
            convert.format_weight(-1, "log")
        with self.assertRaises(ValueError):
            convert.format_weight(1, "linear")
        with self.assertRaises(ValueError):
            convert.convert_text("的\tde\t1\n", weight_mode="linear")


class ToneAndPinyinTests(unittest.TestCase):
    def test_tone_digits_are_removed_and_syllables_join_with_apostrophes(self):
        source = (
            "阿坝\ta1 ba4\t297\n"
            "妈妈\tma1 ma5\t10\n"
            "马虎\tma3 hu5\t5\n"
            "啊\ta0\t1\n"
        )
        result = convert.convert_text(source, weight_mode="zero")
        self.assertEqual(result.entries_read, 4)
        self.assertEqual(result.entries_written, 4)
        self.assertEqual(
            result.text.splitlines(),
            [
                "阿坝 a'ba 0.0",
                "妈妈 ma'ma 0.0",
                "马虎 ma'hu 0.0",
                "啊 a 0.0",
            ],
        )
        for line in result.text.splitlines():
            self.assertNotRegex(line.split(" ")[-2], r"[0-5]")

    def test_strip_tone_only_removes_one_trailing_tone_digit(self):
        self.assertEqual(convert.strip_tone("ni3"), "ni")
        self.assertEqual(convert.strip_tone("ma0"), "ma")
        self.assertEqual(convert.strip_tone("lv4"), "lv")
        self.assertEqual(convert.strip_tone("ni"), "ni")
        self.assertEqual(convert.strip_tone("a10"), "a1")

    def test_valid_syllables_match_libime_full_pinyin_map(self):
        for syllable in ("a", "ng", "zhong", "lve", "lue", "nve", "nue"):
            self.assertTrue(convert.is_valid_syllable(syllable), syllable)
        for syllable in (
            "",
            "b",
            "c",
            "d",
            "f",
            "g",
            "h",
            "t",
            "x",
            "zz",
            # libime 1.1.16 accepts these, but the libime_pinyindict 1.1.10
            # generator used for the asset rejects them; none is in the source.
            "A",
            "X",
            "bong",
            "din",
            "wong",
        ):
            self.assertFalse(convert.is_valid_syllable(syllable), syllable)
        self.assertEqual(len(convert.LIBIME_VALID_SYLLABLES), 421)

    def test_single_lowercase_latin_letter_syllables_are_skipped(self):
        invalid_lines = [
            "B股\tb gu\t300",
            "B站\tb zhan\t40000",
            "C盘\tc pan\t8000",
            "D盘\td pan\t4000",
            "F盘\tf pan\t300",
            "G盘\tg pan\t300",
            "H股\th gu\t300",
            "T台\tt tai\t1500",
            "T恤\tt xu\t7000",
            "X光\tx guang\t800",
            "X射线\tx she xian\t2000",
        ]
        valid_lines = [
            "A股\ta gu\t5000",
            "U盘\tyou pan\t9000",
            "阿坝\ta1 ba4\t297",
        ]
        source = "\n".join(invalid_lines + valid_lines) + "\n"
        result = convert.convert_text(source, weight_mode="zero")
        self.assertEqual(result.entries_read, 14)
        self.assertEqual(result.entries_written, 3)
        self.assertEqual(result.skipped_invalid_pinyin, 11)
        self.assertEqual(result.skipped_duplicates, 0)
        self.assertEqual(
            result.text.splitlines(),
            [
                "A股 a'gu 0.0",
                "U盘 you'pan 0.0",
                "阿坝 a'ba 0.0",
            ],
        )


class DedupeTests(unittest.TestCase):
    def test_duplicate_word_and_pinyin_keeps_highest_frequency_in_first_position(self):
        source = (
            "行\txing2\t5\n"
            "行\thang2\t2\n"
            "重\tchong2\t3\n"
            "重\tchong\t9\n"
        )
        result = convert.convert_text(source, weight_mode="log")
        self.assertEqual(result.entries_read, 4)
        self.assertEqual(result.entries_written, 3)
        self.assertEqual(result.skipped_invalid_pinyin, 0)
        self.assertEqual(result.skipped_duplicates, 1)
        self.assertEqual(
            result.text.splitlines(),
            [
                f"行 xing {convert.format_weight(5, 'log')}",
                f"行 hang {convert.format_weight(2, 'log')}",
                f"重 chong {convert.format_weight(9, 'log')}",
            ],
        )

    def test_duplicate_keeps_first_entry_when_frequencies_tie(self):
        source = "词\tci2\t7\n词\tci\t7\n"
        result = convert.convert_text(source, weight_mode="zero")
        self.assertEqual(result.text, "词 ci 0.0\n")
        self.assertEqual(result.skipped_duplicates, 1)


class EscapeTests(unittest.TestCase):
    def test_escape_matches_libime_escape_for_value(self):
        self.assertEqual(convert.escape_word("你好"), "你好")
        self.assertEqual(convert.escape_word("你 好"), '"你 好"')
        self.assertEqual(convert.escape_word('A"B'), '"A\\"B"')
        self.assertEqual(convert.escape_word("A\\B"), '"A\\\\B"')
        self.assertEqual(convert.escape_word("A\tB"), '"A\\tB"')
        self.assertEqual(convert.escape_word("A\nB"), '"A\\nB"')
        self.assertEqual(convert.escape_word("A\fB"), '"A\\fB"')
        self.assertEqual(convert.escape_word("A\rB"), '"A\\rB"')
        self.assertEqual(convert.escape_word("A\vB"), '"A\\vB"')

    def test_escaped_word_is_used_in_converted_line(self):
        source = '你 好\tni hao\t1\nA"B\ta\t1\nC\\D\ta\t1\n'
        result = convert.convert_text(source, weight_mode="zero")
        self.assertEqual(
            result.text.splitlines(),
            [
                '"你 好" ni\'hao 0.0',
                '"A\\"B" a 0.0',
                '"C\\\\D" a 0.0',
            ],
        )


class InputValidationTests(unittest.TestCase):
    def test_comments_and_blank_lines_are_ignored(self):
        source = "# name: 基础词库\n# version: 1.0.1\n\n   \n的\tde\t100\n"
        result = convert.convert_text(source, weight_mode="zero")
        self.assertEqual(result.entries_read, 1)
        self.assertEqual(result.entries_written, 1)
        self.assertEqual(result.text, "的 de 0.0\n")

    def test_malformed_lines_report_line_numbers(self):
        cases = [
            ("ok\tma\t1\nmissing columns\n", "line 2"),
            ("ok\tma\t1\nok\tma\t1\textra\n", "line 2"),
            ("ok\tma\t1\n词\t\t1\n", "line 2"),
            ("ok\tma\t1\n词\tma\tnope\n", "line 2"),
            ("ok\tma\t1\n词\tma\t-2\n", "line 2"),
        ]
        for source, message in cases:
            with self.subTest(source=source), self.assertRaisesRegex(ValueError, message):
                convert.convert_text(source, weight_mode="zero")

    def test_output_is_reproducible(self):
        source = "# name: 测试\n的阿\tde a\t12\n的\ta\t7\n"
        first = convert.convert_text(source, weight_mode="log")
        second = convert.convert_text(source, weight_mode="log")
        self.assertEqual(first, second)
        self.assertEqual(first.text, second.text)

    def test_empty_input_writes_empty_output(self):
        result = convert.convert_text("# only comments\n\n", weight_mode="log")
        self.assertEqual(result.text, "")
        self.assertEqual(result.entries_read, 0)
        self.assertEqual(result.entries_written, 0)


class CliTests(unittest.TestCase):
    def test_cli_defaults_to_zero_and_accepts_log_experiment(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "dict.tsv"
            output = Path(tmp) / "dict.txt"
            source.write_text("的\tde\t100\n", encoding="utf-8")

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                status = convert.main([str(source), str(output)])
            self.assertEqual(status, 0)
            self.assertEqual(output.read_text(encoding="utf-8"), "的 de 0.0\n")
            self.assertIn("written=1", stdout.getvalue())
            self.assertIn("weight_mode=zero", stdout.getvalue())

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                status = convert.main(
                    [str(source), str(output), "--weight-mode", "log"]
                )
            self.assertEqual(status, 0)
            self.assertEqual(
                output.read_text(encoding="utf-8"),
                f"的 de {convert.format_weight(100, 'log')}\n",
            )
            self.assertIn("weight_mode=log", stdout.getvalue())


if __name__ == "__main__":
    unittest.main()
