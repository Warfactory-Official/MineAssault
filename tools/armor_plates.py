"""Armour plate meshes, sheets and item models of content/packs/ma_defaults_plates; run without arguments."""
import json, math
from pathlib import Path
import numpy as np
from PIL import Image

OUT = Path(__file__).resolve().parent.parent / "content/packs/ma_defaults_plates/assets/ma_plates"
W, H = 26, 32                       # texels of a face
FRONT, BACK, EDGE = (1, 1), (29, 1), 36
SHAPES = {                          # width, height, corner, size of it, curve across, curve down, thickness, bevel
    'panel_thin':  (.60, .76, 'round', .10, .060, .000, .030, .008),
    'panel':       (.62, .80, 'round', .10, .060, .000, .055, .012),
    'steel':       (.60, .78, 'cut', .15, .085, .000, .035, .006),
    'steel_heavy': (.62, .80, 'cut', .15, .085, .000, .075, .014),
    'composite':   (.62, .80, 'cut', .16, .090, .020, .095, .022),
    'ceramic':     (.62, .80, 'cut', .16, .095, .035, .115, .026),
}

def mesh(name):
    w, h, corner, c, bx, by, t, bev = SHAPES[name]
    hw, hh = w / 2, h / 2
    if corner == 'cut':
        edge = [0, .055, .11, c]
        top = lambda x: hh - max(0, abs(x) - (hw - c)) * 1.15
        bot = lambda x: -hh + max(0, abs(x) - (hw - .055))
    else:
        edge = [c * (1 - math.cos(a * math.pi / 8)) for a in range(5)]
        arc = lambda x: c - math.sqrt(max(0, c * c - max(0, abs(x) - (hw - c)) ** 2))
        top, bot = (lambda x: hh - arc(x)), (lambda x: -hh + arc(x))
    xs = [-hw + e for e in edge] + [(-.5 + i / 4) * 2 * (hw - edge[-1]) * .999 for i in range(1, 4)] + [hw - e for e in reversed(edge)]
    rows = 6 if by else 1
    grid = [[(x, bot(x) + (top(x) - bot(x)) * r / rows) for x in xs] for r in range(rows + 1)]
    z = lambda x, y: -bx * (x / hw) ** 2 - by * (y / hh) ** 2
    inset = lambda p: (p[0] * (1 - bev / hw), p[1] * (1 - bev / hh))
    faces = []                      # [(xyz, uv)] * 4
    uv = lambda p, o: (o[0] + W * (p[0] / w + .5), o[1] + H * (.5 - p[1] / h))
    buv = lambda p: (BACK[0] + W * (.5 - p[0] / w), BACK[1] + H * (.5 - p[1] / h))
    f = lambda p, d: (p[0], p[1], z(*p) + d)
    for r in range(rows):
        for i in range(len(xs) - 1):
            q = [grid[r][i], grid[r][i + 1], grid[r + 1][i + 1], grid[r + 1][i]]
            faces.append([(f(inset(p), 0), uv(inset(p), FRONT)) for p in q])
            faces.append([(f(p, -t), buv(p)) for p in reversed(q)])
    ring = grid[0] + [row[-1] for row in grid[1:-1]] + grid[-1][::-1] + [row[0] for row in grid[1:-1]][::-1]
    run = 0
    for a, b in zip(ring, ring[1:] + ring[:1]):
        if a == b: continue
        faces.append([(f(a, -bev), uv(a, FRONT)), (f(b, -bev), uv(b, FRONT)), (f(inset(b), 0), uv(inset(b), FRONT)), (f(inset(a), 0), uv(inset(a), FRONT))])
        step = math.dist(a, b) * W / w
        if run + step > 62: run = 0
        u0, u1 = 1 + run, 1 + run + step; run += step
        faces.append([(f(a, -t), (u0, EDGE + 8)), (f(b, -t), (u1, EDGE + 8)), (f(b, -bev), (u1, EDGE)), (f(a, -bev), (u0, EDGE))])
    v, vt, vn, out = [], [], [], []
    mid = t / 2 + bx / 3
    for q in faces:
        P = [np.array(p) for p, _ in q]; n = np.cross(P[1] - P[0], P[2] - P[0]) + np.cross(P[2] - P[0], P[3] - P[0])
        if np.linalg.norm(n) < 1e-9: continue
        n /= np.linalg.norm(n); vn.append(n); idx = []
        for p, (a, b) in q:
            v.append((p[0] + .5, p[1] + .5, p[2] + .5 + mid)); vt.append((a / 64, b / 64)); idx.append(f'{len(v)}/{len(vt)}/{len(vn)}')
        out.append('f ' + ' '.join(idx))
    text = ['mtllib plate.mtl', 'o plate'] + ['v %.5f %.5f %.5f' % p for p in v] + ['vt %.5f %.5f' % p for p in vt] + ['vn %.4f %.4f %.4f' % tuple(n) for n in vn] + ['usemtl plate'] + out
    return '\n'.join(text) + '\n', len(out)

FONT = {'H': '101101111101101', 'G': '011100101101011', 'R': '110101110101101', 'F': '111100110100100',
        '1': '010110010010111', '2': '110001010100111', '3': '110001010001110'}
hexc = lambda s: np.array([int(s[i:i + 2], 16) for i in (0, 2, 4)], float)

def sheet(grade, kind, ramp, ink):
    """ramp: dark, mid, light, highlight"""
    dark, mid, light, high = map(hexc, ramp); ink = hexc(ink)
    img = np.zeros((64, 64, 3)); img[:] = mid
    y, x = np.mgrid[0:H, 0:W]
    def face(front):
        a = np.zeros((H, W, 3)); a[:] = mid
        if kind == 'weave':
            a[(x // 2 + y // 2) % 2 == 0] = light
            a[((x - y) % 12 == 0) | ((x + y) % 12 == 0)] = dark          # quilting
        elif kind == 'fibre':
            a[(y // 4) % 2 == 0] = light
        elif kind == 'steel':
            a[y < 12] = light; a[(x + y >= 20) & (x + y < 23)] = high     # one sheen band
        elif kind == 'coated':
            a[(x % 4 == 1) & (y % 4 == 1)] = light                      # sprayed liner grain, regular
        elif kind == 'cover':
            a[y < 7] = light; a[y == 7] = dark                          # wrapped composite, seam
        elif kind == 'tiles' and front:
            a[:] = dark
            for r in range(-1, 6):
                for i in range(-1, 5):
                    for k, w in enumerate((1, 3, 5, 7, 7, 7, 5, 3, 1)):  # + next row's 1, 3, 5 => joint always one texel
                        py, px = r * 6 + k + 1, i * 8 + (r % 2) * 4 + 4 - w // 2
                        if 0 <= py < H: a[py, max(0, px):max(0, px + w)] = light if k < 4 else mid
        elif kind == 'tiles':
            a[:] = dark * 1.15; a[(x // 2 + y // 2) % 2 == 0] = dark * 1.35
        b = (x == 0) | (x == W - 1) | (y == 0) | (y == H - 1)
        a[b] = high if kind in ('steel', 'tiles') and front else dark
        return a
    def text(a, s, px, py, col):
        for i, ch in enumerate(s):
            for k, bit in enumerate(FONT[ch]):
                if bit == '1': a[py + k // 3, px + i * 4 + k % 3] = col
    fr, bk = face(True), face(False)
    label = hexc('E6E2D3')
    plate = kind in ('weave', 'fibre', 'cover', 'tiles')
    if plate:                                                          # sewn / printed label behind the grade
        fr[19:28, 6:20] = label; fr[27, 6:20] = label * .78
        text(fr, grade, 7 + 1, 21, hexc('2A2A2A'))
    else:
        text(fr, grade, 8, 20, ink)
    tier = int(grade[2]); x0 = 13 - (tier * 4 - 1) // 2
    if kind == 'tiles': fr[14:18, x0 - 1:x0 + tier * 4] = dark
    for i in range(tier): fr[15:17, x0 + i * 4:x0 + 3 + i * 4] = label if kind == 'tiles' else ink
    bk[13:20, 7:19] = label; bk[19, 7:19] = label * .78
    for r, n in ((14, 8), (16, 10), (18, 6)): bk[r, 8:8 + n] = hexc('6B675C')
    img[FRONT[1]:FRONT[1] + H, FRONT[0]:FRONT[0] + W] = fr; img[BACK[1]:BACK[1] + H, BACK[0]:BACK[0] + W] = bk
    for (ox, oy), a in ((FRONT, fr), (BACK, bk)):                     # one texel of bleed
        img[oy - 1, ox:ox + W] = a[0]; img[oy + H, ox:ox + W] = a[-1]; img[oy:oy + H, ox - 1] = a[:, 0]; img[oy:oy + H, ox + W] = a[:, -1]
    e = img[EDGE - 1:EDGE + 9]; e[:] = mid
    if kind in ('fibre', 'cover', 'weave'): e[::2] = dark                # laminate
    elif kind == 'tiles': e[:4] = mid; e[4:] = dark
    else: e[:2] = light; e[-2:] = dark
    return Image.fromarray(np.clip(img, 0, 255).astype('uint8'))

ARAMID, PE, TEAL = ('8A6A14', 'C9A42E', 'DDBB4A', 'F0D77A'), ('9AA0A3', 'CDD3D5', 'E2E7E8', 'FFFFFF'), ('234F4B', '4C8580', '6BA39D', '93C4BE')
STEEL, COAT = ('3A3D42', '6C7077', '858A92', 'B4BAC2'), ('16181C', '33363C', '454950', '5E636B')
PLATES = {
    'hg1_aramid': ('panel_thin', 'weave', ARAMID, '5A430A'), 'hg1_pe': ('panel_thin', 'fibre', PE, '5A6064'), 'hg1_hybrid': ('panel_thin', 'cover', TEAL, 'E6E2D3'),
    'hg2_aramid': ('panel', 'weave', ARAMID, '5A430A'), 'hg2_pe': ('panel', 'fibre', PE, '5A6064'), 'hg2_steel': ('steel', 'steel', STEEL, '24262A'),
    'rf1_steel': ('steel', 'steel', STEEL, '24262A'), 'rf1_steel_heavy': ('steel_heavy', 'coated', COAT, 'D8D2BC'), 'rf1_pe': ('composite', 'fibre', PE, '5A6064'),
    'rf2_pe': ('composite', 'fibre', PE, '5A6064'), 'rf2_hybrid': ('composite', 'cover', TEAL, 'E6E2D3'), 'rf2_steel_heavy': ('steel_heavy', 'coated', COAT, 'D8D2BC'),
    'rf3_alumina': ('ceramic', 'tiles', ('8C7A58', 'CDB88F', 'E3D2AE', 'F4E8CC'), '5A4A2A'), 'rf3_sic': ('ceramic', 'tiles', ('23272F', '474E5C', '5F6878', '80899A'), 'D8D2BC'),
    'rf3_b4c': ('ceramic', 'tiles', ('0E0E10', '26262A', '38383E', '55555E'), 'D8D2BC'),
}
DISPLAY = {
    'gui': {'rotation': [12, -28, 0], 'translation': [0, 0, 0], 'scale': [1.22, 1.22, 1.22]},
    'ground': {'rotation': [0, 0, 0], 'translation': [0, 2, 0], 'scale': [.5, .5, .5]},
    'fixed': {'rotation': [0, 180, 0], 'translation': [0, 0, 0], 'scale': [1, 1, 1]},
    'thirdperson_righthand': {'rotation': [75, 0, 0], 'translation': [0, 3, 2], 'scale': [.5, .5, .5]},
    'firstperson_righthand': {'rotation': [0, -25, 5], 'translation': [1, 4, 0], 'scale': [.35, .35, .35]},
}
if __name__ == '__main__':
    for d in ('models/item', 'textures/item'): (OUT / d).mkdir(parents=True, exist_ok=True)
    (OUT / 'models/item/plate.mtl').write_text('newmtl plate\nmap_Kd #plate\n')
    for s in SHAPES:
        text, n = mesh(s); (OUT / f'models/item/{s}.obj').write_text(text); print(s, n, 'quads')
        (OUT / f'models/item/{s}.json').write_text(json.dumps({'loader': 'neoforge:obj', 'model': f'ma_plates:models/item/{s}.obj', 'flip_v': False, 'shade_quads': True,
            'automatic_culling': False, 'gui_light': 'side', 'textures': {'particle': '#plate'}, 'display': DISPLAY}, indent=2) + '\n')
    for name, (shape, kind, ramp, ink) in PLATES.items():
        sheet(name[:3].upper(), kind, ramp, ink).save(OUT / f'textures/item/{name}.png', optimize=True)
        (OUT / f'models/item/{name}.json').write_text(json.dumps({'parent': f'ma_plates:item/{shape}', 'textures': {'plate': f'ma_plates:item/{name}'}}, indent=2) + '\n')
