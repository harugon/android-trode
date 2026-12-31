# 同梱・利用しているもの

Trode のソースとは別に、それぞれのライセンスで提供されているものです。

## リポジトリと APK に入っているもの

| もの | 場所 | 出典・ライセンス |
|---|---|---|
| 市区町村の境界 | `app/src/main/resources/municipality_borders.bin`・`municipalities.txt` | 「国土数値情報（行政区域データ N03）」（国土交通省）を加工。[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/deed.ja)。作り方は [tools/municipalities](tools/municipalities/README.md) |
| 国の境界 | `app/src/main/resources/country_borders.bin` | [Natural Earth](https://www.naturalearthdata.com/) 5.1.1（パブリックドメイン。日本の立場の版）を加工。作り方は [tools/countries](tools/countries/README.md) |
| 海の上の道路・鉄道と陸地 | `app/src/main/resources/sea_roads.bin` | [Natural Earth](https://www.naturalearthdata.com/) 5.1.x（パブリックドメイン）を加工し、橋・海底トンネルを足した。作り方は [tools/searoads](tools/searoads/README.md) |
| 空港の位置とタイムゾーン | `app/src/main/resources/airports.bin` | [airportsdata](https://github.com/mborsetti/airportsdata) 20261229（MIT License、Copyright (c) 2020- Mike Borsetti）を加工。全文は [airportsdata_MIT.txt](app/src/main/assets/licenses/airportsdata_MIT.txt)。作り方は [tools/airports](tools/airports/README.md) |
| 大きい国の中の地方の境界（アメリカの州、インドネシアの島、トルコの地方） | `app/src/main/resources/area_borders.bin` | 米国国勢調査局（U.S. Census Bureau）の [Cartographic Boundary Files](https://www.census.gov/geographies/mapping-files/time-series/geo/cartographic-boundary.html) 2024 と [Natural Earth](https://www.naturalearthdata.com/) 5.1.1（どちらもパブリックドメイン）を加工。作り方は [tools/areas](tools/areas/README.md) |
| 鉄道の線路と駅 | `app/src/main/resources/railways.bin` | 「国土数値情報（鉄道データ N02）」（国土交通省）を加工。[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/deed.ja)。作り方は [tools/railways](tools/railways/README.md) |
| Google Sans Flex（数字と英字だけを切り出したもの） | `app/src/main/res/font/google_sans_flex.ttf` | SIL Open Font License 1.1。全文は [google_sans_flex_OFL.txt](app/src/main/assets/licenses/google_sans_flex_OFL.txt)。`docs/brand/` の図のロゴと英数字は、この書体の文字を輪郭にしたもの |
| Mapbox のロゴ（Mapbox の地図を選んだときの帰属表示） | `app/src/main/res/drawable-*/mapbox_logo.png` | Mapbox GL JS v1.13.3（BSD-3-Clause、Copyright (c) 2020, Mapbox）の `mapboxgl-ctrl-logo.svg` を書き出したもの。Mapbox の商標です |
| Gradle Wrapper | `gradlew`・`gradlew.bat`・`gradle/wrapper/` | Apache License 2.0 |

`app/src/main/assets/licenses/fsq/` の LICENSE と NOTICE は、FSQ OS Places（Foursquare、Apache License 2.0）を加工した地域データと一緒に配るためのものです。データそのものはこのリポジトリにもアプリにも入っていません（使う人が選んでダウンロードします）。

### Mapbox GL JS のライセンス（ロゴの画像）

```text
Copyright (c) 2020, Mapbox

All rights reserved.

Redistribution and use in source and binary forms, with or without modification,
are permitted provided that the following conditions are met:

    * Redistributions of source code must retain the above copyright notice,
      this list of conditions and the following disclaimer.
    * Redistributions in binary form must reproduce the above copyright notice,
      this list of conditions and the following disclaimer in the documentation
      and/or other materials provided with the distribution.
    * Neither the name of Mapbox GL JS nor the names of its contributors
      may be used to endorse or promote products derived from this software
      without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## 実行するときに読むもの（同梱していません）

地理院タイル（国土地理院）、OpenFreeMap / OpenMapTiles / OpenStreetMap（ODbL）、Mapbox、Overpass API、OpenPOI API、Open Places API、Wikipedia・Wikidata・Wikimedia Commons。
出典の表示はアプリの「設定 → アプリについて → 地図・施設データの出典」と、地図・場所の画面にあります。

## ライブラリ

使っているライブラリと版は [gradle/libs.versions.toml](gradle/libs.versions.toml) にあります。Google Play 開発者サービス・ML Kit・Dropbox SDK などは、それぞれの提供元の条件に従います。
