# FSQ OS Places の端末用ファイルを作る

Trode の施設名の検索先「FSQ OS Places」は、Foursquare の公開データ
[FSQ OS Places](https://docs.foursquare.com/data-products/docs/fsq-places-open-source)（Apache 2.0）を端末に取り込んで、端末の中で引きます。
日本版を同梱した Release APK は、そのまま使えます（設定の「場所と移動 → 施設名の検索先」の初期値が FSQ OS Places）。
編集画面でその都度選ぶこともできます。アプリから Foursquare に座標や認証情報を送ることはありません。
SQLite を手動で取り込むとそちらを優先し、削除すると同梱データに戻ります。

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

## 3. Release APK に含める

軽量版から、APK の中で直接読めるファイルを作ります（Python 3.10 以上）。

```sh
dir=app/src/release/assets/fsq
python3 tools/fsq/pack_apk.py fsq_places_jp_compact.sqlite --out "$dir/jp.fsqp"
sha256sum "$dir/jp.fsqp"
./gradlew :app:assembleRelease
```

- `jp.fsqp` は Git の追跡対象外です。データを配布するときは同じフォルダにある LICENSE と2つの NOTICE も一緒に渡します。
- ID は小文字の16進24桁を12バイトで保存します。それ以外の形式の ID の施設は除き、件数を表示します（全体の1%を超えたら形式が変わったとみなして止めます）。座標は小数点以下6桁に丸めます。区画の索引と分類表を先頭に置き、区画ごとに zlib で圧縮します。
- `noCompress` を指定して、Android で APK 内のファイルを直接マッピングします。問い合わせの周辺だけを展開し、端末への別途コピーは不要です。
- 同梱しない場合はこのファイルを置かずにビルドします。Debug APK には入りません。

### GitHub Actions での正式版

1. リポジトリの Settings → Secrets and variables → Actions → **Secrets** に、Places Portal のアクセストークンを `FSQ_ACCESS_TOKEN` として登録します。値は YAML や Variables に書きません。
2. データを更新するときだけ、Actions → **FSQ 日本版データの更新** → Run workflow で `main` を選びます。
   [fsq.yml](../../.github/workflows/fsq.yml) は取得ステップだけにトークンを渡し、日本分を変換します。
   `jp.fsqp` と配布文書3点をデータ専用のプレリリース `fsq-jp-<SHA-256>` に保存します。公開済みのアプリには影響しません。
3. 実行結果の Summary に出た SHA-256 を同じ設定画面の **Variables** で `FSQ_JP_SHA256` に設定します。データの版を替えるときだけ更新します。

次のリリースのビルドから [release.yml](../../.github/workflows/release.yml) が自動発行の `GITHUB_TOKEN` でデータを取得し、ダイジェストを検証して同梱します。
変数が未設定なら同梱せず、設定済みで取得や照合に失敗したらリリースを止めます。トークンの期限切れは次回のデータ取得にだけ影響します。
データは APK の一部なので、データが同じでも、更新のたびに APK 全体の取得になります。

## 4. SQLite を手動で取り込む場合

標準版か軽量版のどちらか一方の SQLite を端末に送り（USB・クラウドドライブなど）、
アプリの「設定 → 場所と移動 → FSQ OS Places のデータ」で選びます。
取り込んだら「施設名の検索先」で FSQ OS Places を選ぶと、施設名の自動取得と編集画面の「近くの施設」で使えます。

ファイルは端末のアプリ専用の領域（バックアップに入らない場所）に写します。新しいリリースを取り込むと入れ替わります。

## 出典の表示

施設名には「出典: Foursquare OS Places（Apache 2.0）」を添えます（アプリの「設定 → アプリについて」にも出します）。
