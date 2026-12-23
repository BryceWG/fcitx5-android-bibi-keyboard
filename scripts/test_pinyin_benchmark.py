#!/usr/bin/env python3
"""Tests for scripts/pinyin_benchmark.py and the fixed input corpus (stdlib only)."""

from __future__ import annotations

import copy
import io
import json
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

import pinyin_benchmark as bench  # noqa: E402

CORPUS_PATH = ROOT / "docs/research/2026-12-23-pinyin-fixed-input-set.json"

REQUIRED_CATEGORIES = {
    "exact",
    "repeat_delete",
    "omission",
    "transposition",
    "neighbor_key",
    "fuzzy",
    "negative",
    "long_tail",
    "substitution",
}
MIN_CASES_PER_CATEGORY = {
    "exact": 8,
    "repeat_delete": 6,
    "omission": 3,
    "transposition": 3,
    "neighbor_key": 3,
    "fuzzy": 8,
    "negative": 8,
    "long_tail": 8,
    "substitution": 1,
}
REQUIRED_INPUTS = {
    "aishangnni",
    "woainni",
    "nihooma",
    "jinni",
    "fannao",
    "nhao",
    "womend",
    "hello",
    "shabi",
    "xian",
    "xi'an",
}


def make_case(
    case_id: str,
    input_value: str,
    category: str,
    expected: list[str],
    **kwargs,
) -> dict:
    case = {
        "id": case_id,
        "input": input_value,
        "category": category,
        "expected": list(expected),
        "must_not_miscorrect": kwargs.pop("must_not_miscorrect", False),
        "expect_passthrough": kwargs.pop("expect_passthrough", False),
        "forbidden": list(kwargs.pop("forbidden", [])),
        "required_fuzzy_flags": list(kwargs.pop("required_fuzzy_flags", [])),
        "tags": list(kwargs.pop("tags", [])),
        "notes": kwargs.pop("notes", ""),
    }
    if kwargs:
        raise TypeError(f"unexpected kwargs: {sorted(kwargs)}")
    return case


def make_corpus(cases: list[dict], *, split: str = "dev") -> dict:
    categories = {}
    for case in cases:
        categories.setdefault(case["category"], "test category")
    return {
        "schema_version": 1,
        "name": "test-fixed-set",
        "created": "2026-12-23",
        "split": split,
        "description": "unit-test corpus",
        "categories": categories,
        "held_out": {
            "status": "reserved",
            "policy": "same schema, kept outside the repo",
        },
        "cases": cases,
    }


def results_text(rows: list[dict]) -> str:
    return "\n".join(json.dumps(row, ensure_ascii=False) for row in rows) + "\n"


def mini_report_fixture() -> tuple[dict, dict]:
    cases = [
        make_case("a", "a", "exact", ["A"]),
        make_case("b", "b", "exact", ["B"]),
        make_case("c", "c", "exact", ["C"]),
        make_case(
            "d", "d", "negative", ["D"], must_not_miscorrect=True, forbidden=["X"]
        ),
        make_case("e", "e", "negative", ["E"], must_not_miscorrect=True),
        make_case("f", "f", "negative", ["F"], must_not_miscorrect=True),
        make_case(
            "hello",
            "hello",
            "negative",
            ["hello"],
            must_not_miscorrect=True,
            expect_passthrough=True,
        ),
    ]
    corpus = make_corpus(cases)
    rows = [
        {
            "input": "a",
            "candidates": ["A", "A", "B"],
            "last_key_ms": 1.0,
            "candidates_ms": 0.5,
            "total_ms": 2.0,
        },
        {
            "input": "b",
            "candidates": ["A", "B"],
            "last_key_ms": 2.0,
            "candidates_ms": 0.5,
            "total_ms": 3.0,
        },
        {
            "input": "c",
            "candidates": ["A"],
            "last_key_ms": 3.0,
            "candidates_ms": 0.5,
            "total_ms": 4.0,
        },
        {
            "input": "d",
            "candidates": ["D", "X"],
            "last_key_ms": 4.0,
            "candidates_ms": 0.5,
            "total_ms": 5.0,
        },
        {
            "input": "e",
            "candidates": ["Z"],
            "last_key_ms": 5.0,
            "candidates_ms": 0.5,
            "total_ms": 6.0,
        },
        {
            "input": "f",
            "candidates": ["F", "Y"],
            "last_key_ms": 6.0,
            "candidates_ms": 0.5,
            "total_ms": 7.0,
        },
        {
            "input": "hello",
            "candidates": ["何鲁丽"],
            "last_key_ms": 7.0,
            "candidates_ms": 0.5,
            "total_ms": 8.0,
        },
    ]
    return corpus, bench.parse_results_text(results_text(rows))


class FixedCorpusTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.corpus = bench.load_corpus(CORPUS_PATH)
        cls.cases = cls.corpus["cases"]

    def test_corpus_validates(self):
        self.assertEqual(bench.validate_corpus(self.corpus), [])

    def test_required_categories_and_minimum_counts(self):
        counts = {}
        for case in self.cases:
            counts[case["category"]] = counts.get(case["category"], 0) + 1
        self.assertEqual(set(counts), REQUIRED_CATEGORIES)
        for category, minimum in MIN_CASES_PER_CATEGORY.items():
            self.assertGreaterEqual(counts[category], minimum, category)
        self.assertEqual(self.corpus["split"], "dev")
        self.assertEqual(self.corpus["schema_version"], 1)

    def test_required_plan_inputs_are_present(self):
        by_input = {case["input"]: case for case in self.cases}
        missing = REQUIRED_INPUTS - set(by_input)
        self.assertFalse(missing, f"missing required inputs: {sorted(missing)}")
        self.assertEqual(by_input["aishangnni"]["category"], "repeat_delete")
        self.assertEqual(by_input["nihooma"]["category"], "substitution")
        self.assertEqual(by_input["jinni"]["category"], "negative")
        self.assertEqual(by_input["xi'an"]["category"], "negative")
        self.assertTrue(by_input["jinni"]["must_not_miscorrect"])
        self.assertTrue(by_input["fannao"]["must_not_miscorrect"])
        self.assertTrue(by_input["nhao"]["must_not_miscorrect"])
        self.assertTrue(by_input["womend"]["must_not_miscorrect"])
        self.assertFalse(by_input["hello"]["must_not_miscorrect"])
        self.assertTrue(by_input["shabi"]["must_not_miscorrect"])
        self.assertTrue(by_input["xian"]["must_not_miscorrect"])
        self.assertTrue(by_input["xi'an"]["must_not_miscorrect"])
        self.assertFalse(by_input["hello"]["expect_passthrough"])

    def test_expected_targets_for_required_inputs(self):
        by_input = {case["input"]: case for case in self.cases}
        self.assertEqual(by_input["aishangnni"]["expected"], ["爱上你"])
        self.assertEqual(by_input["woainni"]["expected"], ["我爱你"])
        self.assertEqual(by_input["nihooma"]["expected"], ["你好吗"])
        self.assertEqual(by_input["jinni"]["expected"], ["金妮"])
        self.assertEqual(by_input["fannao"]["expected"], ["烦恼"])
        self.assertEqual(by_input["nhao"]["expected"], ["你好"])
        self.assertEqual(by_input["womend"]["expected"], ["我们的"])
        self.assertEqual(by_input["hello"]["expected"], ["hello"])
        self.assertEqual(by_input["shabi"]["expected"], ["傻逼"])
        self.assertEqual(by_input["xi'an"]["expected"], ["西安"])
        self.assertIn("先", by_input["xian"]["expected"])
        self.assertIn("吉妮", by_input["jinni"]["forbidden"])
        self.assertIn("好", by_input["nhao"]["forbidden"])

    def test_every_case_has_the_documented_fields(self):
        required_fields = {
            "id",
            "input",
            "category",
            "expected",
            "must_not_miscorrect",
            "expect_passthrough",
            "forbidden",
            "required_fuzzy_flags",
            "tags",
            "notes",
        }
        for case in self.cases:
            self.assertTrue(required_fields.issubset(case), case.get("id"))
            self.assertTrue(case["notes"].strip(), case["id"])

    def test_fuzzy_cases_declare_known_flags(self):
        fuzzy = [case for case in self.cases if case["category"] == "fuzzy"]
        self.assertTrue(fuzzy)
        for case in fuzzy:
            self.assertTrue(case["required_fuzzy_flags"], case["id"])
            self.assertTrue(
                set(case["required_fuzzy_flags"]) <= bench.KNOWN_FUZZY_FLAGS,
                case["id"],
            )
        self.assertIn(
            "EN_ENG",
            next(case for case in fuzzy if case["input"] == "lenjing")[
                "required_fuzzy_flags"
            ],
        )

    def test_held_out_policy_is_reserved(self):
        held_out = self.corpus["held_out"]
        self.assertEqual(held_out["status"], "reserved")
        self.assertTrue(held_out["policy"].strip())
        self.assertNotEqual(self.corpus["split"], "heldout")

    def test_minimal_pairs_exist(self):
        by_input = {case["input"]: case for case in self.cases}
        pairs = [
            ("aishangni", "aishangnni"),
            ("woaini", "woainni"),
            ("shangni", "shangnni"),
            ("jintian", "jintiann"),
            ("womende", "womend"),
        ]
        for plain, typo in pairs:
            self.assertIn(plain, by_input)
            self.assertIn(typo, by_input)


class CorpusValidationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.corpus = bench.load_corpus(CORPUS_PATH)

    def assert_invalid(self, mutate, fragment: str):
        data = copy.deepcopy(self.corpus)
        mutate(data)
        errors = bench.validate_corpus(data)
        self.assertTrue(errors, f"expected validation error containing {fragment!r}")
        self.assertTrue(
            any(fragment in error for error in errors),
            f"no error contained {fragment!r}: {errors}",
        )

    def test_bad_schema_version(self):
        self.assert_invalid(lambda d: d.update(schema_version=2), "schema_version")

    def test_empty_cases(self):
        self.assert_invalid(lambda d: d.update(cases=[]), "cases")

    def test_duplicate_id(self):
        self.assert_invalid(
            lambda d: d["cases"][1].update(id=d["cases"][0]["id"]), "duplicate id"
        )

    def test_duplicate_input(self):
        self.assert_invalid(
            lambda d: d["cases"][1].update(input=d["cases"][0]["input"]),
            "duplicate input",
        )

    def test_unknown_category(self):
        self.assert_invalid(
            lambda d: d["cases"][0].update(category="mystery"), "unknown category"
        )

    def test_empty_expected(self):
        self.assert_invalid(lambda d: d["cases"][0].update(expected=[]), "expected")

    def test_invalid_input_characters(self):
        self.assert_invalid(lambda d: d["cases"][0].update(input="Ni Hao"), "input")

    def test_forbidden_overlaps_expected(self):
        def mutate(data):
            case = data["cases"][0]
            case["forbidden"] = [case["expected"][0]]

        self.assert_invalid(mutate, "forbidden")

    def test_unknown_fuzzy_flag(self):
        def mutate(data):
            case = next(c for c in data["cases"] if c["category"] == "fuzzy")
            case["required_fuzzy_flags"] = ["NOT_A_FLAG"]

        self.assert_invalid(mutate, "fuzzy")

    def test_fuzzy_flags_only_on_fuzzy_category(self):
        def mutate(data):
            case = next(c for c in data["cases"] if c["category"] == "exact")
            case["required_fuzzy_flags"] = ["EN_ENG"]

        self.assert_invalid(mutate, "required_fuzzy_flags")

    def test_missing_held_out_policy(self):
        self.assert_invalid(lambda d: d["held_out"].update(policy=""), "held_out")

    def test_non_boolean_must_not_miscorrect(self):
        self.assert_invalid(
            lambda d: d["cases"][0].update(must_not_miscorrect=1),
            "must_not_miscorrect",
        )

    def test_duplicate_expected(self):
        self.assert_invalid(
            lambda d: d["cases"][0].update(expected=["A", "A"]), "expected"
        )

    def test_duplicate_forbidden(self):
        self.assert_invalid(
            lambda d: d["cases"][0].update(forbidden=["X", "X"]), "forbidden"
        )


class ResultParsingTests(unittest.TestCase):
    def test_parse_skips_blank_and_comment_lines(self):
        text = (
            "\n# meta comment\n"
            + json.dumps({"input": "a", "candidates": ["A"]})
            + "\n\n"
            + json.dumps(
                {
                    "input": "b",
                    "candidates": ["B", "C"],
                    "last_key_ms": 1.5,
                    "candidates_ms": 0.25,
                    "total_ms": 2.0,
                }
            )
        )
        results = bench.parse_results_text(text)
        self.assertEqual(list(results), ["a", "b"])
        self.assertEqual(results["a"]["candidates"], ["A"])
        self.assertEqual(results["b"]["last_key_ms"], 1.5)
        self.assertEqual(results["b"]["total_ms"], 2.0)

    def test_parse_rejects_malformed_json(self):
        with self.assertRaises(bench.BenchmarkError) as ctx:
            bench.parse_results_text("{not json}\n")
        self.assertIn("invalid JSON", str(ctx.exception))

    def test_parse_rejects_missing_candidates(self):
        with self.assertRaises(bench.BenchmarkError) as ctx:
            bench.parse_results_text(json.dumps({"input": "a"}) + "\n")
        self.assertIn("candidates", str(ctx.exception))

    def test_parse_rejects_non_string_candidates(self):
        with self.assertRaises(bench.BenchmarkError) as ctx:
            bench.parse_results_text(
                json.dumps({"input": "a", "candidates": ["A", 3]}) + "\n"
            )
        self.assertIn("candidates", str(ctx.exception))

    def test_parse_rejects_duplicate_input(self):
        text = results_text(
            [
                {"input": "a", "candidates": ["A"]},
                {"input": "a", "candidates": ["B"]},
            ]
        )
        with self.assertRaises(bench.BenchmarkError) as ctx:
            bench.parse_results_text(text)
        self.assertIn("duplicate", str(ctx.exception))

    def test_parse_rejects_non_numeric_timing(self):
        text = results_text([{"input": "a", "candidates": ["A"], "last_key_ms": "1"}])
        with self.assertRaises(bench.BenchmarkError) as ctx:
            bench.parse_results_text(text)
        self.assertIn("timing", str(ctx.exception))

    def test_parse_rejects_negative_timing(self):
        text = results_text([{"input": "a", "candidates": ["A"], "total_ms": -1}])
        with self.assertRaises(bench.BenchmarkError):
            bench.parse_results_text(text)

    def test_parse_rejects_empty_results(self):
        with self.assertRaises(bench.BenchmarkError):
            bench.parse_results_text("\n# only a comment\n")


class EvaluationTests(unittest.TestCase):
    def setUp(self):
        self.corpus, self.results = mini_report_fixture()
        self.report = bench.evaluate(
            self.corpus, self.results, source="<memory>"
        )

    def test_overall_metrics(self):
        overall = self.report["overall"]
        self.assertEqual(overall["cases"], 7)
        self.assertEqual(overall["top1_hits"], 3)
        self.assertAlmostEqual(overall["top1_rate"], 3 / 7)
        self.assertEqual(overall["top5_hits"], 4)
        self.assertAlmostEqual(overall["top5_rate"], 4 / 7)
        self.assertAlmostEqual(overall["mrr"], 3.5 / 7)
        self.assertAlmostEqual(overall["mrr_at_5"], 3.5 / 7)

    def test_non_guardrail_and_guardrail_metrics(self):
        non_guardrail = self.report["non_guardrail"]
        self.assertEqual(non_guardrail["cases"], 3)
        self.assertEqual(non_guardrail["top1_hits"], 1)
        self.assertEqual(non_guardrail["top5_hits"], 2)
        self.assertAlmostEqual(non_guardrail["mrr"], 0.5)
        guardrail = self.report["guardrail_metrics"]
        self.assertEqual(guardrail["cases"], 4)
        self.assertEqual(guardrail["top1_hits"], 2)
        self.assertEqual(guardrail["top5_hits"], 2)
        self.assertAlmostEqual(guardrail["mrr"], 0.5)

    def test_category_breakdown(self):
        categories = self.report["categories"]
        self.assertEqual(list(categories), ["exact", "negative"])
        self.assertEqual(categories["exact"]["cases"], 3)
        self.assertEqual(categories["exact"]["top1_hits"], 1)
        self.assertEqual(categories["negative"]["cases"], 4)
        self.assertEqual(categories["negative"]["top1_hits"], 2)

    def test_guardrail_violations_and_reasons(self):
        guardrails = self.report["guardrails"]
        self.assertEqual(guardrails["total"], 4)
        self.assertEqual(guardrails["violation_count"], 3)
        violated = {v["id"] for v in guardrails["violations"]}
        self.assertEqual(violated, {"d", "e", "hello"})
        by_id = {case["id"]: case for case in guardrails["cases"]}
        self.assertTrue(by_id["d"]["violation"])
        self.assertTrue(by_id["e"]["violation"])
        self.assertTrue(by_id["hello"]["violation"])
        self.assertFalse(by_id["f"]["violation"])
        self.assertTrue(by_id["d"]["forbidden_hits"])

    def test_candidate_dedup_and_top5(self):
        case_a = next(case for case in self.report["cases"] if case["id"] == "a")
        self.assertEqual(case_a["candidates_top5"], ["A", "B"])
        self.assertEqual(case_a["top1"], "A")
        self.assertEqual(case_a["rank"], 1)

    def test_forbidden_hits_report(self):
        hits = self.report["forbidden_hits"]
        self.assertEqual(len(hits), 1)
        self.assertEqual(hits[0]["id"], "d")
        self.assertEqual(hits[0]["candidate"], "X")
        self.assertEqual(hits[0]["rank"], 2)

    def test_top1_misses(self):
        misses = {miss["id"] for miss in self.report["top1_misses"]}
        self.assertEqual(misses, {"b", "c", "e", "hello"})

    def test_latency_stats(self):
        latency = self.report["latency"]
        self.assertTrue(self.report["results"]["latency_available"])
        self.assertEqual(latency["final_key_ms"]["n"], 7)
        self.assertAlmostEqual(latency["final_key_ms"]["p50"], 4.0)
        self.assertAlmostEqual(latency["final_key_ms"]["p95"], 7.0)
        self.assertAlmostEqual(latency["final_key_ms"]["mean"], 4.0)
        self.assertAlmostEqual(latency["final_key_ms"]["max"], 7.0)
        self.assertAlmostEqual(latency["candidate_list_ms"]["p50"], 0.5)
        self.assertAlmostEqual(latency["final_response_ms"]["p50"], 4.5)
        self.assertAlmostEqual(latency["final_response_ms"]["p95"], 7.5)
        self.assertAlmostEqual(latency["typing_total_ms"]["p50"], 5.0)
        self.assertAlmostEqual(latency["typing_total_ms"]["p95"], 8.0)

    def test_missing_results_are_reported(self):
        results = dict(self.results)
        del results["f"]
        report = bench.evaluate(self.corpus, results)
        self.assertEqual(report["results"]["matched"], 6)
        self.assertEqual(report["results"]["total"], 7)
        self.assertEqual(report["results"]["missing_inputs"], ["f"])
        case_f = next(case for case in report["cases"] if case["id"] == "f")
        self.assertEqual(case_f["top1"], None)
        self.assertEqual(case_f["candidates_top5"], [])
        self.assertIsNone(case_f["latency"])

    def test_passthrough_empty_candidates_is_accepted(self):
        corpus = make_corpus(
            [
                make_case(
                    "hello",
                    "hello",
                    "negative",
                    ["hello"],
                    must_not_miscorrect=True,
                    expect_passthrough=True,
                )
            ]
        )
        results = bench.parse_results_text(
            results_text([{"input": "hello", "candidates": []}])
        )
        report = bench.evaluate(corpus, results)
        self.assertEqual(report["overall"]["top1_hits"], 1)
        self.assertEqual(report["guardrails"]["violation_count"], 0)

    def test_forbidden_outside_top5_does_not_violate(self):
        corpus = make_corpus(
            [
                make_case(
                    "d",
                    "d",
                    "negative",
                    ["D"],
                    must_not_miscorrect=True,
                    forbidden=["X"],
                )
            ]
        )
        results = bench.parse_results_text(
            results_text(
                [{"input": "d", "candidates": ["D", "A", "B", "C", "E", "X"]}]
            )
        )
        report = bench.evaluate(corpus, results)
        self.assertEqual(report["guardrails"]["violation_count"], 0)
        self.assertEqual(report["forbidden_hits"], [])

    def test_expected_list_accepts_any_member_and_reports_rank(self):
        corpus = make_corpus([make_case("m", "m", "exact", ["A", "B"])])
        results = bench.parse_results_text(
            results_text([{"input": "m", "candidates": ["X", "B", "A"]}])
        )
        report = bench.evaluate(corpus, results)
        detail = report["cases"][0]
        self.assertEqual(detail["rank"], 2)
        self.assertEqual(report["overall"]["top5_hits"], 1)
        self.assertAlmostEqual(report["overall"]["mrr"], 0.5)

    def test_latency_unavailable_is_not_fabricated(self):
        corpus = make_corpus([make_case("a", "a", "exact", ["A"])])
        results = bench.parse_results_text(
            results_text([{"input": "a", "candidates": ["A"]}])
        )
        report = bench.evaluate(corpus, results)
        self.assertFalse(report["results"]["latency_available"])
        for value in report["latency"].values():
            self.assertIsNone(value)

    def test_elapsed_ms_is_used_when_final_response_absent(self):
        corpus = make_corpus([make_case("a", "a", "exact", ["A"])])
        results = bench.parse_results_text(
            results_text([{"input": "a", "candidates": ["A"], "elapsed_ms": 2.5}])
        )
        report = bench.evaluate(corpus, results)
        self.assertAlmostEqual(report["latency"]["final_response_ms"]["p50"], 2.5)


class ReportFormatTests(unittest.TestCase):
    def test_human_report_contains_required_sections(self):
        corpus, results = mini_report_fixture()
        report = bench.evaluate(corpus, results)
        text = bench.format_report(report)
        for fragment in [
            "Top-1",
            "Top-5",
            "MRR",
            "Category breakdown",
            "Guardrail (must_not_miscorrect) report",
            "FAIL d",
            "FAIL hello",
            "Latency",
            "Top-1 misses",
        ]:
            self.assertIn(fragment, text)

    def test_report_is_json_serializable(self):
        corpus, results = mini_report_fixture()
        report = bench.evaluate(corpus, results)
        encoded = json.dumps(report, ensure_ascii=False)
        self.assertIn("top1_rate", encoded)


class CliTests(unittest.TestCase):
    def run_cli(self, argv: list[str]) -> tuple[int, str, str]:
        out = io.StringIO()
        err = io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = bench.main(argv)
        return code, out.getvalue(), err.getvalue()

    def test_validate_ok(self):
        code, out, err = self.run_cli(["validate", "--corpus", str(CORPUS_PATH)])
        self.assertEqual(code, 0, err)
        self.assertIn("OK:", out)
        self.assertIn("repeat_delete", out)

    def test_validate_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "bad.json"
            data = bench.load_corpus(CORPUS_PATH)
            data["schema_version"] = 99
            path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
            code, out, err = self.run_cli(["validate", "--corpus", str(path)])
        self.assertEqual(code, 1)
        self.assertIn("schema_version", err)

    def test_report_json_and_json_out(self):
        corpus, results = mini_report_fixture()
        with tempfile.TemporaryDirectory() as tmp:
            corpus_path = Path(tmp) / "corpus.json"
            results_path = Path(tmp) / "results.jsonl"
            json_out = Path(tmp) / "report.json"
            corpus_path.write_text(
                json.dumps(corpus, ensure_ascii=False), encoding="utf-8"
            )
            results_path.write_text(
                results_text(
                    [
                        {"input": key, "candidates": value["candidates"]}
                        for key, value in results.items()
                    ]
                ),
                encoding="utf-8",
            )
            code, out, err = self.run_cli(
                [
                    "report",
                    "--corpus",
                    str(corpus_path),
                    "--results",
                    str(results_path),
                    "--json",
                    "--json-out",
                    str(json_out),
                ]
            )
            self.assertEqual(code, 0, err)
            parsed = json.loads(out)
            self.assertEqual(parsed["overall"]["top1_hits"], 3)
            self.assertTrue(json_out.is_file())
            self.assertEqual(
                json.loads(json_out.read_text(encoding="utf-8"))["overall"],
                parsed["overall"],
            )
            self.assertEqual(len(parsed["corpus"]["sha256"]), 64)

    def test_report_malformed_results(self):
        corpus, _ = mini_report_fixture()
        with tempfile.TemporaryDirectory() as tmp:
            corpus_path = Path(tmp) / "corpus.json"
            results_path = Path(tmp) / "results.jsonl"
            corpus_path.write_text(
                json.dumps(corpus, ensure_ascii=False), encoding="utf-8"
            )
            results_path.write_text("not json\n", encoding="utf-8")
            code, out, err = self.run_cli(
                ["report", "--corpus", str(corpus_path), "--results", str(results_path)]
            )
        self.assertEqual(code, 1)
        self.assertIn("error:", err)

    def test_run_with_fake_harness(self):
        cases = [
            make_case("a", "a", "exact", ["a"]),
            make_case("b", "b", "exact", ["b"]),
        ]
        corpus = make_corpus(cases)
        fake = """#!/usr/bin/env python3
import json
import sys

print("meta: fake harness", file=sys.stderr)
for line in sys.stdin.read().splitlines():
    print(json.dumps({
        "input": line,
        "candidates": [line],
        "last_key_ms": 1.0,
        "candidates_ms": 0.25,
        "total_ms": 1.25,
    }))
"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            corpus_path = tmp_path / "corpus.json"
            harness = tmp_path / "fake_harness.py"
            results_out = tmp_path / "harness.jsonl"
            corpus_path.write_text(
                json.dumps(corpus, ensure_ascii=False), encoding="utf-8"
            )
            harness.write_text(fake, encoding="utf-8")
            harness.chmod(0o755)
            code, out, err = self.run_cli(
                [
                    "run",
                    "--corpus",
                    str(corpus_path),
                    "--harness",
                    str(harness),
                    "--dict",
                    "unused-sc.dict",
                    "--lm",
                    "unused.lm",
                    "--results-out",
                    str(results_out),
                ]
            )
            self.assertEqual(code, 0, err)
            self.assertIn("Top-1=100.0%", out)
            self.assertIn("Latency", out)
            self.assertTrue(results_out.is_file())
            parsed = bench.parse_results_text(
                results_out.read_text(encoding="utf-8")
            )
            self.assertEqual(set(parsed), {"a", "b"})
            self.assertIn("meta", err)

    def test_run_fails_when_harness_misses_inputs(self):
        cases = [
            make_case("a", "a", "exact", ["a"]),
            make_case("b", "b", "exact", ["b"]),
        ]
        corpus = make_corpus(cases)
        fake = """#!/usr/bin/env python3
import json
import sys

for line in sys.stdin.read().splitlines()[:1]:
    print(json.dumps({"input": line, "candidates": [line]}))
"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            corpus_path = tmp_path / "corpus.json"
            harness = tmp_path / "fake_harness.py"
            corpus_path.write_text(
                json.dumps(corpus, ensure_ascii=False), encoding="utf-8"
            )
            harness.write_text(fake, encoding="utf-8")
            harness.chmod(0o755)
            code, out, err = self.run_cli(
                [
                    "run",
                    "--corpus",
                    str(corpus_path),
                    "--harness",
                    str(harness),
                    "--dict",
                    "unused",
                    "--lm",
                    "unused",
                ]
            )
        self.assertEqual(code, 1)
        self.assertIn("missing", err.lower())

    def test_run_rejects_non_executable_harness(self):
        corpus = make_corpus([make_case("a", "a", "exact", ["a"])])
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            corpus_path = tmp_path / "corpus.json"
            harness = tmp_path / "not_executable"
            corpus_path.write_text(
                json.dumps(corpus, ensure_ascii=False), encoding="utf-8"
            )
            harness.write_text("#!/bin/sh\n", encoding="utf-8")
            code, out, err = self.run_cli(
                [
                    "run",
                    "--corpus",
                    str(corpus_path),
                    "--harness",
                    str(harness),
                    "--dict",
                    "unused",
                    "--lm",
                    "unused",
                ]
            )
        self.assertEqual(code, 1)
        self.assertIn("executable", err.lower())

    def test_harness_build_command_contract(self):
        cmd = bench.harness_build_command(
            "g++",
            Path("/tmp/build/pinyin_harness.cpp"),
            Path("/tmp/build/pinyin_harness"),
            Path("/opt/libime"),
            Path("/opt/fcitx"),
        )
        self.assertEqual(cmd[0], "g++")
        self.assertIn("-I/opt/libime/include/LibIME", cmd)
        self.assertIn("-I/opt/fcitx/include/Fcitx5/Utils", cmd)
        self.assertIn("-L/opt/libime/lib", cmd)
        self.assertIn("-lIMEPinyin", cmd)
        self.assertIn("-lIMECore", cmd)
        self.assertIn("-lFcitx5Utils", cmd)
        self.assertIn("-Wl,-rpath,/opt/libime/lib", cmd)
        self.assertEqual(cmd[-2:], ["-o", "/tmp/build/pinyin_harness"])

    def test_harness_arguments_include_typo_switch(self):
        parser = bench.build_parser()
        base = ["run", "--harness", "h", "--dict", "d", "--lm", "l"]
        args = parser.parse_args(base)
        cmd = bench.harness_arguments(args)
        self.assertIn("--typo", cmd)
        self.assertEqual(cmd[cmd.index("--typo") + 1], "default")

        args_off = parser.parse_args([*base, "--typo", "off"])
        cmd_off = bench.harness_arguments(args_off)
        self.assertIn("--typo", cmd_off)
        self.assertEqual(cmd_off[cmd_off.index("--typo") + 1], "off")

        with self.assertRaises(SystemExit):
            parser.parse_args([*base, "--typo", "bogus"])


class EmbeddedHarnessSourceTests(unittest.TestCase):
    def test_source_contains_android_defaults_and_json_contract(self):
        source = bench.HARNESS_SOURCE
        for fragment in [
            "PinyinCorrectionProfile",
            "BuiltinPinyinCorrectionProfile::Qwerty",
            "PinyinFuzzyFlag::VE_UE",
            "PinyinFuzzyFlag::CommonTypo",
            "PinyinFuzzyFlag::AdvancedTypo",
            "PinyinFuzzyFlag::Letter",
            "PinyinFuzzyFlag::Inner",
            "PinyinFuzzyFlag::InnerShort",
            "PinyinFuzzyFlag::PartialFinal",
            "PinyinFuzzyFlag::Correction",
            "PinyinFuzzyFlag::TypoCorrection",
            'if (opt.typo == "default")',
            "--typo",
            "setScoreFilter(1.0F)",
            "setMaxSentenceLength(35)",
            "setNBest",
            "setWordCandidateLimit",
            "setPartialLongWordLimit",
            "addEmptyDict",
            "setTrie",
            "candidatesToCursor",
            "last_key_ms",
            "candidates_ms",
            "final_response_ms",
            "total_ms",
            "--dict",
            "--extra",
            "--lm",
        ]:
            self.assertIn(fragment, source, fragment)

    def test_default_corpus_path(self):
        self.assertEqual(bench.DEFAULT_CORPUS.resolve(), CORPUS_PATH.resolve())


if __name__ == "__main__":
    unittest.main()
