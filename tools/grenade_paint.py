"""Grenade finish: rounder bodies, added hardware, repaint. In place on a freshly generated (unpainted) pack.

  python3 tools/grenade_paint.py [unpainted assets/ma_grenades] [out assets/ma_grenades]
"""
import json, struct, sys
from collections import defaultdict
from pathlib import Path
import numpy as np
from PIL import Image
SIZE, PAD = 512, 2
def quad(a, b, c, d):
    return [[a, b, c], [a, c, d]]


def cyl(p0, p1, r, sides=10):
    p0, p1 = np.array(p0, float), np.array(p1, float)
    axis = p1 - p0
    axis /= np.linalg.norm(axis)
    u = np.cross(axis, (0, 0, 1) if abs(axis[2]) < 0.9 else (1, 0, 0))
    u /= np.linalg.norm(u)
    v = np.cross(axis, u)
    ring = [u * np.cos(a) * r + v * np.sin(a) * r for a in np.linspace(0, 2 * np.pi, sides + 1)]
    tris = []
    for a, b in zip(ring, ring[1:]):
        tris += quad(p0 + a, p0 + b, p1 + b, p1 + a) + [[p1, p1 + a, p1 + b], [p0, p0 + b, p0 + a]]
    return tris


def box(centre, size, yaw=0.0):
    c, s = np.cos(yaw), np.sin(yaw)
    turn = np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]])
    v = [np.array(centre) + turn @ (np.array([x, y, z]) * np.array(size) / 2) for x in (-1, 1) for y in (-1, 1) for z in (-1, 1)]
    faces = ((0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3))
    return [t for f in faces for t in quad(*(v[i] for i in f))]


def path(points, r, sides=6):
    return [t for a, b in zip(points, points[1:]) for t in cyl(a, b, r, sides)]


def eye(centre, radius, r):
    return path([np.array(centre) + (np.cos(a) * radius, np.sin(a) * radius, 0) for a in np.linspace(0, 2 * np.pi, 11)], r)


def islands(world, normals, classes):
    """Edge-connected triangles within 40 deg of the seed; returns island id per triangle."""
    key = np.round(world.reshape(-1, 3) * 2000).astype(np.int64)
    _, vid = np.unique(key, axis=0, return_inverse=True)
    vid = vid.reshape(-1, 3)
    edges = defaultdict(list)
    for t, (a, b, c) in enumerate(vid):
        for e, (u, v) in enumerate(((a, b), (b, c), (c, a))):
            edges[min(u, v), max(u, v)].append((t, e))
    near = defaultdict(list)
    for share in edges.values():
        for t, _ in share:
            near[t] += [o for o, _ in share if o != t]
    owner = np.full(len(world), -1)
    count = 0
    for seed in range(len(world)):
        if owner[seed] >= 0:
            continue
        stack = [seed]
        owner[seed] = count
        while stack:
            t = stack.pop()
            for o in near[t]:
                if owner[o] < 0 and normals[o] @ normals[seed] > 0.766:
                    owner[o] = count
                    stack.append(o)
        count += 1
    return owner, count, edges


def sharp_segments(world, normals, classes, edges):
    """Per triangle: list of (a, b, convex) edges that are creases or colour boundaries."""
    out = defaultdict(list)
    crease = []
    for share in edges.values():
        if len(share) < 1:
            continue
        for t, e in share:
            a, b = world[t][e], world[t][(e + 1) % 3]
            others = [o for o, _ in share if o != t]
            if not others:
                continue
            o = max(others, key=lambda o: -(normals[o] @ normals[t]))
            turned = normals[o] @ normals[t] < 0.85
            if not turned and classes[o] == classes[t]:
                continue
            convex = (world[o].mean(axis=0) - a) @ normals[t] <= 1e-5
            out[t].append((a, b, convex))
            if turned:
                crease.append((t, o, a, b))
    return out


def project(tri, normal):
    ref = np.array([0.0, 1.0, 0.0]) if abs(normal[1]) < 0.9 else np.array([1.0, 0.0, 0.0])
    u = np.cross(ref, normal)
    u /= np.linalg.norm(u)
    v = np.cross(normal, u)
    return np.stack([tri @ u, tri @ v], axis=-1)


def pack(boxes):
    lo, hi = 1.0, 20000.0
    best = None
    for _ in range(40):
        s = (lo + hi) / 2
        order = sorted(range(len(boxes)), key=lambda i: -boxes[i][1])
        x = y = row = 0
        at = {}
        for i in order:
            w, h = int(np.ceil(boxes[i][0] * s)) + 2 * PAD, int(np.ceil(boxes[i][1] * s)) + 2 * PAD
            if x + w > SIZE:
                x, y, row = 0, y + row, 0
            if w > SIZE or y + h > SIZE:
                at = None
                break
            at[i] = (x + PAD, y + PAD)
            x, row = x + w, max(row, h)
        if at is None:
            hi = s
        else:
            lo, best = s, (s, at)
    return best


class Noise:
    def __init__(self, seed):
        self.g = np.random.default_rng(seed).random((32, 32, 32))

    def __call__(self, p, cell):
        q = p / cell
        i = np.floor(q).astype(int)
        f = q - i
        f = f * f * (3 - 2 * f)
        out = 0
        for c in range(8):
            d = np.array([c & 1, c >> 1 & 1, c >> 2 & 1])
            w = np.prod(np.where(d, f, 1 - f), axis=-1)
            j = (i + d) % 32
            out = out + w * self.g[j[..., 0], j[..., 1], j[..., 2]]
        return out - 0.5


def occupancy(world, cell):
    rng = np.random.default_rng(3)
    a, b, c = world[:, 0], world[:, 1], world[:, 2]
    area = np.linalg.norm(np.cross(b - a, c - a), axis=1) / 2
    n = np.clip((area / (cell * cell) * 6).astype(int) + 3, 3, 4000)
    t = np.repeat(np.arange(len(world)), n)
    r1, r2 = np.sqrt(rng.random(len(t))), rng.random(len(t))
    pts = a[t] * (1 - r1)[:, None] + b[t] * (r1 * (1 - r2))[:, None] + c[t] * (r1 * r2)[:, None]
    lo = world.reshape(-1, 3).min(axis=0) - cell * 4
    dims = ((world.reshape(-1, 3).max(axis=0) - lo) / cell).astype(int) + 8
    grid = np.zeros(dims, bool)
    i = ((pts - lo) / cell).astype(int)
    grid[i[:, 0], i[:, 1], i[:, 2]] = True
    return grid, lo, dims


def ambient(p, n, grid, lo, dims, cell, floor_y):
    rng = np.random.default_rng(5)
    dirs = rng.normal(size=(24, 3))
    dirs /= np.linalg.norm(dirs, axis=1)[:, None]
    hit = np.zeros(len(p))
    for d in dirs:
        d = np.where((n @ d)[:, None] < 0, -d, d)
        blocked = np.zeros(len(p), bool)
        for step in (2.0, 3.2, 4.8, 6.8):
            q = p + n * cell * 1.2 + d * cell * step
            i = np.clip(((q - lo) / cell).astype(int), 0, dims - 1)
            blocked |= grid[i[:, 0], i[:, 1], i[:, 2]] | (q[:, 1] < floor_y - cell)
        hit += blocked
    return 1 - hit / len(dirs)



def read_glb(path):
    b = path.read_bytes()
    n = struct.unpack_from('<I', b, 12)[0]
    return json.loads(b[20:20 + n]), bytearray(b[28 + n:])


def write_glb(path, doc, blob):
    while len(blob) % 4:
        blob.append(0)
    doc["buffers"] = [{"byteLength": len(blob)}]
    j = json.dumps(doc, separators=(",", ":")).encode()
    j += b" " * (-len(j) % 4)
    path.write_bytes(struct.pack('<III', 0x46546C67, 2, 28 + len(j) + len(blob)) + struct.pack('<II', len(j), 0x4E4F534A) + j
                     + struct.pack('<II', len(blob), 0x004E4942) + bytes(blob))


DTYPE = {5123: np.uint16, 5125: np.uint32, 5126: np.float32}
WIDTH = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}


def read(doc, blob, i):
    a = doc["accessors"][i]
    v = doc["bufferViews"][a["bufferView"]]
    n = WIDTH[a["type"]]
    assert "byteStride" not in v or v["byteStride"] == DTYPE[a["componentType"]]().itemsize * n
    return np.frombuffer(bytes(blob), DTYPE[a["componentType"]], a["count"] * n, v.get("byteOffset", 0) + a.get("byteOffset", 0)).reshape(-1, n)


def round_off(tris, colour):
    """1 -> 4 split; midpoints of edges running around the Y axis pushed out to the arc."""
    def mid(a, b):
        m = (a + b) / 2
        ra, rb, rm = np.hypot(a[0], a[2]), np.hypot(b[0], b[2]), np.hypot(m[0], m[2])
        if min(ra, rb) > 1e-4 and (a[0] * b[0] + a[2] * b[2]) / (ra * rb) > 0.5:
            m = m * np.array([(ra + rb) / 2 / rm, 1, (ra + rb) / 2 / rm])
        return m
    out, col = [], []
    for (a, b, c), k in zip(tris, colour):
        ab, bc, ca = mid(a, b), mid(b, c), mid(c, a)
        out += [[a, ab, ca], [ab, b, bc], [ca, bc, c], [ab, bc, ca]]
        col += [k] * 4
    return np.array(out), np.array(col)


def normals_of(tris, smooth):
    face = np.cross(tris[:, 1] - tris[:, 0], tris[:, 2] - tris[:, 0])
    face /= np.maximum(np.linalg.norm(face, axis=1), 1e-12)[:, None]
    out = np.repeat(face[:, None], 3, axis=1)
    if smooth:
        at = defaultdict(list)
        for t, tri in enumerate(np.round(tris * 1e5).astype(int)):
            for k in range(3):
                at[tuple(tri[k])].append((t, k))
        for share in at.values():
            for t, k in share:
                n = sum(face[o] for o, _ in share if face[o] @ face[t] > 0.8)
                out[t, k] = n / np.linalg.norm(n)
    return out


def ring(y, r, thick):
    pts = [(np.cos(a) * r, y, np.sin(a) * r) for a in np.linspace(0, 2 * np.pi, 25)]
    return path(pts, thick)


def radius_at(v, y, band):
    near = v[np.abs(v[:, 1] - y) < band]
    return np.hypot(near[:, 0], near[:, 2]).max() if len(near) else 0.0


STEEL, DARK = (118, 120, 116), (38, 39, 36)


def hardware(name, v):
    """(colour, triangles) for the body."""
    lo, hi = v[:, 1].min(), v[:, 1].max()
    h = hi - lo
    rad = np.hypot(v[:, 0], v[:, 2])
    wide = rad.max()
    out = []
    def band(f, thick, colour, grow=0.0):
        y = lo + h * f
        r = radius_at(v, y, h * 0.12)
        if r > 0:
            out.append((colour, ring(y, r + grow, thick)))
    if name.startswith(("m18", "an_m14")):
        top = v[rad > wide * 0.9, 1].max()
        out.append((STEEL, ring(top, wide * 0.955, 0.0014)))
        out.append((STEEL, ring(lo + 0.0012, wide * 0.975, 0.0016)))
        for a in (0.9, 2.2, 3.8, 5.3):
            c = np.array((np.cos(a) * wide * 0.56, top + 0.0015, np.sin(a) * wide * 0.56))
            out.append((DARK, cyl(c - (0, 0.001, 0), c + (0, 0.0006, 0), wide * 0.11, 10)))
    elif name == "m67":
        belly = v[np.argmax(rad), 1]
        out.append((STEEL, ring(belly, wide * 0.997, 0.0007)))
        out.append((STEEL, ring(lo + h * 0.674, 0.0112, 0.0014)))
    elif name == "rgd5":
        out.append((STEEL, ring(lo + h * 0.06, radius_at(v, lo + h * 0.06, h * 0.1) * 0.8, 0.0012)))
        out.append((DARK, cyl((0, lo - 0.0015, 0), (0, lo + 0.001, 0), wide * 0.25, 12)))
    elif name == "m84":
        for f in (0.04, 0.2, 0.8):
            band(f, 0.0012, STEEL, -0.0002)
    return out


def paint(name, source, out):
    doc, blob = read_glb(source / "models" / f"{name}.glb")
    old = np.asarray(Image.open(source / "textures" / f"{name}.png").convert("RGB"))
    world, colours, groups = [], [], []
    blue_y = []
    for node in doc["nodes"]:
        if "mesh" not in node:
            continue
        for prim in doc["meshes"][node["mesh"]]["primitives"]:
            pos = read(doc, blob, prim["attributes"]["POSITION"]).astype(float)
            uv = read(doc, blob, prim["attributes"]["TEXCOORD_0"]).astype(float)
            idx = read(doc, blob, prim["indices"]).reshape(-1, 3).astype(int)
            c = uv[idx].mean(axis=1) % 1.0
            col = old[(c[:, 1] * (old.shape[0] - 1)).astype(int), (c[:, 0] * (old.shape[1] - 1)).astype(int)].astype(float)
            tris = pos[idx]
            if name == "m84" and node["name"].startswith("body"):
                rng = np.random.default_rng(1)
                w = rng.dirichlet((1, 1, 1), (len(idx), 200))
                at = np.einsum('tsk,tkj->tsj', w, uv[idx]) % 1.0
                px = old[(at[..., 1] * (old.shape[0] - 1)).astype(int), (at[..., 0] * (old.shape[1] - 1)).astype(int)].astype(float)
                blue_y.extend(np.einsum('tsk,tk->ts', w, tris[..., 1])[px[..., 2] > px[..., 0] * 1.3])
            body = node["name"].startswith("body")
            if body:
                tris, col = round_off(tris, col)
            extra = hardware(name, pos) if node["name"] in ("body", "body_0") else []
            for colour, more in extra:
                tris = np.concatenate([tris, np.array(more, float)])
                col = np.concatenate([col, np.tile(np.array(colour, float), (len(more), 1))])
            # node meshes are local; keep apart in the atlas and in occlusion
            shift = np.array([len(groups) * 1.0 if node["name"].startswith(("pin", "spoon")) else 0.0, 0, 0])
            groups.append((prim, len(world), len(tris), shift, body))
            world.extend(tris + shift)
            colours.extend(col)
    world, colours = np.array(world), np.array(colours)
    face = np.cross(world[:, 1] - world[:, 0], world[:, 2] - world[:, 0])
    normals = face / np.maximum(np.linalg.norm(face, axis=1), 1e-12)[:, None]
    normals[np.linalg.norm(face, axis=1) < 1e-12] = (0, 1, 0)
    band = None
    if name == "m84":
        r, g, b = colours.T
        kind = np.where(colours.max(axis=1) < 45, 0, np.where(b > r * 1.3, 1, np.where(g - b > 14, 2, 3)))
        for k in np.unique(kind):
            colours[kind == k] = np.median(colours[kind == k], axis=0)
        kinds, blue, green = kind, colours[kind == 1][0], colours[kind == 2][0]
        band = tuple(np.percentile(blue_y, (1, 99)))
        body_tris = sum(n for _, _, n, shift, _ in groups[1:] if not shift.any())
        colours[:groups[0][2] + body_tris][np.isin(kinds[:groups[0][2] + body_tris], (1, 2))] = green
    _, classes = np.unique(np.round(colours / 8), axis=0, return_inverse=True)
    classes = classes.reshape(-1)
    owner, count, edges = islands(world, normals, classes)
    uv2 = np.zeros((len(world), 3, 2))
    boxes = []
    for i in range(count):
        t = np.nonzero(owner == i)[0]
        q = project(world[t], normals[t[0]])
        q -= q.reshape(-1, 2).min(axis=0)
        uv2[t] = q
        boxes.append(tuple(q.reshape(-1, 2).max(axis=0)))
    scale, at = pack(boxes)
    for i in range(count):
        uv2[owner == i] = uv2[owner == i] * scale + at[i]
    main = world[:groups[0][2]].reshape(-1, 3)
    unit = float(np.ptp(main, axis=0).max())
    seam = unit * 0.009
    segments = sharp_segments(world, normals, classes, edges)

    texel = np.zeros((SIZE, SIZE), bool)
    P, N = np.zeros((SIZE, SIZE, 3)), np.zeros((SIZE, SIZE, 3))
    C = np.zeros((SIZE, SIZE, 3))
    edge = np.full((SIZE, SIZE), 1e9)
    convex = np.zeros((SIZE, SIZE), bool)
    cover = np.full((SIZE, SIZE), -1e9)
    for i in range(count):
        tris = np.nonzero(owner == i)[0]
        near = [s for t in tris for s in segments.get(t, [])]
        for t in tris:
            a, b, c = uv2[t]
            x0, y0 = np.maximum(np.floor(uv2[t].min(axis=0) - PAD).astype(int), 0)
            x1, y1 = np.minimum(np.ceil(uv2[t].max(axis=0) + PAD).astype(int), SIZE - 1)
            gy, gx = np.mgrid[y0:y1 + 1, x0:x1 + 1]
            det = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
            if abs(det) < 1e-9:
                continue
            l0 = ((b[1] - c[1]) * (gx + .5 - c[0]) + (c[0] - b[0]) * (gy + .5 - c[1])) / det
            l1 = ((c[1] - a[1]) * (gx + .5 - c[0]) + (a[0] - c[0]) * (gy + .5 - c[1])) / det
            l = np.stack([l0, l1, 1 - l0 - l1], axis=-1)
            score = np.minimum(l.min(axis=-1), 0)
            win = (score > cover[y0:y1 + 1, x0:x1 + 1]) & (score > -0.6)
            if not win.any():
                continue
            yy, xx = gy[win], gx[win]
            lw = np.clip(l[win], 0, 1)
            lw /= lw.sum(axis=1)[:, None]
            p = lw @ world[t]
            tone = np.tile(colours[t], (len(p), 1))
            if band and (kinds[t] in (1, 2)) and t < groups[0][2] + body_tris:
                inside = (p[:, 1] > band[0]) & (p[:, 1] < band[1])
                tone = np.where(inside[:, None], blue, green)
            cover[yy, xx], texel[yy, xx], P[yy, xx], N[yy, xx], C[yy, xx] = score[win], True, p, normals[t], tone
            best, vex = np.full(len(p), 1e9), np.zeros(len(p), bool)
            for sa, sb, cv in near:
                d = sb - sa
                k = np.clip((p - sa) @ d / max(d @ d, 1e-12), 0, 1)
                dist = np.linalg.norm(p - sa - k[:, None] * d, axis=1)
                vex = np.where(dist < best, cv, vex)
                best = np.minimum(best, dist)
            edge[yy, xx], convex[yy, xx] = best, vex

    p, n, colour = P[texel], N[texel], C[texel] * 1.22 + 6
    e, vx = edge[texel], convex[texel]
    noise = Noise(len(name) * 7919)
    colour *= (1 + noise(p, unit * 0.16) * 0.14 + noise(p, unit * 0.05) * 0.08 + noise(p, unit * 0.012) * 0.06)[:, None]
    k = 1 - 0.18 * np.exp(-(e / (seam * 3.5)) ** 2)
    k = np.where(vx & (e > seam * 0.9) & (e < seam * 2.0), k * 1.3, k)
    k = np.where(e <= seam * 0.9, 0.6, k)
    colour *= k[:, None]
    streak = np.clip(noise(p * np.array([1, 0.08, 1]), unit * 0.045) * 3 - 0.35, 0, 1) * (1 - np.abs(n[:, 1]))
    colour *= (1 - 0.2 * streak)[:, None]
    chip = vx & (e < seam * 2.4) & (noise(p, unit * 0.028) > 0.22)
    colour[chip] = (138, 138, 128)
    cell = unit / 90
    grid, glo, dims = occupancy(world, cell)
    colour *= (0.6 + 0.4 * ambient(p, n, grid, glo, dims, cell, -10.0))[:, None]
    colour *= (0.95 + 0.11 * np.clip(n[:, 1], -0.5, 1))[:, None]
    sheet = np.zeros((SIZE, SIZE, 3), np.uint8)
    sheet[:] = np.clip(np.median(colour, axis=0), 0, 255).astype(np.uint8)
    sheet[texel] = np.clip(colour, 0, 255).astype(np.uint8)

    def append(array, component, kind, target, extra=None):
        while len(blob) % 4:
            blob.append(0)
        doc["bufferViews"].append({"buffer": 0, "byteOffset": len(blob), "byteLength": array.nbytes, "target": target})
        blob.extend(array.tobytes())
        doc["accessors"].append({"bufferView": len(doc["bufferViews"]) - 1, "componentType": component,
                                 "count": len(array), "type": kind, **(extra or {})})
        return len(doc["accessors"]) - 1

    for prim, first, number, shift, smooth in groups:
        tris = world[first:first + number] - shift
        v = tris.reshape(-1, 3).astype(np.float32)
        prim["attributes"] = {
            "POSITION": append(v, 5126, "VEC3", 34962, {"min": v.min(axis=0).tolist(), "max": v.max(axis=0).tolist()}),
            "NORMAL": append(normals_of(tris, smooth).reshape(-1, 3).astype(np.float32), 5126, "VEC3", 34962),
            "TEXCOORD_0": append((uv2[first:first + number].reshape(-1, 2) / SIZE).astype(np.float32), 5126, "VEC2", 34962)}
        prim["indices"] = append(np.arange(len(v), dtype=np.uint16), 5123, "SCALAR", 34963)
    (out / "models").mkdir(parents=True, exist_ok=True)
    (out / "textures").mkdir(exist_ok=True)
    write_glb(out / "models" / f"{name}.glb", doc, blob)
    Image.fromarray(sheet).save(out / "textures" / f"{name}.png", optimize=True)
    print(name, "tris", len(world), "islands", count, "texels/m", round(scale))


def paint_pack(source, out):
    for glb in sorted((source / "models").glob("*.glb")):
        paint(glb.stem, source, out)


if __name__ == "__main__":
    content = Path(__file__).resolve().parents[1] / "content"
    args = [Path(a) for a in sys.argv[1:]] or [content / "imports/ma_grenades_unpainted/assets/ma_grenades",
                                              content / "packs/ma_grenades/assets/ma_grenades"]
    paint_pack(*args)
