import sqlite3
import struct
import tempfile
import unittest
import zlib
from contextlib import closing
from pathlib import Path

from pack_apk import pack


class PackTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.db = Path(work.name) / "small.sqlite"
        self.out = Path(work.name) / "jp.fsqp"
        with closing(sqlite3.connect(self.db)) as db:
            db.executescript("""
                CREATE TABLE meta (key, value);
                INSERT INTO meta VALUES ('country','JP'), ('release','2026-11-17'),
                    ('row_count','2'), ('schema_version','1');
                CREATE TABLE categories (id, label);
                INSERT INTO categories VALUES (2,'Retail');
                CREATE TABLE points (lat,lng,category_id,id,name,seq);
                INSERT INTO points VALUES (34.999999,138.999999,2,x'000102030405060708090a0b','南店',1),
                    (35.0,139.0,2,x'000102030405060708090a0c','北店',1);
            """)

    def test_adjacent_tiles(self):
        pack(self.db, self.out)
        b = self.out.read_bytes()
        self.assertEqual(b[:14], b"FSQ12026-11-17")
        self.assertEqual(struct.unpack_from(">IHHH6sI", b, 14), (2, 1, 2, 6, b"Retail", 2))
        k1, start, k2, offset = struct.unpack_from(">IIII", b, 34)
        self.assertEqual((k1, start, k2), (6249 * 20000 + 15949, 0, 6250 * 20000 + 15950))
        first = zlib.decompress(b[50:50 + offset])
        self.assertEqual(struct.unpack_from(">HHH12sH", first), (19999, 19999, 2, bytes(range(12)), 6))
        self.assertEqual(first[20:].decode(), "南店")
        last = zlib.decompress(b[50 + offset:])
        self.assertEqual(struct.unpack_from(">HH", last), (0, 0))
        self.assertEqual(last[20:].decode(), "北店")

    def test_skips_unknown_id_format(self):
        with closing(sqlite3.connect(self.db)) as db:
            db.execute("UPDATE points SET id='other' WHERE name='北店'")
            db.commit()
        self.assertEqual(pack(self.db, self.out, max_skipped_ratio=0.5), 1)
        b = self.out.read_bytes()
        self.assertEqual(struct.unpack_from(">I", b, 14), (1,))
        self.assertEqual(struct.unpack_from(">I", b, 30), (1,))
        self.assertEqual(zlib.decompress(b[42:])[20:].decode(), "南店")

    def test_too_many_unknown_ids_keeps_previous_file(self):
        self.out.write_bytes(b"previous")
        with closing(sqlite3.connect(self.db)) as db:
            db.execute("UPDATE points SET id='other'")
            db.commit()
        with self.assertRaises(ValueError):
            pack(self.db, self.out)
        self.assertEqual(self.out.read_bytes(), b"previous")
