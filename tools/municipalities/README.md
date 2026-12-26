# 市区町村の境界データ

場所タブの「市区町村」（訪れた市区町村の塗り分け）で使う `app/src/main/resources/municipality_borders.bin` の作り方です。

- 出典: [国土数値情報（行政区域データ N03）](https://nlftp.mlit.go.jp/ksj/gml/datalist/KsjTmplt-N03-2025.html)（国土交通省、CC BY 4.0）を加工。2025年1月1日時点の全国版
- 中身: 全国 1,741 市区町村（政令指定都市は市まで、東京23区は区ごと）と、数には入れない北方領土の6村。境目は約70m の誤差で間引いてある
- アプリでは `timeline/MunicipalityMap.kt` が読む。形式は `pack.py` の先頭に書いてある

## 作り直す

1. 上のページから全国版の zip をダウンロードし、シェープファイル（`N03-20250101.shp` など）を取り出す
2. `./simplify.sh N03-20250101.shp muni.topo.json`（[mapshaper](https://github.com/mbloch/mapshaper) が要る。`npm install -g mapshaper`）
3. `python3 pack.py muni.topo.json ../../app/src/main/resources/municipality_borders.bin`（標準ライブラリだけで動く。約30秒）
4. `./gradlew :app:testDebugUnitTest --tests '*MunicipalityMapTest'`（市区町村の数・主な駅の位置・住所から読む一覧との名前の一致を確かめる）

合併で市区町村の数が変わったら、`MunicipalityMapTest` の数と `app/src/main/resources/municipalities.txt`（住所から市区町村を読む一覧）も合わせて直します。
