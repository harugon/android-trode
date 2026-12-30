# 国の境界データ

滞在した国を端末の中で見分けるのと、場所タブの「国」（訪れた国の塗り分け）に使う `app/src/main/resources/country_borders.bin` の作り方です。

- 出典: [Natural Earth](https://www.naturalearthdata.com/) 5.1.1 の 1:10m「Admin 0 – Countries」（パブリックドメイン）を加工。領土の描き方は日本の立場の版（`ne_10m_admin_0_countries_jpn`）を使う
- 中身: ISO 3166-1 の符号のある国と地域。境目は約500m の誤差で間引いてある。国の名前は入れず、端末の言語の名前を出す
- アプリでは `timeline/CountryMap.kt` が読む。形式は市区町村と同じ（[`tools/municipalities/pack.py`](../municipalities/pack.py) の先頭）

GADM は、許可のない再配布と商用利用ができないので使いません。

## 作り直す

1. [日本の立場の版の zip](https://naciscdn.org/naturalearth/10m/cultural/ne_10m_admin_0_countries_jpn.zip) をダウンロードして開く
2. `./simplify.sh ne_10m_admin_0_countries_jpn.shp countries.topo.json`（[mapshaper](https://github.com/mbloch/mapshaper) が要る。`npm install -g mapshaper`）
3. `python3 ../municipalities/pack.py countries.topo.json ../../app/src/main/resources/country_borders.bin`
4. `./gradlew :app:testDebugUnitTest --tests '*CountryMapTest'`

## 州・県を足すとき

国ごとに細かく塗り分けるなら、Natural Earth の 1:10m「Admin 1 – States, Provinces」を同じ手順で別のファイルにする。
`BorderLevels` に国の符号とファイルを足すと、世界地図からその国へ切り替えられる。
