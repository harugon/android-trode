import contextlib
import io
import os
import sys
import unittest
from unittest.mock import patch

import fetch_places


class TokenTest(unittest.TestCase):
    def run_cli(self, token, error):
        stderr = io.StringIO()
        stdout = io.StringIO()
        with (
            patch.dict(os.environ, {"FSQ_ACCESS_TOKEN": token}),
            patch.object(sys, "argv", ["fetch_places.py", "jp.parquet"]),
            patch.object(fetch_places, "fetch", side_effect=error) as fetch,
            contextlib.redirect_stderr(stderr),
            contextlib.redirect_stdout(stdout),
        ):
            status = fetch_places.main()
            self.assertNotIn("FSQ_ACCESS_TOKEN", os.environ)
        return status, fetch, stdout.getvalue(), stderr.getvalue()

    def test_missing_token_stops_before_fetch(self):
        status, fetch, stdout, stderr = self.run_cli("", None)
        self.assertEqual(status, 1)
        fetch.assert_not_called()
        self.assertEqual(stdout, "")
        self.assertIn("FSQ_ACCESS_TOKEN", stderr)

    def test_error_cannot_log_credentials(self):
        status, fetch, stdout, stderr = self.run_cli("example-only", RuntimeError("example-only temporary-url"))
        self.assertEqual(status, 1)
        fetch.assert_called_once()
        self.assertEqual(stdout, "")
        self.assertNotIn("example-only", stderr)
        self.assertNotIn("temporary-url", stderr)
