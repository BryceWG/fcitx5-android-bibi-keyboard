#!/usr/bin/env python3
"""Fixed-input-set benchmark for Fcitx5 Pinyin / libime candidates.

Stdlib only. The real candidate harness is embedded as C++ source and can be
built against a host libime + Fcitx5Utils install by ``build-harness`` (or the
one-shot ``bootstrap`` command). Evaluation itself can also consume saved JSONL
results, so result parsing and scoring are testable without a C++ toolchain.

Results JSONL contract (one object per input line, emitted by the harness)::

    {"input": "aishangnni", "candidates": ["爱上你你", "..."],
     "last_key_ms": 1.23, "candidates_ms": 0.45,
     "final_response_ms": 1.68, "total_ms": 4.56}

``candidates`` is best-first. Timing fields are optional. Lines starting with
``#`` and blank lines are ignored. The embedded harness enables libime's
``PinyinFuzzyFlag::TypoCorrection`` by default (matching Fcitx5 Pinyin's
``TypoCorrection=true``); pass ``--typo off`` to ``run`` for an A/B without
edit-level typo correction. See docs/research/2026-12-23-pinyin-fixed-input-set.md
for the corpus, the Android-equivalent harness configuration and the recorded
v0.4.1 baseline.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import re
import shutil
import statistics
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CORPUS = ROOT / "docs/research/2026-12-23-pinyin-fixed-input-set.json"
TOP_K = 5
INPUT_RE = re.compile(r"^[a-z]+(?:'[a-z]+)*$")
TIMING_FIELDS = (
    "last_key_ms",
    "candidates_ms",
    "final_response_ms",
    "elapsed_ms",
    "total_ms",
)
LATENCY_FIELDS = (
    "final_key_ms",
    "candidate_list_ms",
    "final_response_ms",
    "typing_total_ms",
)
KNOWN_FUZZY_FLAGS = frozenset(
    {
        "V_U",
        "AN_ANG",
        "EN_ENG",
        "IAN_IANG",
        "IN_ING",
        "U_OU",
        "UAN_UANG",
        "C_CH",
        "F_H",
        "L_N",
        "L_R",
        "S_SH",
        "Z_ZH",
        "VE_UE",
        "CommonTypo",
        "AdvancedTypo",
        "Letter",
        "Inner",
        "InnerShort",
        "PartialFinal",
        "PartialSp",
        "Correction",
    }
)

HARNESS_SOURCE = r"""// Host-only candidate harness for the fixed benchmark set.
// Not part of the shipped product. It mirrors the Android defaults of
// fcitx5-chinese-addons PinyinEngine and libime 1.1.x and emits JSONL on stdout.
// Build with scripts/pinyin_benchmark.py build-harness (or bootstrap).

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unordered_set>
#include <vector>

#include <libime/core/lattice.h>
#include <libime/core/userlanguagemodel.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyincorrectionprofile.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/pinyin/pinyinencoder.h>
#include <libime/pinyin/pinyinime.h>

using namespace libime;
using Clock = std::chrono::steady_clock;

static double msSince(Clock::time_point start) {
    return std::chrono::duration<double, std::milli>(Clock::now() - start).count();
}

static std::string jsonEscape(const std::string &in) {
    std::string out;
    out.reserve(in.size() + 8);
    for (unsigned char c : in) {
        switch (c) {
        case '"':
            out += "\\\"";
            break;
        case '\\':
            out += "\\\\";
            break;
        case '\n':
            out += "\\n";
            break;
        case '\r':
            out += "\\r";
            break;
        case '\t':
            out += "\\t";
            break;
        default:
            if (c < 0x20) {
                char buf[7];
                std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                out += buf;
            } else {
                out.push_back(static_cast<char>(c));
            }
        }
    }
    return out;
}

struct Options {
    std::string dict;
    std::vector<std::string> extras;
    std::string lm;
    std::string input;
    std::string fuzzy = "default";
    std::string correction = "qwerty";
    std::string typo = "default";
    size_t nbest = 2;
    size_t wordLimit = 15;
    size_t longWordLimit = 4;
    size_t maxCandidates = 15;
    bool haveDict = false;
    bool haveLm = false;
};

static void usage(const char *argv0) {
    std::fprintf(stderr,
                 "usage: %s --dict SC_DICT --lm LM_FILE [--extra DICT]... "
                 "[--input FILE] [--fuzzy default|none] "
                 "[--correction qwerty|none] [--typo default|off] [--nbest N] "
                 "[--word-limit N] [--long-word-limit N] "
                 "[--max-candidates N]\n",
                 argv0);
}

static bool parseArgs(int argc, char **argv, Options &opt) {
    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        auto need = [&](const char *name) -> const char * {
            if (i + 1 >= argc) {
                std::fprintf(stderr, "missing value for %s\n", name);
                std::exit(2);
            }
            return argv[++i];
        };
        if (arg == "--dict") {
            opt.dict = need("--dict");
            opt.haveDict = true;
        } else if (arg == "--extra") {
            opt.extras.emplace_back(need("--extra"));
        } else if (arg == "--lm") {
            opt.lm = need("--lm");
            opt.haveLm = true;
        } else if (arg == "--input") {
            opt.input = need("--input");
        } else if (arg == "--fuzzy") {
            opt.fuzzy = need("--fuzzy");
        } else if (arg == "--correction") {
            opt.correction = need("--correction");
        } else if (arg == "--typo") {
            opt.typo = need("--typo");
        } else if (arg == "--nbest") {
            opt.nbest = std::stoul(need("--nbest"));
        } else if (arg == "--word-limit") {
            opt.wordLimit = std::stoul(need("--word-limit"));
        } else if (arg == "--long-word-limit") {
            opt.longWordLimit = std::stoul(need("--long-word-limit"));
        } else if (arg == "--max-candidates") {
            opt.maxCandidates = std::stoul(need("--max-candidates"));
        } else if (arg == "--help" || arg == "-h") {
            usage(argv[0]);
            std::exit(0);
        } else {
            std::fprintf(stderr, "unknown argument: %s\n", arg.c_str());
            return false;
        }
    }
    if (!opt.haveDict || !opt.haveLm) {
        std::fprintf(stderr, "--dict and --lm are required\n");
        return false;
    }
    if (opt.fuzzy != "default" && opt.fuzzy != "none") {
        std::fprintf(stderr, "--fuzzy must be default or none\n");
        return false;
    }
    if (opt.correction != "qwerty" && opt.correction != "none") {
        std::fprintf(stderr, "--correction must be qwerty or none\n");
        return false;
    }
    if (opt.typo != "default" && opt.typo != "off") {
        std::fprintf(stderr, "--typo must be default or off\n");
        return false;
    }
    return true;
}

static std::unique_ptr<PinyinDictionary> loadDictionary(const Options &opt, double &loadMs) {
    auto start = Clock::now();
    auto dict = std::make_unique<PinyinDictionary>();
    // SystemDict is layer 0. Extras are appended like Fcitx5 Pinyin's built-in
    // and pinyin/dictionaries layers (chaizi, extb, qingjian, ...).
    dict->load(PinyinDictionary::SystemDict, opt.dict.c_str(), PinyinDictFormat::Binary);
    for (const auto &path : opt.extras) {
        std::ifstream in(path, std::ios::in | std::ios::binary);
        if (!in) {
            throw std::runtime_error("cannot open extra dictionary: " + path);
        }
        auto trie = PinyinDictionary::load(in, PinyinDictFormat::Binary);
        dict->addEmptyDict();
        dict->setTrie(dict->dictSize() - 1, std::move(trie));
    }
    loadMs = msSince(start);
    return dict;
}

int main(int argc, char **argv) {
    Options opt;
    if (!parseArgs(argc, argv, opt)) {
        usage(argv[0]);
        return 2;
    }

    try {
        double dictLoadMs = 0;
        double lmLoadMs = 0;
        auto dict = loadDictionary(opt, dictLoadMs);
        auto lmStart = Clock::now();
        auto model = std::make_unique<UserLanguageModel>(opt.lm.c_str());
        lmLoadMs = msSince(lmStart);

        PinyinIME ime(std::move(dict), std::move(model));
        ime.setNBest(opt.nbest);
        ime.setWordCandidateLimit(opt.wordLimit);
        ime.setPartialLongWordLimit(opt.longWordLimit);
        // PinyinEngine::PinyinEngine calls setScoreFilter(1).
        ime.setScoreFilter(1.0F);

        PinyinFuzzyFlags flags;
        if (opt.fuzzy == "default") {
            // Fcitx5 Pinyin defaults on Android/iOS
            // (fcitx5-chinese-addons PinyinConfig/FuzzyConfig):
            // VE_UE, CommonTypo+AdvancedTypo, Letter, Inner, InnerShort,
            // PartialFinal, plus the QWERTY correction profile.
            flags |= PinyinFuzzyFlag::VE_UE;
            flags |= PinyinFuzzyFlag::CommonTypo;
            flags |= PinyinFuzzyFlag::AdvancedTypo;
            flags |= PinyinFuzzyFlag::Letter;
            flags |= PinyinFuzzyFlag::Inner;
            flags |= PinyinFuzzyFlag::InnerShort;
            flags |= PinyinFuzzyFlag::PartialFinal;
        }
        // Fcitx5 Pinyin's separate typoCorrection option defaults to true.
        // --typo off keeps the rest of the Android defaults for A/B runs.
        if (opt.typo == "default") {
            flags |= PinyinFuzzyFlag::TypoCorrection;
        }
        if (opt.correction == "qwerty") {
            ime.setCorrectionProfile(std::make_shared<PinyinCorrectionProfile>(
                BuiltinPinyinCorrectionProfile::Qwerty));
            flags |= PinyinFuzzyFlag::Correction;
        }
        ime.setFuzzyFlags(flags);

        std::fprintf(stderr,
                     "meta: libime_dict_load_ms=%.3f lm_load_ms=%.3f "
                     "extras=%zu nbest=%zu word_limit=%zu long_word_limit=%zu "
                     "fuzzy=%s correction=%s typo=%s\n",
                     dictLoadMs, lmLoadMs, opt.extras.size(), opt.nbest,
                     opt.wordLimit, opt.longWordLimit, opt.fuzzy.c_str(),
                     opt.correction.c_str(), opt.typo.c_str());

        std::ifstream inputFile;
        std::istream *in = &std::cin;
        if (!opt.input.empty()) {
            inputFile.open(opt.input, std::ios::in);
            if (!inputFile) {
                std::fprintf(stderr, "cannot open input file: %s\n", opt.input.c_str());
                return 1;
            }
            in = &inputFile;
        }

        std::string line;
        while (std::getline(*in, line)) {
            if (!line.empty() && line.back() == '\r') {
                line.pop_back();
            }
            if (line.empty() || line[0] == '#') {
                continue;
            }

            auto totalStart = Clock::now();
            PinyinContext context(&ime);
            // PinyinState::PinyinState sets the same sentence length limit.
            context.setMaxSentenceLength(35);
            double lastKeyMs = 0.0;
            for (char c : line) {
                auto keyStart = Clock::now();
                context.type(std::string_view(&c, 1));
                lastKeyMs = msSince(keyStart);
            }
            auto candStart = Clock::now();
            const auto &candidates = context.candidatesToCursor();
            std::vector<std::string> output;
            std::unordered_set<std::string> seen;
            output.reserve(std::min(opt.maxCandidates, candidates.size()));
            for (const auto &candidate : candidates) {
                auto text = candidate.toString();
                if (text.empty() || !seen.insert(text).second) {
                    continue;
                }
                output.push_back(std::move(text));
                if (output.size() >= opt.maxCandidates) {
                    break;
                }
            }
            double candidatesMs = msSince(candStart);
            double totalMs = msSince(totalStart);
            double finalResponseMs = lastKeyMs + candidatesMs;

            std::cout << "{\"input\":\"" << jsonEscape(line)
                      << "\",\"candidates\":[";
            for (size_t i = 0; i < output.size(); ++i) {
                if (i) {
                    std::cout << ',';
                }
                std::cout << '"' << jsonEscape(output[i]) << '"';
            }
            std::cout << "],\"candidate_count\":" << output.size()
                      << ",\"last_key_ms\":" << lastKeyMs
                      << ",\"candidates_ms\":" << candidatesMs
                      << ",\"final_response_ms\":" << finalResponseMs
                      << ",\"total_ms\":" << totalMs
                      << ",\"preedit\":\"" << jsonEscape(std::string(context.preedit()))
                      << "\"}" << std::endl;
        }
    } catch (const std::exception &e) {
        std::fprintf(stderr, "error: %s\n", e.what());
        return 1;
    }
    return 0;
}
"""


class BenchmarkError(RuntimeError):
    """User-facing benchmark/parser/build error."""


def _nonempty_str(value) -> bool:
    return isinstance(value, str) and bool(value.strip())


def load_corpus(path: Path | str) -> dict:
    corpus_path = Path(path)
    try:
        raw = corpus_path.read_text(encoding="utf-8")
    except OSError as exc:
        raise BenchmarkError(f"cannot read corpus {corpus_path}: {exc}") from exc
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise BenchmarkError(f"invalid corpus JSON {corpus_path}: {exc}") from exc
    return data


def corpus_sha256(path: Path | str) -> str:
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def validate_corpus(data) -> list[str]:
    """Return a list of human-readable schema errors (empty means valid)."""
    errors: list[str] = []
    if not isinstance(data, dict):
        return ["corpus: must be a JSON object"]
    if data.get("schema_version") != 1:
        errors.append("schema_version: expected 1")
    for key in ("name", "created", "split", "description"):
        if not _nonempty_str(data.get(key)):
            errors.append(f"{key}: must be a non-empty string")
    if data.get("split") not in ("dev", "heldout"):
        errors.append("split: expected 'dev' or 'heldout'")

    categories = data.get("categories")
    if not isinstance(categories, dict) or not categories:
        errors.append("categories: must be a non-empty object")
        categories = {}
    else:
        for name, description in categories.items():
            if not _nonempty_str(name) or not _nonempty_str(description):
                errors.append(
                    f"categories.{name}: category name/description must be non-empty strings"
                )

    held_out = data.get("held_out")
    if not isinstance(held_out, dict):
        errors.append("held_out: must be an object")
    elif not _nonempty_str(held_out.get("policy")):
        errors.append("held_out.policy: must be a non-empty string")

    cases = data.get("cases")
    if not isinstance(cases, list) or not cases:
        errors.append("cases: must be a non-empty list")
        return errors

    seen_ids: set[str] = set()
    seen_inputs: set[str] = set()
    for index, case in enumerate(cases):
        where = f"cases[{index}]"
        if not isinstance(case, dict):
            errors.append(f"{where}: must be an object")
            continue

        case_id = case.get("id")
        if not _nonempty_str(case_id):
            errors.append(f"{where}.id: must be a non-empty string")
        elif case_id in seen_ids:
            errors.append(f"{where}.id: duplicate id {case_id!r}")
        else:
            seen_ids.add(case_id)

        input_value = case.get("input")
        if not isinstance(input_value, str) or not INPUT_RE.fullmatch(input_value):
            errors.append(
                f"{where}.input: must match lowercase pinyin pattern {INPUT_RE.pattern}"
            )
        elif input_value in seen_inputs:
            errors.append(f"{where}.input: duplicate input {input_value!r}")
        else:
            seen_inputs.add(input_value)

        category = case.get("category")
        if not isinstance(category, str) or category not in categories:
            errors.append(f"{where}.category: unknown category {category!r}")

        expected = case.get("expected")
        expected_list: list[str] = []
        if (
            not isinstance(expected, list)
            or not expected
            or not all(_nonempty_str(item) for item in expected)
        ):
            errors.append(
                f"{where}.expected: must be a non-empty list of non-empty strings"
            )
        else:
            expected_list = list(expected)
            if len(set(expected_list)) != len(expected_list):
                errors.append(f"{where}.expected: duplicate entries")

        if not isinstance(case.get("must_not_miscorrect"), bool):
            errors.append(f"{where}.must_not_miscorrect: must be a boolean")

        if "expect_passthrough" in case and not isinstance(
            case["expect_passthrough"], bool
        ):
            errors.append(f"{where}.expect_passthrough: must be a boolean")

        forbidden = case.get("forbidden", [])
        if not isinstance(forbidden, list) or not all(
            _nonempty_str(item) for item in forbidden
        ):
            errors.append(f"{where}.forbidden: must be a list of non-empty strings")
        else:
            if len(set(forbidden)) != len(forbidden):
                errors.append(f"{where}.forbidden: duplicate entries")
            if expected_list and set(forbidden) & set(expected_list):
                errors.append(f"{where}.forbidden: must not overlap expected")

        fuzzy_flags = case.get("required_fuzzy_flags", [])
        if not isinstance(fuzzy_flags, list) or not all(
            isinstance(item, str) for item in fuzzy_flags
        ):
            errors.append(f"{where}.required_fuzzy_flags: must be a list of strings")
        else:
            unknown = sorted(set(fuzzy_flags) - KNOWN_FUZZY_FLAGS)
            if unknown:
                errors.append(
                    f"{where}.required_fuzzy_flags: unknown fuzzy flag(s) {unknown}"
                )
            if fuzzy_flags and category != "fuzzy":
                errors.append(
                    f"{where}.required_fuzzy_flags: only allowed for category 'fuzzy'"
                )

        tags = case.get("tags", [])
        if not isinstance(tags, list) or not all(_nonempty_str(item) for item in tags):
            errors.append(f"{where}.tags: must be a list of non-empty strings")

        if "notes" in case and not isinstance(case["notes"], str):
            errors.append(f"{where}.notes: must be a string")

    return errors


def _as_number(value) -> float | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    number = float(value)
    if not math.isfinite(number) or number < 0:
        return None
    return number


def parse_results_text(text: str) -> dict[str, dict]:
    """Parse harness JSONL output into a dict keyed by input."""
    results: dict[str, dict] = {}
    for lineno, raw_line in enumerate(text.splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        try:
            obj = json.loads(line)
        except json.JSONDecodeError as exc:
            raise BenchmarkError(f"results line {lineno}: invalid JSON: {exc}") from exc
        if not isinstance(obj, dict):
            raise BenchmarkError(f"results line {lineno}: record must be an object")
        input_value = obj.get("input")
        if not _nonempty_str(input_value):
            raise BenchmarkError(f"results line {lineno}: input must be a non-empty string")
        candidates = obj.get("candidates")
        if not isinstance(candidates, list) or not all(
            isinstance(item, str) for item in candidates
        ):
            raise BenchmarkError(
                f"results line {lineno}: candidates must be a list of strings"
            )
        if input_value in results:
            raise BenchmarkError(
                f"results line {lineno}: duplicate input {input_value!r}"
            )
        clean = {"input": input_value, "candidates": list(candidates)}
        for field in TIMING_FIELDS:
            if field in obj and obj[field] is not None:
                number = _as_number(obj[field])
                if number is None:
                    raise BenchmarkError(
                        f"results line {lineno}: invalid timing field {field!r} "
                        "(must be a finite non-negative number)"
                    )
                clean[field] = number
        results[input_value] = clean
    if not results:
        raise BenchmarkError("results: no JSONL records found")
    return results


def _aggregate(details: list[dict]) -> dict:
    total = len(details)
    top1 = sum(1 for detail in details if detail["rank"] == 1)
    top5 = sum(
        1 for detail in details if detail["rank"] is not None and detail["rank"] <= TOP_K
    )
    mrr = (
        sum(1.0 / detail["rank"] for detail in details if detail["rank"])
        / total
        if total
        else 0.0
    )
    mrr_at_5 = (
        sum(
            1.0 / detail["rank"]
            for detail in details
            if detail["rank"] and detail["rank"] <= TOP_K
        )
        / total
        if total
        else 0.0
    )
    return {
        "cases": total,
        "top1_hits": top1,
        "top1_rate": top1 / total if total else 0.0,
        "top5_hits": top5,
        "top5_rate": top5 / total if total else 0.0,
        "mrr": mrr,
        "mrr_at_5": mrr_at_5,
    }


def _latency_for_result(result: dict | None) -> dict | None:
    if not result:
        return None
    latency: dict[str, float] = {}
    last_key = _as_number(result.get("last_key_ms"))
    if last_key is not None:
        latency["final_key_ms"] = last_key
    candidate_list = _as_number(result.get("candidates_ms"))
    if candidate_list is not None:
        latency["candidate_list_ms"] = candidate_list
    final_response = _as_number(result.get("final_response_ms"))
    if final_response is None:
        final_response = _as_number(result.get("elapsed_ms"))
    if final_response is None and last_key is not None and candidate_list is not None:
        final_response = last_key + candidate_list
    if final_response is not None:
        latency["final_response_ms"] = final_response
    typing_total = _as_number(result.get("total_ms"))
    if typing_total is not None:
        latency["typing_total_ms"] = typing_total
    return latency or None


def _latency_stats(values: list[float]) -> dict | None:
    if not values:
        return None
    ordered = sorted(values)
    p95_index = max(0, math.ceil(0.95 * len(ordered)) - 1)
    return {
        "n": len(ordered),
        "p50": round(statistics.median(ordered), 3),
        "p95": round(ordered[p95_index], 3),
        "mean": round(statistics.fmean(ordered), 3),
        "max": round(ordered[-1], 3),
    }


def evaluate(corpus: dict, results: dict[str, dict], source: str | None = None) -> dict:
    """Score results against the corpus and build the full JSON report."""
    errors = validate_corpus(corpus)
    if errors:
        raise BenchmarkError("invalid corpus: " + "; ".join(errors[:5]))

    details: list[dict] = []
    for case in corpus["cases"]:
        input_value = case["input"]
        result = results.get(input_value)
        candidates: list[str] = []
        if result:
            seen: set[str] = set()
            for candidate in result.get("candidates", []):
                if candidate not in seen:
                    seen.add(candidate)
                    candidates.append(candidate)

        expected = list(case.get("expected") or [])
        expected_set = set(expected)
        passthrough = bool(case.get("expect_passthrough", False))
        rank: int | None = None
        if passthrough and (not candidates or candidates[0] == input_value):
            rank = 1
        else:
            for index, candidate in enumerate(candidates, 1):
                if candidate in expected_set:
                    rank = index
                    break

        top1 = candidates[0] if candidates else None
        forbidden_set = set(case.get("forbidden", []))
        forbidden_hits = [
            {"rank": index, "candidate": candidate}
            for index, candidate in enumerate(candidates[:TOP_K], 1)
            if candidate in forbidden_set
        ]

        guardrail = bool(case.get("must_not_miscorrect", False))
        violation: bool | None = None
        reasons: list[str] = []
        if guardrail:
            violation = False
            if passthrough:
                if (
                    candidates
                    and candidates[0] != input_value
                    and candidates[0] not in expected_set
                ):
                    violation = True
                    reasons.append(
                        f"top1 {candidates[0]!r} is neither the input nor expected"
                    )
            elif rank != 1:
                violation = True
                top_desc = repr(candidates[0]) if candidates else "<empty>"
                reasons.append(f"top1 {top_desc} is not in expected")
            if forbidden_hits:
                violation = True
                reasons.append(
                    "forbidden candidate(s) in top-5: "
                    + ", ".join(
                        f"{hit['candidate']}@rank{hit['rank']}" for hit in forbidden_hits
                    )
                )

        details.append(
            {
                "id": case["id"],
                "input": input_value,
                "category": case["category"],
                "expected": expected,
                "must_not_miscorrect": guardrail,
                "top1": top1,
                "rank": rank,
                "candidates_top5": candidates[:TOP_K],
                "forbidden_hits": forbidden_hits,
                "violation": violation,
                "violation_reasons": reasons,
                "latency": _latency_for_result(result),
            }
        )

    categories: dict[str, dict] = {}
    for category in corpus["categories"]:
        categories[category] = _aggregate(
            [detail for detail in details if detail["category"] == category]
        )

    guardrail_details = [detail for detail in details if detail["must_not_miscorrect"]]
    violations = [
        {
            "id": detail["id"],
            "input": detail["input"],
            "category": detail["category"],
            "expected": detail["expected"],
            "top1": detail["top1"],
            "forbidden_hits": detail["forbidden_hits"],
            "reasons": detail["violation_reasons"],
        }
        for detail in guardrail_details
        if detail["violation"]
    ]

    forbidden_hits: list[dict] = []
    for detail in details:
        for hit in detail["forbidden_hits"]:
            forbidden_hits.append(
                {
                    "id": detail["id"],
                    "input": detail["input"],
                    "category": detail["category"],
                    "rank": hit["rank"],
                    "candidate": hit["candidate"],
                }
            )

    top1_misses = [
        {
            "id": detail["id"],
            "input": detail["input"],
            "category": detail["category"],
            "expected": detail["expected"],
            "top1": detail["top1"],
        }
        for detail in details
        if detail["rank"] != 1
    ]

    latency_values: dict[str, list[float]] = {field: [] for field in LATENCY_FIELDS}
    for detail in details:
        latency = detail["latency"]
        if not latency:
            continue
        for field in LATENCY_FIELDS:
            if field in latency:
                latency_values[field].append(latency[field])
    latency = {field: _latency_stats(latency_values[field]) for field in LATENCY_FIELDS}

    matched = sum(1 for case in corpus["cases"] if case["input"] in results)
    missing_inputs = [
        case["input"] for case in corpus["cases"] if case["input"] not in results
    ]

    return {
        "corpus": {
            "name": corpus.get("name"),
            "split": corpus.get("split"),
            "case_count": len(corpus["cases"]),
            "sha256": "",
        },
        "results": {
            "source": source,
            "matched": matched,
            "total": len(corpus["cases"]),
            "missing_inputs": missing_inputs,
            "latency_available": any(stats is not None for stats in latency.values()),
        },
        "overall": _aggregate(details),
        "non_guardrail": _aggregate(
            [detail for detail in details if not detail["must_not_miscorrect"]]
        ),
        "guardrail_metrics": _aggregate(guardrail_details),
        "categories": categories,
        "guardrails": {
            "total": len(guardrail_details),
            "violation_count": len(violations),
            "violation_rate": (
                len(violations) / len(guardrail_details) if guardrail_details else 0.0
            ),
            "violations": violations,
            "cases": guardrail_details,
        },
        "forbidden_hits": forbidden_hits,
        "top1_misses": top1_misses,
        "latency": latency,
        "cases": details,
    }


def _metric_text(aggregate: dict) -> str:
    return (
        f"cases={aggregate['cases']} "
        f"Top-1={aggregate['top1_rate'] * 100:.1f}% "
        f"({aggregate['top1_hits']}/{aggregate['cases']}) "
        f"Top-5={aggregate['top5_rate'] * 100:.1f}% "
        f"({aggregate['top5_hits']}/{aggregate['cases']}) "
        f"MRR={aggregate['mrr']:.4f} MRR@5={aggregate['mrr_at_5']:.4f}"
    )


def format_report(report: dict) -> str:
    lines: list[str] = []
    corpus = report["corpus"]
    results = report["results"]
    lines.append(
        f"Corpus: {corpus['name']} [split={corpus['split']}] "
        f"cases={corpus['case_count']} sha256={corpus['sha256'] or 'n/a'}"
    )
    coverage = f"Results coverage: {results['matched']}/{results['total']} matched"
    if results["missing_inputs"]:
        coverage += f"; missing={results['missing_inputs']}"
    if results.get("source"):
        coverage += f"; source={results['source']}"
    lines.append(coverage)
    lines.append("")
    lines.append("Overall: " + _metric_text(report["overall"]))
    lines.append("Non-guardrail: " + _metric_text(report["non_guardrail"]))
    lines.append("Guardrails: " + _metric_text(report["guardrail_metrics"]))
    lines.append("")
    lines.append("Category breakdown:")
    for category, aggregate in report["categories"].items():
        lines.append(f"  {category:<15} {_metric_text(aggregate)}")
    lines.append("")
    guardrails = report["guardrails"]
    lines.append(
        "Guardrail (must_not_miscorrect) report: "
        f"{guardrails['violation_count']}/{guardrails['total']} violated"
    )
    for case in guardrails["cases"]:
        status = "FAIL" if case["violation"] else "PASS"
        top1 = case["top1"] if case["top1"] is not None else "<empty>"
        suffix = ""
        if case["violation"]:
            suffix = " | " + "; ".join(case["violation_reasons"])
        lines.append(
            f"  {status} {case['id']} input={case['input']} top1={top1} "
            f"expected={case['expected']}{suffix}"
        )
    lines.append("")
    if report["forbidden_hits"]:
        lines.append(f"Forbidden candidate hits (top-5): {len(report['forbidden_hits'])}")
        for hit in report["forbidden_hits"]:
            lines.append(
                f"  {hit['id']} rank={hit['rank']} candidate={hit['candidate']}"
            )
        lines.append("")
    if report["results"]["latency_available"]:
        lines.append("Latency (ms, host harness):")
        labels = {
            "final_key_ms": "final-key decode (first-candidate proxy)",
            "candidate_list_ms": "candidate-list materialization",
            "final_response_ms": "final response (key + list)",
            "typing_total_ms": "full typing (all keys + list)",
        }
        for field in LATENCY_FIELDS:
            stats = report["latency"].get(field)
            if stats:
                lines.append(
                    f"  {labels[field]}: n={stats['n']} p50={stats['p50']} "
                    f"p95={stats['p95']} mean={stats['mean']} max={stats['max']}"
                )
    else:
        lines.append("Latency: not available in results")
    lines.append("")
    if report["top1_misses"]:
        lines.append(f"Top-1 misses: {len(report['top1_misses'])}")
        for miss in report["top1_misses"]:
            top1 = miss["top1"] if miss["top1"] is not None else "<empty>"
            lines.append(
                f"  {miss['id']} input={miss['input']} top1={top1} "
                f"expected={miss['expected']}"
            )
    else:
        lines.append("Top-1 misses: none")
    return "\n".join(lines)


def run_harness(
    harness: Path | str, inputs: list[str], harness_args: list[str]
) -> tuple[dict[str, dict], str, str]:
    harness_path = Path(harness)
    if not harness_path.is_file():
        raise BenchmarkError(f"harness not found: {harness_path}")
    if not os.access(harness_path, os.X_OK):
        raise BenchmarkError(f"harness is not executable: {harness_path}")
    if not inputs:
        raise BenchmarkError("no inputs to run")
    proc = subprocess.run(
        [str(harness_path), *harness_args],
        input="\n".join(inputs) + "\n",
        text=True,
        capture_output=True,
    )
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip()
        if len(detail) > 1500:
            detail = detail[-1500:]
        raise BenchmarkError(
            f"harness exited with status {proc.returncode}: {detail}"
        )
    results = parse_results_text(proc.stdout)
    return results, proc.stdout, proc.stderr


def harness_arguments(args: argparse.Namespace) -> list[str]:
    harness_args = ["--dict", args.dict, "--lm", args.lm]
    for extra in args.extra or []:
        harness_args += ["--extra", extra]
    harness_args += [
        "--fuzzy",
        args.fuzzy,
        "--correction",
        args.correction,
        "--typo",
        args.typo,
        "--nbest",
        str(args.nbest),
        "--word-limit",
        str(args.word_limit),
        "--long-word-limit",
        str(args.long_word_limit),
        "--max-candidates",
        str(args.max_candidates),
    ]
    harness_args += list(args.harness_arg or [])
    return harness_args


def harness_build_command(
    cc: str, src: Path, out: Path, libime_prefix: Path, fcitx_prefix: Path
) -> list[str]:
    libime_prefix = Path(libime_prefix)
    fcitx_prefix = Path(fcitx_prefix)
    return [
        cc,
        "-std=c++20",
        "-O2",
        f"-I{libime_prefix / 'include' / 'LibIME'}",
        f"-I{fcitx_prefix / 'include' / 'Fcitx5' / 'Utils'}",
        str(src),
        f"-L{libime_prefix / 'lib'}",
        f"-L{fcitx_prefix / 'lib'}",
        "-lIMEPinyin",
        "-lIMECore",
        "-lFcitx5Utils",
        "-lzstd",
        "-lboost_iostreams",
        "-lpthread",
        "-ldl",
        "-lrt",
        f"-Wl,-rpath,{libime_prefix / 'lib'}",
        f"-Wl,-rpath,{fcitx_prefix / 'lib'}",
        "-o",
        str(out),
    ]


def build_harness(
    cc: str,
    build_dir: Path | str,
    libime_prefix: Path | str,
    fcitx_prefix: Path | str,
    out: Path | str | None = None,
) -> Path:
    build_dir = Path(build_dir)
    libime_prefix = Path(libime_prefix)
    fcitx_prefix = Path(fcitx_prefix)
    required_headers = [
        libime_prefix / "include" / "LibIME" / "libime" / "pinyin" / "pinyinime.h",
        fcitx_prefix / "include" / "Fcitx5" / "Utils" / "fcitx-utils" / "log.h",
    ]
    for header in required_headers:
        if not header.is_file():
            raise BenchmarkError(
                f"missing header {header}; build/install host dependencies first "
                "(run bootstrap or see docs/research/2026-12-23-pinyin-fixed-input-set.md)"
            )
    libime_libdir = libime_prefix / "lib"
    if not (libime_libdir / "libIMEPinyin.so").exists() and not list(
        libime_libdir.glob("libIMEPinyin.so.*")
    ):
        raise BenchmarkError(
            f"libIMEPinyin not found under {libime_libdir}; "
            "run bootstrap or install libime first"
        )
    build_dir.mkdir(parents=True, exist_ok=True)
    src = build_dir / "pinyin_harness.cpp"
    src.write_text(HARNESS_SOURCE, encoding="utf-8")
    out_path = Path(out) if out else build_dir / "pinyin_harness"
    out_path.parent.mkdir(parents=True, exist_ok=True)
    command = harness_build_command(cc, src, out_path, libime_prefix, fcitx_prefix)
    proc = subprocess.run(command, text=True, capture_output=True)
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip()
        if len(detail) > 3000:
            detail = detail[-3000:]
        raise BenchmarkError(
            f"compiling harness failed (exit {proc.returncode}):\n{detail}"
        )
    return out_path


def _run_command(command: list[str], description: str) -> None:
    print(f"[bootstrap] {description}...", file=sys.stderr)
    proc = subprocess.run(command, text=True, capture_output=True)
    if proc.returncode != 0:
        output = (proc.stdout + "\n" + proc.stderr).strip()
        tail = "\n".join(output.splitlines()[-30:])
        raise BenchmarkError(
            f"{description} failed (exit {proc.returncode}):\n{tail}"
        )


def bootstrap(
    repo_root: Path | str,
    work_dir: Path | str,
    jobs: int,
    cc: str = "g++",
) -> dict[str, Path]:
    repo_root = Path(repo_root).resolve()
    work_dir = Path(work_dir).resolve()
    fcitx_src = repo_root / "lib" / "fcitx5" / "src" / "main" / "cpp" / "fcitx5"
    libime_src = repo_root / "lib" / "libime" / "src" / "main" / "cpp" / "libime"
    for source_dir in (fcitx_src, libime_src):
        if not source_dir.is_dir():
            raise BenchmarkError(
                f"missing submodule source directory: {source_dir} "
                "(run git submodule update --init for fcitx5 and libime)"
            )
    if not shutil.which("cmake"):
        raise BenchmarkError("cmake not found on PATH")
    if not shutil.which(cc):
        raise BenchmarkError(f"C++ compiler not found: {cc}")
    generator = ["-G", "Ninja"] if shutil.which("ninja") else []

    work_dir.mkdir(parents=True, exist_ok=True)
    fcitx_build = work_dir / "fcitx5-build"
    fcitx_prefix = work_dir / "fcitx5-prefix"
    libime_build = work_dir / "libime-build"
    libime_prefix = work_dir / "libime-prefix"

    fcitx_configure = [
        "cmake",
        "-S",
        str(fcitx_src),
        "-B",
        str(fcitx_build),
        *generator,
        "-DCMAKE_BUILD_TYPE=Release",
        f"-DCMAKE_INSTALL_PREFIX={fcitx_prefix}",
        "-DENABLE_DBUS=Off",
        "-DENABLE_X11=Off",
        "-DENABLE_WAYLAND=Off",
        "-DENABLE_ENCHANT=Off",
        "-DENABLE_KEYBOARD=Off",
        "-DENABLE_SERVER=Off",
        "-DENABLE_EMOJI=Off",
        "-DENABLE_TEST=Off",
        "-DENABLE_TESTING_ADDONS=Off",
        "-DENABLE_DOC=Off",
        "-DBUILD_SPELL_DICT=Off",
        "-DENABLE_LIBUUID=Off",
        "-DUSE_SYSTEMD=Off",
        "-DEVENT_LOOP_BACKEND=none",
        "-DCMAKE_CXX_FLAGS=-Wno-error",
    ]
    _run_command(fcitx_configure, "configure Fcitx5Utils")
    _run_command(
        [
            "cmake",
            "--build",
            str(fcitx_build),
            "--target",
            "Fcitx5Utils",
            "-j",
            str(jobs),
        ],
        "build Fcitx5Utils",
    )
    utils_install_script = (
        fcitx_build / "src" / "lib" / "fcitx-utils" / "cmake_install.cmake"
    )
    if not utils_install_script.is_file():
        raise BenchmarkError(
            f"Fcitx5Utils install script missing: {utils_install_script}"
        )
    _run_command(
        [
            "cmake",
            f"-DCMAKE_INSTALL_PREFIX={fcitx_prefix}",
            "-P",
            str(utils_install_script),
        ],
        "install Fcitx5Utils",
    )

    libime_configure = [
        "cmake",
        "-S",
        str(libime_src),
        "-B",
        str(libime_build),
        *generator,
        "-DCMAKE_BUILD_TYPE=Release",
        f"-DCMAKE_INSTALL_PREFIX={libime_prefix}",
        "-DENABLE_TEST=Off",
        "-DENABLE_TOOLS=Off",
        "-DENABLE_DATA=Off",
        "-DENABLE_DOC=Off",
        f"-DCMAKE_PREFIX_PATH={fcitx_prefix}",
    ]
    _run_command(libime_configure, "configure libime")
    _run_command(
        ["cmake", "--build", str(libime_build), "-j", str(jobs)], "build libime"
    )
    _run_command(["cmake", "--install", str(libime_build)], "install libime")

    harness = build_harness(
        cc, work_dir / "harness-build", libime_prefix, fcitx_prefix
    )
    return {
        "fcitx_prefix": fcitx_prefix,
        "libime_prefix": libime_prefix,
        "harness": harness,
    }


def _emit(report: dict, args: argparse.Namespace) -> int:
    json_out = getattr(args, "json_out", None)
    if json_out:
        out_path = Path(json_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
    if getattr(args, "json", False):
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(format_report(report))
    return 0


def _cmd_validate(args: argparse.Namespace) -> int:
    corpus = load_corpus(args.corpus)
    errors = validate_corpus(corpus)
    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1
    counts: dict[str, int] = {}
    for case in corpus["cases"]:
        counts[case["category"]] = counts.get(case["category"], 0) + 1
    print(
        f"OK: {corpus['name']} split={corpus['split']} cases={len(corpus['cases'])} "
        f"held_out={corpus['held_out'].get('status', 'unspecified')}"
    )
    for category in corpus["categories"]:
        print(f"  {category}: {counts.get(category, 0)}")
    return 0


def _check_corpus_or_raise(corpus: dict) -> None:
    errors = validate_corpus(corpus)
    if errors:
        raise BenchmarkError("invalid corpus: " + "; ".join(errors[:5]))


def _cmd_report(args: argparse.Namespace) -> int:
    corpus = load_corpus(args.corpus)
    _check_corpus_or_raise(corpus)
    try:
        results_text = Path(args.results).read_text(encoding="utf-8")
    except OSError as exc:
        raise BenchmarkError(f"cannot read results {args.results}: {exc}") from exc
    results = parse_results_text(results_text)
    report = evaluate(corpus, results, source=str(args.results))
    report["corpus"]["sha256"] = corpus_sha256(args.corpus)
    return _emit(report, args)


def _cmd_run(args: argparse.Namespace) -> int:
    corpus = load_corpus(args.corpus)
    _check_corpus_or_raise(corpus)
    inputs = [case["input"] for case in corpus["cases"]]
    harness_args = harness_arguments(args)
    results, stdout, stderr = run_harness(args.harness, inputs, harness_args)
    if stderr:
        sys.stderr.write(stderr)
    if args.results_out:
        out_path = Path(args.results_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(
            stdout if stdout.endswith("\n") else stdout + "\n", encoding="utf-8"
        )
    missing = [input_value for input_value in inputs if input_value not in results]
    if missing:
        raise BenchmarkError(
            f"harness result missing {len(missing)} input(s): {missing[:5]}"
        )
    report = evaluate(corpus, results, source=f"{args.harness} (stdout)")
    report["corpus"]["sha256"] = corpus_sha256(args.corpus)
    return _emit(report, args)


def _cmd_build_harness(args: argparse.Namespace) -> int:
    harness = build_harness(
        args.cc,
        args.build_dir,
        args.libime_prefix,
        args.fcitx_prefix,
        args.out,
    )
    print(harness)
    return 0


def _cmd_bootstrap(args: argparse.Namespace) -> int:
    result = bootstrap(args.repo_root, args.work_dir, args.jobs, args.cc)
    print(f"fcitx5-prefix: {result['fcitx_prefix']}")
    print(f"libime-prefix: {result['libime_prefix']}")
    print(f"harness: {result['harness']}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="pinyin_benchmark.py",
        description=(
            "Evaluate Fcitx5 Pinyin/libime candidates on the fixed input set, "
            "report Top-1/Top-5/MRR, latency, and guardrail miscorrections."
        ),
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    validate_parser = subparsers.add_parser(
        "validate", help="validate the fixed-set JSON schema"
    )
    validate_parser.add_argument("--corpus", default=str(DEFAULT_CORPUS))
    validate_parser.set_defaults(func=_cmd_validate)

    report_parser = subparsers.add_parser(
        "report", help="score saved JSONL harness results"
    )
    report_parser.add_argument("--corpus", default=str(DEFAULT_CORPUS))
    report_parser.add_argument("--results", required=True)
    report_parser.add_argument("--json", action="store_true")
    report_parser.add_argument("--json-out")
    report_parser.set_defaults(func=_cmd_report)

    run_parser = subparsers.add_parser(
        "run", help="run the C++ harness on the fixed set and score it"
    )
    run_parser.add_argument("--corpus", default=str(DEFAULT_CORPUS))
    run_parser.add_argument("--harness", required=True)
    run_parser.add_argument("--dict", required=True, help="base system dict (sc.dict)")
    run_parser.add_argument(
        "--extra", action="append", default=[], help="extra dictionary layer (repeatable)"
    )
    run_parser.add_argument("--lm", required=True, help="language model file (zh_CN.lm)")
    run_parser.add_argument("--results-out", help="save raw harness JSONL here")
    run_parser.add_argument("--fuzzy", choices=["default", "none"], default="default")
    run_parser.add_argument(
        "--correction", choices=["qwerty", "none"], default="qwerty"
    )
    run_parser.add_argument(
        "--typo",
        choices=["default", "off"],
        default="default",
        help=(
            "edit-level libime typo correction (TypoCorrection flag); "
            "'off' keeps other defaults for A/B"
        ),
    )
    run_parser.add_argument("--nbest", type=int, default=2)
    run_parser.add_argument("--word-limit", type=int, default=15)
    run_parser.add_argument("--long-word-limit", type=int, default=4)
    run_parser.add_argument("--max-candidates", type=int, default=15)
    run_parser.add_argument("--harness-arg", action="append", default=[])
    run_parser.add_argument("--json", action="store_true")
    run_parser.add_argument("--json-out")
    run_parser.set_defaults(func=_cmd_run)

    build_parser_ = subparsers.add_parser(
        "build-harness", help="write and compile the embedded host harness"
    )
    build_parser_.add_argument("--libime-prefix", required=True)
    build_parser_.add_argument("--fcitx-prefix", required=True)
    build_parser_.add_argument(
        "--build-dir", default="/tmp/qingjian-pinyin-bench/harness-build"
    )
    build_parser_.add_argument("--cc", default="g++")
    build_parser_.add_argument("--out")
    build_parser_.set_defaults(func=_cmd_build_harness)

    bootstrap_parser = subparsers.add_parser(
        "bootstrap",
        help="build Fcitx5Utils+libime from repo submodules into a temp dir and build the harness",
    )
    bootstrap_parser.add_argument("--repo-root", default=str(ROOT))
    bootstrap_parser.add_argument("--work-dir", default="/tmp/qingjian-pinyin-bench")
    bootstrap_parser.add_argument(
        "--jobs", type=int, default=max(1, min(8, os.cpu_count() or 4))
    )
    bootstrap_parser.add_argument("--cc", default="g++")
    bootstrap_parser.set_defaults(func=_cmd_bootstrap)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except BenchmarkError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    except OSError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
