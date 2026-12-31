# アメリカの州の境界データ

州のまとまりで分けた施設データ（[tools/fsq](../fsq/README.md)）の、どれにその場所が入っているかを見分ける `app/src/main/resources/us_state_borders.bin` の作り方です。

- 出典: 米国国勢調査局（U.S. Census Bureau）の Cartographic Boundary Files 2024 年版、州の 1:500,000（パブリックドメイン）を加工
- 中身: 50州とワシントンD.C.（`CA` のような2文字の符号）。境目は約200m の誤差で間引いてある
- アプリでは `timeline/CountryMap.kt` の `loadStates` が、施設データを作るときは `tools/fsq/states.py` が、同じファイルを読む（分け方と調べ方がずれないように）。形式は市区町村と同じ（[`tools/municipalities/pack.py`](../municipalities/pack.py) の先頭）

Natural Earth の州の境界は、川沿いで1km ほどずれ、セントルイスやシンシナティの中心が隣の州になるので使いません。

## 作り直す

1. [州の境界の zip](https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_state_500k.zip) をダウンロードして開く
2. `./simplify.sh cb_2024_us_state_500k.shp states.topo.json`（[mapshaper](https://github.com/mbloch/mapshaper) が要る。`npm install -g mapshaper`）
3. `python3 ../municipalities/pack.py states.topo.json ../../app/src/main/resources/us_state_borders.bin`
4. `./gradlew :app:testDebugUnitTest --tests '*CountryMapTest'` と `python3 -m unittest discover -s tools/fsq`
