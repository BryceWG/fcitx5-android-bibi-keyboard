#!/usr/bin/env python3
"""Static checks for bundled Fcitx5 pinyin dictionaries (stdlib unittest)."""

from __future__ import annotations

import hashlib
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DICT_DIR = ROOT / "app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries"
QINGJIAN = DICT_DIR / "qingjian.dict"
QINGJIAN_LICENSE = DICT_DIR / "qingjian.LICENSE"
QINGJIAN_DOCS = ROOT / "docs/qingjian-dictionary.md"
EXPECTED_SHA256 = "21d33ad09cfe156965c482b70d82578fe2e383f3583c52ffd88061844d31f712"
SOURCE_QJ_SHA256 = "34bfe8eba2f40a9ccb338c631c0337105d1392daa626f511e52c8459c831cd7e"


class PinyinAssetTests(unittest.TestCase):
    def test_qingjian_libime_dictionary_is_bundled(self):
        self.assertTrue(QINGJIAN.is_file(), "qingjian.dict must be bundled for Fcitx5 Pinyin")
        raw = QINGJIAN.read_bytes()
        self.assertGreater(len(raw), 4_000_000)
        self.assertEqual(hashlib.sha256(raw).hexdigest(), EXPECTED_SHA256)

    def test_qingjian_license_and_provenance_are_kept(self):
        self.assertTrue(QINGJIAN_LICENSE.is_file(), "Qingjian dictionary attribution must ship with the asset")
        text = QINGJIAN_LICENSE.read_text(encoding="utf-8")
        self.assertIn("Qingjian", text)
        self.assertIn("https://github.com/qingjian-team/qingjian-dicts", text)
        self.assertIn("MIT AND Unicode-3.0 AND CC-BY-SA-4.0 AND GPL-3.0-or-later", text)
        self.assertIn("344,882", text)
        self.assertIn("344,871", text)
        self.assertIn("Weight mode: zero", text)
        self.assertIn("Experimental mode: log", text)
        self.assertIn("-ln(freq + 1)", text)
        self.assertIn(SOURCE_QJ_SHA256, text)
        self.assertIn(EXPECTED_SHA256, text)
        self.assertIn("docs/qingjian-dictionary.md", text)
        for url in (
            "https://www.gnu.org/licenses/gpl-3.0.txt",
            "https://www.unicode.org/license.txt",
            "https://creativecommons.org/licenses/by-sa/4.0/legalcode",
            "https://opensource.org/license/mit",
        ):
            self.assertIn(url, text)

    def test_qingjian_conversion_provenance_is_documented(self):
        self.assertTrue(QINGJIAN_DOCS.is_file(), "Qingjian conversion notes must be documented")
        text = QINGJIAN_DOCS.read_text(encoding="utf-8")
        self.assertIn("dict.qj", text)
        self.assertIn("344,882", text)
        self.assertIn("344,871", text)
        self.assertIn(SOURCE_QJ_SHA256, text)
        self.assertIn(EXPECTED_SHA256, text)
        self.assertIn("-ln(freq + 1)", text)
        self.assertIn("--weight-mode log", text)
        self.assertIn("libime_pinyindict", text)
        self.assertIn("默认权重模式：zero", text)
        self.assertIn("实验模式：log", text)
        self.assertIn("53/57/0.8283", text)
        self.assertIn("53/56/0.8232", text)

    def test_qingjian_asset_is_not_gitignored(self):
        git = shutil.which("git")
        if git is None or not (ROOT / ".git").exists():
            self.skipTest("git checkout not available")
        for path in (QINGJIAN, QINGJIAN_LICENSE):
            completed = subprocess.run(
                [git, "check-ignore", "--no-index", "-q", str(path.relative_to(ROOT))],
                cwd=ROOT,
                capture_output=True,
                check=False,
            )
            self.assertEqual(
                completed.returncode,
                1,
                f"{path.relative_to(ROOT)} must not be excluded by .gitignore rules",
            )

    def test_qingjian_source_container_and_sogou_dictionaries_are_not_bundled(self):
        assets = ROOT / "app/src/main/assets"
        self.assertEqual(list(assets.rglob("*.scel")), [])
        self.assertEqual(list(assets.rglob("*.qj")), [])

    def test_sogou_types_and_converter_dispatch_are_preserved(self):
        pinyin_dictionary = (
            ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/dict/PinyinDictionary.kt"
        ).read_text(encoding="utf-8")
        self.assertIn('Sougou("scel")', pinyin_dictionary)
        self.assertIn("Type.Sougou -> SougouDictionary(it)", pinyin_dictionary)

        sogou = (
            ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/dict/SougouDictionary.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("override val type: Type = Type.Sougou", sogou)
        self.assertIn("PinyinDictManager.sougouDictConv(file.absolutePath, dest.absolutePath)", sogou)

        manager = (
            ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/PinyinDictManager.kt"
        ).read_text(encoding="utf-8")
        self.assertIn('private const val scel2org5Name = "libscel2org5.so"', manager)
        self.assertIn('arrayOf(scel2org5.absolutePath, "-o", dest, src)', manager)

    def test_sogou_native_target_and_copy_rules_are_preserved(self):
        chinese_addons_build = (
            ROOT / "lib/fcitx5-chinese-addons/build.gradle.kts"
        ).read_text(encoding="utf-8")
        self.assertIn('"scel2org5",', chinese_addons_build)
        self.assertIn('create("scel2org5")', chinese_addons_build)
        self.assertIn('libraryName = "libscel2org5"', chinese_addons_build)

        cmake = (ROOT / "app/src/main/cpp/CMakeLists.txt").read_text(encoding="utf-8")
        self.assertIn("add_custom_target(copy-fcitx5-modules", cmake)
        self.assertIn(
            "$<TARGET_PROPERTY:fcitx5-chinese-addons::scel2org5,IMPORTED_LOCATION>",
            cmake,
        )
        self.assertIn("${CMAKE_LIBRARY_OUTPUT_DIRECTORY}", cmake)

        app_build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('"copy-fcitx5-modules",', app_build)

    def test_sogou_user_import_path_is_preserved(self):
        manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertIn(".scel", manifest)
        manager = (ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/PinyinDictManager.kt").read_text(encoding="utf-8")
        self.assertIn("scel2org5", manager)
        sogou = (ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/dict/SougouDictionary.kt").read_text(encoding="utf-8")
        self.assertIn("sougouDictConv", sogou)

if __name__ == "__main__":
    unittest.main()
