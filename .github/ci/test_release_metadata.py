#!/usr/bin/env python3
from __future__ import annotations

import contextlib
import io
import json
import re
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

    def test_next_version_code_is_build_hour_when_ahead(self):
        now = meta.VERSION_CODE_EPOCH + 17460 * 3600 + 3599
        self.assertEqual(17460, meta.next_version_code(17452, now))
        self.assertEqual(17460, meta.next_version_code(None, now))

    def test_next_version_code_follows_published_in_same_hour(self):
        now = meta.VERSION_CODE_EPOCH + 17451 * 3600
        first = meta.next_version_code(17450, now)
        second = meta.next_version_code(first, now + 600)
        third = meta.next_version_code(second, now + 1200)
        self.assertEqual([17451, 17452, 17453], [first, second, third])
        # 先に進んだ番号に時刻が追いつくまでは、1つずつ増やす
        self.assertEqual(17454, meta.next_version_code(third, now + 3600))

    def test_next_version_code_is_above_both_channels(self):
        with tempfile.TemporaryDirectory() as tmp:
            github, store, empty = (Path(tmp) / name for name in ("github", "store", "empty"))
            github.write_text('{"versionCode": 90000000}', encoding="utf-8")
            store.write_text("versionCode: 90000005", encoding="utf-8")
            empty.write_text("", encoding="utf-8")
            for paths, expected in (((github, store), "90000006"), ((github, empty), "90000001")):
                out = io.StringIO()
                with contextlib.redirect_stdout(out):
                    self.assertEqual(0, meta.main(["next-version", "--published", *map(str, paths)]))
                self.assertEqual(expected, out.getvalue().strip())

    def test_epoch_matches_gradle(self):
        gradle = (Path(__file__).resolve().parents[2] / "app/build.gradle.kts").read_text(encoding="utf-8")
        m = re.search(r"currentTimeMillis\(\) / 1000 - ([\d_]+)L\) / 3600", gradle)
        self.assertIsNotNone(m)
        self.assertEqual(meta.VERSION_CODE_EPOCH, int(m.group(1)))

    def check_version(self, code: int, published: str | None) -> int:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "published.json"
            if published is not None:
                path.write_text(published, encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                return meta.main(["check-version", "--version-code", str(code), "--published", str(path)])

    def test_check_version_requires_greater_code(self):
        published = json.dumps({"versionCode": 17452})
        self.assertEqual(0, self.check_version(17453, published))
        self.assertEqual(1, self.check_version(17452, published))
        self.assertEqual(1, self.check_version(17451, published))
        self.assertEqual(0, self.check_version(1, ""))

    def test_check_version_fails_when_published_is_unreadable(self):
        self.assertEqual(1, self.check_version(17453, None))
        self.assertEqual(1, self.check_version(17453, "{}"))
        self.assertEqual(1, self.check_version(17453, "<html>"))


if __name__ == "__main__":
    unittest.main()
