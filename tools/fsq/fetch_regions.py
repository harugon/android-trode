#!/usr/bin/env python3
"""一覧（app/src/main/assets/regions.json）の地域データを GitHub Releases から取り、Asset Pack のフォルダに置く。

Google Play に出す AAB を作る前に実行する（Python 3 標準ライブラリだけ）。

  python3 tools/fsq/fetch_regions.py                # 全部
  python3 tools/fsq/fetch_regions.py --only jp      # 一部だけ（手元で確かめるとき）
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "app/src/main/assets/regions.json"
BASE_URL = "https://github.com/harugon/android-trode/releases/download"


def digest(path: Path) -> str:
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def place(pack: dict, out: Path, base_url: str = BASE_URL, attempts: int = 4, wait: float = 5) -> Path:
    """1つ取って、ハッシュと大きさを確かめてから置く（もう置いてあれば取らない）"""
    name = f"{pack['id']}.fsqp"
    # settings.gradle.kts がこの名前のモジュールにする（英数字と _ だけ）
    target = out / f"region_{pack['id'].replace('-', '_')}" / "src/main/assets/regions" / name
    if target.exists() and digest(target) == pack["sha256"]:
        return target
    target.parent.mkdir(parents=True, exist_ok=True)
    part = target.with_suffix(".part")
    try:
        for attempt in range(attempts):
            try:
                with urllib.request.urlopen(f"{base_url}/{pack['tag']}/{name}", timeout=120) as source, part.open("wb") as f:
                    shutil.copyfileobj(source, f, 1024 * 1024)
                break
            except (urllib.error.URLError, OSError) as e:
                missing = isinstance(e, urllib.error.HTTPError) and e.code == 404
                if missing or attempt == attempts - 1:
                    raise
                time.sleep(wait * 2 ** attempt)
        if part.stat().st_size != pack["size"] or digest(part) != pack["sha256"]:
            raise ValueError(f"{name} の中身が一覧と違います")
        part.replace(target)
    finally:
        part.unlink(missing_ok=True)
    return target


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--catalog", type=Path, default=CATALOG)
    parser.add_argument("--out", type=Path, default=ROOT / "regions")
    parser.add_argument("--only", nargs="*")
    args = parser.parse_args(argv)
    packs = json.loads(args.catalog.read_text(encoding="utf-8"))["packs"]
    for pack in packs:
        if args.only and pack["id"] not in args.only:
            continue
        print(place(pack, args.out), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
