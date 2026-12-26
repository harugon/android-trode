#!/usr/bin/env python3
"""市区町村の境界（TopoJSON）を、アプリに同梱する小さなファイルにする

使い方: python3 pack.py muni.topo.json ../../app/src/main/resources/municipality_borders.bin

形式（zlib で圧縮。整数はすべて可変長、負になりうるものは zigzag。座標は 1/10000 度＝約10m の整数）:
  版(1)
  都道府県の数, { 名前 }...                               … コードの順（01 北海道 〜 47 沖縄県）
  線の数, { 点の数, {経度の差, 緯度の差}... }...           … 差は直前の点（前の線の最後の点を含む）から
  市区町村の数, { コード, 名前, 名前を置く点の経度, 緯度, 縁までの距離,
                  面の数, { 輪の数, { 線の数, 線の番号... }... }... }...
  名前は UTF-8 のバイト数とその中身。線の番号は TopoJSON と同じ（逆向きは ~番号）。
"""
import json
import math
import sys
import zlib

SCALE = 10_000


def pack(topology):
    geometries = next(iter(topology["objects"].values()))["geometries"]
    geometries = sorted(geometries, key=lambda g: g["properties"]["code"])
    arcs = [quantize(arc) for arc in topology["arcs"]]
    prefectures = {}
    for g in geometries:
        prefectures.setdefault(int(g["properties"]["code"]) // 1000, g["properties"]["pref"])

    out = bytearray()
    varint(out, 1)
    varint(out, len(prefectures))
    for number in sorted(prefectures):
        text(out, prefectures[number])
    varint(out, len(arcs))
    x = y = 0
    for arc in arcs:
        varint(out, len(arc))
        for px, py in arc:
            zigzag(out, px - x)
            zigzag(out, py - y)
            x, y = px, py
    varint(out, len(geometries))
    for g in geometries:
        polygons = g["arcs"] if g["type"] == "MultiPolygon" else [g["arcs"]]
        varint(out, int(g["properties"]["code"]))
        text(out, g["properties"]["name"])
        lx, ly, radius = label_point(polygons, arcs)
        zigzag(out, lx)
        zigzag(out, ly)
        varint(out, radius)
        varint(out, len(polygons))
        for rings in polygons:
            varint(out, len(rings))
            for ring in rings:
                varint(out, len(ring))
                for ref in ring:
                    zigzag(out, ref)
    return zlib.compress(bytes(out), 9), len(geometries), sum(map(len, arcs))


def quantize(arc):
    """整数の座標にし、続けて同じになった点を除く（線の両端は残すので、つながりは変わらない）"""
    points = []
    for lon, lat in arc:
        p = (round(lon * SCALE), round(lat * SCALE))
        if not points or points[-1] != p:
            points.append(p)
    if len(points) == 1:
        points.append(points[0])
    return points


def ring_points(ring, arcs):
    points = []
    for ref in ring:
        arc = arcs[ref] if ref >= 0 else arcs[~ref][::-1]
        points += arc[1:] if points else arc
    return points


def area(points):
    return abs(sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(points, points[1:]))) / 2


def label_point(polygons, arcs):
    """いちばん広い面の、縁からいちばん遠い点（名前を置く所）と、縁までの距離。格子を細かくしながら探す"""
    rings = max(([ring_points(r, arcs) for r in p] for p in polygons), key=lambda p: area(p[0]))
    k = math.cos(math.radians(rings[0][0][1] / SCALE))
    edges = [(a[0] * k, a[1], b[0] * k, b[1]) for r in rings for a, b in zip(r, r[1:])]
    xs = [e[0] for e in edges]
    ys = [e[1] for e in edges]

    def score(x, y):
        inside = False
        best = float("inf")
        for x1, y1, x2, y2 in edges:
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
                inside = not inside
            dx, dy = x2 - x1, y2 - y1
            length = dx * dx + dy * dy
            t = max(0.0, min(1.0, ((x - x1) * dx + (y - y1) * dy) / length)) if length else 0.0
            d = (x1 + t * dx - x) ** 2 + (y1 + t * dy - y) ** 2
            if d < best:
                best = d
        return math.sqrt(best) * (1 if inside else -1)

    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    w, h = max(xs) - min(xs), max(ys) - min(ys)
    best = (score(cx, cy), cx, cy)
    for _ in range(3):
        x0, y0 = best[1], best[2]
        for i in range(-4, 5):
            for j in range(-4, 5):
                x, y = x0 + w * i / 9, y0 + h * j / 9
                best = max(best, (score(x, y), x, y))
        w, h = w / 4, h / 4
    return round(best[1] / k), round(best[2]), max(0, round(best[0]))


def varint(out, value):
    while value > 0x7F:
        out.append(value & 0x7F | 0x80)
        value >>= 7
    out.append(value)


def zigzag(out, value):
    varint(out, value * 2 if value >= 0 else -value * 2 - 1)


def text(out, value):
    data = value.encode()
    varint(out, len(data))
    out += data


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as f:
        data, municipalities, points = pack(json.load(f))
    with open(sys.argv[2], "wb") as f:
        f.write(data)
    print(f"{municipalities} 市区町村、{points} 点、{len(data)} バイト")
