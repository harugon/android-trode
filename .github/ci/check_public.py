#!/usr/bin/env python3
"""公開してはいけないものが Git に入っていないかを確かめる（CI で毎回動かす）。

見つけた値はログに出さず、場所と種類だけを出す（ログも公開されるため）。
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

FORBIDDEN_NAMES = re.compile(
    r"(^|/)(google-services\.json|local\.properties|\.env)$|\.(jks|keystore|p12|pfx|pem|key|apk|aab|sqlite|db)$"
)

PATTERNS = {
    "Google API キー": rb"AIza[0-9A-Za-z_-]{35}",
    "Firebase アプリ ID": rb"\b1:\d{10,}:android:[0-9a-f]{16,}",
    "GitHub トークン": rb"\b(gh[pousr]_[0-9A-Za-z]{30,}|github_pat_[0-9A-Za-z_]{40,})",
    "AWS アクセスキー": rb"\bAKIA[0-9A-Z]{16}\b",
    "Slack トークン": rb"\bxox[abprs]-[0-9A-Za-z-]{10,}",
    "Sentry の送信先": rb"https://[0-9a-f]{32}@[\w.-]+/\d+",
    "秘密鍵": rb"-----BEGIN [A-Z ]*PRIVATE KEY-----",
    "Mapbox の秘密のトークン": rb"\bsk\.eyJ[0-9A-Za-z_-]{20,}",
}


def main() -> int:
    files = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout.decode().split("\0")
    problems: list[str] = []
    for name in filter(None, files):
        if FORBIDDEN_NAMES.search(name):
            problems.append(f"{name}: 入れてはいけない種類のファイル")
        path = ROOT / name
        if not path.is_file():
            continue
        data = path.read_bytes()
        for label, pattern in PATTERNS.items():
            for m in re.finditer(pattern, data):
                line = data.count(b"\n", 0, m.start()) + 1
                problems.append(f"{name}:{line}: {label}らしい文字列")
    for p in problems:
        print(f"::error::{p}")
    print(f"{len(files) - 1} 個のファイルを確かめ、問題は {len(problems)} 件でした")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
