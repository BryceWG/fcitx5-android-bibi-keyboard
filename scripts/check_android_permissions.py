#!/usr/bin/env python3
"""Source gate: fail if an Android manifest requests network permissions.

The keyboard must work fully offline, so no Android manifest may request
INTERNET or any other connectivity/LAN-related permission. This reads source
XML manifests, not APKs; pass merged manifest paths when they are available.

Declarations marked with tools:node="remove" are manifest-merger removal
directives, not requests, so they are ignored. Only the element carrying the
remove directive is ignored: a real declaration of the same permission in the
same or another manifest is still reported.
"""

from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_MANIFEST = REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
TOOLS_NS = "http://schemas.android.com/tools"
TOOLS_NODE_ATTR = f"{{{TOOLS_NS}}}node"
PERMISSION_TAGS = frozenset(
    {
        "uses-permission",
        "uses-permission-sdk-23",
        "uses-permission-sdk-m",
    }
)
# Keep in sync with scripts/check_apk_permissions.py; the test suite asserts
# that both gates share exactly the same set.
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


class ManifestError(Exception):
    """Raised when a manifest cannot be read or parsed."""


def collect_permissions(path: Path) -> set[str]:
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as exc:
        raise ManifestError(f"invalid XML in {path}: {exc}") from exc
    except OSError as exc:
        raise ManifestError(f"cannot read manifest {path}: {exc}") from exc

    permissions: set[str] = set()
    for element in root.iter():
        if not isinstance(element.tag, str):
            continue
        tag = element.tag.rsplit("}", 1)[-1]
        if tag not in PERMISSION_TAGS:
            continue
        node = element.get(TOOLS_NODE_ATTR)
        if node is not None and node.strip().lower() == "remove":
            # Removal directive for the manifest merger: not a request.
            continue
        name = element.get(f"{{{ANDROID_NS}}}name") or element.get("name")
        if name:
            permissions.add(name.strip())
    return permissions


def find_forbidden_permissions(manifests: list[Path]) -> list[tuple[Path, str]]:
    violations: list[tuple[Path, str]] = []
    for path in manifests:
        for permission in sorted(collect_permissions(path) & BANNED_PERMISSIONS):
            violations.append((path, permission))
    return violations


def resolve_manifests(positional: list[Path], flagged: list[Path]) -> list[Path]:
    paths = [*positional, *flagged]
    return paths or [DEFAULT_MANIFEST]


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=(
            "Fail if an Android manifest requests network or LAN permissions "
            "(INTERNET, network/Wi-Fi state, local network, SIP, Wi-Fi display, "
            "VPN, download notifications). tools:node=\"remove\" declarations "
            "are treated as merger removals, not requests."
        )
    )
    parser.add_argument(
        "manifests",
        nargs="*",
        type=Path,
        metavar="MANIFEST",
        help=f"manifest XML to check (default: {DEFAULT_MANIFEST})",
    )
    parser.add_argument(
        "--manifest",
        dest="flagged_manifests",
        action="append",
        type=Path,
        default=[],
        metavar="MANIFEST",
        help="additional manifest XML to check (repeatable)",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    paths = resolve_manifests(args.manifests, args.flagged_manifests)
    try:
        violations = find_forbidden_permissions(paths)
    except ManifestError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    if violations:
        print(
            "error: forbidden network permission(s) found; "
            "this keyboard must work fully offline:",
            file=sys.stderr,
        )
        for path, permission in violations:
            print(f"  {path}: {permission}", file=sys.stderr)
        print("Remove these <uses-permission> entries from the manifest.", file=sys.stderr)
        return 1

    print(f"OK: no forbidden network permissions in {len(paths)} manifest(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
