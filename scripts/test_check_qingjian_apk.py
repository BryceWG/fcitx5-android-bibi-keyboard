#!/usr/bin/env python3
"""Unit tests for scripts/check_qingjian_apk.py."""
import hashlib
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_qingjian_apk as checker  # noqa: E402


class CheckQingjianApkTest(unittest.TestCase):
    def make_apk(
        self,
        *,
        library="libqingjian",
        input_addon="qingjian",
        actual_library="libqingjian.so",
        abi="arm64-v8a",
        descriptor_hash=None,
    ):
        self.tempdir = tempfile.TemporaryDirectory()
        self.addCleanup(self.tempdir.cleanup)
        apk = Path(self.tempdir.name) / "app.apk"
        addon = (
            "[Addon]\n"
            "Name=青简\n"
            "Category=InputMethod\n"
            f"Library={library}\n"
            "Type=SharedLibrary\n"
            "OnDemand=False\n"
        ).encode("utf-8")
        input_method = (
            "[InputMethod]\n"
            f"Name=青简\nAddon={input_addon}\n"
        ).encode("utf-8")
        addon_path = "usr/share/fcitx5/addon/qingjian.conf"
        input_path = "usr/share/fcitx5/inputmethod/qingjian.conf"
        files = {
            addon_path: hashlib.sha256(addon).hexdigest(),
            input_path: hashlib.sha256(input_method).hexdigest(),
        }
        if descriptor_hash is not None:
            files[addon_path] = descriptor_hash
        descriptor = {"sha256": "unused-by-checker", "files": files}
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("assets/" + addon_path, addon)
            archive.writestr("assets/" + input_path, input_method)
            archive.writestr(
                "assets/descriptor.json",
                json.dumps(descriptor, ensure_ascii=False),
            )
            archive.writestr(f"lib/{abi}/{actual_library}", b"\x7fELF")
        return apk

    def test_good(self):
        result = checker.check_apk(self.make_apk(), "arm64-v8a")
        self.assertEqual(result["library"], "libqingjian")

    def test_wrong_stem_reports_expected_and_actual(self):
        apk = self.make_apk(library="qingjian", actual_library="libqingjian.so")
        with self.assertRaises(checker.CheckError) as raised:
            checker.check_apk(apk, "arm64-v8a")
        message = str(raised.exception)
        self.assertIn("lib/arm64-v8a/qingjian.so", message)
        self.assertIn("lib/arm64-v8a/libqingjian.so", message)

    def test_wrong_abi(self):
        apk = self.make_apk(abi="armeabi-v7a")
        with self.assertRaises(checker.CheckError) as raised:
            checker.check_apk(apk, "arm64-v8a")
        self.assertIn("lib/arm64-v8a/libqingjian.so", str(raised.exception))

    def test_stale_descriptor(self):
        apk = self.make_apk(descriptor_hash="0" * 64)
        with self.assertRaises(checker.CheckError) as raised:
            checker.check_apk(apk, "arm64-v8a")
        self.assertIn("descriptor", str(raised.exception))

    def test_wrong_addon(self):
        apk = self.make_apk(input_addon="pinyin")
        with self.assertRaises(checker.CheckError) as raised:
            checker.check_apk(apk, "arm64-v8a")
        self.assertIn("Addon=qingjian", str(raised.exception))

    def test_double_suffix(self):
        apk = self.make_apk(library="libqingjian.so")
        with self.assertRaises(checker.CheckError) as raised:
            checker.check_apk(apk, "arm64-v8a")
        self.assertIn("libqingjian", str(raised.exception))

    def test_cli_exit_codes(self):
        good = self.make_apk()
        self.assertEqual(checker.main([str(good), "--abi", "arm64-v8a"]), 0)
        bad = self.make_apk(library="qingjian")
        self.assertNotEqual(checker.main([str(bad), "--abi", "arm64-v8a"]), 0)


if __name__ == "__main__":
    unittest.main()
