#!/usr/bin/env python3
"""空港の一覧（airportsdata の airports.csv）から、アプリに同梱する airports.bin を作る

使い方: python3 pack.py airports.csv airports.bin

IATA の符号のある空港だけを残す。中身は gzip で圧縮した UTF-8 のテキスト:
  1行目  形式の版（1）
  2行目  タイムゾーンの名前（空白区切り）
  以降   国の符号・緯度・経度（1/1000度の整数）・タイムゾーンの番号・IATA の符号（空白区切り。国・符号の順）
"""
import csv
import gzip
import sys

# 元のデータの位置が古い空港（移転した後の位置に直す）
MOVED = {
    "ISG": ("24.3964", "124.2450"),  # 新石垣空港（2013年に移転。元のデータは前の空港の位置）
    "BRU": ("50.9014", "4.4844"),  # ブリュッセル空港（元のデータは約40km 南の位置）
}

source, target = sys.argv[1:]
with open(source, encoding="utf-8") as f:
    rows = [r for r in csv.DictReader(f) if r["iata"] and r["tz"] and r["country"]]
for r in rows:
    if r["iata"] in MOVED:
        r["lat"], r["lon"] = MOVED[r["iata"]]
zones = sorted({r["tz"] for r in rows})
index = {z: i for i, z in enumerate(zones)}
lines = ["1", " ".join(zones)]
for r in sorted(rows, key=lambda r: (r["country"], r["iata"])):
    lat, lon = round(float(r["lat"]) * 1000), round(float(r["lon"]) * 1000)
    lines.append(f'{r["country"]} {lat} {lon} {index[r["tz"]]} {r["iata"]}')
with open(target, "wb") as out, gzip.GzipFile(fileobj=out, mode="wb", compresslevel=9, mtime=0, filename="") as z:
    z.write(("\n".join(lines) + "\n").encode())
print(f"{len(rows)} 空港, {len(zones)} タイムゾーン")
