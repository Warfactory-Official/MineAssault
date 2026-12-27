"""Metal links on the belt rounds that ship bare. In place, rerun after every regeneration of the crew / gpmg packs.

python3 tools/belt_links.py"""
import numpy as np
from PIL import Image, ImageDraw
from javelin_clu import Glb, P
from malib.facepaint import fbm
from mk19 import read

SIDE = 56
EDGE, BASE, DARK = np.array([146, 147, 149]), np.array([92, 93, 96]), np.array([40, 41, 44])


class Mesh:
    """mm, link frame: x to the next round, z along the cartridge. u: 0 rim .. .8 face, > .85 inside."""
    def __init__(s): s.p, s.n, s.uv = [], [], []

    def quad(s, p, n, u):
        p, n = np.array(p, float), np.array(n, float)
        if np.dot(np.cross(p[1] - p[0], p[2] - p[0]), n.mean(0)) < 0: p, n, u = p[::-1], n[::-1], u[::-1]
        for i in (0, 1, 2, 0, 2, 3):
            s.p.append(p[i]), s.n.append(n[i]), s.uv.append((u[i], (p[i] @ (.11, .13, .017)) % 1 * .9 + .05))

    def band(s, r, t, z0, z1, cx=0, cy=0, a0=0, a1=360):
        a = np.radians(np.linspace(a0, a1, max(4, round((a1 - a0) / 30)) + 1))
        d = np.c_[np.cos(a), np.sin(a), 0 * a]
        at = lambda k, q, z: d[k] * q + (cx, cy, z)
        m, up = (z0 + z1) / 2, np.array((0, 0, 1.))
        for k in range(len(a) - 1):
            j, o = k + 1, r + t
            for x, y in ((z0, m), (z1, m)):
                s.quad([at(k, o, x), at(j, o, x), at(j, o, y), at(k, o, y)], [d[k], d[j], d[j], d[k]], [0, 0, .8, .8])
                s.quad([at(k, r, x), at(j, r, x), at(j, o, x), at(k, o, x)], [np.sign(x - m) * up] * 4, [.1] * 4)
            s.quad([at(k, r, z0), at(j, r, z0), at(j, r, z1), at(k, r, z1)], [-d[k], -d[j], -d[j], -d[k]], [.95] * 4)
        if a1 - a0 < 360:
            for k, e in ((0, -1), (-1, 1)):
                n = e * np.cross(up, d[k])
                s.quad([at(k, r, z0), at(k, r + t, z0), at(k, r + t, z1), at(k, r, z1)], [n] * 4, [.1] * 4)

    def plate(s, x0, x1, y0, y1, z0, z1):
        m = (z0 + z1) / 2
        for y, n in ((y0, -1), (y1, 1)):
            for a in (z0, z1): s.quad([(x0, y, a), (x1, y, a), (x1, y, m), (x0, y, m)], [(0, n, 0)] * 4, [0, 0, .8, .8])
        for z, n in ((z0, -1), (z1, 1)): s.quad([(x0, y0, z), (x1, y0, z), (x1, y1, z), (x0, y1, z)], [(0, 0, n)] * 4, [.1] * 4)


def looped(r, t, pitch, own, nxt, cy=0):
    """Two loops on this round, one on the next (M9, M13)."""
    m = Mesh()
    for z in own: m.band(r, t, *z, cy=cy)
    m.band(r, t, *nxt, cx=pitch, cy=cy)
    m.plate(r + t * .5, pitch - r - t * .5, cy - t * .7, cy + t * .7, own[0][0], own[1][1])
    return m


def hinged(r, t, pitch, own, tab, cy=0):
    """One long shell, coil hinge to the next (DShK / Kord, DM1)."""
    m = Mesh()
    m.band(r, t, *own, cy=cy)
    m.plate(r + t * .5, pitch - r - t * .5, cy - t * .6, cy + t * .6, *tab)
    c = (pitch - 2 * (r + t)) * .32
    m.band(c * .3, c * .7, *own, cx=pitch / 2, cy=cy)
    return m


def strapped(r, t, pitch, own, tab):
    """Rounds touch: shells over top + bottom, straps across the valleys (40 mm)."""
    m, a = Mesh(), np.radians(35)
    for b in (0, 180): m.band(r, t, *own, a0=b + 35, a1=b + 145)
    x, y = (r + t / 2) * np.cos(a), (r + t / 2) * np.sin(a)
    for k in (-1, 1): m.plate(x - 1, pitch - x + 1, k * y - t * .6, k * y + t * .6, *tab)
    return m


LINKS = {
    'crew/ma_crew/mag_12.7x99_100_can': looped(10.4, 1.1, 28.59, ((-14, -4), (16, 26)), (-1, 13)),
    'crew/ma_crew/mag_12.7x108_50_can': hinged(11.1, 1.1, 31.07, (-12, 24), (-6, 18)),
    'crew/ma_crew/mag_40x53_48_can': strapped(17.6, 1.1, 35.2, (0, 24), (6, 18)),
    'gpmg/ma_gpmg/mag_7.62x51_100_hk': looped(6.1, .7, 15.95, ((-8, -2), (12, 18)), (0, 10), -.3),
    'gpmg/ma_gpmg/mag_7.62x51_50_drum': hinged(6.1, .7, 16.73, (-6, 16), (-2, 12)),
}


def free(uv, size):
    """First empty SIDE square of the sheet."""
    im = Image.new('L', (size, size))
    d = ImageDraw.Draw(im)
    for t in uv.reshape(-1, 3, 2) * size: d.polygon([tuple(x) for x in t], fill=1, outline=1)
    i = np.pad((np.asarray(im) > 0).astype(int).cumsum(0).cumsum(1), ((1, 0), (1, 0)))
    y, x = np.where(i[SIDE:, SIDE:] - i[:-SIDE, SIDE:] - i[SIDE:, :-SIDE] + i[:-SIDE, :-SIDE] == 0)
    return x[0], y[0]


def sheet():
    x, y = np.meshgrid((np.arange(SIDE) + .5) / SIDE, np.arange(SIDE))
    c = EDGE + (BASE - EDGE) * np.clip(x / .3, 0, 1)[..., None] ** .6
    c = np.where(x[..., None] > .85, DARK, c)
    n = fbm(np.stack([x * 20, y * .7, 0 * x], -1).reshape(-1, 3).astype(float), 6, 3).reshape(SIDE, SIDE)
    return (c * (.9 + .2 * n)[..., None]).clip(0, 255).astype('uint8')


def write(key, link):
    pack, ns, name = key.split('/')
    root = P / f'ma_defaults_{pack}/assets/{ns}'
    file, image = root / f'models/{name}_link.glb', root / f'textures/gun/{name}_link.png'
    doc, get = read(file)
    prims = [x for x in doc['meshes'][0]['primitives'] if len(get(x['indices'])) > 60 * 3 and not x.get('extras')]
    g, out, used = Glb(), [], []
    for x in prims:
        i, a = get(x['indices']).ravel(), x['attributes']
        out.append(g.prim(get(a['POSITION']), get(a['NORMAL']), get(a['TEXCOORD_0']), i, 0))
        used.append(get(a['TEXCOORD_0'])[i])
    im = Image.open(image).convert('RGB')
    x, y = free(np.concatenate(used), im.width)
    im.paste(Image.fromarray(sheet()), (int(x), int(y)))
    im.save(image)
    uv = (np.array(link.uv) * (SIDE - 4) + 2 + (x, y)) / im.width
    out.append(g.prim(np.array(link.p) / 1000, np.array(link.n), uv, np.arange(len(link.p)), 0) | dict(extras=dict(link=True)))
    doc['meshes'][0]['primitives'] = out
    g.write(file, {k: v for k, v in doc.items() if k not in ('asset', 'scene', 'scenes', 'buffers', 'bufferViews', 'accessors')})
    print(file.name, len(link.p) // 3, 'link tris at', int(x), int(y))


if __name__ == '__main__':
    for k, m in LINKS.items(): write(k, m)
