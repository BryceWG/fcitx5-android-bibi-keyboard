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


def commit(subject: str, body: str = "", zh: str | None = "测试中文说明") -> dict:
    body = body.strip()
    if zh:
        body = f"{body}\nZH: {zh}".strip()
    return {"hash": "a" * 40, "subject": subject, "body": body}


class SemverTests(unittest.TestCase):
    def test_parse_and_version_code(self):
        self.assertEqual(auto_release.parse_semver("v0.1.4"), (0, 1, 4))
        self.assertEqual(auto_release.version_code("0.1.4"), 100004)
        self.assertEqual(auto_release.version_code("0.2.0"), 101000)
        self.assertEqual(auto_release.version_code("0.4.2"), 103002)
        self.assertEqual(auto_release.version_code("0.4.3"), 103003)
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


class TranslationTests(unittest.TestCase):
    def test_extract_zh_from_inline_line(self):
        body = "fix: retry uploads\n\nLonger explanation.\nZH: 重试上传任务"
        self.assertEqual(auto_release.extract_zh(body), "重试上传任务")

    def test_extract_zh_supports_multiple_lines_and_continuations(self):
        body = "ZH: 第一行\n  续行内容\nZH: 第二段"
        self.assertEqual(auto_release.extract_zh(body), "第一行 续行内容 第二段")

    def test_extract_zh_supports_block_after_bare_marker(self):
        body = "ZH:\n修复错字\n提升候选频次\n\nBREAKING CHANGE: irrelevant"
        self.assertEqual(auto_release.extract_zh(body), "修复错字 提升候选频次")
        body = "ZH:\n修复错字\nCo-authored-by: someone <a@example.com>"
        self.assertEqual(auto_release.extract_zh(body), "修复错字")

    def test_extract_zh_absent_or_empty(self):
        self.assertIsNone(auto_release.extract_zh("fix: x\n\nEnglish only"))
        self.assertIsNone(auto_release.extract_zh("ZH:   "))

    def test_extract_zh_bare_block_does_not_treat_note_as_trailer(self):
        body = "ZH:\nNote: 这是中文说明\n第二行"
        self.assertEqual(
            auto_release.extract_zh(body), "Note: 这是中文说明 第二行"
        )

    def test_group_commits_rejects_missing_translation(self):
        with self.assertRaises(auto_release.MissingTranslationError) as ctx:
            auto_release.group_commits(
                [commit("fix: no chinese", zh=None)], "example/repo"
            )
        message = str(ctx.exception)
        self.assertIn("fix: no chinese", message)
        self.assertIn("ZH", message)

    def test_render_empty_state_is_bilingual(self):
        notes = auto_release.render_release_notes("0.4.2", "2026-12-23", [], "example/repo")
        self.assertIn("No user-facing changes", notes)
        self.assertIn("本次发布未记录面向用户的变更", notes)
        section = auto_release.render_changelog_section("0.4.2", "2026-12-23", [])
        self.assertIn("No user-facing changes", section)
        self.assertIn("无面向用户的变更", section)


class RenderTests(unittest.TestCase):
    def test_groups_and_notes(self):
        commits = [
            {"hash": "1234567890abcdef", "subject": "fix: retry uploads", "body": "ZH: 重试上传"},
            {"hash": "abcdef1234567890", "subject": "feat: add history", "body": "ZH: 添加历史记录"},
        ]
        groups = auto_release.group_commits(commits, "Iksutuy/Fcitx5-SyncClipboard")
        notes = auto_release.render_release_notes("0.1.4", "2026-12-19", groups, "Iksutuy/Fcitx5-SyncClipboard")
        section = auto_release.render_changelog_section("0.1.4", "2026-12-19", groups)
        self.assertIn("## Added / 新增", notes)
        self.assertIn("## Fixed / 修复", notes)
        self.assertIn("### Added / 新增", section)
        self.assertIn("### Fixed / 修复", section)
        self.assertIn("add history", notes)
        self.assertIn("retry uploads", notes)
        self.assertIn("中文：添加历史记录", notes)
        self.assertIn("中文：重试上传", notes)
        self.assertIn("中文：添加历史记录", section)
        self.assertIn("中文：重试上传", section)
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
        self.assertIn("中文：测试中文说明", result["notes"])

    def test_plan_stays_on_configured_line_for_feature_commits(self):
        result = self._plan("0.4", [commit("feat: extend the 0.4 line")])
        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")
        self.assertEqual(result["bump"], 1)

    def test_plan_renders_bilingual_notes_and_changelog(self):
        result = self._plan("0.4", [commit("fix: retry uploads", zh="重试上传")])
        self.assertIsNotNone(result)
        self.assertIn("## Fixed / 修复", result["notes"])
        self.assertIn("中文：重试上传", result["notes"])
        self.assertIn("### Fixed / 修复", result["section"])
        self.assertIn("中文：重试上传", result["section"])

    def test_plan_fails_when_commit_lacks_zh_translation(self):
        with self.assertRaises(SystemExit) as ctx:
            self._plan("0.4", [commit("fix: missing translation", zh=None)])
        self.assertIn("ZH", str(ctx.exception.code))
        self.assertIn("fix: missing translation", str(ctx.exception.code))

    def test_plan_without_version_line_also_requires_translations(self):
        with self.assertRaises(SystemExit) as ctx:
            self._plan(None, [commit("fix: missing translation", zh=None)])
        self.assertIn("ZH", str(ctx.exception.code))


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

    def _commit(
        self,
        message: str,
        files: dict[str, str],
        zh: str | None = "测试中文说明",
    ) -> None:
        for name, content in files.items():
            path = self.repo / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
        self._git("add", "-A")
        full_message = message
        if zh and not auto_release.is_release_commit(message):
            full_message = f"{message}\n\nZH: {zh}"
        self._git("commit", "-q", "-m", full_message)

    def _config(self) -> dict:
        return {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }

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

    def test_release_commit_without_tag_does_not_skip_pending_release(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit(
            "fix: retry upload on 0.4 line",
            {"src.txt": "fixed\n"},
            zh="重试上传",
        )
        self._commit("chore(release): v0.4.1", {"VERSION": "0.4.1\n"})

        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["fix: retry upload on 0.4 line"],
        )
        self.assertIn("重试上传", result["notes"])

    def test_release_commit_without_tag_releases_later_commits_as_next_patch(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit("feat: add search", {"src.txt": "search\n"}, zh="添加搜索")
        self._commit("chore(release): v0.4.1", {"VERSION": "0.4.1\n"})
        self._commit("fix: follow-up fix", {"src.txt": "fix\n"}, zh="后续修复")

        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.2")
        self.assertEqual(result["tag"], "v0.4.2")
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["fix: follow-up fix"],
        )
        self.assertIn("后续修复", result["notes"])
        self.assertNotIn("添加搜索", result["notes"])

    def test_manual_version_bump_does_not_hide_commits_before_it(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit("fix: earlier fix on 0.4 line", {"src.txt": "fix\n"}, zh="早期修复")
        self._commit("chore: bump VERSION to 0.4.1", {"VERSION": "0.4.1\n"})

        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["base_tag"], "v0.4.0")
        self.assertIn(
            "fix: earlier fix on 0.4 line",
            [c["subject"] for c in result["commits"]],
        )
        self.assertIn("早期修复", result["notes"])

    def test_manual_version_bump_releases_docs_only_change(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit("docs: document offline usage", {"README.md": "docs\n"}, zh="记录离线用法")
        self._commit("chore: bump VERSION to 0.4.1", {"VERSION": "0.4.1\n"})

        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.1")
        self.assertIn("记录离线用法", result["notes"])

    def test_version_baseline_skips_same_line_release_bump(self):
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        baseline = self._git("rev-parse", "HEAD")
        self._commit("fix: earlier fix on 0.4 line", {"src.txt": "fix\n"}, zh="早期修复")
        self._commit("chore(release): v0.4.1", {"VERSION": "0.4.1\n"})

        with mock.patch.object(auto_release, "ROOT", self.repo):
            self.assertEqual(
                auto_release.version_commit_baseline("VERSION"), baseline
            )

    def _seed_missing_v0_4_1_tag_history(self) -> str:
        self._commit(
            "chore: baseline v0.4.0",
            {"VERSION": "0.4.0\n", "src.txt": "base\n"},
        )
        self._git("tag", "v0.4.0")
        self._commit(
            "fix: old released fix without zh",
            {"src.txt": "old fix\n"},
            zh=None,
        )
        notes = "# v0.4.1 — 2026-12-22\n\n## Fixed\n- old released fix\n"
        self._commit(
            "chore(release): v0.4.1",
            {
                "VERSION": "0.4.1\n",
                "docs/releases/v0.4.1.md": notes,
                "CHANGELOG.md": (
                    "# Changelog\n\n## [Unreleased]\n\n"
                    "## [0.4.1] - 2026-12-22\n\n### Fixed\n- old released fix\n"
                ),
            },
        )
        return notes

    def test_missing_tag_preserves_existing_release_notes(self):
        notes = self._seed_missing_v0_4_1_tag_history()
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.1")
        self.assertEqual(result["tag"], "v0.4.1")
        self.assertEqual(result["notes"], notes)
        self.assertTrue(result.get("preserve_existing"))
        with mock.patch.object(auto_release, "ROOT", self.repo):
            auto_release.apply_plan(self._config(), result)
        self.assertEqual(
            (self.repo / "docs/releases/v0.4.1.md").read_text(encoding="utf-8"),
            notes,
        )
        self.assertEqual((self.repo / "VERSION").read_text(encoding="utf-8"), "0.4.1\n")

    def test_missing_tag_with_pending_commits_releases_next_version(self):
        self._seed_missing_v0_4_1_tag_history()
        self._commit(
            "fix: pending 0.4.2 fix",
            {"src.txt": "pending\n"},
            zh="待发布修复",
        )
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.2")
        self.assertEqual(result["tag"], "v0.4.2")
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["fix: pending 0.4.2 fix"],
        )
        self.assertIn("待发布修复", result["notes"])
        self.assertNotIn("old released fix", result["notes"])

    def test_missing_tag_with_manual_version_bump_ignores_released_history(self):
        self._seed_missing_v0_4_1_tag_history()
        self._commit(
            "fix: pending 0.4.2 fix",
            {"src.txt": "pending\n"},
            zh="待发布修复",
        )
        self._commit(
            "chore: bump VERSION to 0.4.2",
            {"VERSION": "0.4.2\n"},
            zh=None,
        )
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.plan(self._config(), "2026-12-23")

        self.assertIsNotNone(result)
        self.assertEqual(result["version"], "0.4.2")
        self.assertEqual(result["tag"], "v0.4.2")
        self.assertEqual(
            [c["subject"] for c in result["commits"]],
            ["fix: pending 0.4.2 fix"],
        )
        self.assertIn("待发布修复", result["notes"])
        self.assertNotIn("old released fix", result["notes"])


class ManualReleaseTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self._tmp.name)
        self._git("init", "-q")
        self._git("config", "user.email", "tests@example.com")
        self._git("config", "user.name", "Release Tests")
        self.config = {
            "repository": "example/repo",
            "versionFile": "VERSION",
            "changelogFile": "CHANGELOG.md",
            "releasesDir": "docs/releases",
            "buildFile": None,
            "tagPrefix": "v",
            "versionLine": "0.4",
            "bumpCeiling": "patch",
        }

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

    def _commit(self, message: str, files: dict[str, str]) -> str:
        for name, content in files.items():
            path = self.repo / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
        self._git("add", "-A")
        self._git("commit", "-q", "-m", message)
        return self._git("rev-parse", "HEAD")

    def _tagged_release(self, version: str = "0.4.2") -> str:
        self._commit(
            f"chore(release): v{version}",
            {
                "VERSION": f"{version}\n",
                "docs/releases/v0.4.2.md": "# v0.4.2\n\n中文说明\n",
            },
        )
        self._git("tag", "-a", f"v{version}", "-m", f"v{version}")
        return self._git("rev-parse", "HEAD")

    def test_manual_release_accepts_matching_version_tag_and_head(self):
        self._tagged_release("0.4.2")
        with mock.patch.object(auto_release, "ROOT", self.repo):
            result = auto_release.verify_manual_release(self.config, "0.4.2")
        self.assertEqual(result["version"], "0.4.2")
        self.assertEqual(result["tag"], "v0.4.2")
        self.assertEqual(result["mode"], "manual")
        self.assertEqual(result["bump"], "manual")

    def test_manual_release_rejects_head_after_tag(self):
        self._tagged_release("0.4.2")
        self._commit("fix: later commit", {"src.txt": "later\n"})
        with mock.patch.object(auto_release, "ROOT", self.repo):
            with self.assertRaises(SystemExit) as ctx:
                auto_release.verify_manual_release(self.config, "0.4.2")
        message = str(ctx.exception.code)
        self.assertIn("v0.4.2", message)
        self.assertIn("HEAD", message)

    def test_manual_release_rejects_version_mismatch(self):
        self._tagged_release("0.4.2")
        (self.repo / "VERSION").write_text("0.4.1\n", encoding="utf-8")
        self._git("add", "VERSION")
        self._git("commit", "-q", "-m", "chore: restore VERSION")
        with mock.patch.object(auto_release, "ROOT", self.repo):
            with self.assertRaises(SystemExit) as ctx:
                auto_release.verify_manual_release(self.config, "0.4.2")
        message = str(ctx.exception.code)
        self.assertIn("VERSION", message)
        self.assertIn("0.4.2", message)

    def test_manual_release_rejects_missing_tag(self):
        self._commit(
            "chore(release): v0.4.2",
            {"VERSION": "0.4.2\n", "docs/releases/v0.4.2.md": "# v0.4.2\n"},
        )
        with mock.patch.object(auto_release, "ROOT", self.repo):
            with self.assertRaises(SystemExit) as ctx:
                auto_release.verify_manual_release(self.config, "0.4.2")
        self.assertIn("existing tag", str(ctx.exception.code))
        self.assertIn("v0.4.2", str(ctx.exception.code))

    def test_manual_release_cli_emits_outputs_without_mutation(self):
        head = self._tagged_release("0.4.2")
        with tempfile.TemporaryDirectory() as outdir:
            outputs = Path(outdir) / "outputs.txt"
            with (
                mock.patch.object(auto_release, "ROOT", self.repo),
                mock.patch.object(auto_release, "load_config", return_value=self.config),
                mock.patch.dict("os.environ", {"GITHUB_OUTPUT": str(outputs)}),
            ):
                code = auto_release.main(["--manual-release-version", "0.4.2"])
            self.assertEqual(code, 0)
            text = outputs.read_text(encoding="utf-8")
        self.assertIn("released=true", text)
        self.assertIn("version=0.4.2", text)
        self.assertIn("tag=v0.4.2", text)
        self.assertIn("bump=manual", text)
        self.assertIn("mode=manual", text)
        self.assertEqual(self._git("rev-parse", "HEAD"), head)
        self.assertEqual(self._git("status", "--porcelain"), "")


class ReleaseWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.workflow = (
            Path(__file__).resolve().parent.parent
            / ".github"
            / "workflows"
            / "auto-release.yml"
        )
        self.text = self.workflow.read_text(encoding="utf-8")

    def test_manual_release_is_validated_by_script(self):
        self.assertIn("--manual-release-version", self.text)
        self.assertIn("steps.plan.outputs.mode != 'manual'", self.text)
        self.assertNotIn('echo "bump=manual"', self.text)

    def test_workflow_never_force_updates_tags(self):
        self.assertNotIn("git tag -f", self.text)
        self.assertNotIn("--force", self.text)
        self.assertIn("refs/tags/$TAG", self.text)

    def test_workflow_gates_release_build_with_permission_check(self):
        self.assertIn("scripts/check_apk_permissions.py", self.text)
        self.assertIn("dist-release/*.apk", self.text)
        self.assertIn("steps.plan.outputs.released == 'true'", self.text)

    def test_workflow_has_no_english_only_release_notes_fallback(self):
        self.assertNotIn("Manual release of", self.text)

    def test_release_notes_verified_before_build_and_tag_push(self):
        verify = self.text.index("- name: Verify release notes file")
        build = self.text.index("- name: Build signed release APK")
        commit = self.text.index("- name: Commit release metadata")
        tag = self.text.index("- name: Tag and push")
        self.assertLess(verify, build)
        self.assertLess(verify, commit)
        self.assertLess(verify, tag)


if __name__ == "__main__":
    unittest.main()
