#!/bin/sh
# 国土数値情報（行政区域）のシェープファイルを、市区町村ごとにまとめて間引き、線を共有した TopoJSON にする
#
# 使い方: simplify.sh N03-20250101.shp muni.topo.json
# mapshaper（https://github.com/mbloch/mapshaper。0.8.27 で確認）が要る。
#
# - 政令指定都市は市までまとめる（区は塗り分けない）。東京23区は区ごと。所属未定地は除く
# - 70m の誤差で間引く。隣り合う市区町村は同じ線を共有するので、間引いても隙間や重なりができない
# - 0.15km2 より小さい島や岩は除く（その市区町村に残る面がなくなるときは残す）
set -eu
export NODE_OPTIONS=--max-old-space-size=12000
mapshaper -i "$1" encoding=utf8 \
  -filter 'N03_004 && N03_004.indexOf("所属未定") < 0' \
  -each 'key=N03_001+"|"+(N03_003||"")+"|"+N03_004, pref=N03_001, county=N03_003, name=N03_004, ward=N03_005, code=N03_007' \
  -dissolve key copy-fields=pref,county,name,code \
  -simplify dp interval=70 keep-shapes \
  -filter-islands min-area=150000 \
  -clean \
  -o "$2" format=topojson no-quantization force
