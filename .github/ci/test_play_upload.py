#!/usr/bin/env python3
from __future__ import annotations

import json
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import play_upload

APP = f"/androidpublisher/v3/applications/{play_upload.PACKAGE_NAME}/edits"


class FakePlay(BaseHTTPRequestHandler):
    """決めた失敗だけを返す、手元の Google Play"""

    def reply(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        self.server.requests.append((self.command, self.path, body, self.headers.get("Authorization")))
        for step, text in self.server.errors:
            if step in self.path and (text != play_upload.DRAFT_APP or b"completed" in self.last_track()):
                return self.send(400, {"error": {"message": f"Only releases with status draft may be created on {text}"}})
        self.send(200, {"id": "e1", "versionCode": 42})

    do_POST = do_PUT = do_DELETE = reply

    def last_track(self) -> bytes:
        return next((r[2] for r in reversed(self.server.requests) if "/tracks/" in r[1]), b"")

    def send(self, status: int, body: dict):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


class PlayUploadTest(unittest.TestCase):
    def publish(self, *errors: tuple[str, str]):
        server = HTTPServer(("127.0.0.1", 0), FakePlay)
        server.requests, server.errors = [], errors
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.requests = server.requests
        with tempfile.TemporaryDirectory() as d:
            aab = Path(d) / "app.aab"
            aab.write_bytes(b"bundle")
            play = play_upload.Play("token", f"http://127.0.0.1:{server.server_port}")
            return play.publish(aab, play_upload.CLOSED_TEST, "0.1.15", "- 直した")

    def calls(self) -> list[tuple[str, str]]:
        return [(method, path) for method, path, _, _ in self.requests]

    def test_uploads_and_commits_once(self):
        self.assertEqual((42, "completed"), self.publish())
        self.assertEqual([
            ("POST", APP),
            ("POST", f"/upload{APP}/e1/bundles?uploadType=media"),
            ("PUT", f"{APP}/e1/tracks/alpha"),
            ("POST", f"{APP}/e1:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW"),
        ], self.calls())
        self.assertEqual(b"bundle", self.requests[1][2])
        self.assertEqual({"track": "alpha", "releases": [{
            "name": "0.1.15", "versionCodes": ["42"], "status": "completed",
            "releaseNotes": [{"language": "ja-JP", "text": "- 直した"}],
        }]}, json.loads(self.requests[2][2]))
        self.assertTrue(all(token == "Bearer token" for *_, token in self.requests))

    def test_draft_app_gets_a_draft_release_without_uploading_again(self):
        for step in ("/tracks/", ":commit"):
            with self.subTest(step):
                self.assertEqual((42, "draft"), self.publish((step, play_upload.DRAFT_APP)))
                self.assertEqual(1, sum("/bundles" in path for _, path in self.calls()))
                self.assertNotIn("DELETE", [method for method, _ in self.calls()])

    def test_other_failure_discards_the_edit(self):
        with self.assertRaisesRegex(play_upload.PlayError, "in review"):
            self.publish((":commit", "changes in review"))
        self.assertEqual(("DELETE", f"{APP}/e1"), self.calls()[-1])

    def test_notes_are_cut_at_a_line_within_the_limit(self):
        self.assertEqual("", play_upload.release_notes("\n"))
        self.assertEqual("- a\n- b", play_upload.release_notes("- a\n- b\n"))
        long = "\n".join(["- " + "あ" * 98] * 10)
        self.assertEqual("\n".join(["- " + "あ" * 98] * 4), play_upload.release_notes(long))

    def test_error_without_json_is_readable(self):
        self.assertIn("502", play_upload.message(502, b"<html>Bad Gateway"))


if __name__ == "__main__":
    unittest.main()
