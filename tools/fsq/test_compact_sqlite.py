import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

from build_jp_sqlite import DDL, INDEX
from compact_sqlite import compact


class CompactTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.source = Path(work.name) / "full.sqlite"
        self.output = Path(work.name) / "compact.sqlite"
        self.rows = [
            ("abcdef1234567890abcdef12", "東京駅", 35.68, 139.76, "Travel > Rail Station"),
            ("000000000000000000000000", "駅構内", 35.68, 139.76, None),
            ("ABCD12345678901234567890", "隣の駅", 35.69, 139.77, "Travel > Rail Station"),
            ("other", "範囲外", 36.0, 139.76, None),
        ]
        with closing(sqlite3.connect(self.source)) as db:
            db.executescript(DDL + INDEX)
            db.executemany("INSERT INTO places(fsq_place_id, name, lat, lng, category) VALUES (?,?,?,?,?)", self.rows)
            db.executemany("INSERT INTO meta VALUES (?,?)", [("schema_version", "1"), ("row_count", "4")])
            db.commit()

    def test_search(self):
        compact(self.source, self.output)
        with closing(sqlite3.connect(self.output)) as db:
            self.assertEqual(dict(db.execute("SELECT * FROM meta")), {"schema_version": "1", "row_count": "4"})
            self.assertEqual(db.execute("SELECT count(*) FROM categories").fetchone(), (1,))
            # Android の rawQuery と同じく、緯度経度は文字列で渡す。
            rows = db.execute(
                "SELECT fsq_place_id, name, lat, lng, category FROM places "
                "WHERE lat BETWEEN ? AND ? AND lng BETWEEN ? AND ? LIMIT 300",
                ("35.67", "35.70", "139.75", "139.78"),
            ).fetchall()
            self.assertEqual(rows, self.rows[:3])

    def test_rejects_same_path(self):
        with self.assertRaises(ValueError):
            compact(self.source, self.source)

    def test_count_mismatch_keeps_previous_file(self):
        self.output.write_bytes(b"previous")
        with closing(sqlite3.connect(self.source)) as db:
            db.execute("UPDATE meta SET value='5' WHERE key='row_count'")
            db.commit()
        with self.assertRaises(ValueError):
            compact(self.source, self.output)
        self.assertEqual(self.output.read_bytes(), b"previous")
