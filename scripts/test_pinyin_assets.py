#!/usr/bin/env python3
"""Static checks for bundled Fcitx5 pinyin dictionaries (stdlib unittest)."""

from __future__ import annotations

import hashlib
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DICT_DIR = ROOT / "app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries"
QINGJIAN = DICT_DIR / "qingjian.dict"
QINGJIAN_LICENSE = DICT_DIR / "qingjian.LICENSE"
EXPECTED_SHA256 = "21d33ad09cfe156965c482b70d82578fe2e383f3583c52ffd88061844d31f712"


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

    def test_sogou_dictionaries_are_not_bundled(self):
        assets = ROOT / "app/src/main/assets"
        self.assertEqual(list(assets.rglob("*.scel")), [])

    def test_sogou_user_import_path_is_preserved(self):
        manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertIn(".scel", manifest)
        manager = (ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/PinyinDictManager.kt").read_text(encoding="utf-8")
        self.assertIn("scel2org5", manager)
        sogou = (ROOT / "app/src/main/java/org/fcitx/fcitx5/android/data/pinyin/dict/SougouDictionary.kt").read_text(encoding="utf-8")
        self.assertIn("sougouDictConv", sogou)


if __name__ == "__main__":
    unittest.main()
