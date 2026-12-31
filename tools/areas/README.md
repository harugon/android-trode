# 大きい国の中の地方の境界データ

国をいくつかに分けた施設データ（[tools/fsq](../fsq/README.md)）の、どれにその場所が入っているかを見分ける `app/src/main/resources/area_borders.bin` の作り方です。

| 国 | 地方 | 出典（どちらもパブリックドメイン。加工している） | 間引きの誤差 |
|---|---|---|---|
| アメリカ | 50州とワシントンD.C. | 米国国勢調査局（U.S. Census Bureau）の Cartographic Boundary Files 2024 年版、州の 1:500,000 | 約200m |
| インドネシア（と東ティモール） | 島 | [Natural Earth](https://www.naturalearthdata.com/) 5.1.1 の 1:10m「Admin 1 – States, Provinces」 | 約500m |
| トルコ | 地理的な7地方 | 同上 | 約500m |

- 地方は `US-CA`・`ID-JW` のように、国の符号を付けて表す。州や県をどの地方にまとめるかは [areas.js](areas.js)
- アプリでは `timeline/CountryMap.kt` の `loadAreas` が、施設データを作るときは `tools/fsq/areas.py` が、同じファイルを読む（分け方と調べ方がずれないように）。形式は市区町村と同じ（[`tools/municipalities/pack.py`](../municipalities/pack.py) の先頭）
- Natural Earth の州の境界は川沿いで1km ほどずれ、セントルイスやシンシナティの中心が隣の州になるので、アメリカには使わない

## 作り直す

1. [アメリカの州の zip](https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_state_500k.zip) と [Natural Earth の州・県の zip](https://naciscdn.org/naturalearth/10m/cultural/ne_10m_admin_1_states_provinces.zip) をダウンロードして開く
2. `./simplify.sh cb_2024_us_state_500k.shp ne_10m_admin_1_states_provinces.shp areas.topo.json`（[mapshaper](https://github.com/mbloch/mapshaper) が要る。`npm install -g mapshaper`）
3. `python3 ../municipalities/pack.py areas.topo.json ../../app/src/main/resources/area_borders.bin`
4. `./gradlew :app:testDebugUnitTest --tests '*CountryMapTest'` と `python3 -m unittest discover -s tools/fsq`

## 国を足すとき

`areas.js` と `simplify.sh` に国を足して作り直し、`tools/fsq/regions.json` の `parts`、`CountryMap.WITH_AREAS`、`RegionAreas`（地方の名前）、`RegionTexts`（まとまりの名前）にも足す。そろっていなければ `RegionPackTest` が失敗する。
