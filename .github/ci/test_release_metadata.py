#!/usr/bin/env python3
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import release_metadata as meta


class ReleaseMetadataTest(unittest.TestCase):
    def test_badging_reads_package_and_sdk(self):
        text = (
            "package: name='com.harugon.trode' versionCode='42' versionName='0.1.3'\n"
            "minSdkVersion:'35'\n"
            "targetSdkVersion:'36'\n"
        )
        parsed = meta.parse_badging(text)
        self.assertEqual("com.harugon.trode", parsed["packageName"])
        self.assertEqual(42, parsed["versionCode"])
        self.assertEqual("0.1.3", parsed["versionName"])
        self.assertEqual(35, parsed["minSdk"])
        self.assertEqual(36, parsed["targetSdk"])

    def test_signer_must_be_one_certificate(self):
        digest = "ab" * 32
        text = f"V2 Signer: certificate SHA-256 digest: {digest}\nV3 Signer: certificate SHA-256 digest: {digest}\n"
        self.assertEqual(digest, meta.parse_signer_sha256(text))
        with self.assertRaises(meta.MetadataError):
            meta.parse_signer_sha256("V2 Signer: certificate SHA-256 digest: " + ("cd" * 32) + "\nV3 Signer: certificate SHA-256 digest: " + ("ef" * 32) + "\n")

    def test_update_json_matches_platform_fields(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "Trode-0.1.3.apk"
            apk.write_bytes(b"PK\x03\x04payload")
            data = meta.build_metadata(
                apk=apk,
                badging={
                    "packageName": "com.harugon.trode",
                    "versionCode": 42,
                    "versionName": "0.1.3",
                    "minSdk": 35,
                    "targetSdk": 36,
                },
                signer="ab" * 32,
                app_id="trode",
                package_name="com.harugon.trode",
                tag="v0.1.3",
                channel="stable",
                notes="notes",
                commit="abc",
                published_at="2026-12-28T00:00:00Z",
            )
        self.assertEqual(1, data["schemaVersion"])
        self.assertEqual("trode", data["appId"])
        self.assertEqual("com.harugon.trode", data["packageName"])
        self.assertEqual(42, data["versionCode"])
        self.assertEqual("Trode-0.1.3.apk", data["assetName"])
        self.assertEqual(11, data["sizeBytes"])
        self.assertEqual(64, len(data["sha256"]))
        self.assertEqual("ab" * 32, data["signingCertificateSha256"])

    def test_tag_must_match_version_name(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "Trode-0.1.3.apk"
            apk.write_bytes(b"PK")
            with self.assertRaises(meta.MetadataError):
                meta.build_metadata(
                    apk=apk,
                    badging={
                        "packageName": "com.harugon.trode",
                        "versionCode": 1,
                        "versionName": "0.1.3",
                        "minSdk": 35,
                        "targetSdk": 36,
                    },
                    signer="ab" * 32,
                    app_id="trode",
                    package_name="com.harugon.trode",
                    tag="v0.1.4",
                    channel="stable",
                    notes="",
                    commit=None,
                )

    def test_published_version_code_from_update_json(self):
        self.assertEqual(12, meta.published_version_code(json.dumps({"versionCode": 12})))
        self.assertEqual(9, meta.published_version_code("versionCode: 9"))
        self.assertIsNone(meta.published_version_code(""))


if __name__ == "__main__":
    unittest.main()
