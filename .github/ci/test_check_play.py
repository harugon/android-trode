#!/usr/bin/env python3
from __future__ import annotations

import tempfile
import unittest
import zipfile
from pathlib import Path

import check_play


class CheckPlayTest(unittest.TestCase):
    def check(self, entries: dict[str, bytes], regions: list[dict] | None = None) -> list[str]:
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "app.aab"
            with zipfile.ZipFile(path, "w") as z:
                for name, data in entries.items():
                    z.writestr(name, data)
            return check_play.problems(path, regions)

    def test_clean_bundle_passes(self):
        self.assertEqual([], self.check({
            check_play.MANIFEST: b"android.permission.INTERNET",
            "base/dex/classes.dex": b"Lcom/harugon/trode/update/AppUpdates;",
        }))

    def test_updater_permission_and_class_are_found(self):
        found = self.check({
            check_play.MANIFEST: b"android.permission.REQUEST_INSTALL_PACKAGES",
            "base/dex/classes.dex": b"",
            "base/dex/classes2.dex": b"Lcom/harugon/updater/Updater;",
        })
        self.assertEqual(2, len(found))

    def test_missing_or_different_region_is_found(self):
        entries = {
            check_play.MANIFEST: b"", "base/dex/classes.dex": b"",
            "region_jp/assets/regions/jp.fsqp": b"12345", "region_us_west/assets/regions/us-west.fsqp": b"123",
        }
        self.assertEqual([], self.check(entries, [{"id": "jp", "size": 5}, {"id": "us-west", "size": 3}]))
        self.assertEqual(2, len(self.check(entries, [{"id": "jp", "size": 6}, {"id": "kr", "size": 3}])))

    def test_apk_or_broken_file_is_rejected(self):
        self.assertTrue(self.check({"AndroidManifest.xml": b"", "classes.dex": b""}))
        with tempfile.TemporaryDirectory() as d:
            broken = Path(d) / "app.aab"
            broken.write_bytes(b"x")
            self.assertTrue(check_play.problems(broken))


if __name__ == "__main__":
    unittest.main()
