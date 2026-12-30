import hashlib
import tempfile
import unittest
from pathlib import Path

import fetch_regions


class FetchRegionsTest(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.root = Path(self.work.name)
        (self.root / "server/tag").mkdir(parents=True)
        self.data = b"FSQ1 data"
        (self.root / "server/tag/us-west.fsqp").write_bytes(self.data)
        self.pack = {"id": "us-west", "tag": "tag", "size": len(self.data), "sha256": hashlib.sha256(self.data).hexdigest()}

    def tearDown(self):
        self.work.cleanup()

    def place(self, pack):
        return fetch_regions.place(pack, self.root / "out", (self.root / "server").as_uri(), attempts=2, wait=0)

    def test_確かめてから_パックのフォルダに置く(self):
        target = self.place(self.pack)
        self.assertEqual(self.root / "out/region_us_west/src/main/assets/regions/us-west.fsqp", target)
        self.assertEqual(self.data, target.read_bytes())
        (self.root / "server/tag/us-west.fsqp").unlink()
        self.assertEqual(target, self.place(self.pack), "もう置いてあれば取らない")

    def test_中身が違えば置かない(self):
        with self.assertRaises(ValueError):
            self.place({**self.pack, "sha256": "0" * 64})
        self.assertEqual([], [p for p in (self.root / "out").rglob("*") if p.is_file()])


if __name__ == "__main__":
    unittest.main()
