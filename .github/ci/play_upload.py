#!/usr/bin/env python3
"""AAB を Google Play のテスト用のトラックに上げて公開する（Google Play Developer API v3）。

使い方: PLAY_ACCESS_TOKEN=… play_upload.py --aab app.aab --version-name 0.1.15 [--notes notes.txt] [--track alpha]

変更は「編集」にまとめ、最後の確定（commit）で一度に反映する。途中で失敗したら編集を捨てるので、Play Console の中身は変わらない。
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

HOST = "https://androidpublisher.googleapis.com"
PACKAGE_NAME = "com.harugon.trode"
LANGUAGE = "ja-JP"
# リリースノートの上限（Play Console と同じ）
NOTES_LIMIT = 500
# まだ一度も公開していないアプリでは、下書きのリリースしか作れない
DRAFT_APP = "draft app"
# Play Console の「クローズド テスト - Alpha」。内部テストは internal
CLOSED_TEST = "alpha"


class PlayError(Exception):
    pass


def release_notes(text: str) -> str:
    """上限に収まるところまでを、行の切れ目で切って返す"""
    kept = ""
    for line in text.strip().splitlines():
        joined = f"{kept}\n{line}" if kept else line
        if len(joined) > NOTES_LIMIT:
            break
        kept = joined
    return kept


def release(version_code: int, version_name: str, status: str, notes: str) -> dict:
    result: dict = {"name": version_name, "versionCodes": [str(version_code)], "status": status}
    if notes:
        result["releaseNotes"] = [{"language": LANGUAGE, "text": notes}]
    return result


class Play:
    def __init__(self, token: str, host: str = HOST):
        self.token = token
        self.host = host

    def call(self, method: str, path: str, body: dict | None = None, file: Path | None = None) -> dict:
        prefix = "/upload" if file else ""
        url = f"{self.host}{prefix}/androidpublisher/v3/applications/{PACKAGE_NAME}/{path}"
        headers = {"Authorization": f"Bearer {self.token}"}
        stream = None
        data = None
        if file:
            stream = data = file.open("rb")
            headers |= {"Content-Type": "application/octet-stream", "Content-Length": str(file.stat().st_size)}
        elif body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        try:
            # 地域データの全部で数GBになるので、上げたあとの Google 側の処理も含めて長めに待つ
            with urllib.request.urlopen(urllib.request.Request(url, data, headers, method=method), timeout=900) as response:
                return json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as e:
            raise PlayError(message(e.code, e.read())) from None
        except OSError as e:
            raise PlayError(f"Google Play につながりません: {e}") from None
        finally:
            if stream:
                stream.close()

    def publish(self, aab: Path, track: str, version_name: str, notes: str) -> tuple[int, str]:
        """上げて公開し、版の番号と、公開した状態（completed か draft）を返す"""
        edit = self.call("POST", "edits", {})["id"]
        try:
            code = self.call("POST", f"edits/{edit}/bundles?uploadType=media", file=aab)["versionCode"]
            try:
                return code, self.commit(edit, track, release(code, version_name, "completed", notes))
            except PlayError as e:
                if DRAFT_APP not in str(e):
                    raise
                return code, self.commit(edit, track, release(code, version_name, "draft", notes))
        except PlayError:
            try:
                self.call("DELETE", f"edits/{edit}")
            except PlayError:
                pass  # 捨てられなくても、確定しなければ反映されない
            raise

    def commit(self, edit: str, track: str, new: dict) -> str:
        self.call("PUT", f"edits/{edit}/tracks/{track}", {"track": track, "releases": [new]})
        # 標準では、審査中の変更があると審査を取り消して出し直す。製品版の審査を止めないよう、審査中なら失敗にする
        self.call("POST", f"edits/{edit}:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
        return new["status"]


def message(status: int, body: bytes) -> str:
    try:
        text = json.loads(body)["error"]["message"]
    except (ValueError, KeyError, TypeError):
        text = body.decode(errors="replace")[:500]
    return f"Google Play が受け付けませんでした（{status}）: {text}"


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--aab", type=Path, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--notes", type=Path)
    parser.add_argument("--track", default=CLOSED_TEST)
    args = parser.parse_args(argv)
    token = os.environ.get("PLAY_ACCESS_TOKEN", "")
    if not token:
        print("::error::PLAY_ACCESS_TOKEN がありません", file=sys.stderr)
        return 2
    notes = release_notes(args.notes.read_text(encoding="utf-8")) if args.notes else ""
    try:
        code, status = Play(token).publish(args.aab, args.track, args.version_name, notes)
    except PlayError as e:
        print(f"::error::{e}", file=sys.stderr)
        return 1
    print(f"{args.version_name}（{code}）を {args.track} に上げました: {status}")
    if status == "draft":
        print("::warning::アプリがまだ下書きなので、下書きのリリースにしました。Play Console で公開してください")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
