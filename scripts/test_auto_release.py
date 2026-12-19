#!/usr/bin/env python3
"""JVM-free unit tests for scripts/auto_release.py (stdlib unittest)."""

from __future__ import annotations

import importlib.util
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "auto_release.py"
spec = importlib.util.spec_from_file_location("auto_release", SCRIPT)
auto_release = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(auto_release)


def commit(subject: str, body: str = "") -> dict:
    return {"hash": "a" * 40, "subject": subject, "body": body}


class SemverTests(unittest.TestCase):
    def test_parse_and_version_code(self):
        self.assertEqual(auto_release.parse_semver("v0.1.4"), (0, 1, 4))
        self.assertEqual(auto_release.version_code("0.1.4"), 100004)
        self.assertEqual(auto_release.version_code("0.2.0"), 101000)
        self.assertEqual(auto_release.version_code("1.0.0"), 1000000)
        with self.assertRaises(ValueError):
            auto_release.parse_semver("0.1")

    def test_apply_bump(self):
        self.assertEqual(auto_release.apply_bump("0.1.3", 1), "0.1.4")
        self.assertEqual(auto_release.apply_bump("0.1.3", 2), "0.2.0")
        self.assertEqual(auto_release.apply_bump("0.1.3", 3), "0.2.0")
        self.assertEqual(auto_release.apply_bump("1.2.3", 3), "2.0.0")
        self.assertEqual(auto_release.apply_bump("0.1.3", 0), "0.1.3")


class BumpTests(unittest.TestCase):
    def test_fix_is_patch(self):
        self.assertEqual(auto_release.compute_bump([commit("fix: retry uploads")]), 1)

    def test_feat_is_minor(self):
        self.assertEqual(auto_release.compute_bump([commit("feat(clipboard): add history")]), 2)

    def test_breaking_wins(self):
        commits = [commit("fix: something"), commit("feat!: drop old protocol")]
        self.assertEqual(auto_release.compute_bump(commits), 3)
        self.assertEqual(auto_release.compute_bump([commit("fix: x", "BREAKING CHANGE: old")]), 3)

    def test_docs_chore_ci_do_not_release(self):
        commits = [
            commit("docs: update README"),
            commit("chore: tidy"),
            commit("ci: add workflow"),
            commit("chore(release): v0.1.4"),
        ]
        self.assertEqual(auto_release.compute_bump(commits), 0)


class RenderTests(unittest.TestCase):
    def test_groups_and_notes(self):
        commits = [
            {"hash": "1234567890abcdef", "subject": "fix: retry uploads", "body": ""},
            {"hash": "abcdef1234567890", "subject": "feat: add history", "body": ""},
        ]
        groups = auto_release.group_commits(commits, "Iksutuy/Fcitx5-SyncClipboard")
        notes = auto_release.render_release_notes("0.1.4", "2026-12-19", groups, "Iksutuy/Fcitx5-SyncClipboard")
        self.assertIn("## Added", notes)
        self.assertIn("## Fixed", notes)
        self.assertIn("add history", notes)
        self.assertIn("retry uploads", notes)
        self.assertIn("https://github.com/Iksutuy/Fcitx5-SyncClipboard/commit/", notes)

    def test_changelog_insert_is_idempotent(self):
        original = "# Changelog\n\n## [Unreleased]\n\n## [0.1.3] - upstream\n\n- old\n"
        section = "## [0.1.4] - 2026-12-19\n\n### Fixed\n- retry uploads\n"
        once = auto_release.insert_changelog(original, section, "0.1.4")
        twice = auto_release.insert_changelog(once, section, "0.1.4")
        self.assertEqual(once, twice)
        self.assertLess(once.index("[Unreleased]"), once.index("[0.1.4]"))
        self.assertLess(once.index("[0.1.4]"), once.index("[0.1.3]"))
        self.assertEqual(once.count("## [0.1.4]"), 1)

    def test_plugin_build_version_update(self):
        build = 'versionCode = 100003\nversionName = "0.1.3"\n'
        updated = auto_release.update_plugin_build(build, "0.1.4")
        self.assertIn("versionCode = 100004", updated)
        self.assertIn('versionName = "0.1.4"', updated)


if __name__ == "__main__":
    unittest.main()
