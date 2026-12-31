# 空港の位置とタイムゾーンのデータ

次の2つを端末の中だけで調べるのに使う `app/src/main/resources/airports.bin` の作り方です。

- 飛行機に乗ったかの判定の補助（空白の前後が空港か。`timeline/Flights.kt`）
- 滞在・移動の時刻を現地時間で出すための、場所のタイムゾーン（同じ国でいちばん近い空港のもの。`timeline/LocalZones.kt`）

出典は [airportsdata](https://github.com/mborsetti/airportsdata)（20261229 版。MIT License、Copyright (c) 2020- Mike Borsetti。[mwgg/Airports](https://github.com/mwgg/Airports) のデータを含む）です。
元のデータの位置が違う空港（移転した新石垣空港・ブリュッセル空港）は、`pack.py` の `MOVED` で直しています。
ライセンスの全文は [`app/src/main/assets/licenses/airportsdata_MIT.txt`](../../app/src/main/assets/licenses/airportsdata_MIT.txt) にあります。

## 作り直す

1. `pip download airportsdata --no-deps` で取った wheel を開き、`airportsdata/airports.csv` を取り出す
2. `python3 pack.py airports.csv ../../app/src/main/resources/airports.bin`
3. `./gradlew :app:testDebugUnitTest --tests '*FlightsTest' --tests '*LocalZonesTest'`
