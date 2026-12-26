#!/usr/bin/env python3
"""FSQ OS Places の Parquet から、Trode に取り込む日本の分の SQLite（fsq_places_jp.sqlite）を作る

使い方（README.md を参照）:
    pip install duckdb
    python3 build_jp_sqlite.py --parquet 'places/*.parquet' --release 2026-12-01 --out fsq_places_jp.sqlite

- country が JP で、閉店日（date_closed）がなく、unresolved_flags に closed・delete・doesnt_exist・duplicate がない施設だけを残す
- 列は施設名の検索に使うものだけ（app の FsqOsPlaces と同じ形。変えるときは SCHEMA_VERSION と両方を直す）
"""

import argparse
import datetime
import os
import sqlite3
import sys

SCHEMA_VERSION = "1"
EXCLUDED_FLAGS = ["closed", "delete", "doesnt_exist", "duplicate"]

DDL = """
CREATE TABLE places (
    fsq_place_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    category TEXT,
    address TEXT,
    locality TEXT,
    tel TEXT,
    website TEXT,
    date_refreshed TEXT
);
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
"""

INDEX = "CREATE INDEX places_lat_lng ON places (lat, lng);"

QUERY = """
SELECT
    fsq_place_id,
    trim(name) AS name,
    CAST(latitude AS DOUBLE) AS latitude,
    CAST(longitude AS DOUBLE) AS longitude,
    fsq_category_labels[1] AS category,
    address,
    locality,
    tel,
    website,
    CAST(date_refreshed AS VARCHAR) AS date_refreshed
FROM read_parquet(?, union_by_name = true)
WHERE country = ?
  AND coalesce(CAST(date_closed AS VARCHAR), '') = ''
  AND latitude IS NOT NULL AND longitude IS NOT NULL
  AND fsq_place_id IS NOT NULL
  AND coalesce(trim(name), '') <> ''
  AND NOT list_has_any(coalesce(unresolved_flags, []::VARCHAR[]), ?::VARCHAR[])
"""


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--parquet", required=True, help="Parquet のファイルか glob（例: 'places/*.parquet'）")
    parser.add_argument("--out", default="fsq_places_jp.sqlite", help="作る SQLite のパス")
    parser.add_argument("--release", required=True, help="データのリリース（例: 2026-12-01）。アプリの設定に表示する")
    parser.add_argument("--country", default="JP", help="残す国のコード（既定は JP）")
    args = parser.parse_args()

    import duckdb  # 使うときだけ読み込む（--help は duckdb なしで出せる）

    temp = args.out + ".building"
    if os.path.exists(temp):
        os.remove(temp)

    con = duckdb.connect()
    result = con.execute(QUERY, [args.parquet, args.country, EXCLUDED_FLAGS])

    out = sqlite3.connect(temp)
    out.executescript(DDL)
    rows = 0
    while True:
        batch = result.fetchmany(50_000)
        if not batch:
            break
        out.executemany("INSERT OR IGNORE INTO places VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", batch)
        rows += len(batch)
        print(f"{rows} 件…", file=sys.stderr)
    out.execute(INDEX)
    count = out.execute("SELECT COUNT(*) FROM places").fetchone()[0]
    built_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    out.executemany(
        "INSERT INTO meta VALUES (?, ?)",
        [
            ("schema_version", SCHEMA_VERSION),
            ("release", args.release),
            ("built_at", built_at),
            ("row_count", str(count)),
            ("country", args.country),
            ("attribution", "Foursquare OS Places (Apache-2.0)"),
        ],
    )
    out.commit()
    out.execute("ANALYZE")
    out.execute("VACUUM")
    out.close()
    os.replace(temp, args.out)
    print(f"{args.out}: {count} 件（{args.release}）", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
