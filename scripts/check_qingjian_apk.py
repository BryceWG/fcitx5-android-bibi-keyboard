#!/usr/bin/env python3
"""Verify that a built APK can resolve the Qingjian addon library and IM entry."""
import argparse
import hashlib
import json
import sys
import zipfile
from pathlib import Path

ADDON_CONF = "assets/usr/share/fcitx5/addon/qingjian.conf"
INPUT_CONF = "assets/usr/share/fcitx5/inputmethod/qingjian.conf"
DESCRIPTOR = "assets/descriptor.json"
EXPECTED_LIBRARY = "libqingjian"
EXPECTED_ADDON = "qingjian"


class CheckError(Exception):
    """A release-blocking packaging/configuration problem."""


def _read_required(archive, path):
    try:
        return archive.read(path).decode("utf-8")
    except KeyError as error:
        raise CheckError(f"missing APK entry {path}") from error
    except UnicodeDecodeError as error:
        raise CheckError(f"APK entry {path} is not UTF-8") from error


def _read_conf_value(text, section, key, source):
    values = []
    current = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith(("#", ";")):
            continue
        if line.startswith("[") and line.endswith("]"):
            current = line[1:-1].strip()
            continue
        if current == section and "=" in line:
            name, value = line.split("=", 1)
            if name.strip() == key:
                values.append(value.strip())
    if len(values) != 1:
        raise CheckError(f"{source}: expected exactly one {section}.{key}, got {len(values)}")
    return values[0]


def _sha256(data):
    return hashlib.sha256(data).hexdigest()


def check_apk(path, abi="arm64-v8a"):
    """Return {'library': ..., 'abi': ...} or raise CheckError."""
    path = Path(path)
    if not path.is_file():
        raise CheckError(f"APK not found: {path}")
    try:
        with zipfile.ZipFile(path) as archive:
            names = set(archive.namelist())
            addon_text = _read_required(archive, ADDON_CONF)
            input_text = _read_required(archive, INPUT_CONF)
            descriptor_text = _read_required(archive, DESCRIPTOR)

            library = _read_conf_value(addon_text, "Addon", "Library", ADDON_CONF)
            if library.endswith(".so") or "/" in library:
                raise CheckError(
                    f"{ADDON_CONF}: Library must be the module name without .so/path, got {library!r}"
                )
            addon = _read_conf_value(input_text, "InputMethod", "Addon", INPUT_CONF)
            if addon != EXPECTED_ADDON:
                raise CheckError(
                    f"{INPUT_CONF}: expected Addon={EXPECTED_ADDON}, got {addon!r}"
                )

            expected_lib = f"lib/{abi}/{library}.so"
            if expected_lib not in names:
                candidates = sorted(
                    name
                    for name in names
                    if name.startswith(f"lib/{abi}/") and "qingjian" in name
                )
                raise CheckError(
                    f"addon {EXPECTED_ADDON} Library={library} resolves to {expected_lib}, "
                    f"which is missing from the APK; lib/{abi} candidates: {candidates}"
                )
            if library != EXPECTED_LIBRARY:
                raise CheckError(
                    f"{ADDON_CONF}: Library={library!r} is not the Android module name; "
                    f"expected {EXPECTED_LIBRARY!r}"
                )

            try:
                descriptor = json.loads(descriptor_text)
            except json.JSONDecodeError as error:
                raise CheckError(f"{DESCRIPTOR}: invalid JSON") from error
            files = descriptor.get("files")
            if not isinstance(files, dict):
                raise CheckError(f"{DESCRIPTOR}: missing files map")
            for apk_path, asset_path in (
                (ADDON_CONF, "usr/share/fcitx5/addon/qingjian.conf"),
                (INPUT_CONF, "usr/share/fcitx5/inputmethod/qingjian.conf"),
            ):
                if asset_path not in files:
                    raise CheckError(f"{DESCRIPTOR}: missing entry for {asset_path}")
                actual = _sha256(archive.read(apk_path))
                if files[asset_path] != actual:
                    raise CheckError(
                        f"{DESCRIPTOR}: stale hash for {asset_path}; "
                        "the generated descriptor does not match the packaged config"
                    )
            return {"library": library, "abi": abi}
    except zipfile.BadZipFile as error:
        raise CheckError(f"not a valid APK/ZIP: {path}") from error


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", help="release APK to verify")
    parser.add_argument("--abi", default="arm64-v8a")
    args = parser.parse_args(argv)
    try:
        result = check_apk(args.apk, args.abi)
    except CheckError as error:
        print(f"Qingjian APK check failed: {error}", file=sys.stderr)
        return 1
    print(f"Qingjian APK check passed: Library={result['library']}, abi={result['abi']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
