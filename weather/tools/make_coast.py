# 從 Natural Earth 10m (公有領域) 做雷達底圖：陸地輪廓 + 縣市界線，裁切到台灣附近並簡化。
import json, struct, sys
from shapely.geometry import shape, box, LineString, MultiLineString, Polygon, MultiPolygon
from shapely.ops import unary_union
LON0, LAT0, LON1, LAT1 = 116.5, 20.3, 124.0, 28.0
Q = 0.0005   # 座標量化 (度)
TOL = 0.002  # 簡化 (約 200 m)
B = box(LON0, LAT0, LON1, LAT1)
src = sys.argv[1]
def feats(n):
    return json.load(open(f"{src}/{n}.geojson"))["features"]
land = []
for n in ("ne_10m_land", "ne_10m_minor_islands"):
    for f in feats(n):
        g = shape(f["geometry"])
        if not g.intersects(B): continue
        land.append(g.buffer(0).intersection(B.buffer(0.3)))
landU = unary_union(land).simplify(TOL, preserve_topology=True)
rings = []
for p in getattr(landU, "geoms", [landU]):
    if not isinstance(p, Polygon) or p.area < 1e-6: continue
    rings.append(list(p.exterior.coords))
    for h in p.interiors: rings.append(list(h.coords))
lines = []
for f in feats("ne_10m_admin_1_states_provinces_lines"):
    if f["properties"].get("ADM0_A3") != "TWN": continue
    g = shape(f["geometry"]).intersection(B).simplify(TOL)
    for l in getattr(g, "geoms", [g]):
        if isinstance(l, LineString) and len(l.coords) > 1: lines.append(list(l.coords))
out = bytearray(b"CST1")
def put(kind, pts):
    q = []
    for x, y in pts:
        a = (round((x - LON0) / Q), round((y - LAT0) / Q))
        if not q or q[-1] != a: q.append(a)
    if len(q) < 2: return 0
    out.extend(struct.pack(">bH", kind, len(q)))
    px, py = 0, 0
    for a, b in q:   # 差分：第一點絕對值，之後 int16 差
        out.extend(struct.pack(">hh", a - px, b - py)); px, py = a, b
    return len(q)
n0 = sum(put(0, r) for r in rings); n1 = sum(put(1, l) for l in lines)
out.extend(struct.pack(">b", -1))
open(sys.argv[2], "wb").write(out)
print("rings", len(rings), n0, "pts; county lines", len(lines), n1, "pts;", len(out), "bytes")
