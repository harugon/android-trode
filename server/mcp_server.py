"""Trode のタイムラインを Claude などの MCP クライアントから読むための最小の MCP サーバー

サンプルコード（参考実装）。アプリの一部ではなく、本番での運用は想定していない（server/README.md）。

receiver.py が保存したデータ（data/<installationId>/）を読み、次のツールを提供する:
    current_status  いまどこにいるか
    list_days       受信済みの日と要約（期間の集計に）
    get_day         1日分のタイムライン（滞在・移動）
    list_places     よく行く場所（訪問回数・合計時間）
    find_visits     場所の名前で滞在を探す
    find_journeys   滞在から滞在までの道のり（通勤時間など）

標準入出力で JSON-RPC をやりとりする（MCP の stdio トランスポート）。Python 標準ライブラリだけで動く。
Claude Code への登録例:
    claude mcp add trode -e TRODE_DATA_DIR=/path/to/server/data -- python3 /path/to/server/mcp_server.py

本格的に作るときは公式 SDK（pip install mcp）の FastMCP に置き換えるとよい。ツールの中身はそのまま使える。
"""

import json
import sys
from datetime import datetime, timezone

import trode_store

SERVER_INFO = {"name": "trode", "version": "0.1.0"}
SUPPORTED_PROTOCOL_VERSIONS = ["2025-06-18", "2025-03-26", "2024-11-05"]


# ============================================================
# ツール
# ============================================================
# 時刻はアプリが端末のタイムゾーンのオフセットつき（2026-10-05T09:12:00+09:00）で送るので、そのまま返す。
# 場所の名前は、日の本文に入っている当時の名前ではなく、最新の場所の一覧（places.json）の名前を使う。

class _Places:
    """最新の場所の一覧と、日の本文に入っている場所を合わせて引く"""

    def __init__(self):
        self.latest = trode_store.load_places()

    def get(self, day: dict, place_id) -> dict:
        if place_id is None:
            return {}
        latest = self.latest.get((day.get("installationId"), place_id))
        if latest:
            return latest
        return next((p for p in day.get("places", []) if p.get("id") == place_id), {})

    def describe(self, day: dict, place_id) -> dict | None:
        p = self.get(day, place_id)
        if not p:
            return None
        return {k: p.get(k) for k in ("id", "name", "category", "address", "poiType") if p.get(k) is not None}


def _visit(day: dict, entry: dict, places: _Places) -> dict:
    place = places.get(day, entry.get("placeId"))
    item = {k: v for k, v in entry.items() if k not in ("latitude", "longitude")}
    item["placeName"] = place.get("name") or entry.get("placeName")
    item["category"] = place.get("category") or entry.get("category")
    if place.get("address"):
        item["address"] = place["address"]
    return item


# 最後に位置が記録されてからこれ以上たっていたら、記録が止まっているかもしれないと伝える
STALE_MINUTES = 30


def _minutes_ago(iso: str | None) -> int | None:
    if not iso:
        return None
    then = datetime.fromisoformat(iso.replace("Z", "+00:00"))
    return round((datetime.now(timezone.utc) - then).total_seconds() / 60)


def current_status() -> dict:
    """いまどこにいるか。アプリの status（到着・出発と定期的に届く）を優先し、なければ最後の日から推定する"""
    status = trode_store.load_status()
    if status:
        places = _Places()
        place = places.describe(status, status.get("placeId"))
        result = {k: v for k, v in status.items() if k not in ("deliveryId", "installationId")}
        if place:
            result["placeName"] = place["name"]
            if place.get("address"):
                result["address"] = place["address"]
        if status.get("state") == "trip":
            origin = places.describe(status, status.get("fromPlaceId"))
            result["fromPlace"] = origin["name"] if origin else None
        ago = _minutes_ago(status.get("lastLocationAt"))
        result["minutesSinceLastLocation"] = ago
        if not status.get("trackingEnabled"):
            result["note"] = "アプリで記録がオフになっています"
        elif ago is None or ago > STALE_MINUTES:
            result["note"] = f"最後の位置の記録から{ago}分たっています。電池切れ・圏外などで記録が止まっている可能性があります"
        return result

    days = trode_store.load_days()
    if not days:
        raise ValueError("まだデータを受け取っていません")
    day = days[-1]
    timeline = day.get("timeline", [])
    if not timeline:
        return {"date": day["date"], "status": "記録なし", "updatedAt": day.get("receivedAt")}
    places = _Places()
    last = timeline[-1]
    current = _visit(day, last, places) if last["type"] == "visit" else {
        k: v for k, v in last.items() if k != "path"}
    previous_visit = next((e for e in reversed(timeline[:-1]) if e["type"] == "visit"), None)
    return {
        "date": day["date"],
        "timezone": day.get("timezone"),
        "updatedAt": day.get("receivedAt"),
        "ongoing": bool(last.get("ongoing")),
        "current": current,
        "previousVisit": _visit(day, previous_visit, places) if previous_visit else None,
    }


def list_days(date_from: str | None = None, date_to: str | None = None) -> list[dict]:
    return [{
        "date": day["date"],
        "isFinal": day.get("isFinal"),
        "receivedAt": day.get("receivedAt"),
        **day.get("summary", {}),
    } for day in trode_store.load_days(date_from, date_to)]


def get_day(date: str, include_path: bool = False) -> dict:
    day = trode_store.load_day(date)
    if day is None:
        raise ValueError(f"{date} のデータはありません（list_days で受信済みの日を確認できます）")
    places = _Places()
    timeline = []
    for entry in day.get("timeline", []):
        if entry["type"] == "visit":
            timeline.append(_visit(day, entry, places))
        elif entry["type"] == "trip":
            item = {k: v for k, v in entry.items() if include_path or k not in ("path", "pathPoints")}
            for key in ("fromPlaceId", "toPlaceId"):
                place = places.describe(day, entry.get(key))
                item[key.replace("PlaceId", "Place")] = place["name"] if place else None
            timeline.append(item)
        else:
            timeline.append(entry)
    return {k: day.get(k) for k in ("date", "timezone", "isFinal", "summary")} | {"timeline": timeline}


def list_places(date_from: str | None = None, date_to: str | None = None,
                category: str | None = None, limit: int = 30) -> list[dict]:
    places = _Places()
    stats: dict = {}
    for day in trode_store.load_days(date_from, date_to):
        for entry in day.get("timeline", []):
            if entry.get("type") != "visit" or entry.get("placeId") is None:
                continue
            key = (day["installationId"], entry["placeId"])
            s = stats.setdefault(key, {"place": places.describe(day, entry["placeId"]),
                                       "visits": 0, "minutes": 0, "days": set(), "lastVisit": ""})
            # 0時で切れた続きの滞在は、別の訪問として数えない
            if not entry.get("startsBeforeDay"):
                s["visits"] += 1
            s["minutes"] += entry.get("minutes", 0)
            s["days"].add(day["date"])
            s["lastVisit"] = max(s["lastVisit"], entry["start"])
    result = []
    for s in sorted(stats.values(), key=lambda s: s["minutes"], reverse=True):
        if category and (s["place"] or {}).get("category") != category:
            continue
        result.append((s["place"] or {}) | {"visits": s["visits"], "days": len(s["days"]),
                                            "hours": round(s["minutes"] / 60, 1), "lastVisit": s["lastVisit"]})
    return result[:limit]


def _matches(place: dict | None, query: str | None) -> bool:
    if not query:
        return True
    if not place:
        return False
    q = query.casefold()
    aliases = {"HOME": "自宅 home", "WORK": "職場 work"}.get(place.get("category"), "")
    haystack = " ".join(filter(None, [place.get("name"), place.get("address"), aliases]))
    return q in haystack.casefold()


def find_visits(query: str, date_from: str | None = None, date_to: str | None = None) -> list[dict]:
    places = _Places()
    result = []
    for day in trode_store.load_days(date_from, date_to):
        for entry in day.get("timeline", []):
            if entry.get("type") == "visit" and _matches(places.get(day, entry.get("placeId")), query):
                result.append({"date": day["date"]} | _visit(day, entry, places))
    return result


def find_journeys(from_place: str | None = None, to_place: str | None = None,
                  date_from: str | None = None, date_to: str | None = None) -> list[dict]:
    """滞在と滞在の間（乗り換えを含む一連の移動）を1つの道のりとして返す"""
    places = _Places()
    result = []
    for day in trode_store.load_days(date_from, date_to):
        timeline = day.get("timeline", [])
        visits = [i for i, e in enumerate(timeline) if e["type"] == "visit"]
        for a, b in zip(visits, visits[1:]):
            legs = timeline[a + 1:b]
            if not legs:
                continue
            origin = places.describe(day, timeline[a].get("placeId"))
            destination = places.describe(day, timeline[b].get("placeId"))
            if not (_matches(origin, from_place) and _matches(destination, to_place)):
                continue
            trips = [e for e in legs if e["type"] == "trip"]
            result.append({
                "date": day["date"],
                "from": origin["name"] if origin else None,
                "to": destination["name"] if destination else None,
                "depart": legs[0]["start"],
                "arrive": legs[-1]["end"],
                "minutes": sum(e.get("minutes", 0) for e in legs),
                "distanceMeters": sum(e.get("distanceMeters", 0) for e in trips),
                "legs": [{"mode": e["mode"], "modeLabel": e.get("modeLabel"), "minutes": e.get("minutes"),
                          "distanceMeters": e.get("distanceMeters")} for e in trips],
                "hasGap": any(e["type"] == "gap" for e in legs),
            })
    return result


_RANGE_PROPS = {
    "date_from": {"type": "string", "description": "開始日 YYYY-MM-DD（省略可）"},
    "date_to": {"type": "string", "description": "終了日 YYYY-MM-DD（省略可）"},
}

TOOLS = {
    "current_status": (current_status, {
        "description": "いまどこにいるか（滞在中の場所といつからか、または移動中の手段と出発地）。"
                       "minutesSinceLastLocation が大きければ記録が止まっているかもしれない（note に理由）。",
        "inputSchema": {"type": "object", "properties": {}},
    }),
    "list_days": (list_days, {
        "description": "受信済みの日の一覧と要約（滞在・移動の件数、手段別の時間と距離、自宅/職場/その他の滞在時間）。"
                       "期間の集計（今週何km歩いた？ 今月職場に何時間いた？）に使う。",
        "inputSchema": {"type": "object", "properties": _RANGE_PROPS},
    }),
    "get_day": (get_day, {
        "description": "指定した日のタイムライン（滞在した場所と時間、移動手段と距離、どこからどこへ）を時刻順に返す。"
                       "startsBeforeDay / endsAfterDay は0時で切れた滞在（実際の到着・出発時刻ではない）。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "date": {"type": "string", "description": "YYYY-MM-DD（端末のタイムゾーンでの日付）"},
                "include_path": {"type": "boolean", "default": False,
                                 "description": "移動の経路（Encoded Polyline）も含める。地図に描くとき用"},
            },
            "required": ["date"],
        },
    }),
    "list_places": (list_places, {
        "description": "期間内に滞在した場所を、合計滞在時間の長い順に返す（種別・住所・訪問回数・最後に行った日時）。",
        "inputSchema": {
            "type": "object",
            "properties": _RANGE_PROPS | {
                "category": {"type": "string", "enum": ["HOME", "WORK", "OTHER", "NONE"]},
                "limit": {"type": "integer", "default": 30},
            },
        },
    }),
    "find_visits": (find_visits, {
        "description": "場所の名前・住所の一部で滞在を探す（例: 「スターバックス」「渋谷」「自宅」）。",
        "inputSchema": {
            "type": "object",
            "properties": {"query": {"type": "string"}} | _RANGE_PROPS,
            "required": ["query"],
        },
    }),
    "find_journeys": (find_journeys, {
        "description": "滞在から滞在までの道のり（乗り換えを含む一連の移動）を探す。出発地・目的地は名前・住所の一部や"
                       "「自宅」「職場」で絞れる。通勤時間の傾向などに使う。",
        "inputSchema": {
            "type": "object",
            "properties": {"from_place": {"type": "string"}, "to_place": {"type": "string"}} | _RANGE_PROPS,
        },
    }),
}


# ============================================================
# MCP（JSON-RPC 2.0 over stdio）
# ============================================================

def handle(request: dict) -> dict | None:
    method = request.get("method")
    params = request.get("params") or {}

    if method == "initialize":
        requested = params.get("protocolVersion")
        version = requested if requested in SUPPORTED_PROTOCOL_VERSIONS else SUPPORTED_PROTOCOL_VERSIONS[0]
        return {
            "protocolVersion": version,
            "capabilities": {"tools": {}},
            "serverInfo": SERVER_INFO,
        }
    if method == "ping":
        return {}
    if method == "tools/list":
        return {"tools": [{"name": name} | spec for name, (_, spec) in TOOLS.items()]}
    if method == "tools/call":
        name = params.get("name")
        if name not in TOOLS:
            return {"content": [{"type": "text", "text": f"Unknown tool: {name}"}], "isError": True}
        fn, _ = TOOLS[name]
        try:
            result = fn(**(params.get("arguments") or {}))
        except (TypeError, ValueError) as e:
            # ツールの失敗は JSON-RPC のエラーではなく、結果の isError で返す
            return {"content": [{"type": "text", "text": str(e)}], "isError": True}
        return {"content": [{"type": "text", "text": json.dumps(result, ensure_ascii=False)}]}
    raise LookupError(f"Method not found: {method}")


def main():
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            request = json.loads(line)
        except json.JSONDecodeError:
            continue
        if "id" not in request:
            continue  # 通知（notifications/initialized など）には返事をしない

        response = {"jsonrpc": "2.0", "id": request["id"]}
        try:
            response["result"] = handle(request)
        except LookupError as e:
            response["error"] = {"code": -32601, "message": str(e)}
        except Exception as e:  # noqa: BLE001 - サーバーを落とさずにエラーとして返す
            response["error"] = {"code": -32603, "message": str(e)}
        sys.stdout.write(json.dumps(response, ensure_ascii=False) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
