"""Trode の Webhook で受け取ったデータの保存と読み出し（receiver.py / mcp_server.py で共通）

サンプルコード（参考実装）。アプリの一部ではなく、本番での運用は想定していない（server/README.md）。

保存形式（受け取った "data" をそのまま置く。同じものが何度届いても上書きするだけでよい）:
    <データフォルダ>/<installationId>/places.json          最新の場所の一覧（places.snapshot）
    <データフォルダ>/<installationId>/status.json          最新の状態（status）
    <データフォルダ>/<installationId>/days/YYYY-MM-DD.json  日ごとのタイムライン（timeline.day）

場所の ID は端末の DB の連番なので、installationId ごとに分けて保存する。
"""

import hashlib
import hmac
import json
import os
import re
import time
import uuid
from pathlib import Path

# 署名のタイムスタンプがこれ以上ずれていたら拒否する（盗み見た送信の再送対策）
MAX_CLOCK_SKEW_SECONDS = 5 * 60

_DATE = re.compile(r"\d{4}-\d{2}-\d{2}")
_INSTALLATION = re.compile(r"[0-9A-Za-z-]{1,64}")


def data_dir() -> Path:
    return Path(os.environ.get("TRODE_DATA_DIR", Path(__file__).parent / "data"))


def verify_signature(secret: str, timestamp: str, body: bytes, signature: str) -> bool:
    """X-Trode-Signature を検証する（"sha256=" + HMAC-SHA256("<timestamp>.<body>")）"""
    try:
        ts = int(timestamp)
    except (TypeError, ValueError):
        return False
    if abs(time.time() - ts) > MAX_CLOCK_SKEW_SECONDS:
        return False
    expected = "sha256=" + hmac.new(
        secret.encode("utf-8"), f"{ts}.".encode("utf-8") + body, hashlib.sha256
    ).hexdigest()
    return hmac.compare_digest(expected, signature or "")


# ============================================================
# 保存
# ============================================================

def _installation_dir(payload: dict) -> Path:
    installation = payload.get("installationId")
    if not isinstance(installation, str) or not _INSTALLATION.fullmatch(installation):
        raise ValueError(f"不正な installationId: {installation!r}")
    return data_dir() / installation


def _write_json(path: Path, obj: dict):
    """途中で落ちても壊れないよう、別名で書いてから置き換える

    一時ファイルの名前は書き込みごとに変える。同じファイルへの書き込みが同時に届いても
    （ThreadingHTTPServer はリクエストごとにスレッドを分ける）、互いの一時ファイルを壊さない。
    """
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.{uuid.uuid4().hex}.tmp")
    try:
        tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=1), encoding="utf-8")
        tmp.replace(path)
    finally:
        tmp.unlink(missing_ok=True)


def _received(payload: dict) -> dict:
    data = payload["data"]
    data["receivedAt"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    data["deliveryId"] = payload.get("deliveryId")
    return data


def save_day(payload: dict) -> str:
    date = payload["data"]["date"]
    if not isinstance(date, str) or not _DATE.fullmatch(date):
        raise ValueError(f"不正な日付: {date!r}")
    _write_json(_installation_dir(payload) / "days" / f"{date}.json", _received(payload))
    return date


def save_places(payload: dict) -> int:
    data = _received(payload)
    _write_json(_installation_dir(payload) / "places.json", data)
    return len(data.get("places", []))


def save_status(payload: dict) -> str:
    data = _received(payload)
    _write_json(_installation_dir(payload) / "status.json", data)
    return data.get("state", "")


# ============================================================
# 読み出し（複数のインストールがあればまとめて読む）
# ============================================================

def installations() -> list[Path]:
    root = data_dir()
    if not root.exists():
        return []
    return [p for p in root.iterdir() if p.is_dir() and _INSTALLATION.fullmatch(p.name)]


def load_places() -> dict[tuple[str, int], dict]:
    """(installationId, 場所ID) → 最新の場所"""
    result = {}
    for inst in installations():
        path = inst / "places.json"
        if path.exists():
            for place in json.loads(path.read_text(encoding="utf-8")).get("places", []):
                result[(inst.name, place["id"])] = place
    return result


def load_status() -> dict | None:
    """最後に受け取った状態（複数のインストールがあれば最新のもの）"""
    latest = None
    for inst in installations():
        path = inst / "status.json"
        if path.exists():
            status = json.loads(path.read_text(encoding="utf-8"))
            status["installationId"] = inst.name
            if latest is None or status.get("receivedAt", "") > latest.get("receivedAt", ""):
                latest = status
    return latest


def load_days(date_from: str | None = None, date_to: str | None = None) -> list[dict]:
    """期間内の日（古い順）。同じ日が複数のインストールにあれば、最後に受け取ったものを使う"""
    latest: dict[str, dict] = {}
    for inst in installations():
        for path in (inst / "days").glob("????-??-??.json"):
            date = path.stem
            if (date_from and date < date_from) or (date_to and date > date_to):
                continue
            day = json.loads(path.read_text(encoding="utf-8"))
            day["installationId"] = inst.name
            if date not in latest or day.get("receivedAt", "") > latest[date].get("receivedAt", ""):
                latest[date] = day
    return [latest[d] for d in sorted(latest)]


def load_day(date: str) -> dict | None:
    if not _DATE.fullmatch(date):
        return None
    days = load_days(date, date)
    return days[0] if days else None
