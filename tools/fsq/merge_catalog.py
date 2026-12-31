#!/usr/bin/env python3
"""build_regions.py が書いた一覧（entries-*.json）を、アプリの一覧（regions.json）に入れる。

作り直したまとまりだけを入れ替え、ほかはそのまま残す（分け方が変わって要らなくなったパックは消える）。

  python3 tools/fsq/merge_catalog.py --tag fsq-2026-12-17-12 --out regions.json dist/entries-*.json
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from build_regions import GROUPS

CATALOG = Path(__file__).resolve().parents[2] / "app/src/main/assets/regions.json"
ORDER = ("id", "countries", "west", "east", "part", "areas", "tag", "sha256", "size", "places", "release")


def merge(catalog: list[dict], built: dict[str, list[dict]], tag: str, groups: list[dict]) -> list[dict]:
    """built は まとまりの名前 → 作ったパック"""
    owner = {c: g["id"] for g in groups for c in g["countries"]}
    before = {p["id"]: p for p in catalog}
    for pack in (p for entries in built.values() for p in entries):
        old = before.get(pack["id"])
        # アプリは名前で見分けるので、同じ名前のまま範囲を変えると、前のデータを入れた端末が、新しい範囲も入っているとみなす
        if old and set(old.get("areas") or []) != set(pack.get("areas") or []):
            raise SystemExit(f"{pack['id']} は、前と入っている地方が違います。regions.json の parts で新しい名前にしてください")
    packs = [p for p in catalog if owner.get(p["countries"][0]) not in built]
    packs += [{**p, "tag": tag} for entries in built.values() for p in entries]
    rank = {g["id"]: i for i, g in enumerate(groups)}
    packs.sort(key=lambda p: (rank.get(owner.get(p["countries"][0]), len(rank)), p.get("west") or 0))
    return [{k: p[k] for k in ORDER if p.get(k) is not None} for p in packs]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("entries", type=Path, nargs="+")
    parser.add_argument("--tag", required=True, help="データを置いた GitHub Releases のタグ")
    parser.add_argument("--catalog", type=Path, default=CATALOG)
    parser.add_argument("--out", type=Path, default=CATALOG)
    args = parser.parse_args(argv)
    groups = json.loads(GROUPS.read_text(encoding="utf-8"))["groups"]
    built = {p.stem.removeprefix("entries-"): json.loads(p.read_text(encoding="utf-8")) for p in args.entries}
    catalog = json.loads(args.catalog.read_text(encoding="utf-8"))["packs"]
    packs = merge(catalog, built, args.tag, groups)
    args.out.write_text(json.dumps({"packs": packs}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
