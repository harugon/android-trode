#!/usr/bin/env python3
"""Google Play に出す AAB に、アプリ内更新（:updater）と、その権限が入っていないことを確かめる。

--regions を渡すと、一覧（app/src/main/assets/regions.json）の地域データが、
どれも Asset Pack（region_<名前>）に入っていることも確かめる（抜けていると、アプリの中で選んでも受け取れない）。

使い方: check_play.py [--regions regions.json] path/to/app-release.aab
"""
from __future__ import annotations

import argparse
import json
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


def problems(path: Path, regions: list[dict] | None = None) -> list[str]:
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
            for pack in regions or []:
                name = f"region_{pack['id'].replace('-', '_')}/assets/regions/{pack['id']}.fsqp"
                if name not in names:
                    found.append(f"地域データ {name} がありません")
                elif z.getinfo(name).file_size != pack["size"]:
                    found.append(f"地域データ {name} の大きさが一覧と違います")
            return found
    except (OSError, zipfile.BadZipFile) as e:
        return [f"AAB を読めません: {e}"]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("aab", type=Path)
    parser.add_argument("--regions", type=Path)
    args = parser.parse_args(argv)
    regions = json.loads(args.regions.read_text(encoding="utf-8"))["packs"] if args.regions else None
    found = problems(args.aab, regions)
    for p in found:
        print(f"error: {p}", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
