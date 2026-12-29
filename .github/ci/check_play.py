#!/usr/bin/env python3
"""Google Play に出す AAB に、アプリ内更新（:updater）と、その権限が入っていないことを確かめる。

使い方: check_play.py path/to/app-release.aab
"""
from __future__ import annotations

import sys
import zipfile
from pathlib import Path

MANIFEST = "base/manifest/AndroidManifest.xml"
FORBIDDEN_PERMISSIONS = (
    b"android.permission.REQUEST_INSTALL_PACKAGES",
    b"android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
)
# dex の中のクラス名は「Lcom/harugon/updater/…;」の形
FORBIDDEN_CLASSES = b"Lcom/harugon/updater/"


def problems(path: Path) -> list[str]:
    try:
        with zipfile.ZipFile(path) as z:
            names = z.namelist()
            if MANIFEST not in names:
                return [f"{MANIFEST} がありません（AAB ではありません）"]
            manifest = z.read(MANIFEST)
            found = [f"権限 {p.decode()} が入っています" for p in FORBIDDEN_PERMISSIONS if p in manifest]
            dex = [n for n in names if n.startswith("base/dex/") and n.endswith(".dex")]
            if not dex:
                found.append("base/dex に dex がありません")
            if any(FORBIDDEN_CLASSES in z.read(n) for n in dex):
                found.append("アプリ内更新（:updater）のクラスが入っています")
            return found
    except (OSError, zipfile.BadZipFile) as e:
        return [f"AAB を読めません: {e}"]


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    found = problems(Path(argv[0]))
    for p in found:
        print(f"error: {p}", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
