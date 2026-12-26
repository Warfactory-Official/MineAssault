"""AK-50 (.50 BMG), M82 magazine. Traced from a level side photo: px * MM, bore row 534 after SHEAR.
Finished rifle: youtube eC03LMaatGs (18, 98, 287, 606, 620 s). Prototype: gisbc8h1tAc (11, 36, 537, 666 s).

python3 tools/ak50.py"""
import numpy as np
from javelin_clu import Glb, M, P, look
from malib.facepaint import bake, fbm, ramp, scratches
from malib.rounded import soft
MM, SHEAR = 1.41, .021
REC, HG, STOCK, RUB, COV, TRIG, BLOCK, BLK, BRL, STEEL, CARR, WOOD = range(12)
Z = lambda x: (x - 548) * MM
Y = lambda x, y: (534 - y - SHEAR * (x - 550)) * MM


def bar(m, a, b, w, y0, y1, r, c, end=0.):
    soft(m, [(-w, y0), (w, y0), (w, y1), (-w, y1)], Z(a), Z(b), c, 2, r, end)


def side(m, pts, x0, x1, c, r=2., end=1., **k):
    """Photo outline, extruded across; +x = left."""
    soft(m, [(Y(x, y), Z(x)) for x, y in pts], x0, x1, c, 0, r, end, **k)


def slot(a, b, y0, y1):
    return [(y0, Z(a)), (y1, Z(a)), (y1, Z(b)), (y0, Z(b))], (y1 - y0) / 2 - .05


def ring(m, a, b, r, c, at=(0, 0), k=1.5, n=28):
    m.lathe([(c, [(a, 0), (a, r - k), (a + k * .3, r - k * .3), (a + k, r), (b - k, r), (b - k * .3, r - k * .3), (b, r - k), (b, 0)])], at=at, n=n)


def screw(m, x, y, w, r=4.6, c=STEEL):
    for s in (-1, 1):
        m.turned([(c, [(0, r), (.8, r), (1.7, r * .8), (2.2, r * .45), (2.3, 0)])], (s * w, Y(x, y), Z(x)), (s, 0, 0), 14)


def body():
    m = M()
    side(m, [(114, 504), (138, 504), (138, 622), (123, 622), (114, 570)], -20, 20, RUB, [14, 5, 5, 12, 60], 5)
    side(m, [(137, 505), (157, 505), (157, 622), (137, 622)], -22, 22, STOCK, 6, 5)
    side(m, [(150, 562), (176, 562), (176, 604), (218, 604), (223, 562), (253, 562), (246, 602), (256, 616), (247, 627), (214, 622), (150, 622)],
         -17, 17, STOCK, [5, 5, 9, 9, 5, 5, 14, 8, 8, 12, 5], 5)
    soft(m, [(-26, 20), (26, 20), (26, 45), (18, 57), (-18, 57), (-26, 45)], Z(154), Z(301), STOCK, 2, [2, 2, 9, 9, 9, 9], (1, 1.5))
    bar(m, 153, 350, 27, -42, 21, 5, REC, (1.5, 0))
    bar(m, 350, 411, 27, -42, 6, 5, REC)
    bar(m, 548, 622, 27, -42, 6, 5, REC, (0, 1))
    for s in (-1, 1):   # open magazine bay
        soft(m, [(s * 20, -42), (s * 27, -42), (s * 27, 6), (s * 20, 6)], Z(411), Z(548), REC, 2, [.4, 5, 5, .4], 0)
    m.box((-20, -42, Z(411)), (20, 6, Z(434)), BLK)
    soft(m, [(-23, 14), (23, 14), (24, 40), (16, 55.5), (-16, 55.5), (-24, 40)], Z(300), Z(411), COV, 2, [2, 2, 14, 12, 12, 14], (0, 1))
    m.box((20, 4, Z(345)), (26, 16, Z(548)), REC)
    soft(m, [(20, 13), (26, 13), (26, 44), (17, 57), (-21, 57), (-21, 51), (14, 51), (20, 42)], Z(405), Z(552), COV, 2, [1, 1, 12, 12, 3, 2, 8, 8], 1)
    bar(m, 325, 600, 15, 50, 57.5, 3, COV, 1)
    m.box((-19, 7, Z(345)), (20, 50, Z(352)), BLK)
    m.lathe([(STEEL, [(Z(352), 6), (Z(434), 6)])], at=(0, 38), n=12)
    for i in range(14):
        z = Z(411) + 2 + i * 2.2
        m.lathe([(CARR, [(z, 6), (z, 8), (z + 1.1, 8), (z + 1.1, 6)])], at=(0, 38), n=12)
    soft(m, [(-25, 12), (25, 12), (25, 38), (17, 55.5), (-17, 55.5), (-25, 38)], Z(548), Z(596), COV, 2, [2, 2, 12, 12, 12, 12], 1)
    side(m, [(553, 505), (592, 504), (592, 512), (560, 513)], -25.6, -20, COV, 3, 1)
    bar(m, 595, 625, 23, 6, 54, 7, HG, (1, 0))
    side(m, [(620, 490), (755, 488), (788, 520), (788, 548), (620, 551)], -26, 26, HG, [5, 6, 6, 5, 5], 4,
         holes=[slot(a, a + 22, 28, 34) for a in (643, 672, 701, 730)], floor=BLK)
    side(m, [(620, 544), (675, 544), (652, 563.5), (620, 563.5)], -28, 28, HG, [3, 3, 14, 4], 3)
    side(m, [(648, 520), (788, 516), (788, 548), (648, 551)], -30, 30, HG, [6, 5, 5, 6], 4,
         holes=[slot(a, a + 22, -6, 0) for a in (660, 687, 716, 745)] + [([(Y(778, 531) + 4 * np.cos(t), Z(778) + 4 * np.sin(t)) for t in np.arange(8) * np.pi / 4], 2)], floor=BLK, depth=3)
    m.box((-10.5, 56, Z(325)), (10.5, 60, Z(597)), COV)
    m.box((-10.5, 56, Z(597)), (10.5, 60, Z(752)), HG)
    m.box((-10.5, -RAIL + 4, Z(684)), (10.5, -25, Z(778)), HG)
    tooth = np.array([(-8, 59), (8, 59), (10.6, 61.5), (8, 64), (-8, 64), (-10.6, 61.5)])
    for a, b, flip in ((326, 750, False), (685, 777, True)):
        for i in range(int((Z(b) - Z(a)) / 10)):
            z = Z(a) + 10 * i
            m.prism(tooth * [1, -1] + [0, 64 - RAIL] if flip else tooth, z, z + 4.8, COV if z < Z(595) else HG)
    ring(m, Z(595), Z(840), 11.5, BRL, (0, 41))
    for x in (792, 806, 818):
        for y in (35.5, 46.5):
            for s in (-1, 1): m.turned([(BLK, [(0, 2.6), (.3, 2.6), (.3, 0)])], (s * 10.2, y, Z(x)), (s, 0, 0), 10)
    ring(m, Z(826), Z(862), 15.5, BLOCK, (0, 41), 2)
    m.lathe([(BLK, [(Z(862), 6), (Z(862) + .4, 6), (Z(862) + .4, 0)])], at=(0, 41), n=16)
    ring(m, Z(842), Z(872), 19, BLOCK, k=2)
    side(m, [(843, 500), (861, 500), (868, 524), (843, 524)], -10, 10, BLOCK, 3, 2)
    m.lathe([(BRL, [(Z(546), 0), (Z(546), 17), (Z(830), 16), (Z(845), 14.5), (Z(892), 14.5), (Z(900), 13), (Z(900), 0)]),
             (BRL, [(Z(973), 0), (Z(973), 15), (Z(975), 15), (Z(1004), 13.5)])], n=32)
    a = np.arange(10)[:, None] * np.pi / 5 + np.array([-.17, .17, .24, .388])
    rad = np.array([15.2, 15.2, 11.8, 11.8])
    soft(m, np.stack([rad * np.cos(a), rad * np.sin(a)], 2).reshape(-1, 2), Z(897), Z(974), BRL, 2, 1., 0)
    ring(m, Z(976), Z(992), 18, BLOCK)
    soft(m, [(-5, 14), (5, 14), (5, 23), (-5, 23)], Z(975), Z(986), BLOCK, 2, 2, 1)
    for s in (-1, 1):
        a, b = sorted((s * 20, s * 25))
        side(m, [(430, 560), (549, 560), (549, 575), (521, 589), (433, 603)], a, b, REC, [1, 1, 5, 10, 4], 1)
    side(m, [(541, 562), (549, 562), (549, 575), (541, 579)], -20, 20, REC)
    side(m, [(428, 563), (437, 563), (437, 603), (428, 603)], -20, 20, REC)
    side(m, [(318, 562), (398, 562), (396, 573), (320, 573)], -20, 20, REC, 2)
    side(m, [(326, 570), (369, 570), (369, 581), (327, 577)], -14, 14, BLK)
    side(m, [(327, 575), (370, 579), (364, 594), (350, 649), (317, 647), (333, 594)], -15, 15, WOOD, [6, 6, 24, 13, 13, 24], 6)
    side(m, [(366, 594), (430, 596), (430, 598.5), (366, 596.5)], -8, 8, REC, 1)
    side(m, [(366, 578), (369, 578), (369, 596.5), (366, 596.5)], -8, 8, REC, 1)
    side(m, [(428, 601), (434, 601), (428, 616), (424, 616)], -9, 9, BLK)
    for x, y in ((221, 562), (234, 555), (254, 554), (430, 557), (553, 557), (583, 540), (606, 539), (614, 555)): screw(m, x, y, 27)
    for s in (-1, 1):
        a, b = sorted((s * 26.5, s * 28.2))
        soft(m, [(-42, Z(345)), (-32, Z(345)), (-32, Z(400)), (-28, Z(403)), (-28, Z(411)), (-32, Z(414)), (-32, Z(421)), (-42, Z(421))], a, b, TRIG, 0, 1.5, .6)
    screw(m, 407, 562, 28.2, 4)
    m.turned([(BLK, [(0, 4), (.4, 4), (.4, 0)])], (27, -26, Z(395)), (1, 0, 0), 14)
    for x in range(206, 244, 7): side(m, [(x, 621), (x + 4, 621), (x + 4, 628.5), (x, 628.5)], -10, 10, STOCK, 1, .8)
    screw(m, 632, 554, 28)
    return m


def brake():
    m = M()
    ring(m, Z(1000), Z(1007), 17.5, BLOCK)
    for s in (-1, 1): soft(m, [(-25, s * 10.5), (25, s * 10.5), (25, s * 12.5), (18, s * 18), (-18, s * 18), (-25, s * 12.5)], Z(1004), Z(1056), COV, 2, [.8, .8, 3, 4, 4, 3], .7)
    for a, b in ((1004, 1009), (1020, 1023.5), (1035, 1038.5), (1051, 1056)): bar(m, a, b, 25, -12.6, 12.6, 2.5, COV, 1)
    m.lathe([(BLK, [(Z(1056), 7.5), (Z(1056) + .4, 7.5), (Z(1056) + .4, 0)])], n=16)
    return m


def carrier():
    m = M()
    side(m, [(431, 506), (548, 503), (548, 527), (431, 529)], -13, 18, CARR, 3, 1.5)
    side(m, [(431, 529), (431, 520), (440, 505), (452, 505), (446, 518), (482, 518), (496, 504), (548, 503), (548, 527)], -19, -12, CARR,
         [2, 6, 5, 4, 7, 10, 6, 3, 3], 1.5)
    m.box((-19.4, 26, Z(503)), (-18.8, 29, Z(531)), BLK)
    ring(m, Z(440), Z(544), 12, STEEL)
    ring(m, Z(540), Z(548) - 1, 14, STEEL)
    y, z = Y(543, 511), Z(548)
    soft(m, [(z - 15, -16), (z - 12, -31), (z, -59), (z + 10, -59), (z + 1, -31), (z - 1, -16)], y - 5, y + 5, CARR, 1, [2, 6, 4, 4, 12, 2], 2)
    return m


def trigger():
    m = M()
    side(m, [(377, 569), (384, 569), (386, 583), (393, 588), (389, 591), (381, 584)], -3.5, 3.5, STEEL, [1, 1, 8, 1.5, 1.5, 10], 1)
    return m


REAR, FRONT, LINE, RAIL = -285., 262., 101., 34.


def iron(z, front):
    m = M()
    soft(m, [(-13, 58), (13, 58), (13, 65), (9, 69), (-9, 69), (-13, 65)], z - 15, z + 15, RUB, 2, 2, 1)
    for s in (-1, 1): soft(m, [(66, z - 6), (108, z - 3), (108, z + 3), (66, z + 6)], min(s * 7, s * 11), max(s * 7, s * 11), RUB, 0, 2, 1)
    if front: m.box((-1, 68, z - 2), (1, LINE, z + 2), BLK)
    else:
        m.box((-7, 68, z - 3), (7, 92, z + 3), RUB)
        r = [((np.cos(a) * 5, np.sin(a) * 5), (np.cos(a) * 9, np.sin(a) * 9)) for a in np.linspace(0, 2 * np.pi, 13)]
        for (a, b), (c, d) in zip(r, r[1:]):
            m.hexa([(q[0], q[1] + LINE, k) for k in (z - 2, z + 2) for q in (a, b, d, c)], RUB)
    return m


G = lambda p: np.array(p, float) * [-1, 1, -1] / 1000
rgb = lambda c: np.array([int(c[i:i + 2], 16) for i in (1, 3, 5)]) / 255
SHEET, ALLOY, BARE, WOODEN, DARK, SOFT = range(6)
BLACK = {REC: (DARK, '#3a3c3f'), HG: (DARK, '#383a3e'), STOCK: (SOFT, '#36383b'), RUB: (SOFT, '#262729'), COV: (DARK, '#36383b'), TRIG: (DARK, '#404245'),
         BLOCK: (DARK, '#3c3e41'), BLK: (SOFT, '#0d0e0f'), BRL: (DARK, '#37393d'), STEEL: (BARE, '#5d5e60'), CARR: (DARK, '#303235'), WOOD: (WOODEN, '#4a2c24')}
PROTOTYPE = BLACK | {REC: (SHEET, '#77736c'), HG: (ALLOY, '#d6d5d1'), TRIG: (SHEET, '#837f77'), BLOCK: (BARE, '#4a4843'), BRL: (BARE, '#75736e'),
                     STEEL: (BARE, '#8b8a86')}
TEXTURES = {'textures/gun/ak50.png': BLACK, 'textures/gun/skins/ak50_prototype.png': PROTOTYPE}


def painter(finish):
    def paint(key, p, n, wear, dirt):
        kind, base = finish[key]
        mix = lambda a, b, t: a + (rgb(b) - a) * np.clip(t, 0, 1)[:, None]
        c = np.tile(rgb(base), (len(p), 1))
        wide, mid, grain = fbm(p, 60, 1), fbm(p, 14, 4), fbm(p, 1.5, 7, 2)
        draw = fbm(p, (1.3, 1.3, 90), 9, 2)
        edge = wear * ramp(fbm(p, 9, 12), .3, .6)
        if kind == SHEET:
            c = mix(c, '#4c4338', ramp(wide, .45, .72) * .75)
            c = mix(c, '#8d7a63', ramp(fbm(p, 32, 21), .56, .72) * .4)
            c = mix(c, '#a19c93', ramp(mid, .57, .72) * .6)
            c = mix(c, '#3a342d', ramp(fbm(p, 6, 23), .66, .76) * .5)
            c *= (.86 + .28 * draw)[:, None] * (.94 + .12 * grain)[:, None]
            c = mix(c, '#c9c5bb', scratches(p, 30) * .55)
            c = mix(c, '#c4c0b6', edge * .8)
            c = mix(c, '#29241f', dirt * .55)
        elif kind == ALLOY:
            c *= (.93 + .13 * draw)[:, None]
            c = mix(c, '#aeaca6', ramp(mid, .58, .75) * .35)
            c = mix(c, '#8b8780', scratches(p, 40, .008) * .5)
            c = mix(c, '#f3f2ee', edge * .7)
            c = mix(c, '#7d776d', dirt * .5)
        elif kind == WOODEN:
            swirl = fbm(p + 9 * fbm(p, 20, 51)[:, None], (16, 6, 16), 50)
            c = mix(mix(c, '#2c1a16', ramp(swirl, .5, .3) * .7), '#63382b', ramp(swirl, .52, .75) * .5)
            c *= (.9 + .2 * grain)[:, None]
            c = mix(c, '#8a5a45', edge * .5)
        elif kind == BARE:
            c = mix(c, '#454039', ramp(wide, .48, .7) * .6)
            c *= (.85 + .3 * draw)[:, None] * (.94 + .12 * grain)[:, None]
            c = mix(c, '#b9b6ae', edge * .7 + scratches(p, 60) * .3)
            c = mix(c, '#24211e', dirt * .5)
        elif kind == DARK:
            c = mix(c, '#5a5b5d', ramp(wide, .5, .75) * .35)
            c = mix(c, '#55504a', ramp(mid, .56, .76) * .22)
            c = mix(c, '#27282b', ramp(fbm(p, 24, 33), .55, .75) * .3)
            c *= (.9 + .2 * draw)[:, None] * (.92 + .16 * grain)[:, None]
            c = mix(c, '#7f8184', scratches(p, 70) * .4)
            c = mix(c, '#8b8c8d', wear * .16 + edge * .3)
            c = mix(c, '#131313', dirt * .45)
        else:
            c = mix(c, '#4d4e50', ramp(mid, .5, .75) * .3)
            c *= (.78 + .44 * grain)[:, None]
            c = mix(c, '#66676a', edge * .45 + scratches(p, 70) * .15)
            c = mix(c, '#0b0b0c', dirt * .4)
        return c
    return paint


def main():
    parts = [('ak50 body', body()), ('ma_muzzle_device', brake()), ('ak50 sight rear', iron(REAR, False)),
             ('ak50 sight front', iron(FRONT, True)), ('ak50 carrier', carrier()), ('ak50 trigger', trigger())]
    flat = [m.arrays() for _, m in parts]
    uvs, images = bake(flat, 1024, [painter(f) for f in TEXTURES.values()])
    model = look('ma_snipers', [('gun', .6, (next(iter(TEXTURES)), ['#000000']))])
    model['samplers'] = [dict(magFilter=9729, minFilter=9987)]
    for path, image in zip(TEXTURES, images): image.save(P / 'ma_defaults_snipers/assets/ma_snipers' / path)
    pivot = {'ak50 carrier': (0, 28, Z(495)), 'ak50 trigger': (0, Y(381, 571), Z(381))}
    g, meshes, nodes, tris = Glb(), [], [dict(name='ak50', children=[], extras=dict(mineassaultRole='root', mineassaultMotionTarget='weapon'))], 0
    for i, (name, m) in enumerate(parts):
        p, q, _, idx, _ = flat[i]
        meshes.append(dict(name=name, primitives=[g.prim(G(p) - G(pivot.get(name, (0, 0, 0))), q * [-1, 1, -1],
                      uvs[i], idx, 0)]))
        nodes.append(dict(name=name, mesh=i)); tris += len(idx)

    def role(name, at, interface=None, rotation=None, mesh=None, key=None, **extra):
        n = dict(name='ma_' + name, translation=np.round(G(at), 5).tolist(), extras=dict(mineassaultRole=key or name, **extra))
        if interface: n['extras']['mineassaultInterface'] = interface
        if rotation: n['rotation'] = rotation
        if mesh: n['children'] = [next(i for i, x in enumerate(nodes) if x['name'] == mesh)]
        nodes.append(n)
    mag = (0, -7, Z(488))
    role('muzzle', (0, 0, Z(1056)))
    role('mount_socket_barrel', (0, 0, Z(1003)), 'barrel', key='mount_socket')
    role('mag_socket', mag, mineassaultMagBase=[0, -.1816, .0451])
    role('mag_drop', mag)
    role('breech', (0, 0, Z(488) - 146))
    role('chamber_seat', (0, 0, 0))
    role('eject', (-28, 24, Z(478)))
    role('butt', (0, Y(116, 560), Z(116)))
    role('cheek', (0, 108, -470))
    role('grip_right', (-13, Y(384, 580) - 8, Z(384) - 12), rotation=[.02549, .73704, -.67487, .02314])
    role('grip_left', (7, -47, Z(600)), rotation=[-.18, .661, -.567, .456])
    role('charging_handle', pivot['ak50 carrier'], mesh='ak50 carrier')
    role('charging_grab', (-46, Y(543, 511), Z(548)))
    role('trigger', pivot['ak50 trigger'], mesh='ak50 trigger')
    role('sight_rear', (0, LINE, REAR))
    role('sight_front', (0, LINE, FRONT))
    role('rail_top_start', (0, 64, Z(327)), 'top', key='rail_start')
    role('rail_top_end', (0, 64, Z(750)), 'top', key='rail_end')
    role('rail_bottom_start', (0, -RAIL, Z(684)), 'bottom', [0, 0, 1, 0], key='rail_start')
    role('rail_bottom_end', (0, -RAIL, Z(778)), 'bottom', [0, 0, 1, 0], key='rail_end')
    for s in ('right', 'left'): nodes.append(dict(name=f'mineassault_hand_{s}_target', extras=dict(mineassaultMotionTarget='hand_' + s)))
    owned = {c for n in nodes for c in n.get('children', [])}
    nodes[0]['children'] = [i for i in range(1, len(nodes)) if i not in owned]
    g.write(P / 'ma_defaults_snipers/assets/ma_snipers/models/ak50.glb',
            dict(nodes=nodes, meshes=meshes, **model))
    print(tris, 'tris')


if __name__ == '__main__':
    main()
