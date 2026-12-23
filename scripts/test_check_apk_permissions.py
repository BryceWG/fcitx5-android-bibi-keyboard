#!/usr/bin/env python3
"""Tests for scripts/check_apk_permissions.py (stdlib unittest)."""

from __future__ import annotations

import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
SCRIPT = SCRIPTS / "check_apk_permissions.py"
MANIFEST_SCRIPT = SCRIPTS / "check_android_permissions.py"


def load_module(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


apk_checker = load_module("check_apk_permissions", SCRIPT)
manifest_checker = load_module(
    "check_android_permissions_for_apk_tests", MANIFEST_SCRIPT
)

CLEAN_OUTPUT = (
    "package: org.fcitx.fcitx5.android\n"
    "uses-permission: name='android.permission.VIBRATE'\n"
)
BANNED_OUTPUT = (
    "package: org.fcitx.fcitx5.android\n"
    "uses-permission: name='android.permission.VIBRATE'\n"
    "uses-permission: name='android.permission.INTERNET'\n"
)


class TempTestCase(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.tmp = Path(self._tmp.name)

    def write(self, name: str, content: str) -> Path:
        path = self.tmp / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        return path

    def make_apk(self, name: str = "app.apk") -> Path:
        path = self.tmp / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"fake apk")
        return path

    def make_fake_aapt2(
        self,
        stdout: str = CLEAN_OUTPUT,
        stderr: str = "",
        exit_code: int = 0,
        argv_log: Path | None = None,
    ) -> Path:
        path = self.tmp / "fake-aapt2"
        log_line = f"log = {str(argv_log)!r}\n" if argv_log else "log = None\n"
        script = (
            f"#!{sys.executable}\n"
            "import json, sys\n"
            f"out = {stdout!r}\n"
            f"err = {stderr!r}\n"
            f"{log_line}"
            "if log:\n"
            "    open(log, 'w', encoding='utf-8').write(json.dumps(sys.argv[1:]))\n"
            "sys.stdout.write(out)\n"
            "sys.stderr.write(err)\n"
            f"sys.exit({exit_code})\n"
        )
        path.write_text(script, encoding="utf-8")
        path.chmod(0o755)
        return path

    def run_cli(
        self, *args: object, env: dict[str, str] | None = None
    ) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT), *(str(arg) for arg in args)],
            capture_output=True,
            text=True,
            check=False,
            env=env,
        )


class FindAapt2Tests(TempTestCase):
    def test_explicit_path_takes_precedence(self):
        explicit = self.make_fake_aapt2()
        sdk = self.tmp / "sdk"
        candidate = sdk / "build-tools" / "36.0.0" / "aapt2"
        candidate.parent.mkdir(parents=True)
        candidate.write_text("", encoding="utf-8")
        self.assertEqual(
            apk_checker.find_aapt2(str(explicit), {"ANDROID_HOME": str(sdk)}),
            explicit,
        )

    def test_finds_highest_build_tools_version_under_android_home(self):
        sdk = self.tmp / "sdk"
        for version in ("34.0.0", "36.1.0", "35.0.0"):
            candidate = sdk / "build-tools" / version / "aapt2"
            candidate.parent.mkdir(parents=True)
            candidate.write_text("", encoding="utf-8")
        self.assertEqual(
            apk_checker.find_aapt2(env={"ANDROID_HOME": str(sdk)}),
            sdk / "build-tools" / "36.1.0" / "aapt2",
        )

    def test_falls_back_to_android_sdk_root(self):
        sdk = self.tmp / "sdk"
        candidate = sdk / "build-tools" / "35.0.0" / "aapt2"
        candidate.parent.mkdir(parents=True)
        candidate.write_text("", encoding="utf-8")
        self.assertEqual(
            apk_checker.find_aapt2(env={"ANDROID_SDK_ROOT": str(sdk)}),
            candidate,
        )

    def test_falls_back_to_path(self):
        bin_dir = self.tmp / "bin"
        candidate = bin_dir / "aapt2"
        candidate.parent.mkdir(parents=True)
        candidate.write_text("#!/bin/sh\n", encoding="utf-8")
        candidate.chmod(0o755)
        self.assertEqual(
            apk_checker.find_aapt2(env={"PATH": str(bin_dir)}),
            candidate,
        )

    def test_missing_aapt2_raises_clear_error(self):
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.find_aapt2(env={})
        message = str(caught.exception)
        self.assertIn("aapt2 not found", message)
        self.assertIn("--aapt2", message)
        self.assertIn("ANDROID_HOME", message)
        self.assertIn("ANDROID_SDK_ROOT", message)
        self.assertIn("PATH", message)

    def test_missing_explicit_path_raises_clear_error(self):
        missing = self.tmp / "missing-aapt2"
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.find_aapt2(str(missing), {})
        self.assertIn(str(missing), str(caught.exception))


class ParsePermissionsTests(unittest.TestCase):
    def test_parses_uses_permission_names(self):
        self.assertEqual(
            apk_checker.parse_permissions(CLEAN_OUTPUT),
            {"android.permission.VIBRATE"},
        )

    def test_parses_double_quotes_and_sdk_specific_entries(self):
        output = (
            "package: com.example\n"
            'uses-permission-sdk-23: name="android.permission.ACCESS_NETWORK_STATE"\n'
            "uses-permission: name='android.permission.USE_SIP' maxSdkVersion='23'\n"
            "uses-permission-sdk-m: name='android.permission.INTERNET'\n"
        )
        self.assertEqual(
            apk_checker.parse_permissions(output),
            {
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.USE_SIP",
                "android.permission.INTERNET",
            },
        )

    def test_ignores_declared_permission_lines(self):
        output = (
            "package: com.example\n"
            "permission: com.example.permission.PLUGIN\n"
        )
        self.assertEqual(apk_checker.parse_permissions(output), set())

    def test_clean_package_only_output_is_valid(self):
        self.assertEqual(
            apk_checker.parse_permissions("package: com.example\n"), set()
        )

    def test_empty_output_is_a_parse_error(self):
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.parse_permissions("")
        self.assertIn("package", str(caught.exception))

    def test_missing_package_line_is_a_parse_error(self):
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.parse_permissions(
                "uses-permission: name='android.permission.VIBRATE'\n"
            )
        self.assertIn("package", str(caught.exception))

    def test_malformed_permission_line_is_a_parse_error(self):
        output = (
            "package: com.example\n"
            "uses-permission: android.permission.INTERNET\n"
        )
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.parse_permissions(output)
        message = str(caught.exception)
        self.assertIn("uses-permission", message)
        self.assertIn("line 2", message)


class DumpPermissionsTests(TempTestCase):
    def test_missing_apk_raises_before_running_aapt2(self):
        aapt2 = self.make_fake_aapt2()
        missing = self.tmp / "missing.apk"
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.dump_permissions(aapt2, missing)
        message = str(caught.exception)
        self.assertIn("APK not found", message)
        self.assertIn(str(missing), message)

    def test_invocation_uses_dump_permissions(self):
        apk = self.make_apk()
        log = self.tmp / "argv.json"
        aapt2 = self.make_fake_aapt2(argv_log=log)
        self.assertEqual(apk_checker.dump_permissions(aapt2, apk), CLEAN_OUTPUT)
        self.assertEqual(
            json.loads(log.read_text(encoding="utf-8")),
            ["dump", "permissions", str(apk)],
        )

    def test_nonzero_exit_reports_exit_code_and_stderr(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stderr="bad apk\n", exit_code=7)
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.dump_permissions(aapt2, apk)
        message = str(caught.exception)
        self.assertIn("exit 7", message)
        self.assertIn("bad apk", message)
        self.assertIn(str(apk), message)

    def test_unusable_aapt2_path_reports_execution_error(self):
        apk = self.make_apk()
        missing = self.tmp / "missing-aapt2"
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.dump_permissions(missing, apk)
        self.assertIn(str(missing), str(caught.exception))


class CheckApkTests(TempTestCase):
    def test_clean_apk_has_no_violations(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stdout=CLEAN_OUTPUT)
        self.assertEqual(apk_checker.check_apk(apk, aapt2), [])

    def test_reports_sorted_banned_permissions(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(
            stdout=(
                "package: org.fcitx.fcitx5.android\n"
                "uses-permission: name='android.permission.INTERNET'\n"
                "uses-permission: name='android.permission.CHANGE_WIFI_MULTICAST_STATE'\n"
                "uses-permission: name='android.permission.VIBRATE'\n"
            )
        )
        self.assertEqual(
            apk_checker.check_apk(apk, aapt2),
            [
                "android.permission.CHANGE_WIFI_MULTICAST_STATE",
                "android.permission.INTERNET",
            ],
        )

    def test_parse_error_includes_apk_path(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(
            stdout="uses-permission: name='android.permission.INTERNET'\n"
        )
        with self.assertRaises(apk_checker.ApkPermissionError) as caught:
            apk_checker.check_apk(apk, aapt2)
        self.assertIn(str(apk), str(caught.exception))

    def test_find_forbidden_permissions_checks_every_apk(self):
        first = self.make_apk("first.apk")
        second = self.make_apk("second.apk")
        aapt2 = self.make_fake_aapt2(stdout=BANNED_OUTPUT)
        self.assertEqual(
            apk_checker.find_forbidden_permissions([first, second], aapt2),
            [
                (first, "android.permission.INTERNET"),
                (second, "android.permission.INTERNET"),
            ],
        )


class CliTests(TempTestCase):
    def test_clean_apk_exits_zero(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stdout=CLEAN_OUTPUT)
        result = self.run_cli("--aapt2", aapt2, apk)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("OK", result.stdout)

    def test_multiple_apks_are_checked(self):
        first = self.make_apk("first.apk")
        second = self.make_apk("second.apk")
        aapt2 = self.make_fake_aapt2(stdout=CLEAN_OUTPUT)
        result = self.run_cli("--aapt2", aapt2, first, second)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("2 APK(s)", result.stdout)

    def test_banned_permission_exits_one_with_clear_error(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stdout=BANNED_OUTPUT)
        result = self.run_cli("--aapt2", aapt2, apk)
        self.assertEqual(result.returncode, 1)
        self.assertIn(str(apk), result.stderr)
        self.assertIn("android.permission.INTERNET", result.stderr)
        self.assertIn("forbidden", result.stderr.lower())

    def test_missing_apk_exits_two(self):
        missing = self.tmp / "missing.apk"
        aapt2 = self.make_fake_aapt2()
        result = self.run_cli("--aapt2", aapt2, missing)
        self.assertEqual(result.returncode, 2)
        self.assertIn("APK not found", result.stderr)
        self.assertIn(str(missing), result.stderr)

    def test_missing_aapt2_exits_two(self):
        apk = self.make_apk()
        result = self.run_cli(apk, env={"PATH": ""})
        self.assertEqual(result.returncode, 2)
        self.assertIn("aapt2 not found", result.stderr)
        self.assertIn("--aapt2", result.stderr)

    def test_aapt2_failure_exits_two(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stderr="boom\n", exit_code=9)
        result = self.run_cli("--aapt2", aapt2, apk)
        self.assertEqual(result.returncode, 2)
        self.assertIn("exit 9", result.stderr)
        self.assertIn("boom", result.stderr)

    def test_parse_failure_exits_two(self):
        apk = self.make_apk()
        aapt2 = self.make_fake_aapt2(stdout="not aapt output\n")
        result = self.run_cli("--aapt2", aapt2, apk)
        self.assertEqual(result.returncode, 2)
        self.assertIn("package", result.stderr)

    def test_no_apks_is_a_usage_error(self):
        result = self.run_cli("--aapt2", self.make_fake_aapt2())
        self.assertEqual(result.returncode, 2)


class BlacklistConsistencyTests(unittest.TestCase):
    def test_apk_gate_uses_the_same_blacklist_as_the_manifest_gate(self):
        self.assertEqual(
            apk_checker.BANNED_PERMISSIONS,
            manifest_checker.BANNED_PERMISSIONS,
        )


if __name__ == "__main__":
    unittest.main()
