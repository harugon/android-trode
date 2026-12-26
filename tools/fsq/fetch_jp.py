"""Places Portal の現在のスナップショットから日本分を保存し、版の日付だけを標準出力に書く。"""

import argparse
import datetime
import os
import sys
import tempfile
from pathlib import Path

FIELDS = (
    "country", "date_closed", "unresolved_flags", "fsq_place_id", "name",
    "latitude", "longitude", "fsq_category_labels", "address", "locality",
    "tel", "website", "date_refreshed",
)


def fetch_jp(token: str, output: Path) -> str:
    import pyarrow.parquet as pq
    from pyiceberg.catalog.rest import RestCatalog
    from pyiceberg.expressions import EqualTo

    catalog = RestCatalog(
        "places", uri="https://catalog.h3-hub.foursquare.com/iceberg",
        warehouse="places", token=token,
    )
    table = catalog.load_table("datasets.places_os")
    snapshot = table.current_snapshot()
    if snapshot is None:
        raise ValueError("no snapshot")
    release = datetime.datetime.fromtimestamp(snapshot.timestamp_ms / 1000, datetime.timezone.utc).date()
    scan = table.scan(
        snapshot_id=snapshot.snapshot_id,
        selected_fields=FIELDS,
        row_filter=EqualTo("country", "JP"),
    )
    # 途中で失敗した場合は完成済みのファイルを残す。全件をまとめてメモリに載せない。
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        target = Path(work) / "jp.parquet"
        with scan.to_arrow_batch_reader() as batches, pq.ParquetWriter(target, batches.schema, compression="zstd") as writer:
            count = 0
            for batch in batches:
                writer.write_batch(batch)
                count += batch.num_rows
        if count == 0:
            raise ValueError("empty JP data")
        target.replace(output)
    return release.isoformat()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    token = os.environ.pop("FSQ_ACCESS_TOKEN", "").strip()
    if not token:
        print("FSQ_ACCESS_TOKEN が未設定です", file=sys.stderr)
        return 1
    try:
        print(fetch_jp(token, args.output))
    except Exception as exc:
        # 認証情報や一時 URL を含む可能性があるため、例外の本文は Actions に出さない。
        print(f"FSQ 日本版を取得できませんでした（{type(exc).__name__}）", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
