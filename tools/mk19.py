"""Mk 19: open feed tray + receiver channel, feed mechanism, can hanger, painted sheet. In place, rerun after every regeneration
of the crew pack's `mk19`.

python3 tools/mk19.py"""
import json, struct
import numpy as np
from PIL import Image
from ak50 import rgb
from javelin_clu import Glb, M, P
from malib.facepaint import bake, fbm, patches
from malib.rounded import soft

PACK = P / 'ma_defaults_crew/assets/ma_crew'
# root frame, mm: muzzle -z, right +x
CAN = np.array([-262., 65, -54])
WORKS, LID = 'mk19 works', 'mk19 cover works'
# albedo, edge lift
FINISH = {k: (c, e) for k, c, e in [
    ('barrel', '#535355', .05), ('brake', '#48484a', .06), ('receiver', '#39393b', .08), ('cover', '#424244', .08),
    ('lips', '#4c4c4e', .07), ('fitting', '#4f4f51', .07), ('steel', '#676769', .06), ('bolt', '#78787a', .05),
    ('grip', '#1e1e20', .04), ('sight', '#2d2d2f', .07), ('inside', '#2f2f31', .05), ('tray', '#5b5b5d', .04), ('slide', '#7d7d7f', .06),
    ('lever', '#626264', .07), ('brass', '#7f6a3c', .06), ('spring', '#878789', .05), ('pit', '#101012', 0), ('hanger', '#454d33', .06)]}


def paint(key, p, n, wear, dirt):
    """Pack look: clean neutral metal, soft light edges, dark joints; variety = materials."""
    base, lift = FINISH[key]
    c = rgb(base) * (.95 + .1 * fbm(p, 40, 1))[:, None] * (.975 + .05 * fbm(p, 1.6, 7, 2))[:, None]
    c = c + (wear * wear * lift)[:, None]
    return c * (1 - .35 * dirt)[:, None]


def read(file):
    b = file.read_bytes()
    n = struct.unpack('<I', b[12:16])[0]
    doc, data = json.loads(b[20:20 + n]), b[28 + n:]

    def get(i):
        a = doc['accessors'][i]
        v, k = doc['bufferViews'][a['bufferView']], {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3}[a['type']]
        t = np.dtype({5123: '<u2', 5125: '<u4', 5126: '<f4'}[a['componentType']])
        at = v.get('byteOffset', 0) + a.get('byteOffset', 0)
        return np.ndarray((a['count'], k), t, data, at, (v.get('byteStride', k * t.itemsize), t.itemsize)).copy()
    return doc, get


def local(n):
    m = np.eye(4)
    if 'matrix' in n: return np.array(n['matrix']).reshape(4, 4).T
    x, y, z, w = np.array(n.get('rotation', (0, 0, 0, 1.))) / np.linalg.norm(n.get('rotation', (0, 0, 0, 1.)))
    m[:3, :3] = np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                          [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                          [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]]) * n.get('scale', (1, 1, 1))
    m[:3, 3] = n.get('translation', (0, 0, 0))
    return m


def drawn(doc):
    """Node -> world, tree order."""
    out, todo = {}, [(0, np.eye(4))]
    while todo:
        i, m = todo.pop()
        out[i] = m = m @ local(doc['nodes'][i])
        todo += [(c, m) for c in doc['nodes'][i].get('children', ())]
    return out


def soup(doc, get, node, world):
    t, q, prim = [], [], []
    for k, x in enumerate(doc['meshes'][doc['nodes'][node]['mesh']]['primitives']):
        i = get(x['indices']).reshape(-1, 3)
        t.append(get(x['attributes']['POSITION'])[i]), q.append(get(x['attributes']['NORMAL'])[i]), prim.append(np.full(len(i), k))
    t, q = np.concatenate(t).astype(float), np.concatenate(q).astype(float)
    return (t @ world[:3, :3].T + world[:3, 3]) * 1000, q @ world[:3, :3].T, np.concatenate(prim)


def islands(t):
    _, w = np.unique(np.round(t.reshape(-1, 3) * 50).astype(int), axis=0, return_inverse=True)
    w, g = w.reshape(-1, 3), np.arange(w.max() + 1)
    while True:
        low = g[w].min(1)
        h = g.copy()
        np.minimum.at(h, w.ravel(), np.repeat(low, 3))
        if (h == g).all(): return g[w[:, 0]]
        g = h


def key(name, lo, hi):
    c, d = (lo + hi) / 2, hi - lo
    if name == 'cover': return 'cover' if d[2] > 100 else 'steel'
    if name == 'rack': return 'grip' if d[0] > 60 else 'steel'
    if name in ('ma bolt body', 'ma port'): return 'bolt' if name == 'ma bolt body' else 'pit'
    if name == 'ma side handle': return 'grip' if d[1] > 25 and d[2] > 25 and d[1] < 40 else 'fitting'
    if c[2] < -390: return 'brake'
    if hi[2] < -60 and abs(c[0]) < 5 and d[2] > 150: return 'barrel'
    if d[1] > 100 and c[2] > 525: return 'grip'
    if hi[0] < -120 and d[1] > 50: return 'lips'
    if c[1] > 185 or c[2] > 380 and lo[1] > 175: return 'sight'
    if max(d) < 30: return 'steel' if max(d) < 14 else 'fitting'
    return 'receiver' if max(d) > 100 and d[1] > 20 else 'fitting'


def level(t, q, y0, y1):
    return (t[:, :, 1] > y0).all(1) & (t[:, :, 1] < y1).all(1) & (np.abs(q.mean(1)[:, 1]) > .9)


def opened(name, t, q):
    """Closed lids -> open tray, channel, hollow cover."""
    c = t.mean(1)
    if name == 'cover': return ~(level(t, q, 155, 159) | level(t, q, 175, 179))
    if name != 'receiver': return np.ones(len(t), bool)
    tray = level(t, q, 153, 156.3) & (c[:, 0] > -115) & (c[:, 0] < 62) & (c[:, 2] > -115) & (c[:, 2] < 10)
    hump = level(t, q, 180, 182) & (np.ptp(t[:, :, 2], 1) > 300)
    front = (np.abs(t[:, :, 2] - 10) < 1).all(1) & (np.ptp(t[:, :, 0], 1) > 60)
    return ~(tray | hump | front)


def screw(m, at, axis, r=4., c='steel'):
    m.turned([(c, [(-1, r), (r * .45, r), (r * .6, r * .75), (r * .6, 0)])], at, axis, 8)


def spring(m, at, axis, length, r, pitch=5.5):
    n = int(length / pitch)
    row = [(0, r - 2.4)]
    for k in range(n):
        z = k * pitch
        row += [(z + pitch * .3, r), (z + pitch * .6, r), (z + pitch * .95, r - 2.2)]
    m.turned([('spring', row)], at, axis, 8)


def works():
    m = M()
    # tray: floor with the drop to the chamber line, rims, round stop
    soft(m, [(-110, -126), (6, -126), (6, 57), (-110, 57)], 112.2, 114.3, 'tray', 1, 2, .3, floor='pit', depth=1.5,
         holes=[([(-64, -21), (3, -21), (3, 21), (-64, 21)], 5), ([(-100, -108), (-84, -108), (-84, -52), (-100, -52)], 7),
                ([(-26, -108), (-12, -108), (-12, -52), (-26, -52)], 6), ([(-100, 32), (-20, 32), (-20, 46), (-100, 46)], 6)])
    for z0, z1 in ((-115, -110), (5, 10)): soft(m, [(-127, 114), (60, 114), (60, 155), (-127, 155)] if z0 < 0 else
        [(-127, 112), (60, 112), (60, 155), (42, 155), (42, 128), (-42, 128), (-42, 155), (-127, 155)], z0, z1, 'receiver', 2, 1.2, .5)
    soft(m, [(-110, 26), (5, 26), (5, 56), (-110, 56)], 114, 124, 'fitting', 1, 3, 1)
    soft(m, [(-96, 30), (-60, 30), (-60, 52), (-96, 52)], 123, 146, 'lever', 1, 3, 1.5)
    soft(m, [(-40, 30), (-12, 30), (-12, 52), (-40, 52)], 123, 141, 'lever', 1, 3, 1.5)
    spring(m, (41, 134, -61), (0, 0, 1), 20, 6)
    for z in (-86, -70): screw(m, (41, 146, z), (0, 1, 0), 3.5)
    for z in (-26,): screw(m, (41, 141, z), (0, 1, 0), 4)
    for z in (-102, 0): screw(m, (41, 124, z), (0, 1, 0), 3)
    # link stripper: two fingers across the tray
    for z in (-74, -34): soft(m, [(-2, 118), (30, 118), (30, 130), (14, 130), (-2, 121)], z - 3, z + 3, 'steel', 2, 1, .6)
    # channel: rims, liners, rails, bulkhead
    for s in (-1, 1):
        box = lambda a, b, y0, y1, z0, z1, c, e=.6: soft(m, [(min(s * a, s * b), y0), (max(s * a, s * b), y0), (max(s * a, s * b), y1),
                                                             (min(s * a, s * b), y1)], z0, z1, c, 2, 1.2, e)
        box(34, 41, 172, 181, 10, 241, 'receiver')
        box(37, 40.6, 104, 173, 10.5, 240, 'inside')
        box(28, 38, 119, 127, 12, 236, 'slide')
        box(31, 38, 146, 152, 12, 236, 'lever')
        m.turned([('steel', [(0, 0), (0, 3.6), (196, 3.6), (196, 0)])], (s * 16, 118, 38), (0, 0, 1), 12)
        m.turned([('brass', [(0, 0), (0, 8), (1, 9), (7, 9), (8, 8), (8, 0)])], (s * 16, 118, 40), (0, 0, 1), 14)
        spring(m, (s * 16, 118, 48), (0, 0, 1), 180, 7.6, 9)
        for z in (60, 110, 160, 210): screw(m, (s * 33, 127, z), (0, 1, 0), 2.6)
    soft(m, [(-37, 100), (37, 100), (37, 158), (-37, 158)], 229, 240, 'receiver', 2, 3, 1.5)
    for x in (-24, 24): screw(m, (x, 146, 229), (0, 0, -1), 4.5)
    # vertical cam over the bolt, on its cross pin
    soft(m, [(128, 40), (150, 40), (150, 120), (142, 134), (132, 134), (128, 120), (118, 58), (118, 44)], -6, 6, 'lever', 0, 4, 1.2)
    m.turned([('steel', [(-36, 0), (-36, 5), (36, 5), (36, 0)])], (0, 139, 122), (1, 0, 0), 14)
    for s in (-1, 1): m.turned([('brass', [(0, 0), (0, 8), (5, 8), (5, 0)])], (s * 8 - 2.5, 139, 122), (1, 0, 0), 14)
    hanger(m)
    return m


def hanger(m):
    g = 'hanger'
    x0, x1 = CAN[0] + 136, CAN[0] + 141
    soft(m, [(50, -60), (98, -60), (98, 34), (84, 40), (50, 40)], -59, -53.5, g, 0, 6, 1, floor='pit', depth=3,
         holes=[([(62, -30), (86, -30), (86, 10), (62, 10)], 8)])
    for y, z in ((57, -52), (91, -52), (57, 30), (89, 26)): screw(m, (-59, y, z), (-1, 0, 0), 4.5)
    for z in (-50, 14): soft(m, [(-57, 54), (-57, 92), (-80, 92), (x0 + 2, 40), (x0 + 2, -40), (x1 + 8, -40)], z, z + 5, g, 2, 4, 1)
    soft(m, [(-105, -136.5), (45, -136.5), (45, 28.5), (-105, 28.5)], x0, x1, g, 0, 3, 1.2, floor='hanger', depth=4,
         holes=[([(-92, -114), (-92, -62), (-28, -114)], 5), ([(28, -62), (28, -114), (-20, -114), (-84, -62)], 5),
                ([(-92, 6), (-92, -46), (-28, 6)], 5), ([(28, -46), (28, 6), (-20, 6), (-84, -46)], 5)])
    for a, b in ((-135.5, -131.5), (23.5, 27.5)):
        soft(m, [(x0 - 92, -104), (x0 + 2.5, -104), (x0 + 2.5, 44), (x0 - 40, 44), (x0 - 92, 12)], a, b, g, 2, 7, 1, floor='hanger', depth=2.5,
             holes=[([(x0 - 82, -94), (x0 - 82, 2), (x0 - 12, -94)], 5), ([(x0 - 7, -84), (x0 - 7, 24), (x0 - 38, 24), (x0 - 72, 4)], 5)])
        for y in (-96, 35): screw(m, (x0 - 6, y, a if a < -50 else b), (0, 0, -1 if a < -50 else 1), 3.5)


def lid():
    """Under the cover, closed pose."""
    m = M()
    soft(m, [(-92, -116), (-12, -116), (-12, 50), (-92, 50)], 168, 173, 'inside', 1, 6, 1)
    for x in (-108, 42):
        for z in (-84, -20): screw(m, (x, 168, z), (0, -1, 0), 4)
    # slide on two rods, pawls between the rounds
    for z in (-80, -26): m.turned([('steel', [(0, 0), (0, 3.4), (146, 3.4), (146, 0)])], (-106, 164.6, z), (1, 0, 0), 12)
    soft(m, [(-86, -104), (-20, -104), (-20, -36), (-32, -22), (-74, -22), (-86, -36)], 160.5, 168, 'slide', 1, 4, 1)
    for x in (-99, -64):
        for z in (-70, -38):
            soft(m, [(x - 9, 162), (x + 5, 162), (x + 5, 154), (x + 1, 151), (x - 9, 158)], z - 7, z + 7, 'lever', 2, 1.4, .8)
        m.turned([('steel', [(-46, 0), (-46, 2.6), (14, 2.6), (14, 0)])], (x - 4, 160, -38), (0, 0, 1), 10)
    spring(m, (-20, 164.6, -80), (1, 0, 0), 38, 5.8)
    # secondary lever: slide -> primary
    bar(m, (-46, -53), (18, 22), 11, 162, 168, 'lever')
    m.turned([('brass', [(0, 0), (0, 9), (1, 10), (12, 10), (12, 0)])], (-46, 168, -53), (0, -1, 0), 16)
    m.turned([('steel', [(0, 0), (0, 5.5), (10, 5.5), (11, 4.5), (11, 0)])], (18, 170, 22), (0, -1, 0), 14)
    # primary lever along the channel, pivot + torsion spring, cam track
    bar(m, (18, 22), (-4, 150), 15, 167, 174, 'slide')
    bar(m, (-4, 150), (10, 214), 12, 167, 174, 'slide')
    m.turned([('steel', [(-14, 0), (-14, 8), (10, 8), (11, 7), (11, 0)])], (-4, 170, 150), (0, -1, 0), 16)
    spring(m, (-4, 166, 150), (0, -1, 0), 9, 13, pitch=3)
    m.turned([('brass', [(0, 0), (0, 6), (13, 6), (14, 5), (14, 0)])], (10, 168, 214), (0, -1, 0), 14)
    soft(m, [(60, 20), (196, 14), (196, 21), (60, 27)], 172, 180, 'fitting', 1, 2, .8)
    for z in (74, 180): screw(m, (22 if z < 100 else 18, 172, z), (0, -1, 0), 2.6)
    return m


def bar(m, a, b, w, y0, y1, c):
    """Round-ended bar in the xz plane."""
    a, b = np.array(a, float), np.array(b, float)
    d = (b - a) / np.linalg.norm(b - a) * w / 2
    n = np.array([-d[1], d[0]])
    soft(m, [(p[1], p[0]) for p in (a - d - n, b + d - n, b + d + n, a - d + n)], y0, y1, c, 1, w * .49, 1)


def quad(t, q, x0, x1, z0, z1, y):
    v = np.array([[x0, y, z0], [x0, y, z1], [x1, y, z1], [x1, y, z0]], float)
    return np.concatenate([t, v[[[0, 1, 2], [0, 2, 3]]]]), np.concatenate([q, np.tile([0, 1., 0], (2, 3, 1))])


def write(file, doc, parts, names, image, side):
    """parts: node -> (arrays, shading normals); one primitive per mesh."""
    world = drawn(doc)
    uvs, (sheet,) = bake([a for a, _ in parts.values()], side, [paint], 9.)
    sheet.resize((side // 2, side // 2), Image.LANCZOS).save(PACK / image)
    g, tris = Glb(), 0
    doc['meshes'] = []
    for (node, ((p, _, _, i, _), n)), uv in zip(parts.items(), uvs):
        back = np.linalg.inv(world[node])
        n = n @ back[:3, :3].T
        prim = g.prim(p / 1000 @ back[:3, :3].T + back[:3, 3], n / np.linalg.norm(n, axis=1)[:, None], uv, i, 0)
        doc['nodes'][node]['mesh'] = len(doc['meshes'])
        doc['meshes'].append(dict(name=names(node), primitives=[prim]))
        tris += len(i)
    doc['samplers'] = [dict(magFilter=9729, minFilter=9987)]
    g.write(file, {k: v for k, v in doc.items() if k not in ('asset', 'scene', 'scenes', 'buffers', 'bufferViews', 'accessors')})
    print(file.name, tris, 'tris')


def gun():
    file = PACK / 'models/mk19.glb'
    doc, get = read(file)
    nodes = doc['nodes']
    at = {n['name']: i for i, n in enumerate(nodes)}
    fresh = WORKS not in at
    for name, parent in ((WORKS, 'ca_mk19'), (LID, 'ma_feed_cover')):
        if fresh:
            nodes[at[parent]]['children'].append(len(nodes))
            at[name] = len(nodes)
            nodes.append(dict(name=name))
    for role in ('ma_mag_socket', 'ma_mag_drop', 'ma_belt_box_socket'): nodes[at[role]]['translation'] = (CAN / 1000).tolist()
    world = drawn(doc)
    for n in (n for i, n in enumerate(nodes) if i not in world): n.pop('mesh', None)
    parts = {}
    for i in sorted(world):
        name = nodes[i]['name']
        if name in (WORKS, LID):
            a = (works() if name == WORKS else lid()).arrays()
            parts[i] = a, a[1]
        elif 'mesh' in nodes[i]:
            t, q, _ = soup(doc, get, i, world[i])
            keep = opened(name, t, q)
            print(name, len(t), 'tris,', int((~keep).sum()), 'cut')
            t, q = t[keep], q[keep]
            if name == 'receiver':
                floor = np.abs(t[:, :, 1] - 119) < 1.2
                floor &= (t[:, :, 0] > -131) & (t[:, :, 2] < 11) & (t[:, :, 2] > -116)
                if fresh:
                    t[:, :, 1][floor] = 112.1
                    t, q = quad(t, q, -41, 41, 240, 485, 181)
            g = islands(t)
            c = np.empty(len(t), object)
            for k in np.unique(g):
                v = t[g == k].reshape(-1, 3)
                c[g == k] = key(name, v.min(0), v.max(0))
            parts[i] = patches(t, q, c)
    write(file, doc, parts, lambda i: nodes[i]['name'], 'textures/gun/mk19.png', 2048)


if __name__ == '__main__':
    gun()
