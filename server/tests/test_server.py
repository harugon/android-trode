"""受信サーバー・保存・MCP サーバーのテスト（標準ライブラリの unittest だけで動く）

実行: cd server && python3 -m unittest discover -s tests -v

fixtures/ の本文は docs/webhook.md の例と同じ形で、キー名はアプリの送信モデル
（app/.../integration/WebhookModels.kt）と一致させている。ContractTest がモデルを読んで確かめる。
"""

import hashlib
import hmac
import json
import os
import re
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

SERVER_DIR = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SERVER_DIR))

import trode_store  # noqa: E402
import mcp_server  # noqa: E402
import receiver  # noqa: E402

FIXTURES = Path(__file__).resolve().parent / "fixtures"
MODELS_KT = SERVER_DIR.parent / "app/src/main/java/com/harugon/trode/integration/WebhookModels.kt"
INSTALLATION = "0b9f6c1e-2d3a-4b5c-8d7e-9f0a1b2c3d4e"


def fixture(name: str) -> dict:
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def sign(secret: str, timestamp: int, body: bytes) -> str:
    return "sha256=" + hmac.new(secret.encode(), f"{timestamp}.".encode() + body, hashlib.sha256).hexdigest()


class DataDirTestCase(unittest.TestCase):
    """TRODE_DATA_DIR を一時ディレクトリにする"""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self._saved_env = os.environ.get("TRODE_DATA_DIR")
        os.environ["TRODE_DATA_DIR"] = self._tmp.name

    def tearDown(self):
        if self._saved_env is None:
            os.environ.pop("TRODE_DATA_DIR", None)
        else:
            os.environ["TRODE_DATA_DIR"] = self._saved_env
        self._tmp.cleanup()

    def save_fixtures(self):
        trode_store.save_places(fixture("places_snapshot.json"))
        trode_store.save_day(fixture("timeline_day.json"))
        trode_store.save_status(fixture("status.json"))


class SignatureTest(unittest.TestCase):
    secret = "s3cret"
    body = b'{"event":"ping"}'

    def test_正しい署名は通る(self):
        ts = int(time.time())
        self.assertTrue(trode_store.verify_signature(self.secret, str(ts), self.body, sign(self.secret, ts, self.body)))

    def test_本文を改ざんすると通らない(self):
        ts = int(time.time())
        self.assertFalse(trode_store.verify_signature(self.secret, str(ts), self.body + b" ", sign(self.secret, ts, self.body)))

    def test_シークレットが違うと通らない(self):
        ts = int(time.time())
        self.assertFalse(trode_store.verify_signature("other", str(ts), self.body, sign(self.secret, ts, self.body)))

    def test_時刻が5分以上ずれていると通らない(self):
        ts = int(time.time()) - trode_store.MAX_CLOCK_SKEW_SECONDS - 10
        self.assertFalse(trode_store.verify_signature(self.secret, str(ts), self.body, sign(self.secret, ts, self.body)))

    def test_タイムスタンプや署名が欠けていると通らない(self):
        self.assertFalse(trode_store.verify_signature(self.secret, None, self.body, "sha256=00"))
        self.assertFalse(trode_store.verify_signature(self.secret, "abc", self.body, "sha256=00"))
        self.assertFalse(trode_store.verify_signature(self.secret, str(int(time.time())), self.body, None))


class StoreTest(DataDirTestCase):
    def test_保存したものを読み戻せる(self):
        self.save_fixtures()

        places = trode_store.load_places()
        self.assertEqual("いつものカフェ", places[(INSTALLATION, 2)]["name"])

        day = trode_store.load_day("2026-10-05")
        self.assertEqual(INSTALLATION, day["installationId"])
        self.assertEqual("d-day-1", day["deliveryId"])
        self.assertIn("receivedAt", day)
        self.assertEqual(3, len(day["timeline"]))

        status = trode_store.load_status()
        self.assertEqual("visit", status["state"])
        self.assertEqual(INSTALLATION, status["installationId"])

    def test_同じ日を送り直すと上書きされる(self):
        first = fixture("timeline_day.json")
        trode_store.save_day(first)
        second = fixture("timeline_day.json")
        second["data"]["isFinal"] = True
        trode_store.save_day(second)
        self.assertTrue(trode_store.load_day("2026-10-05")["isFinal"])
        self.assertEqual(1, len(trode_store.load_days()))

    def test_期間で絞り込める(self):
        trode_store.save_day(fixture("timeline_day.json"))
        other = fixture("timeline_day.json")
        other["data"]["date"] = "2026-10-06"
        trode_store.save_day(other)
        self.assertEqual(["2026-10-06"], [d["date"] for d in trode_store.load_days("2026-10-06", None)])
        self.assertEqual(["2026-10-05"], [d["date"] for d in trode_store.load_days(None, "2026-10-05")])

    def test_不正なinstallationIdは拒否する(self):
        for bad in ("../etc", "a/b", "", None, "x" * 65):
            payload = fixture("timeline_day.json")
            payload["installationId"] = bad
            with self.assertRaises(ValueError, msg=repr(bad)):
                trode_store.save_day(payload)

    def test_不正な日付は拒否する(self):
        for bad in ("2026-10-5", "../../x", "2026/10/05", 20261005):
            payload = fixture("timeline_day.json")
            payload["data"]["date"] = bad
            with self.assertRaises(ValueError, msg=repr(bad)):
                trode_store.save_day(payload)
        self.assertIsNone(trode_store.load_day("../x"))

    def test_書き込み後に一時ファイルを残さない(self):
        self.save_fixtures()
        leftovers = [p for p in Path(self._tmp.name).rglob("*") if p.name.endswith(".tmp")]
        self.assertEqual([], leftovers)

    def test_同じファイルへ同時に書いても壊れない(self):
        errors = []

        def write(i):
            try:
                payload = fixture("status.json")
                payload["deliveryId"] = f"d-{i}"
                trode_store.save_status(payload)
            except Exception as e:  # noqa: BLE001
                errors.append(e)

        threads = [threading.Thread(target=write, args=(i,)) for i in range(20)]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        self.assertEqual([], errors)
        status = trode_store.load_status()
        self.assertEqual("visit", status["state"])


class FormatVersionTest(unittest.TestCase):
    def test_対応している版なら保存する(self):
        self.assertIsNone(receiver.format_version_status({"formatVersion": 1}))

    def test_知らない版は受け流す(self):
        self.assertEqual(202, receiver.format_version_status({"formatVersion": 2}))
        self.assertEqual(202, receiver.format_version_status({"formatVersion": 0}))

    def test_欠けている_整数でない版は不正な本文(self):
        for bad in ({}, {"formatVersion": None}, {"formatVersion": "1"}, {"formatVersion": 1.0},
                    {"formatVersion": True}):
            self.assertEqual(400, receiver.format_version_status(bad), msg=repr(bad))


class _QuietHandler(receiver.WebhookHandler):
    def log_message(self, format, *args):  # noqa: A002 - BaseHTTPRequestHandler の引数名に合わせる
        pass


class ReceiverHttpTest(DataDirTestCase):
    """実際に HTTP サーバーを立てて、アプリと同じヘッダーで送る"""
    secret = "test-secret"

    def setUp(self):
        super().setUp()
        handler = type("Handler", (_QuietHandler,), {"secret": self.secret})
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}/webhook"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        super().tearDown()

    def post(self, payload: dict, secret: str | None = None) -> int:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        ts = int(time.time())
        request = urllib.request.Request(self.url, data=body, method="POST", headers={
            "Content-Type": "application/json; charset=utf-8",
            "X-Trode-Event": payload.get("event", ""),
            "X-Trode-Timestamp": str(ts),
            "X-Trode-Signature": sign(secret or self.secret, ts, body),
        })
        # プロキシの環境変数があっても、手元のサーバーへ直接送る
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            with opener.open(request, timeout=10) as response:
                return response.status
        except urllib.error.HTTPError as e:
            return e.code

    def test_署名つきの日を保存する(self):
        self.assertEqual(200, self.post(fixture("timeline_day.json")))
        self.assertIsNotNone(trode_store.load_day("2026-10-05"))

    def test_署名が違えば401で保存しない(self):
        self.assertEqual(401, self.post(fixture("timeline_day.json"), secret="wrong"))
        self.assertIsNone(trode_store.load_day("2026-10-05"))

    def test_知らない版は202で受け流し保存しない(self):
        payload = fixture("timeline_day.json")
        payload["formatVersion"] = 2
        self.assertEqual(202, self.post(payload))
        self.assertIsNone(trode_store.load_day("2026-10-05"))

    def test_版がなければ400(self):
        payload = fixture("timeline_day.json")
        del payload["formatVersion"]
        self.assertEqual(400, self.post(payload))

    def test_知らないイベントも2xxで受け流す(self):
        payload = fixture("status.json")
        payload["event"] = "something.new"
        self.assertEqual(202, self.post(payload))

    def test_pingは保存せず200(self):
        payload = {"event": "ping", "formatVersion": 1, "app": "Trode", "installationId": INSTALLATION,
                   "deliveryId": "d-ping", "sentAt": "2026-10-05T12:00:00+09:00",
                   "data": {"message": "Trode からのテスト送信です"}}
        self.assertEqual(200, self.post(payload))
        self.assertEqual([], trode_store.installations())


class McpToolsTest(DataDirTestCase):
    """MCP のツールが、アプリの本文と同じ形のデータを読んで期待どおりに答える（契約テスト）"""

    def setUp(self):
        super().setUp()
        self.save_fixtures()

    def test_current_statusは最新の場所の名前で今の滞在を返す(self):
        status = mcp_server.current_status()
        self.assertEqual("visit", status["state"])
        # status の本文には当時の名前（施設名）が入っているが、最新の場所の一覧の名前を使う
        self.assertEqual("いつものカフェ", status["placeName"])
        self.assertIn("minutesSinceLastLocation", status)
        self.assertNotIn("deliveryId", status)

    def test_get_dayは最新の名前と前後の滞在先を付け_経路は求められたときだけ返す(self):
        day = mcp_server.get_day("2026-10-05")
        self.assertEqual("Asia/Tokyo", day["timezone"])
        visit, trip, cafe = day["timeline"]
        self.assertEqual("自宅", visit["placeName"])
        self.assertTrue(visit["startsBeforeDay"])
        self.assertNotIn("latitude", visit)
        self.assertEqual("自宅", trip["fromPlace"])
        self.assertEqual("いつものカフェ", trip["toPlace"])
        self.assertNotIn("path", trip)
        self.assertEqual("いつものカフェ", cafe["placeName"])
        self.assertEqual("_}rtE_mkoYgE?", mcp_server.get_day("2026-10-05", include_path=True)["timeline"][1]["path"])

    def test_get_dayは受信していない日をエラーにする(self):
        with self.assertRaises(ValueError):
            mcp_server.get_day("2026-10-06")

    def test_list_daysは要約を返す(self):
        (day,) = mcp_server.list_days()
        self.assertEqual("2026-10-05", day["date"])
        self.assertEqual(850, day["distanceMeters"])
        self.assertEqual({"minutes": 12, "distanceMeters": 850}, day["byMode"]["WALKING"])
        self.assertEqual(540, day["minutesByCategory"]["HOME"])

    def test_list_placesは滞在時間順で_0時で切れた続きは訪問に数えない(self):
        home, cafe = mcp_server.list_places()
        self.assertEqual("自宅", home["name"])
        self.assertEqual(0, home["visits"])
        self.assertEqual(9.0, home["hours"])
        self.assertEqual(1, cafe["visits"])
        self.assertEqual(["自宅"], [p["name"] for p in mcp_server.list_places(category="HOME")])

    def test_find_visitsは名前_住所_自宅の別名で探せる(self):
        self.assertEqual(["いつものカフェ"], [v["placeName"] for v in mcp_server.find_visits("カフェ")])
        self.assertEqual(["自宅"], [v["placeName"] for v in mcp_server.find_visits("丸の内1丁目")])
        self.assertEqual(["自宅"], [v["placeName"] for v in mcp_server.find_visits("home")])

    def test_find_journeysは滞在から滞在までの道のりを返す(self):
        (journey,) = mcp_server.find_journeys(from_place="自宅", to_place="カフェ")
        self.assertEqual(("自宅", "いつものカフェ"), (journey["from"], journey["to"]))
        self.assertEqual(12, journey["minutes"])
        self.assertEqual(850, journey["distanceMeters"])
        self.assertEqual("WALKING", journey["legs"][0]["mode"])
        self.assertFalse(journey["hasGap"])
        self.assertEqual([], mcp_server.find_journeys(from_place="職場"))

    def test_JSON_RPCでツールを呼べる(self):
        listed = mcp_server.handle({"method": "tools/list"})
        self.assertIn("get_day", [t["name"] for t in listed["tools"]])
        result = mcp_server.handle({"method": "tools/call",
                                    "params": {"name": "get_day", "arguments": {"date": "2026-10-05"}}})
        self.assertNotIn("isError", result)
        self.assertEqual("2026-10-05", json.loads(result["content"][0]["text"])["date"])


def _kotlin_models() -> dict[str, tuple[set[str], set[str]]]:
    """WebhookModels.kt の data class ごとに（全プロパティ, 既定値のないプロパティ）を読む"""
    source = MODELS_KT.read_text(encoding="utf-8")
    models = {}
    for match in re.finditer(r"data class (\w+)\((.*?)\n\)", source, re.S):
        props, required = set(), set()
        for line in match.group(2).splitlines():
            prop = re.search(r"\bval (\w+)\s*:\s*([^=,]+?)\s*(=|,|$)", line)
            if not prop:
                continue
            props.add(prop.group(1))
            if prop.group(3) != "=":
                required.add(prop.group(1))
        models[match.group(1)] = (props, required)
    return models


@unittest.skipUnless(MODELS_KT.exists(), "アプリのソースがない（server/ だけを取り出したとき）")
class ContractTest(unittest.TestCase):
    """fixtures のキーがアプリの送信モデルと一致しているか（モデルが変わったらここで気づく）"""

    @classmethod
    def setUpClass(cls):
        cls.models = _kotlin_models()

    def assertMatches(self, model: str, obj: dict, extra: frozenset = frozenset()):
        props, required = self.models[model]
        keys = set(obj) - extra
        self.assertEqual(set(), keys - props, f"{model} にないキー")
        self.assertEqual(set(), required - keys, f"{model} の必須のキーが欠けている")

    def test_モデルを読めている(self):
        for name in ("WebhookEnvelope", "WebhookPlace", "WebhookDayData", "WebhookVisit", "WebhookTrip",
                     "WebhookStatusData"):
            self.assertIn(name, self.models)
        self.assertIn("placeId", self.models["WebhookVisit"][1])
        self.assertNotIn("latitude", self.models["WebhookVisit"][1])

    def test_封筒(self):
        for name in ("places_snapshot.json", "timeline_day.json", "status.json"):
            payload = fixture(name)
            self.assertMatches("WebhookEnvelope", payload)
            self.assertEqual(receiver.SUPPORTED_FORMAT_VERSION, payload["formatVersion"])

    def test_場所の一覧(self):
        data = fixture("places_snapshot.json")["data"]
        self.assertMatches("WebhookPlacesData", data)
        for place in data["places"]:
            self.assertMatches("WebhookPlace", place)

    def test_日のタイムライン(self):
        data = fixture("timeline_day.json")["data"]
        self.assertMatches("WebhookDayData", data)
        self.assertMatches("WebhookDaySummary", data["summary"])
        for mode in data["summary"]["byMode"].values():
            self.assertMatches("WebhookModeSummary", mode)
        for place in data["places"]:
            self.assertMatches("WebhookPlace", place)
        models = {"visit": "WebhookVisit", "trip": "WebhookTrip", "gap": "WebhookGap"}
        for item in data["timeline"]:
            # "type" は sealed class の判別子（kotlinx.serialization の既定）
            self.assertMatches(models[item["type"]], item, extra=frozenset({"type"}))

    def test_今の状態(self):
        self.assertMatches("WebhookStatusData", fixture("status.json")["data"])


if __name__ == "__main__":
    unittest.main()
