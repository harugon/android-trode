# FSQ OS Places の端末用ファイルを作る

Trode の施設名の検索先「FSQ OS Places」は、Foursquare の公開データ
[FSQ OS Places](https://docs.foursquare.com/data-products/docs/fsq-places-open-source)（Apache 2.0）を端末に取り込んで、端末の中で引きます。
アプリには入れず、使う人が初回の案内か「設定 → 地域データ」で国を選んでダウンロードします（検索先の初期値は FSQ OS Places）。
編集画面でその都度選ぶこともできます。アプリから Foursquare に座標や認証情報を送ることはありません。
SQLite を手動で取り込むとそちらを優先し、削除するとダウンロードしたデータに戻ります。

以下はデータを作成する人向けの手順です。

## 1. データを取得する

FSQ OS Places は Foursquare の Places Portal から配布されています（無料のアカウントが要ります）。
[Access FSQ OS Places](https://docs.foursquare.com/data-products/docs/access-fsq-os-places) に沿って、
Places Portal の接続例で Iceberg カタログを開きます。DuckDB でカタログ名を `places` にした場合は、
次の SQL で日本の分だけを手元に保存できます。アクセストークンは APK やリポジトリに含めません。

```sql
COPY (
    SELECT country, date_closed, unresolved_flags, fsq_place_id, name, latitude, longitude,
           fsq_category_labels, address, locality, tel, website, date_refreshed
    FROM places.datasets.places_os
    WHERE country = 'JP'
) TO 'jp.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);
```

## 2. 日本の分の SQLite にする

```sh
pip install duckdb
python3 tools/fsq/build_jp_sqlite.py --parquet jp.parquet --release 2026-11-17 --out fsq_places_jp.sqlite
```

- `--release` にはダウンロードしたリリースの日付を入れます（アプリの設定に表示されます）
- 残すのは `country = 'JP'` で、閉店日（`date_closed`）がなく、`unresolved_flags` に `closed`・`delete`・`doesnt_exist`・`duplicate` がない施設です
- 列は `fsq_place_id`・名前・緯度経度・分類（`fsq_category_labels` の先頭）・住所・市区町村・電話・Web サイト・更新日です

### 容量を減らす場合

```sh
python3 tools/fsq/compact_sqlite.py fsq_places_jp.sqlite --out fsq_places_jp_compact.sqlite
```

軽量版は、アプリが検索に使う施設 ID・名前・緯度・経度・分類を残します。
分類名を別の表にまとめ、24桁の小文字の16進 ID は12バイトで保存します。
緯度・経度順に並べた表をビューから読むので、アプリには元と同じ5列が返ります。
住所・市区町村・電話・Web サイト・更新日も使う場合は標準版を残してください。

2026年11月版の日本分は標準版が 1,110.47 MB、軽量版が 288.93 MB です。

## 3. 地域データ（アプリからダウンロードするもの）を作る

アプリが直接読めるファイル（`.fsqp`）を、国や地域ごとに作ります。どの国をまとめるかは [regions.json](regions.json) です。

- 世界を、1つが200MB未満で、なるべく細かくならないまとまりに分けています（近い国どうし）。国の並びは施設の多い順で、アプリでは先頭の4つを名前に出します。
- アプリが国境のデータで判定する国は、必ずどれか1つに入れます。フランスの海外県やボネールのように、国境のデータでは本国に含まれる所は、本国と同じまとまりに入れます（`CountryMapTest` で確かめます）。

```sh
pip install duckdb
python3 tools/fsq/build_regions.py --parquet us.parquet --release 2026-12-17 --group us --out dist
```

- 0.02度四方の区画ごとに zlib で圧縮し、区画の索引と分類表を先頭に置きます。アプリはファイルを直接マッピングし、問い合わせの周辺だけを展開します。
- アメリカ・インドネシア・トルコは、[regions.json](regions.json) の `parts` に書いた地方のまとまりで分けます。使う人がどれを選べばよいか分かるようにするためで、アプリでは入っている地方の先頭の4つを例に出します（よく探される所から並べます）。
  - アメリカ: 国勢調査局の地域の分け方をもとにした5つ（`us-west`・`us-northeast` など）。ワシントンD.C.・メリーランド・デラウェアは北東部に入れてあります
  - インドネシア: ジャワ島（`id-java`）と、それ以外（`id-outside-java`。東ティモールを含む）
  - トルコ: 西部（`tr-marmara-aegean`。マルマラ・エーゲ海）と、中部・東部（`tr-central-east`）
- まとまりの地方を入れ替えるときは、`parts` の名前（`id`）も変えます。アプリは名前で見分けるので、同じ名前のままだと、前のデータを入れた端末が、新しい範囲も入っているとみなします。`merge_catalog.py` が、すぐ前の一覧と比べて止めます。
- どの地方の施設かは、データの州の欄ではなく、アプリと同じ境界（[tools/areas](../areas/README.md)）で決めます。境目から約5km までは、となりのまとまりにも入れます。1つが190MBを超えたら止まるので、分け方を見直します。
- ほかの国で1つが190MBを超えるものは、施設の数がほぼ同じになる経度で自動で分けます（`br-west`・`br-east` など。4つ以上は `br-1` のような西からの番号）。そのままでは使う人が選びにくいので、できたら `parts` に地方の分け方を書きます。Google Play は、200MBを超えるパックをモバイル回線で受け取る前に確認を求めるためです。
- ID は小文字の16進24桁を12バイトで保存します。それ以外の形式の施設は除きます（全体の1%を超えたら形式が変わったとみなして止めます）。座標は小数点以下6桁に丸めます。
- データを配布するときは、`app/src/main/assets/licenses/fsq/` の LICENSE と2つの NOTICE も一緒に渡します（アプリにも入っています）。

### GitHub Actions で更新する

1. リポジトリの Settings → Secrets and variables → Actions → **Secrets** に、Places Portal のアクセストークンを `FSQ_ACCESS_TOKEN` として登録します。値は YAML や Variables に書きません。
2. Actions → **FSQ 地域データの更新** → Run workflow で `main` を選びます。作り直すまとまりを空白区切りで指定できます（例: `us east-asia oceania`。空なら全部）。
   [fsq.yml](../../.github/workflows/fsq.yml) は取得ステップだけにトークンを渡します。できたデータと配布文書、新しい一覧（`regions.json`）を、データ専用のプレリリース `fsq-<日付>-<実行番号>` に置きます。公開済みのアプリには影響しません。
3. 実行結果の Summary に出たコマンドで `app/src/main/assets/regions.json` を置き換え、コミットします。次のリリースから、アプリの「地域データ」に出ます。

一覧には大きさと SHA-256 を書くので、アプリも [release.yml](../../.github/workflows/release.yml) も、中身が違うファイルを受け付けません。
Google Play 用の AAB には [fetch_regions.py](fetch_regions.py) で一覧の全部を入れます（Asset Pack。使う人が選んだものだけが端末に届きます）。
古い版のアプリは古い一覧のタグから受け取るので、使われている間は前のプレリリースを消さないでください。

## 4. SQLite を手動で取り込む場合

取り込めるのは、APK を直接配る版（GitHub Releases か、自分でビルドしたもの）だけです。Google Play 版には出しません。

標準版か軽量版のどちらか一方の SQLite を端末に送り（USB・クラウドドライブなど）、
アプリの「設定 → 場所と移動 → FSQ OS Places のデータ」で選びます。
取り込んだら「施設名の検索先」で FSQ OS Places を選ぶと、施設名の自動取得と編集画面の「近くの施設」で使えます。

ファイルは端末のアプリ専用の領域（バックアップに入らない場所）に写します。新しいリリースを取り込むと入れ替わります。

## 出典の表示

施設名には「出典: Foursquare OS Places（Apache 2.0）」を添えます（アプリの「設定 → アプリについて」にも出します）。
