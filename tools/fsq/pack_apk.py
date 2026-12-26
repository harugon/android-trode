"""軽量版 SQLite を APK から直接検索できる地域別の圧縮ファイルにする（Python 3 標準ライブラリ）。"""
import argparse
import datetime
import shutil
import sqlite3
import struct
import sys
import tempfile
import zlib
from collections import defaultdict
from contextlib import closing
from pathlib import Path


# 0.02 度ごとにまとめ、区画内の位置だけを緯度・経度それぞれ2バイトで保存。
STEP = 20_000
COLUMNS = 20_000
RECORD = struct.Struct(">HHH12sH")
# ID が24桁の小文字の16進数でない施設は収められないので除く。これを超える割合なら形式が変わったとみなして止める。
MAX_SKIPPED_RATIO = 0.01


def pack(source: Path, output: Path, max_skipped_ratio: float = MAX_SKIPPED_RATIO) -> int:
    """書き出した施設数を返す。ID の形式が違う施設は除き、除いた数を標準エラーに出す。"""
    if source.resolve() == output.resolve():
        raise ValueError("出力は入力と別のパスにしてください")
    output.parent.mkdir(parents=True, exist_ok=True)
    with (closing(sqlite3.connect(source.resolve().as_uri() + "?mode=ro", uri=True)) as db,
          tempfile.TemporaryDirectory(dir=output.parent) as work):
        meta = dict(db.execute("SELECT key, value FROM meta"))
        if meta["country"] != "JP" or meta["schema_version"] != "1":
            raise ValueError("日本版の軽量 SQLite が必要です")
        release = datetime.date.fromisoformat(meta["release"]).isoformat().encode()
        categories = dict(db.execute("SELECT id, label FROM categories"))
        blocks = Path(work) / "blocks"
        index = bytearray()
        count = 0
        skipped = 0
        with blocks.open("wb") as body:
            def flush():
                for key, data in sorted(tiles.items()):
                    index.extend(struct.pack(">II", key, body.tell()))
                    body.write(zlib.compress(data, 6))
                tiles.clear()

            tiles = defaultdict(bytearray)
            last = None
            # 緯度順のため、1行分の区画だけをメモリに置けばよい。
            for lat, lon, category, place_id, name in db.execute(
                "SELECT lat, lng, category_id, id, name FROM points ORDER BY lat, lng, seq"
            ):
                if not isinstance(place_id, bytes) or len(place_id) != 12:
                    skipped += 1
                    continue
                if category is not None and category not in categories:
                    raise ValueError("分類表にない ID です")
                y, dy = divmod(round(lat * 1_000_000) + 90_000_000, STEP)
                x, dx = divmod(round(lon * 1_000_000) + 180_000_000, STEP)
                if y != last:
                    flush()
                    last = y
                label = name.encode()
                tile = tiles[y * COLUMNS + x]
                tile.extend(RECORD.pack(dy, dx, category or 0, place_id, len(label)))
                tile.extend(label)
                count += 1
            flush()
        if not count or count + skipped != int(meta["row_count"]):
            raise ValueError("施設数が一致しません")
        if skipped > (count + skipped) * max_skipped_ratio:
            raise ValueError(f"ID の形式が違う施設が多すぎます（{skipped} 件）")
        if skipped:
            print(f"ID の形式が違う {skipped} 件を除きました", file=sys.stderr)
        packed = Path(work) / "jp.fsqp"
        with packed.open("wb") as f, blocks.open("rb") as body:
            f.write(b"FSQ1" + release + struct.pack(">IH", count, len(categories)))
            for key, value in sorted(categories.items()):
                label = value.encode()
                f.write(struct.pack(">HH", key, len(label)) + label)
            f.write(struct.pack(">I", len(index) // 8))
            f.write(index)
            shutil.copyfileobj(body, f)
        packed.replace(output)
    return count


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    pack(args.source, args.out)
    print(f"{args.out}: {args.out.stat().st_size:,} bytes")
