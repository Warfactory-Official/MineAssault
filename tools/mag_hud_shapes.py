"""Magazine HUD silhouettes: glb projected along the lateral axis (gun frame X), forward = screen left, up = up.

Writes `hudShape` into magazine defs: closed CCW polygon in [0,1]^2, y up, <= MAX_POINTS, uniformly fitted to the
HUD feed box (BOX_ASPECT = GunHud.MAG_W / MAG_H), bottom-aligned, centred in x. Aspect > ROTATE_ABOVE => stood on end.
"""
import argparse
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, str(Path(__file__).parent))
import glb_mesh  # noqa: E402

MAX_POINTS = 32
RES = 512
BOX_ASPECT = 11 / 20
ROTATE_ABOVE = 1.5
PACKS = Path(__file__).resolve().parent.parent / 'content' / 'packs'


def mask(glb_path: Path):
    """-> (RES-high bool image, rows top = up) of the projected triangles; forward (+Z) on the left."""
    tri = glb_mesh.Glb(glb_path).triangles()[0]
    u = -tri[:, :, 2]
    v = tri[:, :, 1]
    lo = np.array([u.min(), v.min()])
    scale = (RES - 4) / (v.max() - v.min())
    w = int((u.max() - u.min()) * scale) + 5
    img = Image.new('L', (w, RES), 0)
    d = ImageDraw.Draw(img)
    for t in range(len(tri)):
        pts = [(2 + (u[t, k] - lo[0]) * scale, RES - 3 - (v[t, k] - lo[1]) * scale) for k in range(3)]
        d.polygon(pts, fill=255)
    return np.asarray(img) > 0, scale


def outline(m):
    """Outer boundary of the largest component (contourpy on the padded mask), pixel coords (x, row)."""
    import contourpy
    pad = np.pad(m.astype(float), 1)
    lines = contourpy.contour_generator(z=pad).lines(0.5)
    return max(lines, key=lambda l: abs(area(l))) - 1


def area(p):
    return 0.5 * float(np.sum(p[:-1, 0] * p[1:, 1] - p[1:, 0] * p[:-1, 1]))


def rdp(p, eps):
    if len(p) < 3:
        return p
    a, b = p[0], p[-1]
    ab = b - a
    n = np.hypot(*ab)
    d = np.abs(ab[0] * (p[:, 1] - a[1]) - ab[1] * (p[:, 0] - a[0])) / n if n else np.hypot(*(p - a).T)
    i = int(np.argmax(d))
    if d[i] <= eps:
        return np.array([a, b])
    return np.vstack([rdp(p[:i + 1], eps)[:-1], rdp(p[i:], eps)])


def simplify(p):
    p = p[:-1] if np.allclose(p[0], p[-1]) else p
    k = int(np.argmin(p[:, 0] + 1e-3 * p[:, 1]))
    p = np.roll(p, -k, axis=0)
    p = np.vstack([p, p[:1]])
    eps = 0.5
    while True:
        s = rdp(p, eps)[:-1]
        if len(s) <= MAX_POINTS:
            return s
        eps *= 1.25


def shape(glb_path: Path):
    m, _ = mask(glb_path)
    ys, xs = np.nonzero(m)
    m = m[ys.min():ys.max() + 1, xs.min():xs.max() + 1]
    if m.shape[1] > ROTATE_ABOVE * m.shape[0]:
        m = np.rot90(m, -1)
    h, w = m.shape
    s = simplify(outline(m))
    pts = np.stack([s[:, 0] / h, 1 - s[:, 1] / h], 1)
    aspect = w / h
    if aspect > BOX_ASPECT:
        pts = pts * (BOX_ASPECT / aspect)
        aspect = BOX_ASPECT
    pts[:, 0] += (BOX_ASPECT - aspect) / 2
    pts[:, 0] /= BOX_ASPECT
    if area(np.vstack([pts, pts[:1]])) < 0:
        pts = pts[::-1]
    pts = np.clip(pts, 0, 1)  # contour on pixel edges: +-half a pixel past the mask bounds
    return [[round(float(x), 4), round(float(y), 4)] for x, y in pts]


def defs():
    for f in sorted(PACKS.glob('*/mineassault/*/magazines/**/*.json')):
        d = json.loads(f.read_text())
        if 'model' not in d:
            continue
        ns, path = d['model'].split(':', 1)
        yield f, d, PACKS / f.relative_to(PACKS).parts[0] / 'assets' / ns / path


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--write', action='store_true')
    ap.add_argument('--sheet', type=Path)
    a = ap.parse_args()
    out = []
    for f, d, glb in defs():
        pts = shape(glb)
        out.append((f.stem, pts))
        if a.write:
            d['hudShape'] = pts
            f.write_text(json.dumps(d, indent=2) + '\n')
    print(len(out), 'magazines')
    if a.sheet:
        cell, cols = 120, 12
        sheet = Image.new('RGB', (cols * cell, ((len(out) + cols - 1) // cols) * cell), (30, 30, 30))
        dr = ImageDraw.Draw(sheet)
        for i, (name, pts) in enumerate(out):
            ox, oy = (i % cols) * cell + 6, (i // cols) * cell + 6
            sc = cell - 12
            poly = [(ox + x * BOX_ASPECT * sc, oy + (1 - y) * sc) for x, y in pts]
            dr.polygon(poly, fill=(230, 230, 220), outline=(255, 80, 80))
        sheet.save(a.sheet)


if __name__ == '__main__':
    main()
