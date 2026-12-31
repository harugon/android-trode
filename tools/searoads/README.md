# 海の上の道路と、国境のデータにない陸地

船に乗ったかを「岸から離れた海の上を通ったか」で見分けるとき（`timeline/Voyages.kt`）に、橋・海底トンネルを通る車や電車と取り違えないための
`app/src/main/resources/sea_roads.bin` の作り方です。

- 出典: [Natural Earth](https://www.naturalearthdata.com/) の 1:10m「Roads」「Railroads」「Land」「Admin 0 – Countries（日本の立場の版）」（パブリックドメイン）を加工
- 中身: 道路・鉄道のうち海の上を通る区間と、手で足した橋・海底トンネル（`pack.py` の `MANUAL`）。どの国とも決められない土地（ゴラン高原など）と、国境のデータにない島
- 足りない橋は `MANUAL` に、通る点と半径を足す

## 作り直す

1. [natural-earth-vector](https://github.com/nvkelso/natural-earth-vector/tree/master/geojson) の `ne_10m_roads`・`ne_10m_railroads`・`ne_10m_land`・`ne_10m_admin_0_countries_jpn`（.geojson）を1つのフォルダーに置く
2. `python3 pack.py フォルダー ../../app/src/main/resources/sea_roads.bin`（`pip install shapely numpy`）
3. `./gradlew :app:testDebugUnitTest --tests '*VoyagesTest'`
