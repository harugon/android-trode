#!/usr/bin/env python3
"""build_jp_sqlite.py の出力から、Trode の近くの施設の検索に使う5列だけを残す。"""

import argparse
import re
import sqlite3
import tempfile
from contextlib import closing
from pathlib import Path


def pack_id(value: str):
    # 24桁の小文字の16進数だけを12バイトにする。ほかの形式はそのまま返す。
    return bytes.fromhex(value) if re.fullmatch("[0-9a-f]{24}", value) else value


def compact(source: Path, output: Path) -> None:
    if source.resolve() == output.resolve():
        raise ValueError("出力先は元の SQLite と別のファイルを指定してください")

    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        target = Path(tmp) / "compact.sqlite"
        with closing(sqlite3.connect(target, uri=True)) as db:
            db.execute("ATTACH DATABASE ? AS src", (source.resolve().as_uri() + "?mode=ro",))
            meta = dict(db.execute("SELECT key, value FROM src.meta"))
            if meta.get("schema_version") != "1":
                raise ValueError("build_jp_sqlite.py の schema_version=1 が必要です")
            db.create_function("pack_id", 1, pack_id)
            # 緯度・経度の順に本体を格納し、同じ座標に複数あるときは元の索引と同じ行順を保つ。
            # 分類名は辞書にまとめ、アプリが読むときにビューで元の ID と分類名に戻す。
            db.executescript("""
                CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
                INSERT INTO meta SELECT key, value FROM src.meta;
                CREATE TABLE categories (id INTEGER PRIMARY KEY, label TEXT UNIQUE NOT NULL);
                INSERT INTO categories(label)
                    SELECT DISTINCT category FROM src.places WHERE category IS NOT NULL ORDER BY category;
                CREATE TABLE points (
                    lat REAL NOT NULL, lng REAL NOT NULL, seq INTEGER NOT NULL,
                    id BLOB NOT NULL, name TEXT NOT NULL, category_id INTEGER,
                    PRIMARY KEY (lat, lng, seq)
                ) WITHOUT ROWID;
                INSERT INTO points
                    SELECT p.lat, p.lng, row_number() OVER (PARTITION BY p.lat, p.lng ORDER BY p.rowid),
                           pack_id(p.fsq_place_id), p.name, c.id
                    FROM src.places AS p LEFT JOIN categories AS c ON c.label = p.category
                    ORDER BY p.lat, p.lng, p.rowid;
                CREATE VIEW places AS
                    SELECT CASE WHEN typeof(p.id) = 'blob' THEN lower(hex(p.id)) ELSE p.id END AS fsq_place_id,
                           p.name, p.lat, p.lng, c.label AS category
                    FROM points AS p LEFT JOIN categories AS c ON c.id = p.category_id;
            """)
            count = db.execute("SELECT count(*) FROM points").fetchone()[0]
            if str(count) != meta["row_count"]:
                raise ValueError("施設の件数が meta.row_count と一致しません")
            db.execute("ANALYZE main")
            db.execute("VACUUM main")
        target.replace(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--out", type=Path, default=Path("fsq_places_jp_compact.sqlite"))
    args = parser.parse_args()
    compact(args.source, args.out)
    print(f"{args.out}: {args.out.stat().st_size:,} bytes")
