#!/usr/bin/env python3
"""Final artifact gate: fail if a built APK requests network permissions.

The keyboard must work fully offline. Source-manifest checks can miss
permissions injected by dependencies or by the manifest merger, so this gate
runs ``aapt2 dump permissions`` on the final APK and rejects the same network
and LAN permission set as ``scripts/check_android_permissions.py``.

aapt2 is discovered (in order) from ``--aapt2``, ``$ANDROID_HOME``,
``$ANDROID_SDK_ROOT``, and ``PATH``. The newest installed build-tools version
wins when an SDK root is used.

Exit codes:
  0  every APK is clean
  1  at least one forbidden permission was found
  2  usage, missing aapt2, missing APK, aapt2 failure, or output parse error

Keep BANNED_PERMISSIONS in sync with scripts/check_android_permissions.py;
scripts/test_check_apk_permissions.py asserts that both sets are identical.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Mapping, Sequence

REPO_ROOT = Path(__file__).resolve().parent.parent
BANNED_PERMISSIONS = frozenset(
    {
        # Sockets and network state.
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.CHANGE_NETWORK_STATE",
        # Wi-Fi, multicast and local-network discovery/access.
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.CHANGE_WIFI_STATE",
        "android.permission.CHANGE_WIFI_MULTICAST_STATE",
        "android.permission.NEARBY_WIFI_DEVICES",
        "android.permission.ACCESS_LOCAL_NETWORK",
        "android.permission.LOCAL_MAC_ADDRESS",
        "android.permission.MANAGE_WIFI_INTERFACES",
        "android.permission.MANAGE_WIFI_NETWORK_SELECTION",
        "android.permission.OVERRIDE_WIFI_CONFIG",
        "android.permission.CONFIGURE_WIFI_DISPLAY",
        # Telephony/VPN and background download machinery.
        "android.permission.USE_SIP",
        "android.permission.BIND_VPN_SERVICE",
        "android.permission.DOWNLOAD_WITHOUT_NOTIFICATION",
    }
)

PACKAGE_LINE_RE = re.compile(r"^package:\s*\S+")
PERMISSION_LINE_RE = re.compile(
    r"^uses-permission(?:-sdk-[A-Za-z0-9]+)?\s*:\s*name="
    r"(?P<quote>['\"])(?P<name>[^'\"]+)(?P=quote)(?:\s|$)"
)
AAPT2_TIMEOUT_SECONDS = 300


class ApkPermissionError(Exception):
    """Raised when an APK cannot be inspected reliably."""


def _aapt2_executable_names() -> tuple[str, ...]:
    if os.name == "nt":
        return ("aapt2.exe", "aapt2")
    return ("aapt2", "aapt2.exe")


def _aapt2_sort_key(path: Path) -> tuple[tuple[int, ...], int, str]:
    parent_name = path.parent.name
    numbers = tuple(int(part) for part in re.findall(r"\d+", parent_name))
    # Prefer a final release (e.g. 36.0.0) over a same-numbered preview
    # (e.g. 36.0.0-rc1).
    is_preview = int(bool(re.search(r"[A-Za-z]", parent_name)))
    return numbers, -is_preview, parent_name


def _sdk_aapt2_candidates(sdk_root: Path) -> list[Path]:
    candidates: list[Path] = []
    build_tools = sdk_root / "build-tools"
    if build_tools.is_dir():
        for version_dir in build_tools.iterdir():
            if not version_dir.is_dir():
                continue
            for name in _aapt2_executable_names():
                candidate = version_dir / name
                if candidate.is_file():
                    candidates.append(candidate)
                    break
    for name in _aapt2_executable_names():
        candidate = sdk_root / name
        if candidate.is_file():
            candidates.append(candidate)
    candidates.sort(key=_aapt2_sort_key, reverse=True)
    return candidates


def find_aapt2(
    explicit: str | None = None, env: Mapping[str, str] | None = None
) -> Path:
    """Locate an aapt2 executable, preferring an explicit path."""
    environ = os.environ if env is None else env
    if explicit:
        explicit_path = Path(explicit).expanduser()
        if explicit_path.is_file():
            return explicit_path
        found = shutil.which(explicit, path=environ.get("PATH"))
        if found:
            return Path(found)
        raise ApkPermissionError(
            f"--aapt2 {explicit!r} is not an existing aapt2 executable; "
            "pass a file path or a command name available on PATH"
        )

    searched: list[str] = []
    for variable in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = environ.get(variable, "").strip()
        if not value:
            searched.append(f"{variable} (unset)")
            continue
        sdk_root = Path(value).expanduser()
        candidates = _sdk_aapt2_candidates(sdk_root)
        if candidates:
            return candidates[0]
        searched.append(f"{sdk_root}/build-tools/*/aapt2")

    path_value = environ.get("PATH", "")
    if path_value:
        found = shutil.which("aapt2", path=path_value)
        if found:
            return Path(found)
    searched.append("PATH (aapt2)")

    raise ApkPermissionError(
        "aapt2 not found; pass --aapt2 <path>, set ANDROID_HOME or "
        "ANDROID_SDK_ROOT, or add the Android SDK build-tools directory to "
        "PATH. Searched: " + ", ".join(searched)
    )


def dump_permissions(aapt2: Path, apk: Path) -> str:
    """Run ``aapt2 dump permissions`` and return its stdout."""
    if not apk.is_file():
        raise ApkPermissionError(f"APK not found: {apk}")

    command = [str(aapt2), "dump", "permissions", str(apk)]
    try:
        completed = subprocess.run(
            command,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            check=False,
            timeout=AAPT2_TIMEOUT_SECONDS,
        )
    except subprocess.TimeoutExpired as exc:
        raise ApkPermissionError(
            f"aapt2 timed out after {AAPT2_TIMEOUT_SECONDS}s while dumping "
            f"permissions for {apk} using {aapt2}"
        ) from exc
    except OSError as exc:
        raise ApkPermissionError(
            f"cannot execute aapt2 {aapt2} for {apk}: {exc}"
        ) from exc

    if completed.returncode != 0:
        detail = completed.stderr.strip() or completed.stdout.strip() or "no output"
        if len(detail) > 500:
            detail = detail[:500] + "... (truncated)"
        raise ApkPermissionError(
            f"aapt2 dump permissions failed for {apk} using {aapt2} "
            f"(exit {completed.returncode}): {detail}"
        )
    return completed.stdout


def parse_permissions(output: str) -> set[str]:
    """Parse ``aapt2 dump permissions`` output into requested permissions.

    Output is expected to contain a ``package:`` line followed by zero or
    more ``uses-permission: name='...'`` lines (older/newer aapt2 variants may
    use double quotes or a ``uses-permission-sdk-*`` prefix). A malformed
    permission line or a missing package line is an error rather than a
    silently empty result, so a broken tool can never mask a violation.
    """
    permissions: set[str] = set()
    saw_package = False
    for line_number, raw_line in enumerate(
        output.lstrip("\ufeff").splitlines(), start=1
    ):
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("package:"):
            if not PACKAGE_LINE_RE.match(line):
                raise ApkPermissionError(
                    f"malformed package line {line_number} in aapt2 output: "
                    f"{line!r}"
                )
            saw_package = True
            continue
        if "uses-permission" in line:
            match = PERMISSION_LINE_RE.match(line)
            if match is None:
                raise ApkPermissionError(
                    f"cannot parse uses-permission line {line_number} from "
                    f"aapt2 output: {line!r}"
                )
            permissions.add(match.group("name"))
    if not saw_package:
        raise ApkPermissionError(
            "unexpected aapt2 dump permissions output: missing 'package:' line"
        )
    return permissions


def check_apk(apk: Path, aapt2: Path) -> list[str]:
    """Return the sorted forbidden permissions requested by one APK."""
    output = dump_permissions(aapt2, apk)
    try:
        permissions = parse_permissions(output)
    except ApkPermissionError as exc:
        raise ApkPermissionError(f"{apk}: {exc}") from exc
    return sorted(permissions & BANNED_PERMISSIONS)


def find_forbidden_permissions(
    apks: Sequence[Path], aapt2: Path
) -> list[tuple[Path, str]]:
    violations: list[tuple[Path, str]] = []
    for apk in apks:
        for permission in check_apk(apk, aapt2):
            violations.append((apk, permission))
    return violations


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=(
            "Fail if a built APK requests network or LAN permissions "
            "(INTERNET, network/Wi-Fi state, local network, SIP, Wi-Fi "
            "display, VPN, download notifications). Runs "
            "'aapt2 dump permissions' on each APK."
        ),
        epilog=(
            "Exit codes: 0 clean, 1 forbidden permission found, "
            "2 usage/aapt2/APK/parse error."
        ),
    )
    parser.add_argument(
        "apks",
        nargs="+",
        type=Path,
        metavar="APK",
        help="built APK file(s) to inspect",
    )
    parser.add_argument(
        "--aapt2",
        metavar="PATH",
        default=None,
        help=(
            "explicit aapt2 executable or command name "
            "(default: discover from ANDROID_HOME/ANDROID_SDK_ROOT/PATH)"
        ),
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        for apk in args.apks:
            if not apk.is_file():
                raise ApkPermissionError(f"APK not found: {apk}")
        aapt2 = find_aapt2(args.aapt2)
        violations = find_forbidden_permissions(args.apks, aapt2)
    except ApkPermissionError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    if violations:
        print(
            "error: forbidden network permission(s) found in final APK; "
            "this keyboard must work fully offline:",
            file=sys.stderr,
        )
        for apk, permission in violations:
            print(f"  {apk}: {permission}", file=sys.stderr)
        print(
            "Remove the dependency or manifest entry that requests these "
            "permissions.",
            file=sys.stderr,
        )
        return 1

    print(
        f"OK: no forbidden network permissions in {len(args.apks)} APK(s) "
        f"checked with aapt2 {aapt2}."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
