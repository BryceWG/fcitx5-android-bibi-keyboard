#!/usr/bin/env python3
"""Tests for scripts/check_android_permissions.py (stdlib unittest)."""

from __future__ import annotations

import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
SCRIPT = SCRIPTS / "check_android_permissions.py"

_spec = importlib.util.spec_from_file_location("check_android_permissions", SCRIPT)
assert _spec is not None and _spec.loader is not None
checker = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(checker)


def manifest(*permissions: str, extra: str = "") -> str:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android"',
        '    xmlns:tools="http://schemas.android.com/tools">',
    ]
    for permission in permissions:
        lines.append(f'    <uses-permission android:name="{permission}" />')
    if extra:
        lines.append(extra)
    lines.append("</manifest>")
    return "\n".join(lines)


class ManifestTestCase(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.tmp = Path(self._tmp.name)

    def write(self, name: str, content: str) -> Path:
        path = self.tmp / name
        path.write_text(content, encoding="utf-8")
        return path


class CollectPermissionsTests(ManifestTestCase):
    def test_reads_uses_permission_entries(self):
        path = self.write(
            "AndroidManifest.xml",
            manifest("android.permission.VIBRATE", "android.permission.RECORD_AUDIO"),
        )
        self.assertEqual(
            checker.collect_permissions(path),
            {"android.permission.VIBRATE", "android.permission.RECORD_AUDIO"},
        )

    def test_reads_uses_permission_sdk_23_entries(self):
        content = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <uses-permission-sdk-23 android:name="android.permission.ACCESS_NETWORK_STATE" />\n'
            "</manifest>\n"
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(
            checker.collect_permissions(path),
            {"android.permission.ACCESS_NETWORK_STATE"},
        )

    def test_reads_uses_permission_sdk_m_entries(self):
        content = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <uses-permission-sdk-m android:name="android.permission.INTERNET" />\n'
            "</manifest>\n"
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(
            checker.collect_permissions(path),
            {"android.permission.INTERNET"},
        )

    def test_ignores_permissions_inside_xml_comments(self):
        content = manifest(
            "android.permission.VIBRATE",
            extra=(
                "    <!-- <uses-permission "
                'android:name="android.permission.INTERNET" /> -->'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), {"android.permission.VIBRATE"})

    def test_tools_node_remove_declarations_are_not_requests(self):
        content = manifest(
            "android.permission.VIBRATE",
            extra=(
                "    <uses-permission "
                'android:name="android.permission.INTERNET" tools:node="remove" />'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), {"android.permission.VIBRATE"})

    def test_tools_node_remove_with_surrounding_whitespace_is_not_a_request(self):
        content = manifest(
            extra=(
                "    <uses-permission "
                'android:name="android.permission.INTERNET" tools:node=" remove " />'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), set())

    def test_tools_node_remove_does_not_hide_a_real_request_in_same_manifest(self):
        content = manifest(
            extra=(
                "    <uses-permission "
                'android:name="android.permission.INTERNET" tools:node="remove" />\n'
                '    <uses-permission android:name="android.permission.INTERNET" />'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), {"android.permission.INTERNET"})

    def test_tools_node_replace_still_requests_the_permission(self):
        content = manifest(
            extra=(
                "    <uses-permission "
                'android:name="android.permission.INTERNET" tools:node="replace" />'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), {"android.permission.INTERNET"})

    def test_custom_xml_namespace_prefixes_are_resolved(self):
        content = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<manifest xmlns:a="http://schemas.android.com/apk/res/android"\n'
            '    xmlns:t="http://schemas.android.com/tools">\n'
            '    <uses-permission a:name="android.permission.INTERNET" t:node="remove" />\n'
            '    <uses-permission a:name="android.permission.ACCESS_NETWORK_STATE" />\n'
            "</manifest>\n"
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(
            checker.collect_permissions(path),
            {"android.permission.ACCESS_NETWORK_STATE"},
        )

    def test_remove_attribute_in_a_foreign_namespace_does_not_suppress_request(self):
        content = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    xmlns:tools="http://example.com/not-android-tools">\n'
            "    <uses-permission "
            'android:name="android.permission.INTERNET" tools:node="remove" />\n'
            "</manifest>\n"
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(checker.collect_permissions(path), {"android.permission.INTERNET"})


class ForbiddenPermissionTests(ManifestTestCase):
    def test_clean_manifest_has_no_violations(self):
        path = self.write(
            "AndroidManifest.xml",
            manifest(
                "android.permission.VIBRATE",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.RECORD_AUDIO",
                "com.example.permission.PLUGIN",
            ),
        )
        self.assertEqual(checker.find_forbidden_permissions([path]), [])

    def test_internet_is_forbidden(self):
        path = self.write("AndroidManifest.xml", manifest("android.permission.INTERNET"))
        self.assertEqual(
            checker.find_forbidden_permissions([path]),
            [(path, "android.permission.INTERNET")],
        )

    def test_access_network_state_is_forbidden(self):
        path = self.write(
            "AndroidManifest.xml", manifest("android.permission.ACCESS_NETWORK_STATE")
        )
        self.assertEqual(
            checker.find_forbidden_permissions([path]),
            [(path, "android.permission.ACCESS_NETWORK_STATE")],
        )

    def test_required_network_permissions_are_banned(self):
        required = {
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.CHANGE_WIFI_MULTICAST_STATE",
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.USE_SIP",
            "android.permission.CONFIGURE_WIFI_DISPLAY",
            "android.permission.ACCESS_LOCAL_NETWORK",
            "android.permission.DOWNLOAD_WITHOUT_NOTIFICATION",
        }
        self.assertTrue(required.issubset(checker.BANNED_PERMISSIONS))

    def test_every_banned_permission_is_forbidden(self):
        for permission in sorted(checker.BANNED_PERMISSIONS):
            with self.subTest(permission=permission):
                path = self.write("AndroidManifest.xml", manifest(permission))
                self.assertEqual(
                    checker.find_forbidden_permissions([path]),
                    [(path, permission)],
                )

    def test_remove_in_one_manifest_does_not_mask_another_request(self):
        removed = self.write(
            "removed.xml",
            manifest(
                extra=(
                    "    <uses-permission "
                    'android:name="android.permission.INTERNET" tools:node="remove" />'
                )
            ),
        )
        requesting = self.write(
            "requesting.xml", manifest("android.permission.INTERNET")
        )
        self.assertEqual(
            checker.find_forbidden_permissions([removed, requesting]),
            [(requesting, "android.permission.INTERNET")],
        )

    def test_scans_multiple_manifests(self):
        clean = self.write("clean.xml", manifest("android.permission.VIBRATE"))
        dirty = self.write("dirty.xml", manifest("android.permission.ACCESS_WIFI_STATE"))
        self.assertEqual(
            checker.find_forbidden_permissions([clean, dirty]),
            [(dirty, "android.permission.ACCESS_WIFI_STATE")],
        )

    def test_comment_does_not_hide_a_real_permission(self):
        content = manifest(
            "android.permission.INTERNET",
            extra=(
                "    <!-- <uses-permission "
                'android:name="android.permission.ACCESS_NETWORK_STATE" /> -->'
            ),
        )
        path = self.write("AndroidManifest.xml", content)
        self.assertEqual(
            checker.find_forbidden_permissions([path]),
            [(path, "android.permission.INTERNET")],
        )


class ArgumentTests(unittest.TestCase):
    def test_defaults_to_main_manifest(self):
        self.assertEqual(
            checker.resolve_manifests([], []),
            [checker.REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml"],
        )

    def test_positional_and_flag_manifests_are_combined(self):
        positional = [Path("a.xml")]
        flagged = [Path("b.xml")]
        self.assertEqual(
            checker.resolve_manifests(positional, flagged),
            [Path("a.xml"), Path("b.xml")],
        )


class CliTests(ManifestTestCase):
    def run_cli(self, *args: object) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT), *(str(arg) for arg in args)],
            capture_output=True,
            text=True,
            check=False,
        )

    def test_clean_manifest_exits_zero(self):
        path = self.write("AndroidManifest.xml", manifest("android.permission.VIBRATE"))
        result = self.run_cli(path)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("OK", result.stdout)

    def test_internet_manifest_exits_nonzero_with_clear_error(self):
        path = self.write("AndroidManifest.xml", manifest("android.permission.INTERNET"))
        result = self.run_cli(path)
        self.assertEqual(result.returncode, 1)
        self.assertIn("android.permission.INTERNET", result.stderr)
        self.assertIn(str(path), result.stderr)
        self.assertIn("forbidden", result.stderr.lower())

    def test_tools_node_remove_manifest_exits_zero(self):
        path = self.write(
            "AndroidManifest.xml",
            manifest(
                extra=(
                    "    <uses-permission "
                    'android:name="android.permission.INTERNET" tools:node="remove" />'
                )
            ),
        )
        result = self.run_cli(path)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("OK", result.stdout)

    def test_manifest_flag_is_accepted(self):
        path = self.write(
            "AndroidManifest.xml", manifest("android.permission.ACCESS_NETWORK_STATE")
        )
        result = self.run_cli("--manifest", path)
        self.assertEqual(result.returncode, 1)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", result.stderr)

    def test_reports_violations_from_each_dirty_manifest(self):
        clean = self.write("clean.xml", manifest("android.permission.VIBRATE"))
        dirty_a = self.write("a.xml", manifest("android.permission.INTERNET"))
        dirty_b = self.write("b.xml", manifest("android.permission.CHANGE_WIFI_STATE"))
        result = self.run_cli(clean, dirty_a, "--manifest", dirty_b)
        self.assertEqual(result.returncode, 1)
        for expected in (str(dirty_a), str(dirty_b)):
            self.assertIn(expected, result.stderr)
        self.assertIn("android.permission.INTERNET", result.stderr)
        self.assertIn("android.permission.CHANGE_WIFI_STATE", result.stderr)
        self.assertNotIn(str(clean), result.stderr)

    def test_missing_manifest_exits_with_usage_error(self):
        missing = self.tmp / "missing.xml"
        result = self.run_cli(missing)
        self.assertEqual(result.returncode, 2)
        self.assertIn("cannot read", result.stderr)
        self.assertIn(str(missing), result.stderr)

    def test_malformed_manifest_exits_with_usage_error(self):
        path = self.write("broken.xml", "<manifest><uses-permission</manifest>")
        result = self.run_cli(path)
        self.assertEqual(result.returncode, 2)
        self.assertIn("invalid XML", result.stderr)
        self.assertIn(str(path), result.stderr)


if __name__ == "__main__":
    unittest.main()
