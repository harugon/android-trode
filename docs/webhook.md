# Webhook（外部サーバーへの送信）

Trode は、滞在・移動のタイムラインを JSON で自分のサーバーへ POST できます。
受け取ったデータを MCP サーバーから読み、Claude などに「昨日どこにいた？」「今月の通勤時間は？」と
答えさせるための土台です。

```
┌──────────────┐  POST（HMAC 署名つき）  ┌──────────────────┐  保存  ┌──────────┐  読む  ┌────────────┐
│ Trode     │ ─────────────────────▶ │ 受信サーバー      │ ─────▶ │ 場所の一覧 │ ◀───── │ MCP サーバー │ ◀── Claude など
│ 定期 + 到着/出発│  places.snapshot       │ (receiver.py 等)  │        │ 今の状態   │        │             │
└──────────────┘  timeline.day / status └──────────────────┘        │ 日ごとの   │        └────────────┘
                                                                     │ タイムライン│
                                                                     └──────────┘
```

すぐに試せるサンプルコード（Python 標準ライブラリだけで動く受信サーバーと MCP サーバー）は [`server/`](../server/README.md) にあります。
仕様はこの文書が正で、サンプルは読み方の例です（本番での運用は想定していません）。

## 設計方針: 何を送るか

### MCP で答えたい質問から逆算する

| 質問の例 | 必要なデータ |
|---------|-------------|
| 昨日どこにいた？ / 今どこ？ | 滞在した場所の **名前・種別（自宅/職場）**、到着・出発の **現地時刻** |
| 最後にスタバに行ったのはいつ？ | 場所の名前・住所・施設の種類で検索できる **場所の一覧** と、日をまたいだ履歴 |
| 今月の通勤時間の傾向は？ | 移動の **出発地 → 目的地**、手段（徒歩・電車…）ごとの時間 |
| 今週何km歩いた？ / 職場に何時間いた？ | 日ごとの **要約**（手段別の距離・時間、種別ごとの滞在時間） |
| 先週末の経路を地図にして | 場所の **座標**、移動の **経路** |

ここから、次のように決めました。

| 判断 | 選んだもの | 理由 |
|------|-----------|------|
| 生の測位点 | **送らない** | 1日に数千点あり、GPS の揺れ・跳びを含む。LLM が扱うには大きすぎ、意味（どこに居たか）を持たない。画面と同じ判定を通した「滞在」「移動」「記録なし」を送る |
| 場所の表し方 | **場所（Place）を ID つきの実体として送る** | 住所の文字列だけでは「同じ店に何回行ったか」が数えられない。ID があれば受信側で集計・検索できる |
| 逆ジオコーディング | **済ませた結果（住所・施設名）を送る** | 受信側で Geocoding API を呼ばずに済み、「渋谷」「大阪」などの文字列で検索できる。アプリは住所キャッシュ・Android Geocoder・OpenPOI API / OpenStreetMap の施設名を既に持っている |
| 名前の変更 | **場所の一覧を別に送る（places.snapshot）** | ユーザーが名前を付け直したり、自宅の推定が後から決まったりする。日の本文に埋め込むだけだと、確定済みの過去の日が古い名前のまま残る |
| 時刻 | **端末のタイムゾーンのオフセットつき**（`2026-10-05T09:12:00+09:00`） | UTC だと LLM が時差の計算を間違えやすい。オフセットがあれば機械でも正確に扱える |
| 移動 | **前後の滞在先（fromPlaceId / toPlaceId）を付ける** | 「自宅 → 職場 電車 35分」と読めるようにする。乗り換えは受信側で「滞在と滞在の間」をまとめて1つの道のりにできる |
| 0時で切れた滞在 | **`startsBeforeDay` / `endsAfterDay` を付ける** | 付けないと「0時に帰宅した」と誤読される |
| 経路 | **10m 程度に間引いた Encoded Polyline** | 形は保ったまま点数が 1/10〜1/50 になる。Leaflet / Mapbox などでそのまま描ける |
| 単位 | **1日分まるごと** | タイムラインは記録が増えるたびに組み直される（滞在が伸びる・移動が分かれる）ため、差分より「その日の最新版」で上書きするほうが受信側が単純で壊れにくい |

### 位置の詳しさ（設定で選ぶ）

| 設定 | 場所・滞在の座標 | 移動の経路 | 向いている用途 |
|------|:---:|:---:|------|
| 経路まで（標準） | ○ | ○（間引き） | 地図に描く・経路を見返す |
| 場所の座標まで | ○ | × | 地図に場所を置く。経路は要らない |
| 名前と住所だけ | × | × | 会話で振り返るだけ。座標を外に出したくない |

どれを選んでも、場所の名前・種別・住所、滞在時間、移動の手段・距離・時間は送ります。
住所は座標と同じく自宅の位置を表すので、「名前と住所だけ」でも自宅の住所は送られます。

## 設計方針: いつ送るか（頻度）

### 質問ごとに必要な新しさ

| 質問の例 | 必要な新しさ | 送るもの |
|---------|-------------|---------|
| 今どこ？ / もう家を出た？ / 記録は動いてる？ | **数分** | `status`（今の状態。小さい） |
| 今日どこに行った？ | 1時間以内 | 今日の `timeline.day`（中身が変わったときだけ） |
| 先週・先月の振り返り、集計、地図 | 1日 | 確定した日の `timeline.day`（1回だけ） |
| 場所の名前 | 変わったとき | `places.snapshot` |

そこで **「軽いものを頻繁に、重いものは変わったときだけ」** に分けました。

- **到着・出発のときにすぐ送る**: 記録側が静止に入ったら「滞在とみなす時間 + 2分」後（滞在として確定してから）、
  動き出したら3分後（前の滞在の終わりと移動の始まりが記録されてから）に送ります。定期送信の最短15分を待たずに「今どこ」が更新されます
- **定期送信は記録が生きている合図**: 決まった間隔で `status` を送ります。`lastLocationAt`（最後に位置が記録された時刻）が古ければ、
  受け取る側は「電池切れ・圏外などで記録が止まっているかもしれない」と判断できます
- **続いている滞在が伸びただけでは日を送り直さない**: 時間が経つと終了時刻・長さが伸び、中心も少し動きますが、それは「変化」とみなしません。
  滞在が終わる・新しい移動が始まる・移動手段が変わる・場所の名前が変わる・日が確定する、のどれかで送ります。
  「いつから・どこに」は `status` で届くので困りません
- **過去の日は確定版を1回だけ**: 日付が変わって **4時間** たった日は `isFinal: true` で最後に1回送り、以後は送りません
  （タイムラインは翌日3時間分まで読んで滞在をつなぐため、それに余裕を足した）。
  確定した日の判定はアプリにも保存し、以後は計算し直さないので、アプリと送信先の内容は食い違いません。
  例外として、確定版を送った後に中身が変わった日（移動手段や滞在を手で直した・「過去の日にも適用」で作り直して判定が変わった）は、
  確定版をもう一度送ります

### 送る頻度（設定で選ぶ）

| 設定 | 到着・出発 | 定期（status と変わった日） | 今日の分・status | 向いている用途 |
|------|:---:|:---:|:---:|------|
| こまめに | ○ | 15分ごと | ○ | 「今どこ？」を重視。記録の止まりにもすぐ気づく |
| 標準 | ○ | 1時間ごと | ○ | 「今どこ？」「今日どこに行った？」 |
| 1日1回 | × | 6時間ごと（確定した日だけ） | × | 過去の振り返り・集計だけ。現在地を外に出さない |

どの頻度でも、ネットワークにつながっていないときは、つながってから送ります。
画面を消して長く置いたまま（Doze）のときは、端末の都合で送信が遅れることがあります（動き出せば戻ります）。

### 通信量の目安

通勤日（自宅 → 徒歩・電車 → 職場 → 昼食 → 職場 → 電車 → 自宅、測位点 約1,600点）をシミュレーターで作って測った大きさ:

| 送るもの | 大きさ |
|---------|-------|
| `timeline.day`（経路まで） | 約 5.5 KB（場所の座標まで 約 5.0 KB、名前と住所だけ 約 4.6 KB） |
| `places.snapshot`（3か所） | 約 1.4 KB |
| `status` | 約 0.5 KB |

「標準」で1日に送るのは、status が30〜40回、今日の分が10〜20回、確定版が1回ほどで、**合計 100〜150 KB** です。

### その他

| | 内容 |
|---|---|
| 初回 | 昨日と今日。設定の「過去の記録を送る」で、記録を始めた日から全部送れる |
| 失敗したとき | そこで止め、次回は同じところから送り直す（日付の順に届く）。接続できなかった場合は次の周期を待たずに再試行 |
| 設定を変えたとき | 送信先 URL か詳しさを変えると、昨日と今日の分から送り直す |
| 送っている途中で止めたとき | 送信をオフにする・送信先 URL・詳しさ・シークレットを変えると、送っている途中の送信も次の1件を送る前に止まる（送っている最中の通信も、できるかぎり切る）。前の送信先に送っていた処理が、新しい送信先の進み具合を書き換えることはない。すでに届いたデータは送信先から取り消せない |
| あとから直した日 | 確定版を送った後に直した日を送り直すのは、その送信先に送り始めた日（初回は昨日）から後だけ。新しい送信先に、それより前の日が届くことはない。「過去の記録を送る」を選ぶと、送り始めた日が記録の最初の日になり、それより前の日の修正も送る。|

確定済みの日は、あとから判定の設定を変えても変わらず、送り直しもしません。設定の「過去の日にも適用」で作り直すと、判定が変わった日だけを送り直します。
アプリでデータを削除しても、送信先のデータは消えません（その日を作り直して判定が変わった場合は、残った記録の確定版を送り直します）。

## アプリの設定

設定 → 外部連携 で設定します。オフのときは「送信設定と履歴を表示」を開くと送信先を編集できます。

| 項目 | 内容 |
|------|------|
| Webhook で送信 | オンにするとき、自宅を含む位置情報が送られることを確認します |
| 送信先URL | `https://` 推奨。`http://` は家庭内・VPN 内の送信先（localhost、`192.168.x.x` などのプライベート IP、Tailscale の `100.x.x.x`、`.local`・`.lan`・`.home.arpa`・`.internal`・`.ts.net`、ドットのない名前）だけに使えます。空にして保存すると送信を止めます |
| 署名シークレット | 送信先と共有する合言葉。「ランダムに生成」で 64 桁の16進を作れます。空なら署名しません |
| 送る位置の詳しさ | 上の表のとおり |
| 送る頻度 | こまめに / 標準 / 1日1回（上の表のとおり） |
| テスト送信 | `ping` を送り、結果を表示します |
| 今すぐ送信 | 未確定の日を、内容が変わっていなくても送り直します |
| 過去の記録を送る | 記録を始めた日から送り直します |
| 送信履歴 | テストを含む直近10件の送信時刻・種類・成否を端末内に保存します。本文は残しません。送信先URLを変更すると履歴は消えます |

シークレットはアプリ内にだけ保存し、端末のバックアップ・機種変更の転送には含めません。

## HTTP リクエスト

```
POST <送信先URL>
Content-Type: application/json; charset=utf-8
User-Agent: Trode-Webhook/1.0 (+https://github.com/harugon/android-trode)
X-Trode-Event: timeline.day
X-Trode-Delivery: 6f1c2d4e-...（送信ごとに一意な UUID）
X-Trode-Timestamp: 1791158400（送信時刻、UNIX 秒）
X-Trode-Signature: sha256=5d41402a...（シークレットがあるときだけ）
```

- **2xx** を成功とみなします。それ以外は失敗として設定画面に表示し、次回送り直します
- リダイレクト（3xx）には従いません。転送先の URL を直接設定してください
- 知らない `event` を受け取ったときも 2xx を返してください（将来イベントを増やしても失敗扱いにならないように）

### 署名の検証

```
X-Trode-Signature = "sha256=" + hex( HMAC-SHA256( secret, "<X-Trode-Timestamp>.<本文のバイト列>" ) )
```

受け取る側は次の2つを確かめてください。

1. 本文を **受け取ったバイト列のまま**（JSON を解析・整形し直す前に）署名し、定数時間比較で一致すること
2. `X-Trode-Timestamp` が現在時刻から5分以内であること（盗み見た送信の再送を防ぐ）

Python:

```python
import hashlib, hmac, time

def verify(secret: str, timestamp: str, body: bytes, signature: str) -> bool:
    if abs(time.time() - int(timestamp)) > 300:
        return False
    expected = "sha256=" + hmac.new(secret.encode(), f"{timestamp}.".encode() + body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, signature)
```

TypeScript（Cloudflare Workers / Deno / Node 18+ の Web Crypto）:

```ts
async function verify(secret: string, timestamp: string, body: string, signature: string): Promise<boolean> {
  if (Math.abs(Date.now() / 1000 - Number(timestamp)) > 300) return false;
  const key = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["verify"]);
  const hex = signature.replace(/^sha256=/, "");
  const sig = new Uint8Array((hex.match(/../g) ?? []).map((h) => parseInt(h, 16)));
  // crypto.subtle.verify は定数時間で比較する
  return crypto.subtle.verify("HMAC", key, sig, new TextEncoder().encode(`${timestamp}.${body}`));
}
// 使い方: const body = await request.text(); if (!(await verify(SECRET, ts, body, sig))) return new Response(null, { status: 401 });
```

## 本文

本文の形は [`WebhookModels.kt`](../app/src/main/java/com/harugon/trode/integration/WebhookModels.kt) の
`@Serializable` クラス（kotlinx.serialization）で定めています。受け取る側を Kotlin で書くなら、そのまま使って読み戻せます。
既定値のない項目は `null` でも必ず書き、`startsBeforeDay` などの印や、詳しさによって送らない座標は、該当しないときは書きません。

共通の外側（エンベロープ）:

| フィールド | 型 | 内容 |
|-----------|----|------|
| `event` | string | `places.snapshot` / `timeline.day` / `status` / `ping` |
| `formatVersion` | number | 本文の形式のバージョン（現在 `1`。互換性のない変更をしたら上げます） |
| `app` | string | `Trode` |
| `installationId` | string | データの持ち主を表す ID。場所の `id` は端末の DB の連番なので、**この ID と組み合わせて** 区別する（アプリを入れ直して DB が作り直されると変わる。機種変更の転送で移せば同じ。Android のクラウドの自動バックアップは使わないため、入れ直すと新しい ID になる） |
| `deliveryId` | string | `X-Trode-Delivery` と同じ |
| `sentAt` | string | 送信時刻（オフセットつき） |
| `data` | object | イベントごとの内容 |

1回の送信処理では、`places.snapshot`（変わっていれば）→ `timeline.day`（変わった日を古い順に）→ `status` の順に送ります。

### `places.snapshot`

場所の一覧。場所が増えた・名前や種別が変わったときに送ります。受信側は丸ごと置き換えてください。

Google タイムラインから取り込んだだけで、この端末ではまだ訪れていない場所は入りません（取り込んだとたんに、過去の居場所をまとめて送らないため）。
設定の「過去の記録を送る」を選ぶと、そのときまでに取り込んだ場所も入ります。送信先を変えたときは、もう一度選ぶまで入りません。
`timeline.day` の `places` には、その日に出てくる場所が取り込んだものでも入ります。

```json
{
  "event": "places.snapshot", "formatVersion": 1, "app": "Trode",
  "installationId": "0b9f…", "deliveryId": "…", "sentAt": "2026-10-05T12:00:03+09:00",
  "data": {
    "detail": "full",
    "places": [
      {"id": 1, "name": "自宅", "nameSource": "category", "category": "HOME", "categorySource": "auto",
       "userName": null, "poiName": null, "poiType": null,
       "address": "東京都千代田区丸の内1丁目9", "addressShort": "千代田区丸の内1丁目",
       "latitude": 35.681236, "longitude": 139.767125, "radiusMeters": 60},
      {"id": 2, "name": "いつものカフェ", "nameSource": "user", "category": "NONE", "categorySource": null,
       "userName": "いつものカフェ", "poiName": "スターバックス 丸の内店", "poiType": "amenity=cafe",
       "address": null, "addressShort": null,
       "latitude": 35.682001, "longitude": 139.766012, "radiusMeters": 40}
    ]
  }
}
```

| フィールド | 内容 |
|-----------|------|
| `name` | 表示名（ユーザーが付けた名前 > 自宅/職場 > 施設名 > 住所） |
| `nameSource` | `name` の出どころ: `user` / `category` / `poi` / `address` / `none` |
| `category` | `HOME` / `WORK` / `OTHER` / `NONE`（ユーザー指定 > 自動推定） |
| `categorySource` | `user`（手動で設定）/ `auto`（滞在履歴から推定）/ `null` |
| `poiName` / `poiType` | 近くの施設の名前と種類。種類は検索先で書式が違う: OpenStreetMap はタグ（例: `amenity=cafe`, `railway=station`）、OpenPOI API は `openpoi:` と分類（例: `openpoi:cafe`, `openpoi:station`）、FSQ OS Places は `fsq:` とカテゴリの階層（例: `fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe`） |
| `address` / `addressShort` | 逆ジオコーディング済みの住所 |
| `latitude` / `longitude` / `radiusMeters` | 場所の中心と半径（「名前と住所だけ」では送らない） |

### `timeline.day`

```json
{
  "event": "timeline.day", "formatVersion": 1, "app": "Trode",
  "installationId": "0b9f…", "deliveryId": "…", "sentAt": "2026-10-05T12:00:05+09:00",
  "data": {
    "date": "2026-10-05",
    "timezone": "Asia/Tokyo",
    "detail": "full",
    "isFinal": false,
    "summary": {
      "visits": 3, "trips": 1, "distanceMeters": 850, "gapMinutes": 0,
      "byMode": {"WALKING": {"minutes": 12, "distanceMeters": 850}},
      "minutesByCategory": {"HOME": 540, "OTHER": 48}
    },
    "places": [ /* この日に参照する場所（places.snapshot と同じ形） */ ],
    "timeline": [
      {"type": "visit", "start": "2026-10-05T00:00:00+09:00", "end": "2026-10-05T09:00:00+09:00",
       "minutes": 540, "startsBeforeDay": true,
       "placeId": 1, "placeName": "自宅", "category": "HOME", "latitude": 35.681236, "longitude": 139.767125},
      {"type": "trip", "start": "2026-10-05T09:00:00+09:00", "end": "2026-10-05T09:12:00+09:00", "minutes": 12,
       "mode": "WALKING", "modeLabel": "徒歩", "inferred": null, "distanceMeters": 850, "averageSpeedKmh": 4.3,
       "fromPlaceId": 1, "toPlaceId": 2, "path": "_}rtE_mkoYgE?…", "pathPoints": 14},
      {"type": "visit", "start": "2026-10-05T09:12:00+09:00", "end": "2026-10-05T10:00:00+09:00", "minutes": 48,
       "ongoing": true, "placeId": 2, "placeName": "いつものカフェ", "category": "NONE",
       "latitude": 35.682001, "longitude": 139.766012}
    ]
  }
}
```

| フィールド | 内容 |
|-----------|------|
| `date` | 端末のタイムゾーンでの日付（保存のキー） |
| `isFinal` | `true` ならこの日は確定（原則もう送られない。手で直したときなどは、もう一度 `isFinal: true` で届くので上書きする） |
| `summary.byMode` | 移動手段（`WALKING` / `RUNNING` / `BICYCLE` / `VEHICLE`）ごとの時間と距離 |
| `summary.minutesByCategory` | 自宅 / 職場 / その他での滞在時間（種別のない場所は `OTHER`） |
| `places` | この日に参照する場所。受信側が日だけを保存しても名前を引けるように付けている（最新の名前は `places.snapshot` で） |

`timeline` の要素（時刻順）:

| `type` | 共通 | 固有のフィールド |
|--------|------|-----------------|
| `visit` | `start`, `end`, `minutes`, `startsBeforeDay`※, `endsAfterDay`※, `ongoing`※ | `placeId`（未登録の場所なら `null`）, `placeName`（送信時点の名前）, `category`, `latitude`, `longitude` |
| `trip` | 同上 | `mode`, `modeLabel`, `inferred`（地下鉄の推定なら `UNDERGROUND`、飛行機とみなした移動なら `FLIGHT`、船とみなした移動なら `SHIP`）, `distanceMeters`, `averageSpeedKmh`, `fromPlaceId`, `toPlaceId`, `path`, `pathPoints`, `corrected`※ |
| `gap` | 同上 | なし（位置情報が長時間途切れた区間） |

※ `true` のときだけ付きます。

- `startsBeforeDay` / `endsAfterDay`: 0時で切った印。`start` / `end` は実際の到着・出発時刻ではありません
- `ongoing`: 今も続いている（`end` はその時点まで）
- `modeLabel` と、`name`・`placeName` のうち「自宅」「職場」「名称未設定の場所」は、アプリの画面の言語（日本語か英語）で書きます。
  受信側で見分けるときは、言語で変わらない `mode`・`category`・`nameSource` を使ってください
- `modeLabel` は、送信時点でタイムラインの一覧に出ている名前です。`mode` が `VEHICLE` の移動は、乗り物が分かっていれば「電車」「車」「バス」「地下鉄」など、
  分からなければ「車/電車」になります。手で直した日は確定版を送り直します。
  確定版を送った後に、地図で電車か車かが分かっただけの日と、別の日の手直しで推定（「同じ区間の移動から推定」）が変わっただけの日は送り直しません。
  今の名前にそろえたいときは、設定の「過去の記録を送る」で送り直せます
- `corrected`: ユーザーが移動手段を手で直した（`mode` はユーザーの指定で、自動判定より確か）
- `fromPlaceId` / `toPlaceId`: その移動の前後の滞在先（その日の中で見つからなければ `null`）。
  乗り換え（徒歩 → 電車 → 徒歩）はそれぞれの区間に同じ値が入ります
- `path`: [Encoded Polyline](https://developers.google.com/maps/documentation/utilities/polylinealgorithm)（精度 1e-5、約10m に間引き）。「経路まで」のときだけ
- 「名前と住所だけ」では `latitude` / `longitude` / `path` を送りません

### `status`

今の状態。到着・出発のときと定期送信のたびに送ります（「1日1回」では送りません）。受信側は最新の1件で置き換えてください。

```json
{
  "event": "status", "formatVersion": 1, "app": "Trode",
  "installationId": "0b9f…", "deliveryId": "…", "sentAt": "2026-10-05T10:00:04+09:00",
  "data": {
    "state": "visit", "since": "2026-10-05T09:12:00+09:00", "ongoing": true,
    "placeId": 2, "placeName": "いつものカフェ", "category": "NONE",
    "lastLocationAt": "2026-10-05T09:58:41+09:00",
    "latitude": 35.682012, "longitude": 139.766020, "accuracyMeters": 12,
    "trackingEnabled": true
  }
}
```

| フィールド | 内容 |
|-----------|------|
| `state` | `visit`（滞在中）/ `trip`（移動中）/ `unknown`（今日の記録がない・記録なしの区間） |
| `since` | 今の滞在・移動が始まった時刻 |
| `ongoing` | 今も続いているか（`false` なら記録が止まった時点の最後の区間） |
| `placeId` / `placeName` / `category` | 滞在中の場所（`state` が `visit` のとき） |
| `mode` / `modeLabel` / `fromPlaceId` | 移動手段と出発した場所（`state` が `trip` のとき） |
| `lastLocationAt` | 最後に位置が記録された時刻。これが古ければ記録が止まっている |
| `latitude` / `longitude` / `accuracyMeters` | 最後に記録された位置（「名前と住所だけ」では送らない） |
| `trackingEnabled` | アプリで記録がオンになっているか |

### `ping`

設定画面の「テスト送信」で送ります。2xx を返すだけで構いません。

```json
{"event": "ping", "formatVersion": 1, "app": "Trode", "installationId": "…", "deliveryId": "…", "sentAt": "…",
 "data": {"message": "Trode からのテスト送信です"}}
```

## 受信側の保存の例

| 保存先 | キー | 内容 |
|-------|------|------|
| 場所 | `(installationId, id)` | `places.snapshot` の各要素で置き換え |
| 今の状態 | `installationId` | `status` の `data` で置き換え |
| 日 | `(installationId, date)` | `timeline.day` の `data` を丸ごと置き換え |

日の本文の `placeName` は送信時点の名前なので、表示や検索は場所のテーブルの最新の `name` を使ってください。
RDB なら「場所」と「日（JSON 列）」の2テーブル、ファイルなら [`server/trode_store.py`](../server/trode_store.py) のように
`<installationId>/places.json` と `<installationId>/days/YYYY-MM-DD.json` で足ります。

## プライバシー

送信を有効にすると、**自宅を含む滞在場所と時刻** が送信先へ送られます（設定によっては座標と移動経路も）。
施設名の自動取得のような「自宅の位置は送らない」配慮はしません。
自分で管理しているサーバーなど信頼できる送信先だけを設定し、HTTPS と署名シークレットを使ってください。
