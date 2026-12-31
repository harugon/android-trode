import json
import struct
import tempfile
import unittest
import zlib
from pathlib import Path
from unittest import mock

import areas
import build_regions
import merge_catalog

try:
    import duckdb
except ImportError:
    duckdb = None


def read(path: Path) -> list[tuple]:
    """アプリの FsqBundle と同じ読み方で、入っている施設を並べる"""
    b = path.read_bytes()
    count, categories = struct.unpack_from(">IH", b, 14)
    at, labels = 20, {0: None}
    for _ in range(categories):
        number, length = struct.unpack_from(">HH", b, at)
        labels[number] = b[at + 4:at + 4 + length].decode()
        at += 4 + length
    tiles, = struct.unpack_from(">I", b, at)
    index = [struct.unpack_from(">II", b, at + 4 + i * 8) for i in range(tiles)]
    assert index == sorted(index)
    body = at + 4 + tiles * 8
    found = []
    for i, (key, start) in enumerate(index):
        end = index[i + 1][1] if i + 1 < tiles else len(b) - body
        tile, p = zlib.decompress(b[body + start:body + end]), 0
        while p < len(tile):
            dy, dx, category, place_id, length = struct.unpack_from(">HHH12sH", tile, p)
            lat = (key // 20000 * 20000 + dy - 90_000_000) / 1e6
            lng = (key % 20000 * 20000 + dx - 180_000_000) / 1e6
            found.append((lat, lng, place_id.hex(), tile[p + 20:p + 20 + length].decode(), labels[category]))
            p += 20 + length
    assert len(found) == count
    return found


class WritePackTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.out = Path(work.name) / "jp.fsqp"

    def write(self, rows, **options):
        return build_regions.write_pack(rows, "2026-11-17", self.out, **options)

    def test_となり合う区画に分けて書く(self):
        rows = [(34.999999, 138.999999, "000102030405060708090a0b", "南店", "Retail"),
                (35.0, 139.0, "000102030405060708090a0c", "北店", None)]
        self.assertEqual(2, self.write(rows))
        b = self.out.read_bytes()
        self.assertEqual(b[:14], b"FSQ12026-11-17")
        self.assertEqual(struct.unpack_from(">IHHH6sI", b, 14), (2, 1, 1, 6, b"Retail", 2))
        self.assertEqual(struct.unpack_from(">I", b, 34)[0], 6249 * 20000 + 15949)
        self.assertEqual(rows, read(self.out))

    def test_ID_の形式が違う施設は除き_多すぎれば前のファイルを残して止める(self):
        good, bad = (1.0, 1.0, "0" * 24, "店", None), (2.0, 1.0, "other", "店", None)
        self.assertEqual(1, self.write([good, bad], max_skipped_ratio=0.5))
        before = self.out.read_bytes()
        with self.assertRaises(ValueError):
            self.write([good, bad])
        with self.assertRaises(ValueError):
            self.write([(2.0, 1.0, "0" * 24, "店", None), good])
        self.assertEqual(before, self.out.read_bytes())


@unittest.skipIf(duckdb is None, "duckdb がありません")
class BuildTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.dir = Path(work.name)
        self.con = duckdb.connect()
        self.addCleanup(self.con.close)
        # 西経120度・100度・75度の近くと、日付変更線の西に置く。閉店・ほかの国は除く
        self.con.execute(f"""
            COPY (
                SELECT 'US' AS country, NULL::VARCHAR AS date_closed, NULL::VARCHAR[] AS unresolved_flags,
                       lpad(lower(to_hex(i)), 24, '0') AS fsq_place_id, 'Shop ' || i AS name, 30 + (i % 1000) / 100.0 AS latitude,
                       [-120, -100, -75][i % 3 + 1] + (i % 701) / 1000.0 AS longitude, ['Retail > ' || i % 5] AS fsq_category_labels
                FROM range(30000) t(i)
                UNION ALL SELECT 'US', NULL, NULL, repeat('a', 24), 'Attu', 52.9, 173.2, NULL
                UNION ALL SELECT 'US', '2020-01-01', NULL, repeat('b', 24), 'Closed', 40, -75, NULL
                UNION ALL SELECT 'US', NULL, ['delete'], repeat('c', 24), 'Deleted', 40, -75, NULL
                UNION ALL SELECT 'CA', NULL, NULL, repeat('d', 24), 'Canada', 45, -75, NULL
            ) TO '{self.dir}/us.parquet' (FORMAT PARQUET)
        """)
        build_regions.load(self.con, f"{self.dir}/us.parquet", ["US", "VI"])

    def build(self, max_bytes):
        return build_regions.build(self.con, {"id": "us", "countries": ["US", "VI"]}, "2026-12-17", self.dir, max_bytes)

    def test_収まれば1つ(self):
        packs = self.build(10**9)
        self.assertEqual(["us"], [p["id"] for p in packs])
        self.assertEqual(["US"], packs[0]["countries"], "施設のない国は書かない")
        self.assertEqual(30001, packs[0]["places"])
        self.assertNotIn("west", packs[0])

    def test_大きければ経度で分け_すき間も取りこぼしもない(self):
        whole = self.build(10**9)[0]["size"]
        packs = self.build(int(whole * 0.45))
        self.assertEqual(["us-west", "us-central", "us-east"], [p["id"] for p in packs])
        self.assertEqual([packs[0]["east"], packs[1]["east"]], [packs[1]["west"], packs[2]["west"]])
        self.assertLessEqual(packs[0]["west"], 173.2 - 360)
        self.assertTrue(all(p["size"] <= whole * 0.45 for p in packs))
        found = [row for p in packs for row in read(self.dir / f"{p['id']}.fsqp")]
        self.assertEqual(30001, len({row[2] for row in found}))
        self.assertIn("Attu", [row[3] for row in read(self.dir / "us-west.fsqp")])
        self.assertFalse((self.dir / "us.fsqp").exists())

    def test_地方のまとまりを書いた国は_そのとおりに分ける(self):
        parts = json.loads(build_regions.GROUPS.read_text(encoding="utf-8"))["groups"][1]["parts"]
        # ポートランドの川の両岸と、州境のセントルイス（東はイリノイ）・メンフィス（南はミシシッピ）
        spots = {"1": (45.5152, -122.6784), "2": (45.6387, -122.6615), "3": (38.6270, -90.1994), "4": (35.1495, -90.0490),
                 "5": (25.7617, -80.1918), "6": (26.7153, -80.0534), "7": (38.8977, -77.0365), "8": (30.2672, -97.7431), "9": (40.0, -60.0)}
        self.con.execute("DELETE FROM places WHERE lng < 0")
        for i, (lat, lng) in spots.items():
            self.con.execute("INSERT INTO places VALUES (?, ?, ?, ?, NULL, 'US', ?)", [lat, lng, i * 24, i, lng])
        group = {"id": "us", "countries": ["US"], "parts": parts}
        with mock.patch.object(build_regions, "MAX_SKIPPED_RATIO", 0.5):
            packs = build_regions.build(self.con, group, "2026-12-17", self.dir, 10**9)
        self.assertEqual(["us-west", "us-midwest", "us-south", "us-southeast", "us-northeast"], [p["id"] for p in packs])
        self.assertEqual([p["areas"] for p in parts], [p["areas"] for p in packs])
        found = {p["part"]: {row[3] for row in read(self.dir / f"{p['id']}.fsqp")} for p in packs}
        self.assertEqual({"west": {"Attu", "1", "2"}, "midwest": {"3"}, "south": {"4", "8"}, "southeast": {"5", "6", "7"}, "northeast": {"7"}},
                         found, "境目の近く（ワシントンD.C.）は両側に入れ、沖の施設は除く")
        with self.assertRaisesRegex(ValueError, "多すぎます"):
            build_regions.build(self.con, group, "2026-12-17", self.dir, 10**9)
        self.con.execute("DELETE FROM places WHERE id = ?", ["9" * 24])
        with self.assertRaisesRegex(ValueError, "見直して"):
            build_regions.build(self.con, group, "2026-12-17", self.dir, 1)

    def test_地方のまとまりは_どの地方も1度だけ(self):
        with self.assertRaisesRegex(ValueError, "WA"):
            areas.split([], [{"id": "west", "areas": [a for a in areas.read_borders() if a != "US-WA"]}])

    def test_地方のまとまりには_その国だけを書く(self):
        spots = {"1": ("ID", -6.2088, 106.8456), "2": ("ID", -8.6705, 115.2126), "3": ("TL", -8.5569, 125.5603), "4": ("ID", -5.60, 106.56)}
        self.con.execute("DELETE FROM places")
        for i, (country, lat, lng) in spots.items():
            self.con.execute("INSERT INTO places VALUES (?, ?, ?, ?, NULL, ?, ?)", [lat, lng, i * 24, i, country, lng])
        java, others = build_regions.build(self.con, build_regions.group_of("id"), "2026-12-17", self.dir, 10**9)
        self.assertEqual([["ID"], ["ID", "TL"]], [java["countries"], others["countries"]])
        found = [{row[3] for row in read(self.dir / f"{p['id']}.fsqp")} for p in (java, others)]
        self.assertLessEqual({"1", "4"}, found[0], "沖のプラウスリブ（ジャカルタの島）も入れる")
        self.assertEqual({"2", "3"}, found[1] - {"4"})

    def test_3つで足りなければ番号で分ける(self):
        whole = self.build(10**9)[0]["size"]
        packs = self.build(int(whole * 0.25))
        self.assertGreater(len(packs), 3)
        self.assertEqual(f"1/{len(packs)}", packs[0]["part"])


class MergeTest(unittest.TestCase):
    def test_作り直したまとまりだけを入れ替える(self):
        groups = [{"id": "jp", "countries": ["JP"]}, {"id": "us", "countries": ["US"]}, {"id": "kr", "countries": ["KR"]}]
        old = [{"id": "kr", "countries": ["KR"], "tag": "old"}, {"id": "jp", "countries": ["JP"], "tag": "old"},
               {"id": "us-1", "countries": ["US"], "tag": "old"}]
        built = {"us": [{"id": "us-east", "countries": ["US"], "west": -90, "east": -60}, {"id": "us-west", "countries": ["US"], "west": -190, "east": -90}]}
        merged = merge_catalog.merge(old, built, "new", groups)
        self.assertEqual([("jp", "old"), ("us-west", "new"), ("us-east", "new"), ("kr", "old")], [(p["id"], p["tag"]) for p in merged])

    def test_同じ名前のまま地方を変えたら止める(self):
        groups = [{"id": "tr", "countries": ["TR"]}]
        old = [{"id": "tr-west", "countries": ["TR"], "west": 25, "east": 30.3}]
        new = {"id": "tr-west", "countries": ["TR"], "areas": ["TR-MR", "TR-EG"]}
        with self.assertRaises(SystemExit):
            merge_catalog.merge(old, {"tr": [new]}, "new", groups)
        with self.assertRaises(SystemExit):
            merge_catalog.merge([new], {"tr": [{**new, "areas": ["TR-MR"]}]}, "new", groups)
        self.assertEqual(1, len(merge_catalog.merge([new], {"tr": [{**new, "areas": ["TR-EG", "TR-MR"]}]}, "new", groups)))

    def test_まとまりの定義に_国の重なりがない(self):
        groups = json.loads(build_regions.GROUPS.read_text(encoding="utf-8"))["groups"]
        countries = [c for g in groups for c in g["countries"]]
        self.assertEqual(len(countries), len(set(countries)))
        self.assertEqual(len(groups), len({g["id"] for g in groups}))


if __name__ == "__main__":
    unittest.main()
