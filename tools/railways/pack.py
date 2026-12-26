#!/usr/bin/env python3
"""鉄道の線路と駅（国土数値情報の GeoJSON）を、アプリに同梱する小さなファイルにする

使い方: python3 pack.py N02-25_RailroadSection.geojson N02-25_Station.geojson ../../app/src/main/resources/railways.bin

線路を、駅の中心と分岐で区切った「駅間」にまとめ直し、5m の誤差で間引く。複数の路線が同じ線路を使うところ
（東北線と阿武隈急行線など）は、1本の駅間に複数の路線を持たせる。長さは間引く前の線で測る。
上りと下り・急行線と緩行線のように、同じ区間に線路が何本もあるところは、1本だけを路線の長さに数える（tracks）。

形式（zlib で圧縮。整数はすべて可変長、負になりうるものは zigzag。座標は 1/100000 度＝約1m の整数）:
  版(1)
  路線の数, { 名前, 会社（どちらも、ふだんの呼び方に直したもの）, 新幹線か(1/0) }...
  点の数, { 経度の差, 緯度の差, 駅の番号+1（駅でなければ 0） }...   … 差は直前の点から
  駅の数, { 名前, 乗り換えられる駅のまとまりの番号 }...
  駅間の数, { 始点, 終点, 路線の数, 路線の番号..., 長さ(m), 道路の上か下を走るか(1/0), 途中の点の数, {経度の差, 緯度の差}... }...
                                                      … 差は始点から順に
  路線の長さに数えない駅間の数, { 路線の番号, 駅間の番号, 数, 代わりに乗ったとみなす駅間の番号... }...
  名前は UTF-8 のバイト数とその中身。
"""
import json
import math
import re
import sys
import unicodedata
import zlib
from collections import defaultdict

SCALE = 100_000
TOLERANCE_M = 5.0
SNAP_M = 3.0
LINK_M = 350.0
SAME_STATION_M = 1_000.0
SHINKANSEN = "1"
STREET = {"14", "15", "16", "17", "21", "22", "23", "24"}

# 道路の下を走る路線（会社ごと・路線ごと・路線の一部〔駅の並び〕）
UNDER_ROAD_OPERATORS = {"東京メトロ", "都営", "Osaka Metro", "札幌市", "仙台市", "横浜市", "名古屋市", "京都市", "神戸市", "福岡市",
                        "埼玉高速鉄道", "東葉高速鉄道", "北大阪急行電鉄", "横浜高速鉄道"}
UNDER_ROAD_LINES = {("JR東西線", "JR西日本"), ("神戸高速線", "阪急電鉄"), ("神戸高速線", "阪神電気鉄道"), ("難波線", "近畿日本鉄道"),
                    ("けいはんな線", "近畿日本鉄道"), ("西武有楽町線", "西武鉄道"), ("鴨東線", "京阪電気鉄道"), ("中之島線", "京阪電気鉄道")}
UNDER_ROAD_SECTIONS = [
    ("田園都市線", "東急電鉄", ["渋谷", "二子玉川"]), ("京王線", "京王電鉄", ["新宿", "初台", "幡ヶ谷", "笹塚", "新宿"]),
    ("京阪本線", "京阪電気鉄道", ["三条", "東福寺"]), ("京都線", "阪急電鉄", ["京都河原町", "西院"]),
    ("阪神なんば線", "阪神電気鉄道", ["九条", "大阪難波"]), ("長野線", "長野電鉄", ["長野", "善光寺下"]),
    ("瀬戸線", "名古屋鉄道", ["栄町", "東大手"]),
]


OPERATORS = {
    "北海道旅客鉄道": "JR北海道", "東日本旅客鉄道": "JR東日本", "東海旅客鉄道": "JR東海", "西日本旅客鉄道": "JR西日本",
    "四国旅客鉄道": "JR四国", "九州旅客鉄道": "JR九州", "東京地下鉄": "東京メトロ", "東京都": "都営",
    "大阪市高速電気軌道": "Osaka Metro", "WILLER　TRAINS": "京都丹後鉄道", "一般社団法人札幌市交通事業振興公社": "札幌市電",
}


def line_name(name):
    """正式な名前を、ふだんの呼び方に近づける（6号線三田線 → 三田線、1号線(御堂筋線) → 御堂筋線）"""
    inside = re.search(r"[(（](.+線)[)）]", name)
    return inside.group(1) if inside else re.sub(r"^\d+号線(?=.+線)", "", name)


def plain(name):
    """見た目が同じ別の文字（互換漢字の「塚」など）を、ふつうの文字にそろえる"""
    return unicodedata.normalize("NFC", name)


def line_key(properties):
    name, operator = plain(properties["N02_003"]), plain(properties["N02_004"])
    # 元のデータに、路線名と会社名が逆の行がある（えちぜん鉄道 三国芦原線）
    if operator.endswith("線"):
        name, operator = operator, name
    return line_name(name), OPERATORS.get(operator, operator)


def meters(a, b):
    return math.hypot((b[0] - a[0]) * math.cos(math.radians((a[1] + b[1]) / 2)) * 111_320, (b[1] - a[1]) * 111_320)


def length(line):
    return sum(meters(a, b) for a, b in zip(line, line[1:]))


def split_middle(line):
    """線を長さの真ん中で2つに分ける"""
    half = length(line) / 2
    walked = 0.0
    for i in range(1, len(line)):
        step = meters(line[i - 1], line[i])
        if walked + step >= half and step > 0:
            t = (half - walked) / step
            a, b = line[i - 1], line[i]
            middle = (round(a[0] + (b[0] - a[0]) * t, 7), round(a[1] + (b[1] - a[1]) * t, 7))
            return [p for p in line[:i] if p != middle] + [middle], [middle] + [p for p in line[i:] if p != middle]
        walked += step
    raise ValueError("長さのない駅")


def simplify(line):
    keep = {0, len(line) - 1}
    stack = [(0, len(line) - 1)]
    kx = math.cos(math.radians(line[0][1])) * 111_320
    while stack:
        first, last = stack.pop()
        ax, ay = line[first][0] * kx, line[first][1] * 111_320
        dx, dy = line[last][0] * kx - ax, line[last][1] * 111_320 - ay
        size = dx * dx + dy * dy
        far, most = None, TOLERANCE_M
        for i in range(first + 1, last):
            px, py = line[i][0] * kx - ax, line[i][1] * 111_320 - ay
            t = 0 if size == 0 else max(0, min(1, (px * dx + py * dy) / size))
            d = math.hypot(px - dx * t, py - dy * t)
            if d > most:
                far, most = i, d
        if far is not None:
            keep.add(far)
            stack += [(first, far), (far, last)]
    return [p for i, p in enumerate(line) if i in keep]


def join_ends(features):
    """線の端どうしが SNAP_M より近ければ、同じ点にそろえる（元のデータで、つながるはずの線がわずかにずれているところ）"""
    cell = SNAP_M / 80_000
    grid, same = defaultdict(list), {}
    for f in features:
        line = f["geometry"]["coordinates"]
        for p in (tuple(line[0]), tuple(line[-1])):
            if p in same:
                continue
            x, y = int(p[0] // cell), int(p[1] // cell)
            near = [q for dx in (-1, 0, 1) for dy in (-1, 0, 1) for q in grid[(x + dx, y + dy)] if meters(p, q) <= SNAP_M]
            same[p] = min(near, key=lambda q: meters(p, q)) if near else p
            if not near:
                grid[(x, y)].append(p)
    joined = []
    for f in features:
        line = [tuple(x) for x in f["geometry"]["coordinates"]]
        line = [same[line[0]], *line[1:-1], same[line[-1]]]
        if len(line) > 2 or line[0] != line[1]:
            joined.append({"properties": f["properties"], "geometry": {"coordinates": line}})
    return joined


def join_middle(edges, stations):
    """どこにもつながっていない線の端が、ほかの線の途中か駅の中心に触れていれば、そこでつなぐ"""
    cell = SNAP_M / 80_000
    ends, vertices = defaultdict(int), defaultdict(list)
    for line in edges:
        ends[line[0]] += 1
        ends[line[-1]] += 1
        for p in line:
            vertices[(int(p[0] // cell), int(p[1] // cell))].append((p, line))
    current = {}
    def pieces(line):
        return [x for y in current[line] for x in pieces(y)] if line in current else [line]
    for p in sorted(q for q in ends if ends[q] == 1 and q not in stations):
        x, y = int(p[0] // cell), int(p[1] // cell)
        own = next(line for line in edges if p in (line[0], line[-1]))
        near = [(meters(p, q), q, line) for dx in (-1, 0, 1) for dy in (-1, 0, 1) for q, line in vertices[(x + dx, y + dy)]
                if q != own[0] and q != own[-1] and meters(p, q) <= SNAP_M]
        near += [(0.0, q, line) for q, line in vertices[(x, y)] if q == p and p not in (line[0], line[-1])]
        if not near:
            continue
        _, q, _ = min(near)
        for line in [part for _, a, whole in near if a == q for part in pieces(whole)]:
            if q in line[1:-1] and line in edges:
                at = line.index(q)
                parts = [canonical(line[:at + 1]), canonical(line[at:])]
                for part in parts:
                    edges[part] |= edges[line]
                current[line] = parts
                del edges[line]
        own = next(part for part in pieces(own) if p in (part[0], part[-1]))
        if p != q:
            moved = canonical([q if x == p else x for x in own])
            edges[moved] |= edges[own]
            current[own] = [moved]
            del edges[own]


def link_parts(edges, stations, line_id):
    """路線が駅でないところで途切れていれば、まっすぐな線でつなぐ（なくなった駅のところが抜けている 石北線・海峡線）"""
    near = defaultdict(list)
    for line, ids in edges.items():
        if line_id in ids:
            near[line[0]].append(line[-1])
            near[line[-1]].append(line[0])
    part = {}
    for p in sorted(near):
        stack = [p] if p not in part else []
        while stack:
            q = stack.pop()
            if q not in part:
                part[q] = p
                stack += near[q]
    loose = [p for p in sorted(near) if len(near[p]) == 1 and p not in stations]
    for d, a, b in sorted((meters(a, b), a, b) for a in loose for b in loose if a < b):
        if d <= LINK_M and part[a] != part[b]:
            edges[canonical([a, b])].add(line_id)
            old = part[b]
            part.update({p: part[a] for p in part if part[p] == old})


def canonical(line):
    return min(tuple(line), tuple(reversed(line)))


def build(sections, station_features):
    both = join_ends(sections + station_features)
    platform_keys = {id(f["properties"]) for f in station_features}
    sections = [f for f in both if id(f["properties"]) not in platform_keys]
    station_features = [f for f in both if id(f["properties"]) in platform_keys]
    lines, line_ids, on_road = [], {}, set()
    for f in sections:
        p = f["properties"]
        key = line_key(p)
        if key not in line_ids:
            line_ids[key] = len(lines)
            lines.append((*key, int(p["N02_002"] == SHINKANSEN)))
            # 路面電車・モノレール・新交通は道路の上を、地下鉄は道路の下を走る
            if p["N02_001"] in STREET or key[1] in UNDER_ROAD_OPERATORS or key in UNDER_ROAD_LINES:
                on_road.add(line_ids[key])

    platforms = {}
    for f in station_features:
        p = f["properties"]
        line = [tuple(x) for x in f["geometry"]["coordinates"]]
        platforms[(line_ids[line_key(p)], canonical(line))] = (plain(p["N02_005"]), p["N02_005g"])

    # 線路の側に入っていない駅の線（北陸線 敦賀）は、線路として足す
    shapes = {(line_ids[line_key(f["properties"])], canonical([tuple(x) for x in f["geometry"]["coordinates"]])) for f in sections}
    sections = sections + [f for f in station_features
                           if (line_ids[line_key(f["properties"])], canonical([tuple(x) for x in f["geometry"]["coordinates"]])) not in shapes]

    # 同じ形の線は1本にまとめ、使う路線を集める。駅の線は真ん中（駅の中心）で2つに分ける
    edges = defaultdict(set)
    stations = {}
    for f in sections:
        p = f["properties"]
        line_id = line_ids[line_key(p)]
        line = canonical([tuple(x) for x in f["geometry"]["coordinates"]])
        station = platforms.get((line_id, line))
        if station is None:
            edges[line].add(line_id)
        else:
            for half in split_middle(line):
                edges[canonical(half)].add(line_id)
            stations.setdefault(split_middle(line)[0][-1], station)

    join_middle(edges, stations)
    for line_id in range(len(lines)):
        link_parts(edges, stations, line_id)

    # 駅でも分岐でもなく、使う路線も変わらない点では区切らない
    at = defaultdict(list)
    for line in edges:
        at[line[0]].append(line)
        at[line[-1]].append(line)

    def passes_through(point):
        near = at[point]
        return point not in stations and len(near) == 2 and near[0] != near[1] and edges[near[0]] == edges[near[1]]

    chains, done = [], set()
    for line in sorted(edges):
        if line in done:
            continue
        done.add(line)
        chain = list(line)
        for _ in range(2):
            while passes_through(chain[-1]):
                following = next((e for e in at[chain[-1]] if e not in done), None)
                if following is None:
                    break
                done.add(following)
                chain += (following if following[0] == chain[-1] else following[::-1])[1:]
            chain.reverse()
        chains.append((chain, sorted(edges[line])))
    sections = set()
    for name, operator, names in UNDER_ROAD_SECTIONS:
        for a, b in zip(names, names[1:]):
            sections |= path_between(chains, stations, line_ids[(name, operator)], a, b)
    return lines, stations, [(chain, ids, i in sections or on_road.issuperset(ids)) for i, (chain, ids) in enumerate(chains)]


def spread(line, step=50.0):
    """線を、間が [step] メートルを超えない点の並びにする"""
    out = [line[0]]
    for a, b in zip(line, line[1:]):
        n = max(1, math.ceil(meters(a, b) / step))
        out += [(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n) for i in range(1, n + 1)]
    return out


def tracks(line_id, chains, stations):
    """路線の長さに数える線と、同じ区間の別の線路（上りと下り・急行線と緩行線）の扱いを決める

    同じ区間に線路が何本もあっても、1本に乗れば乗ったことにする（山の中では、上りと下りが何 km も離れていることがある）。
    両端が同じで、ほかにない駅も通らない線路は、駅の多いほう・短いほうだけを数え、もう一方に乗ったら、同じ区間に
    乗ったとみなす。駅のない行き止まりは数えない。

    戻り値は、数える線の番号と、数えない線の番号 → 乗ったとみなす線の番号。
    """
    counted = {i for i, (_, ids, *_) in enumerate(chains) if line_id in ids}
    stands = {}
    name = lambda p: stations[p][0] if p in stations else None

    # 同じ駅の別のホームは、1つの点とみなす
    same = {}
    for p in sorted({p for i in counted for p in (chains[i][0][0], chains[i][0][-1])}):
        same[p] = next((q for q in same if name(p) is not None and name(q) == name(p) and same[q] == q and meters(p, q) <= SAME_STATION_M), p)
    # ホームが分かれている駅では、線路の終わりの駅で折り返して1本につながって見えないよう、いつも区切る
    split = {q for p, q in same.items() if p != q}
    ends = {i: (same[chains[i][0][0]], same[chains[i][0][-1]]) for i in counted}

    def graph(edges):
        near = defaultdict(list)
        for i in sorted(edges):
            near[ends[i][0]].append((ends[i][1], i))
            near[ends[i][1]].append((ends[i][0], i))
        return near

    # 駅のない行き止まり（駅の中心より先へ延びるホームの残り半分・車庫や貨物駅への線・途中で切れている2本目の線路）
    while True:
        near = graph(counted)
        tails = {near[p][0][1] for p in near if len(near[p]) == 1 and p not in stations}
        if not tails or len(tails) == len(counted):
            break
        stands.update((i, []) for i in tails)
        counted -= tails

    def branch(near, start, first):
        """[start] から [first] を通って、次の分かれ目か終わりまでたどる"""
        nodes, edges = [start], [first]
        while True:
            a, b = ends[edges[-1]]
            nodes.append(b if a == nodes[-1] else a)
            onward = [i for _, i in near[nodes[-1]] if i != edges[-1]]
            if len(near[nodes[-1]]) != 2 or not onward or nodes[-1] == start or nodes[-1] in split:
                return nodes, edges
            edges.append(onward[0])

    def shortest(near, start, goal, without, most):
        queue, seen = [(0.0, start, ())], set()
        while queue:
            queue.sort(key=lambda q: q[0])
            d, p, used = queue.pop(0)
            if p in seen or d > most:
                continue
            seen.add(p)
            if p == goal:
                return list(used)
            queue += [(d + length(chains[i][0]), q, used + (i,)) for q, i in near[p] if i not in without]
        return None

    again = True
    while again:
        again = False
        near = graph(counted)
        candidates = []
        for p in sorted(near):
            if len(near[p]) == 2 and p not in split:
                continue
            for _, i in near[p]:
                candidates.append(branch(near, p, i))
        # 駅の少ない・長い線から順に、同じ区間の線がほかにないかを見る
        candidates.sort(key=lambda b: (len({name(p) for p in b[0]} - {None}), -sum(length(chains[i][0]) for i in b[1]), b[0]))
        for nodes, edges in candidates:
            start, end = nodes[0], nodes[-1]
            if start == end:
                continue
            size = sum(length(chains[i][0]) for i in edges)
            other = shortest(near, start, end, set(edges), size * 1.35 + 300)
            if other is None:
                continue
            on_other = {name(p) for i in other for p in ends[i]}
            if not {name(p) for p in nodes} - {None} <= on_other:
                continue
            # 数える線を、中ほどにいちばん近い線に割り当てる（1つの線が長い区間を通しで走ることもある）
            groups = defaultdict(list)
            for i in other:
                chain = spread(chains[i][0])
                middle = chain[len(chain) // 2]
                groups[min(edges, key=lambda e: min(meters(middle, p) for p in spread(chains[e][0])))].append(i)
            for i in edges:
                stands[i] = groups[i]
            counted -= set(edges)
            again = True
            break
    # 乗ったとみなす線も、あとから数えないことになっていれば、さらに置き換える
    def resolve(i):
        return [i] if i in counted else [x for j in stands[i] for x in resolve(j)]
    return counted, {i: sorted(set(resolve(i))) for i in stands}


def path_between(chains, stations, line_id, start, end):
    """路線の中で、駅から駅まで通る線の番号"""
    near = defaultdict(list)
    for i, (chain, ids) in enumerate(chains):
        if line_id in ids:
            near[chain[0]].append((chain[-1], i))
            near[chain[-1]].append((chain[0], i))
    queue = [(0.0, p, ()) for p in near if p in stations and stations[p][0] == start]
    seen = set()
    while queue:
        queue.sort(key=lambda q: q[0])
        d, p, used = queue.pop(0)
        if p in seen:
            continue
        seen.add(p)
        if p in stations and stations[p][0] == end:
            return set(used)
        queue += [(d + length(chains[i][0]), q, used + (i,)) for q, i in near[p]]
    raise ValueError(f"{start} から {end} までつながっていない")


def pack(lines, stations, chains):
    out = bytearray()

    def uint(v):
        while v > 0x7F:
            out.append(v & 0x7F | 0x80)
            v >>= 7
        out.append(v)

    def sint(v):
        uint(v << 1 if v >= 0 else (-v << 1) - 1)

    def text(v):
        raw = v.encode()
        uint(len(raw))
        out.extend(raw)

    grid = lambda p: (round(p[0] * SCALE), round(p[1] * SCALE))
    nodes = sorted({grid(p) for chain, _, _ in chains for p in (chain[0], chain[-1])})
    node_ids = {p: i for i, p in enumerate(nodes)}
    station_at = {}
    for point, station in stations.items():
        station_at.setdefault(grid(point), station)
    station_list = sorted({s for s in station_at.values()}, key=lambda s: (s[1], s[0]))
    station_ids = {s: i for i, s in enumerate(station_list)}
    groups = {g: i for i, g in enumerate(sorted({s[1] for s in station_list}))}

    uint(1)
    uint(len(lines))
    for name, operator, shinkansen in lines:
        text(name)
        text(operator)
        uint(shinkansen)
    uint(len(nodes))
    x = y = 0
    for p in nodes:
        sint(p[0] - x)
        sint(p[1] - y)
        x, y = p
        uint(station_ids[station_at[p]] + 1 if p in station_at else 0)
    uint(len(station_list))
    for name, group in station_list:
        text(name)
        uint(groups[group])
    packed = []
    for chain, ids, on_road in chains:
        middle = [grid(p) for p in simplify(chain)]
        packed.append((node_ids[middle[0]], node_ids[middle[-1]], ids, max(1, round(length(chain))), on_road, middle, chain))
    packed.sort(key=lambda e: (e[2], e[0], e[1]))
    uint(len(packed))
    for start, end, ids, size, on_road, points, _ in packed:
        uint(start)
        uint(end)
        uint(len(ids))
        for i in ids:
            uint(i)
        uint(size)
        uint(int(on_road))
        uint(len(points) - 2)
        x, y = points[0]
        for p in points[1:-1]:
            sint(p[0] - x)
            sint(p[1] - y)
            x, y = p
    order = {id(e[6]): i for i, e in enumerate(packed)}
    position = [order[id(chain)] for chain, _, _ in chains]
    rest, total = [], 0.0
    for line_id in range(len(lines)):
        counted, stands = tracks(line_id, chains, stations)
        total += sum(length(chains[i][0]) for i in counted)
        rest += [(line_id, position[i], sorted(position[j] for j in instead)) for i, instead in stands.items()]
    uint(len(rest))
    for line_id, i, instead in sorted(rest):
        uint(line_id)
        uint(i)
        uint(len(instead))
        for j in instead:
            uint(j)
    print(f"{len(lines)} 路線、{len(station_list)} 駅、{len(nodes)} 点、{len(packed)} 駅間、"
          f"{sum(len(e[5]) for e in packed)} 座標、{total / 1000:,.1f} km（数えない駅間 {len(rest)}）")
    return zlib.compress(bytes(out), 9)


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as f:
        sections = json.load(f)["features"]
    with open(sys.argv[2], encoding="utf-8") as f:
        station_features = json.load(f)["features"]
    data = pack(*build(sections, station_features))
    with open(sys.argv[3], "wb") as f:
        f.write(data)
    print(f"{len(data)} バイト")
