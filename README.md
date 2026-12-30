<p align="center">
  <img src="docs/brand/hero.svg" width="100%" alt="Trode。Your day, in tracks. 蛍光ピンクの地を、足あとが右上へ歩いていく">
</p>

# Trode

**きょうの踏み跡を、自動で。**

通った道といた場所を自動で記録し、1日の地図とタイムラインにする Android アプリです。
（Your day, in tracks. An Android app that records where you go and where you stay, and turns each day into a map and a timeline.）

<p align="center">
  <img src="docs/images/timeline-light.webp" width="260" alt="タイムライン（ライト）。架空の1日">
  <img src="docs/images/timeline-dark.webp" width="260" alt="タイムライン（ダーク）。架空の1日">
</p>

- **自動で記録**: 歩き・走り・自転車・車/電車と、滞在した場所を見分けます。乗った路線や場所に「合っている」と答えたり直したりすると、次からの選び方に生かします。移動は手段ごとの跡の形（靴底の刻み・線の太さ・線路）と色で描きます
- **直せる**: 移動手段、滞在の時刻・場所・区切りを後から直せて、直した内容は判定をやり直しても残ります
- **振り返れる**: 1日のリプレイ、統計（日・週・月・年）、年間のまとめ、行った市区町村（海外は国）と乗った鉄道の塗り分け、ふだんの言葉での検索
- **持ち出せる**: GPX / CSV / JSON への書き出し、バックアップと復元、[Webhook](docs/webhook.md) で自分のサーバーへ送信、Google マップのタイムラインの取り込み

<p align="center">
  <img src="docs/images/edit-menu.webp" width="260" alt="滞在を編集。この滞在だけを変えるか、場所そのものを変えるかを分けて選ぶ。架空の1日">
  <img src="docs/images/edit-time.webp" width="260" alt="時刻を変更。変更した後の長さと前後の区間を、保存する前に確かめる。架空の1日">
  <img src="docs/images/edit-join.webp" width="260" alt="滞在を結合。結合する区間と残す場所を選ぶ。架空の1日">
</p>

> 開発中です。データの形式や画面は変わることがあります。

## 旅のムービー

「統計」右上の「旅のムービー」で、複数日の移動をまとめて再生できます。タイムラインの1日リプレイとは独立しています。

1. 「今日」「7日間」「今月」「今年」を選ぶか、開始日と終了日を指定します。
2. 動画の長さ（5・15・30・60・90・120秒）と画面比率（正方形・横長・縦長）を選びます。自動カメラは全体から経路に寄り、最後に引いて全体を見せます。「追従」「全体」にも切り替えられます。
   「地図の範囲」は「県くらい」（短い辺に約150 km。初期設定）「国くらい」（約2,000 km）「経路に合わせる」から選べます。短い旅でも、カメラが寄ったときも、選んだ範囲より細かくは映しません。「国くらい」では、左上の地名も市区町村ではなく都道府県にします。「経路に合わせる」だけは、道が分かるほど寄ることがあります。
3. 地図は OpenFreeMap のダーク・ライト・カラー、または端末内の境界データで描くオフライン地図を使えます。軌跡は移動手段別・月別・ピンク単色から選べます。測位の空白はつなぎません。
4. 自宅として登録・推定された場所は初期設定で半径500 m以内を通る線を除外します。職場も追加できます。非表示にした線は距離にも含めません。場所が見つからない場合は画面に案内が出ます。共有前に日付・地名・経路を確認してください。
5. 再生ボタンやスライダーで確認して「MP4に書き出す」を押します。端末の Movies/Trode に保存します（1080 × 1080、1920 × 1080、1080 × 1920、24 fps、音声なし）。保存後に共有先を選べます。

最後の集計は、表示した経路の代表点から地域ごとに異なる日付を数え、上位4地域を表示します。日本は都道府県、海外は国で集計します。通過を含む目安で、飛行中の点は除きます。

## カスタム地図

「設定 → 地図と表示 → 地図のスタイル → カスタム地図を追加」で地図名と出典を入力します。「Style JSON」で「Trode Midnight の例を入力」を押すと、OpenFreeMap のタイルを使う濃紺の地図を試せます。

- **Style JSON** は MapLibre Style Spec v8 の JSON を貼り付けるか、直接取得できる HTTPS URL を指定します。URL は保存時に1回だけ読み込みます（上限2 MiB、転送なし）。スタイルの各参照先には HTTPS の絶対 URL を使ってください。複数レイヤーの配色や文字もここで指定できます。
- **XYZ** は256 pxの画像タイル、**MVT** はベクタータイルの HTTPS URL に `{z}/{x}/{y}` を含めます。MVT は表示する source-layer を1つ指定します。
- **PMTiles** は端末内の v3 ファイル（PNG・JPEG・WebP・MVT）をアプリ内にコピーします。MVT の場合は source-layer を1つ指定します。元のファイルは変更しません。

場所の名前と訪れた順番の番号は、スタイルが使っているフォントで地図に重ねます。XYZ・MVT・PMTiles と、フォントの指定がないスタイルでは、印だけを出します。

保存した地図で「通常地図」「旅のムービー」を個別に選びます。もう一度押すと標準地図へ戻ります。通常地図でカスタム地図を選んでいる間は、ダークモードの自動切り替えより優先します。動画利用を確認した地図はムービー画面からも選べます。地図サービスによっては動画への利用、ロゴ、出典の条件が異なるので、条件を満たせる地図だけを使ってください。

登録したスタイルやコピーはバックアップ・端末間転送の対象外です。登録を削除するとアプリ内のコピーも消えます。地図には公開用の URL を使い、秘密のキーは含めないでください。表示する通信先はスタイルに直接記載されたホストです。タイル定義などがさらに別の提供元を参照することがあります。

## データの扱い

記録した位置・場所・タイムラインは端末の中に保存し、開発者のサーバーには送りません（開発者のサーバーはありません）。
地図の表示や、設定でオンにした機能（施設名の検索先・Webhook・Dropbox など）では、外部のサービスと通信します。
何を・どこへ・いつ送るかは [プライバシーポリシー](docs/privacy-policy.md)（[English](docs/privacy-policy.en.md)） にすべて書いています。

このリポジトリをそのままビルドしたアプリには、利用状況の計測とクラッシュの送信の仕組みは**入りません**（下の「任意の設定」で送信先を渡したときだけ入り、入れても同意するまで送りません）。

## 動く環境

- Android 15（API 35）以上
- Google Play 開発者サービス（位置と行動の認識に使います）
- 画面は日本語と英語です。日本語以外の端末では英語になり、端末の設定の「アプリの言語」で変えられます（「履歴に聞く」は日本語だけ）

## ビルド

JDK 17 と Android SDK が要ります。鍵やトークンがなくてもビルドできます。

```bash
./gradlew :app:assembleDebug         # デバッグ版
./gradlew :app:testDebugUnitTest     # 単体テスト（テスト名が日本語なので、LANG=C.UTF-8 などの UTF-8 のロケールで）
```

### 任意の設定

`local.properties`（Git に入りません）か環境変数で渡します。渡さなければ、その機能がアプリに出ないだけです。

| `local.properties` | 環境変数 | 使うもの |
|---|---|---|
| `dropbox.appKey` | `DROPBOX_APP_KEY` | Dropbox への自動バックアップ（App key。シークレットは使いません） |
| `openplaces.api.key` | `OPEN_PLACES_API_KEY` | Open Places での施設の検索 |
| `support.email` | `TRODE_SUPPORT_EMAIL` | 不具合の報告の宛先 |
| `update.baseUrl` | `TRODE_UPDATE_BASE_URL` | アプリの中からの更新 |
| `app/google-services.json` を置く | | 利用状況の計測とクラッシュの送信（Firebase。どちらも同意した人だけ） |

Mapbox の地図は、アプリの設定で自分の公開トークン（`pk.`）を入れると使えます。

### リリース版の署名

署名鍵は自分で作り、**リポジトリには絶対に入れないでください**。`local.properties` の `release.storeFile`・`release.storePassword`・`release.keyAlias`・`release.keyPassword`
（または [release.yml](.github/workflows/release.yml) に書いた GitHub の Secrets）で渡します。渡さなければ、署名のない APK ができます。
`main` に入ると、同じ鍵で署名した APK を GitHub Releases に置きます。配信先の URL を渡して作った配布版は、アプリの中から新しい版を入れられます。手順は [docs/release.md](docs/release.md) にあります。

```bash
keytool -genkeypair -v -keystore ~/trode-release.jks -alias trode -keyalg RSA -keysize 4096 -validity 10000
```

鍵をなくすと、入れてあるアプリを上書きで更新できなくなります。複数の場所に保管してください。

## 中を知る

| | |
|---|---|
| [docs/internals.md](docs/internals.md) | 記録・判定・保存・画面のしくみと、そう決めた理由 |
| [docs/brand/](docs/brand/README.md) | ブランドガイド（名前・ロゴ・アイコン・配色・跡の形と、その SVG） |
| [docs/ui-guidelines.md](docs/ui-guidelines.md) | 色・跡の形・文字・部品の基準 |
| [docs/webhook.md](docs/webhook.md) | 外部連携（Webhook）で送る内容 |
| [server/](server/README.md) | Webhook を受け取って MCP で読めるようにするサンプル |
| [tools/](tools) | 地図・鉄道・施設のデータを作る道具と、GPS の記録を見る道具 |

主な技術: Kotlin、Jetpack Compose（Material 3 Expressive）、Hilt、Room、WorkManager、MapLibre Native、Jetpack Glance、Activity Recognition API、ML Kit GenAI（端末の中の Gemini Nano）。

## 使っているデータとソフトウェア

同梱しているデータ・書体・画像と、その出典・ライセンスは [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) にあります。

## ライセンス

Copyright 2026 harugon

Trode のソースは [Apache License 2.0](LICENSE) で公開しています。同梱しているデータ・書体・画像は、それぞれのライセンスに従います（[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）。
