#!/usr/bin/env python3
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import distribute_meta as meta


class DistributeMetaTest(unittest.TestCase):
    def test_version_increases_with_run_number(self):
        self.assertEqual("0.1.1", meta.version_name(1))
        self.assertEqual("v0.1.12", meta.tag_name(12))
        self.assertEqual("Trode-0.1.12.apk", meta.asset_name(12))
        self.assertLess(meta.parse_run("2"), meta.parse_run("10"))

    def test_run_number_must_be_positive(self):
        for value in ("", "0", "-1", "1.2", "v1"):
            with self.assertRaises(meta.MetaError):
                meta.parse_run(value)

    def test_firebase_app_id_selects_trode_package(self):
        payload = {
            "client": [
                {
                    "client_info": {
                        "mobilesdk_app_id": "1:1:android:other",
                        "android_client_info": {"package_name": "com.example.other"},
                    }
                },
                {
                    "client_info": {
                        "mobilesdk_app_id": "1:1:android:trode",
                        "android_client_info": {"package_name": "com.harugon.trode"},
                    }
                },
            ]
        }
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "google-services.json"
            path.write_text(json.dumps(payload), encoding="utf-8")
            self.assertEqual("1:1:android:trode", meta.firebase_app_id(path))

    def test_apk_must_look_like_a_zip(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "app.apk"
            path.write_bytes(b"PK\x03\x04rest")
            meta.check_apk(path)
            path.write_bytes(b"not-an-apk")
            with self.assertRaises(meta.MetaError):
                meta.check_apk(path)


if __name__ == "__main__":
    unittest.main()
