#!/bin/sh
# Natural Earth の国の境界（日本の立場の版）を、国ごとにまとめて間引き、線を共有した TopoJSON にする
#
# 使い方: simplify.sh ne_10m_admin_0_countries_jpn.shp countries.topo.json
# mapshaper（https://github.com/mbloch/mapshaper）が要る。
#
# - 国・地域は ISO 3166-1 の2文字の符号でまとめる（香港・マカオ・プエルトリコなど、符号のある地域は分ける）
# - 符号のない所のうち、キプロス島の英国の基地はキプロス、グアンタナモはキューバに入れる。どの国とも決められない所は除く
# - 500m の誤差で間引く。小さな島は面がつぶれないように、島ごとに分けてから間引いて残す（離島にいるときも国が分かるように）
# - code は2文字を 26進の数にしたもの（市区町村のコードと同じく整数で持つ。CountryMap.codeOf と合わせる）
set -eu
export NODE_OPTIONS=--max-old-space-size=8000
mapshaper -i "$1" encoding=utf8 \
  -each 'iso = {WSB: "CY", ESB: "CY", USG: "CU"}[ADM0_A3] || ISO_A2_EH' \
  -filter '/^[A-Z]{2}$/.test(iso)' \
  -dissolve iso \
  -explode \
  -simplify dp interval=500 keep-shapes \
  -dissolve iso \
  -clean \
  -each 'code = (iso.charCodeAt(0) - 65) * 26 + iso.charCodeAt(1) - 65, name = iso, pref = ""' \
  -o "$2" format=topojson no-quantization force
