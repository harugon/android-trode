"""Trode の Webhook を受け取るサンプルサーバー（Python 標準ライブラリだけで動く）

サンプルコード（参考実装）。アプリの一部ではなく、本番での運用は想定していない（server/README.md）。

使い方:
    TRODE_WEBHOOK_SECRET=<アプリと同じシークレット> python3 receiver.py --port 8787

アプリの「送信先URL」に http://<このPCのIP>:8787/webhook を設定する。
受け取ったデータは data/<installationId>/ に保存される（places.json・status.json・days/YYYY-MM-DD.json）。

これは手元での確認用。インターネットに公開するときは HTTPS の後ろ（リバースプロキシや
Cloudflare Tunnel など）に置き、シークレットを必ず設定すること。
"""

import argparse
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import trode_store

MAX_BODY_BYTES = 20 * 1024 * 1024

# この受信サーバーが読める本文の形式のバージョン（docs/webhook.md の formatVersion）
SUPPORTED_FORMAT_VERSION = 1


def format_version_status(payload: dict) -> int | None:
    """formatVersion を確かめる。保存してよければ None、そうでなければ返す HTTP ステータス

    - 欠けている・整数でない: 400（壊れた本文）
    - 知らない版（アプリの更新で形式が変わった）: 202 で受け流し、保存しない。
      2xx を返すのは、アプリが失敗とみなして同じ本文を送り続けないようにするため
    """
    version = payload.get("formatVersion")
    if isinstance(version, bool) or not isinstance(version, int):
        return 400
    if version != SUPPORTED_FORMAT_VERSION:
        return 202
    return None


class WebhookHandler(BaseHTTPRequestHandler):
    secret: str = ""

    def do_POST(self):
        if self.path.rstrip("/") != "/webhook":
            return self._reply(404, {"error": "not found"})

        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_BODY_BYTES:
            return self._reply(413, {"error": "body too large or empty"})
        body = self.rfile.read(length)

        if self.secret and not trode_store.verify_signature(
            self.secret,
            self.headers.get("X-Trode-Timestamp"),
            body,
            self.headers.get("X-Trode-Signature"),
        ):
            return self._reply(401, {"error": "invalid signature"})

        try:
            payload = json.loads(body)
        except json.JSONDecodeError:
            return self._reply(400, {"error": "invalid json"})

        if not isinstance(payload, dict):
            return self._reply(400, {"error": "invalid payload"})
        event = payload.get("event")
        version_status = format_version_status(payload)
        if version_status == 400:
            return self._reply(400, {"error": "missing or invalid formatVersion"})
        if version_status == 202:
            self.log_message(
                "知らない formatVersion %r のため保存しません（event=%s）。受信サーバーを更新してください",
                payload.get("formatVersion"), event,
            )
            return self._reply(202, {"ok": True, "ignored": event, "formatVersion": payload.get("formatVersion")})

        if event == "ping":
            self.log_message("ping を受信しました (%s)", payload.get("deliveryId"))
            return self._reply(200, {"ok": True})
        try:
            if event == "timeline.day":
                date = trode_store.save_day(payload)
                summary = payload["data"].get("summary", {})
                self.log_message(
                    "%s を保存しました（滞在 %s 件・移動 %s 件・確定=%s）",
                    date, summary.get("visits"), summary.get("trips"), payload["data"].get("isFinal"),
                )
                return self._reply(200, {"ok": True, "date": date})
            if event == "status":
                state = trode_store.save_status(payload)
                self.log_message("状態を保存しました（%s）", state)
                return self._reply(200, {"ok": True})
            if event == "places.snapshot":
                count = trode_store.save_places(payload)
                self.log_message("場所の一覧を保存しました（%s 件）", count)
                return self._reply(200, {"ok": True, "places": count})
        except (KeyError, TypeError, ValueError) as e:
            return self._reply(400, {"error": str(e)})

        # 知らないイベントも 2xx で受け流す（アプリ側の再送ループを避ける）
        return self._reply(202, {"ok": True, "ignored": event})

    def _reply(self, code: int, obj: dict):
        data = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def main():
    parser = argparse.ArgumentParser(description="Trode Webhook receiver")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8787)
    args = parser.parse_args()

    WebhookHandler.secret = os.environ.get("TRODE_WEBHOOK_SECRET", "")
    if not WebhookHandler.secret:
        print("警告: TRODE_WEBHOOK_SECRET が未設定のため、署名を検証しません", file=sys.stderr)

    print(f"http://{args.host}:{args.port}/webhook で待ち受けます（保存先: {trode_store.data_dir()}）")
    ThreadingHTTPServer((args.host, args.port), WebhookHandler).serve_forever()


if __name__ == "__main__":
    main()
