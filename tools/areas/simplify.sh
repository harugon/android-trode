#!/bin/sh
# 大きい国の中の地方（アメリカは州、インドネシアは島、トルコは地理的な地方）の境界を間引き、線を共有した TopoJSON にする
#
# 使い方: simplify.sh cb_2024_us_state_500k.shp ne_10m_admin_1_states_provinces.shp areas.topo.json
# mapshaper（https://github.com/mbloch/mapshaper）が要る。
#
# - アメリカは、50州とワシントンD.C. だけを残す（プエルトリコやグアムなどは、国の境界のほうで別の国として扱う）。
#   州境の川をはさんだ街（セントルイス・シンシナティなど）で隣の州と取り違えないように、200m の誤差で細かめに間引く
# - インドネシアとトルコは、州・県を地方にまとめる（まとめ方は areas.js）。東ティモールは、施設データで同じまとまりなので入れる
# - name は国の符号を付けた地方の符号（例: US-CA）、code はその4文字を 26進の数にしたもの
set -eu
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -r "$work"' EXIT
mapshaper -i "$1" encoding=utf8 \
  -filter '!["PR", "VI", "GU", "MP", "AS"].includes(STUSPS)' \
  -each 'area = "US-" + STUSPS' \
  -explode \
  -simplify dp interval=200 keep-shapes \
  -dissolve area \
  -clean \
  -o "$work/us.json" format=geojson
mapshaper -i "$2" encoding=utf8 \
  -require "$here/areas.js" alias=areas \
  -filter '["ID", "TR", "TL"].includes(iso_a2)' \
  -each 'area = areas.areaOf(iso_3166_2)' \
  -explode \
  -simplify dp interval=500 keep-shapes \
  -dissolve area \
  -clean \
  -o "$work/others.json" format=geojson
mapshaper -i "$work/us.json" "$work/others.json" combine-files \
  -merge-layers \
  -each 'name = area, code = [...area.replace("-", "")].reduce((n, c) => n * 26 + c.charCodeAt(0) - 65, 0), pref = ""' \
  -o "$3" format=topojson no-quantization force
