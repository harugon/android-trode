#!/bin/sh
# 米国国勢調査局の州の境界を間引き、線を共有した TopoJSON にする
#
# 使い方: simplify.sh cb_2024_us_state_500k.shp states.topo.json
# mapshaper（https://github.com/mbloch/mapshaper）が要る。
#
# - 50州とワシントンD.C. だけを残す（プエルトリコやグアムなどは、国の境界のほうで別の国として扱う）
# - 200m の誤差で間引く。州境の川をはさんだ街（セントルイス・シンシナティなど）で、隣の州と取り違えないように細かめにしてある
# - code は国の境界と同じで、2文字を 26進の数にしたもの（CountryMap.codeOf と合わせる）
set -eu
mapshaper -i "$1" encoding=utf8 \
  -filter '!["PR", "VI", "GU", "MP", "AS"].includes(STUSPS)' \
  -explode \
  -simplify dp interval=200 keep-shapes \
  -dissolve STUSPS \
  -clean \
  -each 'code = (STUSPS.charCodeAt(0) - 65) * 26 + STUSPS.charCodeAt(1) - 65, name = STUSPS, pref = ""' \
  -o "$2" format=topojson no-quantization force
