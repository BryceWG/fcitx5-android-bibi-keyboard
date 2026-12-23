#!/usr/bin/env python3
"""JVM-free unit tests for scripts/auto_release.py (stdlib unittest)."""

from __future__ import annotations

import importlib.util
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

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


class VersionLineTests(unittest.TestCase):
    def test_release_config_scopes_releases_to_0_4_line(self):
        config = auto_release.load_config()
        self.assertEqual(config.get("versionLine"), "0.4")

    def test_latest_tag_with_version_line_ignores_other_lines(self):
        with mock.patch.object(
            auto_release,
            "merged_release_tags",
            return_value=["v0.4.0", "v0.5.7", "v0.5.9"],
        ):
            self.assertEqual(
                auto_release.latest_release_tag("v", version_line="0.4"),
                "v0.4.0",
            )

    def test_latest_tag_with_version_line_picks_newest_same_line(self):
        with mock.patch.object(
            auto_release,
            "merged_release_tags",
            return_value=["v0.4.0", "v0.4.10", "v0.4.2", "v0.5.1"],
        ):
            self.assertEqual(
                auto_release.latest_release_tag("v", version_line="0.4"),
                "v0.4.10",
            )

    def test_latest_tag_without_version_line_keeps_old_behavior(self):
        with mock.patch.object(
            auto_release,
            "merged_release_tags",
            return_value=["v0.4.0", "v0.5.7", "v0.5.9"],
        ):
            self.assertEqual(auto_release.latest_release_tag("v"), "v0.5.9")

    def test_nearest_tag_with_version_line_only_matches_same_line(self):
        with mock.patch.object(auto_release, "run_git", return_value="v0.4.3") as run:
            self.assertEqual(
                auto_release.nearest_tag("v", version_line="0.4"), "v0.4.3"
            )
        run.assert_called_once_with(
            "describe", "--tags", "--abbrev=0", "--match", "v0.4.*", check=False
        )


class PlanVersionLineTests(unittest.TestCase):
    def _plan(self, version_line, commits=None):
        config = {
            "repository": "Iksutuy/fcitx5-android-bibi-keyboard",
            "versionFile": "VERSION",
            "tagPrefix": "v",
        }
        if version_line is not None:
            config["versionLine"] = version_line
        with (
            mock.patch.object(
                auto_release,
                "merged_release_tags",
                return_value=["v0.4.0", "v0.5.7"],
            ),
            mock.patch.object(auto_release, "read_version", return_value="0.4.0"),
            mock.patch.object(
                auto_release,
                "commits_since",
                return_value=commits or [commit("fix: keep the 0.4 line stable")],
            ),
        ):
            return auto_release.plan(config, "2026-12-23")

    def test_plan_uses_configured_version_line(self):
        result = self._plan("0.4")
        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")

    def test_plan_without_version_line_can_use_later_line(self):
        result = self._plan(None)
        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.5.7")
        self.assertEqual(result["version"], "0.5.8")

    def test_plan_stays_on_configured_line_for_feature_commits(self):
        result = self._plan("0.4", [commit("feat: extend the 0.4 line")])
        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")
        self.assertEqual(result["bump"], 1)


class ReleaseLineHistoryTests(unittest.TestCase):
    """Exercise plan() against a real git repository shaped like master.

    v0.4.0 is tagged, 0.5.x commits/tags follow it, then master rolls back to
    the 0.4.0 baseline and a new feature lands. The release line must ignore
    the pre-rollback 0.5 history and stay on 0.4.x.
    """

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self._tmp.name)
        self._git("init", "-q")
        self._git("config", "user.email", "tests@example.com")
        self._git("config", "user.name", "Release Tests")

    def tearDown(self):
        self._tmp.cleanup()

    def _git(self, *args: str) -> str:
        result = subprocess.run(
            ["git", "-C", str(self.repo), *args],
            check=True,
            capture_output=True,
            text=True,
        )
        return result.stdout.strip()

    def _commit(self, message: str, files: dict[str, str]) -> None:
        for name, content in files.items():
            path = self.repo / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
        self._git("add", "-A")
        self._git("commit", "-q", "-m", message)

    def test_plan_ignores_pre_rollback_0_5_history(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")

        self._commit("feat: add 0.5 feature", {"src.txt": "feature\n"})
        self._commit("chore(release): v0.5.0", {"VERSION": "0.5.0\n"})
        self._git("tag", "v0.5.0")
        self._commit("fix: fix 0.5 bug", {"src.txt": "fixed\n"})
        self._commit("chore(release): v0.5.1", {"VERSION": "0.5.1\n"})
        self._git("tag", "v0.5.1")

        self._commit(
            "chore: restore v0.4.0 baseline on master",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._commit("feat: add 0.4 line feature", {"new.txt": "new\n"})

        config = {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(config, "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")
        subjects = [c["subject"] for c in result["commits"]]
        self.assertEqual(subjects, ["feat: add 0.4 line feature"])
        self.assertNotIn("0.5", result["notes"])

    def test_plan_rejects_version_outside_configured_line(self):
        config = {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }
        with (
            mock.patch.object(auto_release, "merged_release_tags", return_value=["v0.4.0", "v0.5.7"]),
            mock.patch.object(auto_release, "read_version", return_value="0.5.0"),
            mock.patch.object(auto_release, "commits_since", return_value=[commit("fix: something")]),
        ):
            with self.assertRaises(SystemExit):
                auto_release.plan(config, "2026-12-23")

    def test_no_same_line_tag_does_not_scan_other_line_history(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._commit("feat: add 0.5 feature", {"src.txt": "feature\n"})
        self._commit("chore(release): v0.5.0", {"VERSION": "0.5.0\n"})
        self._git("tag", "v0.5.0")
        self._commit(
            "chore: restore v0.4.0 baseline on master",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._commit("fix: add 0.4 line fix", {"new.txt": "new\n"})

        config = {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(config, "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], None)
        self.assertEqual(result["version"], "0.4.0")
        self.assertNotIn("0.5", result["notes"])
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["fix: add 0.4 line fix"],
        )

    def test_unrelated_version_edit_does_not_hide_earlier_commits(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit("fix: earlier fix on 0.4 line", {"src.txt": "fixed\n"})
        self._commit("chore: touch VERSION whitespace", {"VERSION": "0.4.0 \n"})

        config = {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(config, "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["chore: touch VERSION whitespace", "fix: earlier fix on 0.4 line"],
        )


if __name__ == "__main__":
    unittest.main()
