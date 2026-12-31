"""大きい国の施設を、地方（アメリカは州、インドネシアは島など）のまとまりごとに分ける。

地方の境目は、アプリが「どの地方にいるか」を調べるのと同じファイル（area_borders.bin）を読む。
データの州の欄は、書き方がまちまちで抜けもあるので使わない。
"""
from __future__ import annotations

import zlib
from bisect import bisect_right
from collections import defaultdict
from collections.abc import Iterable
from pathlib import Path

BORDERS = Path(__file__).resolve().parents[2] / "app/src/main/resources/area_borders.bin"

# build_regions.py の区画（0.02 度）。境目のファイルの座標は 1/10000 度
STEP = 200
COLUMNS = 20_000
# 境目の近くにいても両側の施設が見つかるよう、となりへはみ出して入れる区画の数（0.05 度以上）
MARGIN = 3
# 間引いた海岸線の外（港・小さな島）は、近くの地方のものとみなす。どこにも入らなければ、この区画の数（約30km・120km）まで順に広げる
COASTS = (15, 60)

Spans = dict[int, list[tuple[int, int]]]


def read_borders(path: Path = BORDERS) -> dict[str, list[list[tuple[int, int]]]]:
    """地方の符号（例: US-CA）→ 縁の線（点の並び）。形式は tools/municipalities/pack.py の説明を参照"""
    data = zlib.decompress(path.read_bytes())
    at = 0

    def number() -> int:
        nonlocal at
        value = shift = 0
        while True:
            byte = data[at]
            at += 1
            value |= (byte & 0x7F) << shift
            if byte < 0x80:
                return value
            shift += 7

    def signed() -> int:
        value = number()
        return (value >> 1) ^ -(value & 1)

    def text() -> str:
        nonlocal at
        length = number()
        at += length
        return data[at - length:at].decode()

    if number() != 1:
        raise ValueError("知らない形式の境界のファイル")
    for _ in range(number()):
        text()
    lines = []
    x = y = 0
    for _ in range(number()):
        line = []
        for _ in range(number()):
            x += signed()
            y += signed()
            line.append((x, y))
        lines.append(line)
    areas = {}
    for _ in range(number()):
        number()
        name = text()
        signed(), signed(), number()
        edges = []
        for _ in range(number()):
            for _ in range(number()):
                for _ in range(number()):
                    ref = signed()
                    edges.append(lines[ref if ref >= 0 else ~ref])
        areas[name] = edges
    return areas


def fill(edges: Iterable[list[tuple[int, int]]]) -> Spans:
    """区画の行 → 真ん中が面の中にある区画の範囲（両端を含む）"""
    crossings: defaultdict[int, list[float]] = defaultdict(list)
    for line in edges:
        for (x1, y1), (x2, y2) in zip(line, line[1:]):
            low, high = sorted((y1, y2))
            # 真ん中の緯度（row * STEP - 900_000 + STEP / 2）が low 以上 high 未満の行
            for row in range(_first(low), _first(high)):
                y = row * STEP - 900_000 + STEP // 2
                crossings[row].append(x1 + (x2 - x1) * (y - y1) / (y2 - y1))
    spans: Spans = {}
    for row, xs in crossings.items():
        xs.sort()
        found = [(_first_column(a), _first_column(b) - 1) for a, b in zip(xs[::2], xs[1::2])]
        spans[row] = [(a, b) for a, b in found if a <= b]
    return spans


def _first(y: float) -> int:
    """真ん中の緯度が y 以上の、いちばん南の行"""
    return int(-((900_000 + y - STEP // 2) // -STEP))


def _first_column(x: float) -> int:
    return int(-((1_800_000 + x - STEP // 2) // -STEP))


def widen(shapes: Iterable[Spans], margin: int) -> Spans:
    """面を合わせ、上下左右へ margin 区画だけ広げる（重なる範囲は1つにまとめる）"""
    rows: defaultdict[int, list[tuple[int, int]]] = defaultdict(list)
    for spans in shapes:
        for row, ranges in spans.items():
            for near in range(row - margin, row + margin + 1):
                rows[near] += [(a - margin, b + margin) for a, b in ranges]
    result: Spans = {}
    for row, ranges in rows.items():
        merged: list[tuple[int, int]] = []
        for a, b in sorted(ranges):
            if merged and a <= merged[-1][1] + 1:
                merged[-1] = (merged[-1][0], max(b, merged[-1][1]))
            else:
                merged.append((a, b))
        result[row] = merged
    return result


def contains(spans: Spans, tile: int) -> bool:
    row, column = divmod(tile, COLUMNS)
    ranges = spans.get(row)
    if not ranges:
        return False
    i = bisect_right(ranges, (column, COLUMNS * 2)) - 1
    return i >= 0 and column <= ranges[i][1]


def split(tiles: Iterable[int], parts: list[dict], borders: Path = BORDERS) -> tuple[dict[str, list[int]], list[int]]:
    """区画を、まとまりごとに分ける。境目の近くの区画は両側に入れる

    @return まとまりの名前 → 区画、どの地方からも遠い区画
    """
    wanted = [a for p in parts for a in p["areas"]]
    countries = {a[:2] for a in wanted}
    lines = {a: edges for a, edges in read_borders(borders).items() if a[:2] in countries}
    if sorted(wanted) != sorted(lines):
        raise ValueError(f"どの地方も、ちょうど1つのまとまりに入れてください: {sorted(set(wanted) ^ set(lines)) or '重なりがあります'}")
    shapes = {p["id"]: [fill(lines[a]) for a in p["areas"]] for p in parts}
    result: dict[str, list[int]] = {name: [] for name in shapes}
    left = list(tiles)
    for margin in (MARGIN, *COASTS):
        if not left:
            break
        near = {name: widen(s, margin) for name, s in shapes.items()}
        far = []
        for tile in left:
            names = [n for n, s in near.items() if contains(s, tile)]
            for name in names:
                result[name].append(tile)
            if not names:
                far.append(tile)
        left = far
    return result, left
