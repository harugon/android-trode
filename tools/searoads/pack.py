#!/usr/bin/env python3
"""海の上を通る道路・鉄道と、国境のデータにない陸地から、アプリに同梱する sea_roads.bin を作る

使い方: python3 pack.py 入力のフォルダー sea_roads.bin   （shapely と numpy が要る。入力は README.md）

中身は gzip で圧縮した UTF-8 のテキスト（座標は1/1000度の整数。緯度・経度の順）:
  1行目  形式の版（1）
  R 半径（100m 単位） 緯度 経度 緯度 経度 …   橋・海底トンネル（線からこの距離までは、船に乗っている証拠にしない）
  L 緯度 経度 緯度 経度 …                     陸（どの国とも決められない土地と、国境のデータにない島。輪）
"""
import gzip
import json
import math
import sys

import numpy as np
import shapely
from shapely.geometry import LineString, shape
from shapely.strtree import STRtree

# Natural Earth の道路にない橋・海底トンネル（新しいもの・日本とアジアのもの）。半径（m）と通る点
MANUAL = [
    # 日本（海岸線のデータが細かいので、半径は小さくする）
    (1500, [(35.521, 139.790), (35.465, 139.873), (35.420, 139.935)]),  # 東京湾アクアライン
    (1500, [(34.440, 133.806), (34.390, 133.815), (34.350, 133.828)]),  # 瀬戸大橋
    (1500, [(34.634, 135.036), (34.600, 135.006)]),  # 明石海峡大橋
    (1500, [(34.250, 134.664), (34.230, 134.636)]),  # 大鳴門橋
    (1500, [(34.113, 132.960), (34.121, 132.985), (34.140, 133.012)]),  # 来島海峡大橋
    (1500, [(34.405, 135.315), (34.436, 135.253)]),  # 関西国際空港連絡橋
    (1500, [(34.660, 135.215), (34.636, 135.226)]),  # 神戸スカイブリッジ
    (1500, [(34.885, 136.828), (34.862, 136.815)]),  # 中部国際空港連絡道路
    (1500, [(24.793, 125.262), (24.815, 125.218)]),  # 伊良部大橋
    (1500, [(24.914, 125.267), (24.925, 125.254)]),  # 池間大橋
    (1500, [(24.731, 125.272), (24.720, 125.256)]),  # 来間大橋
    (1500, [(26.677, 128.012), (26.697, 128.023)]),  # 古宇利大橋
    (1500, [(34.347, 130.897), (34.356, 130.876)]),  # 角島大橋
    (1500, [(26.331, 127.905), (26.342, 127.950)]),  # 海中道路（沖縄）
    (1500, [(35.603, 139.835), (35.621, 139.813)]),  # 東京ゲートブリッジ
    (3000, [(41.178, 140.458), (41.259, 140.345), (41.452, 140.236), (41.583, 140.232)]),  # 青函トンネル
    # アジア・中東
    (3000, [(22.300, 113.950), (22.283, 113.783), (22.247, 113.645), (22.213, 113.580)]),  # 港珠澳大橋
    (3000, [(22.560, 113.840), (22.500, 113.700), (22.530, 113.550)]),  # 深中通道
    (3000, [(30.882, 121.880), (30.800, 121.950), (30.645, 122.049)]),  # 東海大橋
    (3000, [(30.100, 120.780), (30.250, 120.730)]),  # 嘉紹大橋
    (3000, [(30.000, 121.660), (30.030, 121.800), (30.050, 121.900), (30.090, 121.950)]),  # 舟山の連絡橋
    (3000, [(36.190, 120.360), (36.160, 120.270), (36.130, 120.180), (36.100, 120.130)]),  # 膠州湾大橋
    (5000, [(25.780, 119.620), (25.660, 119.700), (25.680, 119.560)]),  # 平潭の2つの橋
    (3000, [(24.520, 118.150), (24.585, 118.229)]),  # 廈門の橋・海底トンネル
    (3000, [(37.404, 126.651), (37.417, 126.560), (37.469, 126.514)]),  # 仁川大橋
    (3000, [(37.553, 126.607), (37.536, 126.561)]),  # 永宗大橋
    (3000, [(35.080, 128.830), (35.010, 128.720)]),  # 巨加大橋
    (3000, [(5.354, 100.320), (5.357, 100.392)]),  # ペナン大橋
    (3000, [(5.280, 100.290), (5.295, 100.430)]),  # ペナン第2大橋
    (3000, [(4.926, 115.010), (4.850, 115.050), (4.800, 115.100), (4.759, 115.170)]),  # テンブロン橋
    (3000, [(10.275, 123.870), (10.260, 123.950)]),  # セブ・コルドバ連絡橋
    (3000, [(-7.209, 112.779), (-7.159, 112.782)]),  # スラマドゥ橋
    (3000, [(-8.740, 115.210), (-8.800, 115.220)]),  # バリ・マンダラ道路
    (3000, [(9.275, 79.180), (9.285, 79.220)]),  # パンバン橋
    (3000, [(18.993, 72.852), (18.960, 72.940), (18.930, 73.000)]),  # アタル・セトゥ（ムンバイ）
    (8000, [(29.340, 47.930), (29.420, 47.960), (29.580, 48.050)]),  # シェイク・ジャービル橋（位置がおおよそなので広く）
    (4000, [(25.112, 55.139), (25.113, 55.140)]),  # パーム・ジュメイラ（国境のデータにない埋め立て地）
    # ヨーロッパ・アメリカ
    (3000, [(51.097, 1.160), (51.010, 1.450), (50.925, 1.780)]),  # 英仏海峡トンネル
    (3000, [(45.312, 36.470), (45.279, 36.540), (45.220, 36.690)]),  # クリミア大橋
    (3000, [(46.176, -1.222), (46.164, -1.256)]),  # レ島の橋
    (3000, [(30.670, -88.000), (30.660, -87.910)]),  # モービル湾の橋
    (3000, [(35.910, -75.750), (35.870, -75.660)]),  # アウターバンクスの橋
]
ROAD_RADIUS_M = 2500  # Natural Earth の道路（1:10m）の位置のずれを見込む

source, target = sys.argv[1:]


def load(name):
    with open(f"{source}/{name}.geojson", encoding="utf-8") as f:
        return [(x["properties"], shape(x["geometry"])) for x in json.load(f)["features"] if x["geometry"]]


def polygons(name):
    return [p.buffer(0) for _, g in load(name) for p in (g.geoms if g.geom_type == "MultiPolygon" else [g])]


def tiles(polygon, size):
    """大きな面を、調べやすいように升に切る"""
    x0, y0, x1, y1 = polygon.bounds
    if x1 - x0 < size * 2 and y1 - y0 < size * 2:
        return [polygon]
    cut = [shapely.clip_by_rect(polygon, x, y, x + size, y + size)
           for x in range(math.floor(x0 / size) * size, math.ceil(x1), size)
           for y in range(math.floor(y0 / size) * size, math.ceil(y1), size)]
    return [c.buffer(0) for c in cut if not c.is_empty]


def lines(g):
    if g.is_empty:
        return []
    return [g] if g.geom_type == "LineString" else [x for y in getattr(g, "geoms", []) for x in lines(y)]


def meters(line):
    c = list(line.coords)
    return sum(math.hypot((b[0] - a[0]) * 111200 * math.cos(math.radians(a[1])), (b[1] - a[1]) * 111200) for a, b in zip(c, c[1:]))


def area(p):
    return p.area * 111.2 ** 2 * math.cos(math.radians(p.centroid.y))


def coords(points):
    return " ".join(f"{round(y * 1000)} {round(x * 1000)}" for x, y in points)


cells = [t for p in polygons("ne_10m_admin_0_countries_jpn") for t in tiles(p, 2)]
tree = STRtree(cells)

# 1. 道路・鉄道のうち、陸から約900m 以上離れた所（フェリーの航路は除く）
ways = [
    line for name in ("ne_10m_roads", "ne_10m_railroads") for p, g in load(name)
    if "erry" not in (p.get("featurecla") or "") + (p.get("type") or "") for line in lines(g)
]
dots, owner = shapely.get_coordinates(shapely.segmentize(ways, 0.01), return_index=True)
ashore = np.zeros(len(dots), bool)
ashore[tree.query(shapely.points(dots), predicate="within")[0]] = True
wide = {}
roads = []
for i in np.unique(owner[~ashore]):
    rest = ways[i]
    for j in tree.query(ways[i].buffer(0.01)):
        rest = rest.difference(wide.setdefault(j, cells[j].buffer(0.008)))
    roads += [(ROAD_RADIUS_M, [(y, x) for x, y in q.simplify(0.003).coords]) for q in lines(rest) if meters(q) >= 1000]

# 2. 陸の版にはあるのに国の版にはない土地（帰属の決まっていない所・抜けている島）
land = []
for tile in (t for p in polygons("ne_10m_land") for t in tiles(p, 4)):
    if tile.centroid.y < -60:
        continue
    near = [cells[i] for i in tree.query(tile)]
    left = (tile.difference(shapely.union_all(near)) if near else tile).buffer(-0.008)
    for p in getattr(left, "geoms", [left]):
        if not p.is_empty and area(p) > 2:
            land.append(p.buffer(0.008).simplify(0.004).exterior.coords)

rows = ["1"] + [f"R {r // 100} {coords([(x, y) for y, x in c])}" for r, c in MANUAL + roads] + [f"L {coords(c)}" for c in land]
with open(target, "wb") as out, gzip.GzipFile(fileobj=out, mode="wb", compresslevel=9, mtime=0, filename="") as z:
    z.write(("\n".join(rows) + "\n").encode())
print(f"橋・トンネル {len(MANUAL)} + {len(roads)} 本, 陸 {len(land)} か所")
