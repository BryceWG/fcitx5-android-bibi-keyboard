#!/usr/bin/env bash
# Fetch the pinned qingjian 0.4.1 product data used by the built-in input method.
# The files stay out of git; their hashes are pinned so releases are reproducible.
# Python keeps this working on Linux, macOS and Windows CI runners alike.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
python=$(command -v python3 || command -v python)
exec "$python" - "$root" <<'PY'
import hashlib
import sys
import urllib.request
import zipfile
from pathlib import Path

root = Path(sys.argv[1])
out = root / "lib" / "qingjian" / "data"
apk = out / ".qingjian-0.4.1-android-arm64.apk"
url = "https://github.com/qingjian-team/qingjian/releases/download/v0.4.1/qingjian-0.4.1-android-arm64.apk"
apk_sha = "2f01ba67817caf5a82cc3e097a3c14f6debc60f2b2d5a04fbf7488d0e8b4a8ff"
files = {
    "assets/data/dict.qj": ("dict.qj", "34bfe8eba2f40a9ccb338c631c0337105d1392daa626f511e52c8459c831cd7e"),
    "assets/data/english.qj": ("english.qj", "897ef48154cd21c1683a7e621149da92f1f90727b10e379026e7ed3dc91656c9"),
    "assets/data/zhangju-lite.qjm": ("zhangju-lite.qjm", "2b962f7c0d6fbae15ddaeddf8973c8279f0a610d1312ecb178dcd4e06fe8c534"),
}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


if all((out / name).is_file() and sha256(out / name) == expected for name, expected in files.values()):
    raise SystemExit(0)

out.mkdir(parents=True, exist_ok=True)
if not apk.is_file() or sha256(apk) != apk_sha:
    part = apk.with_name(apk.name + ".part")
    request = urllib.request.Request(url, headers={"User-Agent": "fcitx5-android-qingjian"})
    with urllib.request.urlopen(request, timeout=120) as response, part.open("wb") as sink:
        while True:
            chunk = response.read(1024 * 1024)
            if not chunk:
                break
            sink.write(chunk)
    if sha256(part) != apk_sha:
        part.unlink(missing_ok=True)
        raise SystemExit("pinned qingjian APK checksum mismatch")
    part.replace(apk)

with zipfile.ZipFile(apk) as archive:
    for source, (name, expected) in files.items():
        part = out / (name + ".part")
        with archive.open(source) as stream, part.open("wb") as sink:
            while True:
                chunk = stream.read(1024 * 1024)
                if not chunk:
                    break
                sink.write(chunk)
        if sha256(part) != expected:
            part.unlink(missing_ok=True)
            raise SystemExit(f"pinned qingjian data checksum mismatch: {name}")
        part.replace(out / name)
PY
