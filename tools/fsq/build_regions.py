#!/usr/bin/env python3
"""FSQ OS Places の Parquet から、アプリがそのまま引ける地域データ（.fsqp）を作る。

  pip install duckdb
  python3 tools/fsq/build_regions.py --parquet us.parquet --release 2026-12-17 --group us --out dist

- どの国をまとめるかは regions.json。地方のまとまり（parts）を書いた国は、そのとおりに分ける（例: us-west・id-java）
- ほかは、1つが --max-mb を超えたら、経度で等分して分ける（例: br-west・br-east）
- 作ったファイルの一覧（entries-<まとまり>.json）も同じ場所に書く。merge_catalog.py がアプリの一覧へ入れる
- 残す施設は build_jp_sqlite.py と同じ（閉店・重複などを除く）
"""
from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import math
import shutil
import struct
import sys
import tempfile
import zlib
from collections import defaultdict
from collections.abc import Iterable
from pathlib import Path

import areas
from build_jp_sqlite import EXCLUDED_FLAGS

GROUPS = Path(__file__).with_name("regions.json")

# 0.02 度ごとにまとめ、区画内の位置だけを緯度・経度それぞれ2バイトで保存。
STEP = 20_000
COLUMNS = 20_000
RECORD = struct.Struct(">HHH12sH")
# ID が24桁の小文字の16進数でない施設は収められないので除く。これを超える割合なら形式が変わったとみなして止める。
MAX_SKIPPED_RATIO = 0.01
# モバイル回線では、200MB を超えるパックに Google Play が確認を求める。余裕を見て分ける
MAX_MB = 190
# 分け目の近くにいても両側の施設が見つかるよう、となりへ少しだけはみ出して入れる（度）
OVERLAP = 0.05
PARTS = {2: ["west", "east"], 3: ["west", "central", "east"]}

HEX = frozenset("0123456789abcdef")


def write_pack(rows: Iterable[tuple], release: str, output: Path, max_skipped_ratio: float = MAX_SKIPPED_RATIO) -> int:
    """(緯度, 経度, ID, 名前, 分類) を緯度の順に受け取って書き出し、入れた施設の数を返す。"""
    date = datetime.date.fromisoformat(release).isoformat().encode()
    output.parent.mkdir(parents=True, exist_ok=True)
    categories: dict[str, int] = {}
    index = bytearray()
    count = skipped = 0
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        blocks = Path(work) / "blocks"
        with blocks.open("wb") as body:
            tiles: defaultdict[int, bytearray] = defaultdict(bytearray)

            def flush():
                for key, data in sorted(tiles.items()):
                    index.extend(struct.pack(">II", key, body.tell()))
                    body.write(zlib.compress(data, 6))
                tiles.clear()

            last = -1
            # 緯度順のため、1行分の区画だけをメモリに置けばよい。
            for lat, lon, place_id, name, category in rows:
                if len(place_id) != 24 or not HEX.issuperset(place_id):
                    skipped += 1
                    continue
                y, dy = divmod(round(lat * 1_000_000) + 90_000_000, STEP)
                x, dx = divmod(round(lon * 1_000_000) + 180_000_000, STEP)
                if y != last:
                    if y < last:
                        raise ValueError("緯度の順に並んでいません")
                    flush()
                    last = y
                label = name.encode()
                number = categories.setdefault(category, len(categories) + 1) if category else 0
                tile = tiles[y * COLUMNS + x]
                tile.extend(RECORD.pack(dy, dx, number, bytes.fromhex(place_id), len(label)))
                tile.extend(label)
                count += 1
            flush()
        if not count:
            raise ValueError("施設がありません")
        if skipped > (count + skipped) * max_skipped_ratio:
            raise ValueError(f"ID の形式が違う施設が多すぎます（{skipped} 件）")
        if skipped:
            print(f"ID の形式が違う {skipped} 件を除きました", file=sys.stderr)
        packed = Path(work) / "pack"
        with packed.open("wb") as f, blocks.open("rb") as body:
            f.write(b"FSQ1" + date + struct.pack(">IH", count, len(categories)))
            for label, number in categories.items():
                text = label.encode()
                f.write(struct.pack(">HH", number, len(text)) + text)
            f.write(struct.pack(">I", len(index) // 8))
            f.write(index)
            shutil.copyfileobj(body, f)
        packed.replace(output)
    return count


def load(con, parquet: str, countries: list[str]) -> None:
    """使う施設だけの表 places(lat, lng, id, name, category, country, x) を作る。x は日付変更線をまたがない経度"""
    con.execute(
        """
        CREATE OR REPLACE TABLE places AS
        SELECT CAST(latitude AS DOUBLE) AS lat, CAST(longitude AS DOUBLE) AS lng, fsq_place_id AS id,
               trim(name) AS name, fsq_category_labels[1] AS category, country, CAST(longitude AS DOUBLE) AS x
        FROM read_parquet(?, union_by_name = true)
        WHERE list_contains(?, country)
          AND coalesce(CAST(date_closed AS VARCHAR), '') = ''
          AND latitude BETWEEN -90 AND 90 AND longitude >= -180 AND longitude < 180
          AND fsq_place_id IS NOT NULL
          AND coalesce(trim(name), '') <> ''
          AND NOT list_has_any(coalesce(unresolved_flags, []::VARCHAR[]), ?::VARCHAR[])
        """,
        [parquet, countries, EXCLUDED_FLAGS],
    )
    low, high = con.execute("SELECT min(lng), max(lng) FROM places").fetchone()
    # 日付変更線をまたぐ国（アメリカのアリューシャン列島など）は、東経の分を -180 より西に続ける
    if low is not None and high - low > 180:
        con.execute("UPDATE places SET x = lng - 360 WHERE lng > 0")


def rows(con, west: float | None = None, east: float | None = None):
    where = "" if west is None else f"WHERE x >= {west - OVERLAP!r} AND x < {east + OVERLAP!r}"
    # 区画の行（0.02 度）の順なら、行の中の並びは問わない。結果が毎回同じになるよう、ID まで決めておく
    yield from fetch(con, f"SELECT lat, lng, id, name, category FROM places {where} ORDER BY lat, lng, id")


def fetch(con, sql: str):
    result = con.execute(sql)
    while batch := result.fetchmany(100_000):
        yield from batch


def build_parts(con, group: dict, countries: list[str], release: str, out: Path, max_bytes: int) -> list[dict]:
    """regions.json に書いた地方のまとまりごとに書き出す（表 places を読む）"""
    con.execute(f"""
        CREATE OR REPLACE TEMP VIEW tiled AS
        SELECT *, CAST(floor((round(lat * 1000000) + 90000000) / {STEP}) * {COLUMNS} + floor((round(lng * 1000000) + 180000000) / {STEP}) AS BIGINT) AS tile
        FROM places
    """)
    total = con.execute("SELECT count(*) FROM places").fetchone()[0]
    parts, far = areas.split([t for (t,) in con.execute("SELECT DISTINCT tile FROM tiled").fetchall()], group["parts"])
    con.execute("CREATE OR REPLACE TEMP TABLE chosen (tile BIGINT)")

    def choose(tiles: list[int]) -> None:
        con.execute("DELETE FROM chosen")
        con.execute("INSERT INTO chosen SELECT unnest(?::BIGINT[])", [tiles])

    # 遠い沖など、どの地方にも入らない施設は除く。多ければ座標か境目がおかしい
    choose(far)
    skipped = con.execute("SELECT count(*) FROM tiled SEMI JOIN chosen USING (tile)").fetchone()[0]
    if skipped > total * MAX_SKIPPED_RATIO:
        raise ValueError(f"どの地方にも入らない施設が多すぎます（{skipped} 件）")
    if skipped:
        print(f"どの地方からも遠い {skipped} 件を除きました", file=sys.stderr)
    entries = []
    for part in group["parts"]:
        choose(parts[part["id"]])
        name = f"{group['id']}-{part['id']}"
        path = out / f"{name}.fsqp"
        count = write_pack(fetch(con, "SELECT lat, lng, id, name, category FROM tiled SEMI JOIN chosen USING (tile) ORDER BY lat, lng, id"), release, path)
        inside = [c for c in countries if any(a.startswith(f"{c}-") for a in part["areas"])]
        entries.append(entry(path, name, inside, count, release, part=part["id"], areas=part["areas"]))
    if large := [f"{e['id']}（{e['size'] / 1_000_000:.0f}MB）" for e in entries if e["size"] > max_bytes]:
        raise ValueError(f"大きすぎるので、regions.json の分け方を見直してください: {'・'.join(large)}")
    return entries


def boundaries(con, parts: int) -> list[float]:
    """施設の数がほぼ同じになる分け目（両端は施設のある範囲。0.1度に丸める）"""
    fractions = [i / parts for i in range(1, parts)]
    cuts = [round(v, 1) for v in con.execute("SELECT quantile_cont(x, ?) FROM places", [fractions]).fetchone()[0]]
    low, high = con.execute("SELECT min(x), max(x) FROM places").fetchone()
    result = [math.floor(low), *cuts, math.floor(high) + 1]
    if sorted(set(result)) != result:
        raise ValueError("経度で分けられません（同じ経度に施設が集まりすぎています）")
    return result


def entry(path: Path, pack_id: str, countries: list[str], places: int, release: str, **extra) -> dict:
    with path.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    return {"id": pack_id, "countries": countries, **extra, "sha256": digest, "size": path.stat().st_size, "places": places, "release": release}


def build(con, group: dict, release: str, out: Path, max_bytes: int) -> list[dict]:
    """1つのまとまりを、必要なら分けて書き出す（表 places を読む）"""
    # 施設のない国は一覧に書かない（「データがある」と案内しないように）
    found = {c for (c,) in con.execute("SELECT DISTINCT country FROM places").fetchall()}
    countries = [c for c in group["countries"] if c in found]
    if "parts" in group:
        return build_parts(con, group, countries, release, out, max_bytes)
    whole = out / f"{group['id']}.fsqp"
    count = write_pack(rows(con), release, whole)
    size = whole.stat().st_size
    if size <= max_bytes:
        return [entry(whole, group["id"], countries, count, release)]
    whole.unlink()
    parts = math.ceil(size / max_bytes)
    while True:
        edges = boundaries(con, parts)
        names = PARTS.get(parts) or [f"{i + 1}" for i in range(parts)]
        entries = []
        for name, west, east in zip(names, edges, edges[1:]):
            path = out / f"{group['id']}-{name}.fsqp"
            count = write_pack(rows(con, west, east), release, path)
            label = name if parts in PARTS else f"{name}/{parts}"
            entries.append(entry(path, f"{group['id']}-{name}", countries, count, release, west=west, east=east, part=label))
        if all(e["size"] <= max_bytes for e in entries):
            return entries
        for e in entries:
            (out / f"{e['id']}.fsqp").unlink()
        parts += 1


def group_of(name: str, source: Path = GROUPS) -> dict:
    groups = {g["id"]: g for g in json.loads(source.read_text(encoding="utf-8"))["groups"]}
    if name not in groups:
        raise ValueError(f"regions.json に {name} がありません")
    return groups[name]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--parquet", required=True, help="Parquet のファイルか glob")
    parser.add_argument("--release", required=True, help="データの版（例: 2026-12-17）")
    parser.add_argument("--group", required=True, help="regions.json のまとまりの名前（例: us）")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--max-mb", type=float, default=MAX_MB)
    args = parser.parse_args(argv)

    import duckdb  # 使うときだけ読み込む

    args.out.mkdir(parents=True, exist_ok=True)
    group = group_of(args.group)
    # 大きい国の並べ替えは、メモリからあふれた分をディスクに置く
    with tempfile.TemporaryDirectory(dir=args.out) as work, duckdb.connect(str(Path(work) / "work.duckdb")) as con:
        load(con, args.parquet, group["countries"])
        entries = build(con, group, args.release, args.out, int(args.max_mb * 1_000_000))
    (args.out / f"entries-{group['id']}.json").write_text(json.dumps(entries, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    for e in entries:
        print(f"{e['id']}: {e['places']:,} 件・{e['size'] / 1_000_000:.1f}MB")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
