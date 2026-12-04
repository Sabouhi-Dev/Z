import json, math, os

BASE = "/tmp/assets"
SRC = os.path.join(BASE, "ne110.geojson")
OUT = os.path.join(BASE, "world_dots.txt")
OUT_CENTROIDS = os.path.join(BASE, "world_centroids.txt")

BORDER_STEP = 1.35   # degrees between border dots
LAND_STEP = 1.9      # land grid resolution


def outer_rings(geom):
    t = geom["type"]
    if t == "Polygon":
        return [geom["coordinates"][0]]
    if t == "MultiPolygon":
        return [poly[0] for poly in geom["coordinates"]]
    return []


def ring_area(r):
    a = 0.0
    for i in range(len(r) - 1):
        a += r[i][0] * r[i + 1][1] - r[i + 1][0] * r[i][1]
    return abs(a) / 2.0


def centroid(r):
    a = 0.0
    cx = 0.0
    cy = 0.0
    for i in range(len(r) - 1):
        cross = r[i][0] * r[i + 1][1] - r[i + 1][0] * r[i][1]
        a += cross
        cx += (r[i][0] + r[i + 1][0]) * cross
        cy += (r[i][1] + r[i + 1][1]) * cross
    if abs(a) < 1e-12:
        xs = [p[0] for p in r]
        ys = [p[1] for p in r]
        return sum(xs) / len(xs), sum(ys) / len(ys)
    a *= 0.5
    return cx / (6 * a), cy / (6 * a)


def densify(pts, step):
    out = []
    for i in range(len(pts) - 1):
        x1, y1 = pts[i]
        x2, y2 = pts[i + 1]
        d = math.hypot(x2 - x1, y2 - y1)
        n = max(1, int(math.ceil(d / step)))
        for k in range(n):
            f = k / n
            out.append((x1 + (x2 - x1) * f, y1 + (y2 - y1) * f))
    if pts:
        out.append(pts[-1])
    return out


def point_in_ring(x, y, ring):
    inside = False
    n = len(ring)
    j = n - 1
    for i in range(n):
        xi, yi = ring[i]
        xj, yj = ring[j]
        if (yi > y) != (yj > y):
            xint = (xj - xi) * (y - yi) / (yj - yi + 1e-18) + xi
            if x < xint:
                inside = not inside
        j = i
    return inside


data = json.load(open(SRC, encoding="utf-8"))
countries = []

for feat in data["features"]:
    props = feat["properties"]
    iso = (props.get("ISO_A2_EH") or props.get("ISO_A2") or "").upper()
    if not iso or iso == "-99":
        iso = (props.get("WB_A2") or "").upper()
    if not iso or iso == "-99":
        iso = (props.get("POSTAL") or "").upper()
    if not iso:
        continue
    rs = [r for r in outer_rings(feat["geometry"]) if len(r) > 3]
    if not rs:
        continue
    rs.sort(key=ring_area, reverse=True)
    xs = [p[0] for r in rs for p in r]
    ys = [p[1] for r in rs for p in r]
    countries.append({
        "iso": iso,
        "rings": rs,
        "bbox": (min(xs), min(ys), max(xs), max(ys)),
        "centroid": centroid(rs[0]),
    })

# ---- borders -------------------------------------------------------------
dots = []
seen = set()
centroids = {}
for c in countries:
    clon, clat = c["centroid"]
    centroids[c["iso"]] = (round(clat, 2), round(clon, 2))
    shape = [r for r in c["rings"] if ring_area(r) >= 0.35]
    for r in shape:
        for lon, lat in densify([(p[0], p[1]) for p in r], BORDER_STEP):
            key = (c["iso"], round(lat, 2), round(lon, 2), 1)
            if key in seen:
                continue
            seen.add(key)
            dots.append(key)

border_count = len(dots)

# ---- land interior grid --------------------------------------------------
lon = -180.0
while lon <= 180.0:
    lat = -84.0
    while lat <= 84.0:
        # skip if the cell already carries a border dot
        for c in countries:
            x0, y0, x1, y1 = c["bbox"]
            if not (x0 <= lon <= x1 and y0 <= lat <= y1):
                continue
            if point_in_ring(lon, lat, c["rings"][0]):
                key = (c["iso"], round(lat, 1), round(lon, 1), 0)
                if key not in seen:
                    seen.add(key)
                    dots.append(key)
                break
        lat += LAND_STEP
    lon += LAND_STEP

with open(OUT, "w", encoding="utf-8") as f:
    f.write("\n".join("%s,%.2f,%.2f,%d" % d for d in dots))

with open(OUT_CENTROIDS, "w", encoding="utf-8") as f:
    f.write("\n".join("%s,%.2f,%.2f" % (k, v[0], v[1]) for k, v in sorted(centroids.items())))

print("total", len(dots), "borders", border_count, "land", len(dots) - border_count,
      "countries", len(centroids), "bytes", os.path.getsize(OUT))
