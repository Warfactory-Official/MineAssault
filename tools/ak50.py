"""AK-50 (.50 BMG, final version), M82 magazine. Traced from a level side photo: px * MM, bore row 534 after SHEAR.

python3 tools/ak50.py"""
import numpy as np
from javelin_clu import Glb, M, P, look
MM, SHEAR = 1.41, .021
REC, HG, STOCK, RUB = '#303236', '#2a2c2f', '#33353a', '#1a1b1c'
BLK, BRL, STEEL, CARR, WOOD = '#111213', '#25272a', '#777a7e', '#4b4e52', '#4d3026'
Z = lambda x: (x - 548) * MM
Y = lambda x, y: (534 - y - SHEAR * (x - 550)) * MM


def chamfered(w, y0, y1, k):
    return [(-w + k, y0), (w - k, y0), (w, y0 + k), (w, y1 - k), (w - k, y1), (-w + k, y1), (-w, y1 - k), (-w, y0 + k)]


def bar(m, a, b, w, y0, y1, k, c, cut=0.):
    m.prism(chamfered(w, y0, y1, k), Z(a), Z(b), c, cut=cut)


def side(m, pts, x0, x1, c, cut=0.):
    """Convex photo outline, extruded across; +x = left."""
    m.prism([(Y(x, y), Z(x)) for x, y in pts], x0, x1, c, ax=0, cut=cut)


def both(m, a, b, y0, y1, x, c, t=.4):
    for s in (-1, 1):
        m.box((min(s * x, s * (x + t)), y0, Z(a)), (max(s * x, s * (x + t)), y1, Z(b)), c)


def screw(m, x, y, w, r=4.6, c=STEEL):
    for s in (-1, 1):
        m.turned([(c, [(0, r), (1.2, r), (2, r - 1.2), (2, 0)])], (s * w, Y(x, y), Z(x)), (s, 0, 0), 10)


def body():
    m = M()
    side(m, [(115, 518), (127, 506), (137, 505), (137, 560), (121, 560), (115, 528)], -19, 19, RUB, 4)
    side(m, [(121, 556), (137, 556), (137, 622), (130, 620), (122, 610)], -19, 19, RUB, 4)
    side(m, [(136, 505), (154, 505), (154, 622), (136, 622)], -21, 21, STOCK, 3)
    side(m, [(153, 566), (174, 566), (174, 622), (153, 622)], -17, 17, STOCK, 3)
    side(m, [(172, 604), (245, 604), (252, 618), (247, 625), (212, 622), (172, 622)], -17, 17, STOCK, 3)
    side(m, [(222, 566), (251, 566), (245, 606), (212, 606), (220, 596)], -17, 17, STOCK, 3)
    bar(m, 153, 350, 27, -42, 21, 5, REC)
    bar(m, 153, 300, 26, 21, 56, 8, STOCK, 1.5)
    bar(m, 300, 411, 24, 23, 55, 13, REC)
    bar(m, 350, 411, 27, -42, 6, 4, REC)
    m.box((-25, 12, Z(350)), (-20, 24, Z(411)), REC)
    for s in (-1, 1):   # open magazine bay
        m.prism([(s * 20, -42), (s * 24, -42), (s * 27, -38), (s * 27, 3), (s * 24, 6), (s * 20, 6)], Z(411), Z(548), REC)
    m.box((-20, -42, Z(411)), (20, 6, Z(434)), BLK)
    m.box((20, 5, Z(345)), (27, 52, Z(548)), REC)
    bar(m, 325, 600, 21, 50, 57, 3, REC)
    m.box((-19, 7, Z(345)), (20, 50, Z(352)), BLK)
    m.lathe([(STEEL, [(Z(352), 6), (Z(434), 6)])], at=(0, 38), n=10)
    for i in range(14):
        z = Z(411) + 2 + i * 2.2
        m.lathe([(CARR, [(z, 6), (z, 8), (z + 1.1, 8), (z + 1.1, 6)])], at=(0, 38), n=10)
    bar(m, 548, 622, 27, -42, 6, 4, REC)
    bar(m, 548, 595, 24, 14, 55, 12, REC, 1)
    both(m, 549, 594, 30, 33, 24, BLK, .3)
    bar(m, 595, 622, 22, 6, 54, 5, HG)
    side(m, [(622, 490), (755, 488), (785, 519), (785, 548), (622, 551)], -26, 26, HG, 4)
    side(m, [(622, 549), (669, 549), (650, 563), (622, 563)], -27, 27, HG, 3)
    side(m, [(652, 520), (785, 516), (785, 548), (652, 551)], -30, 30, HG, 3)
    for a in (643, 672, 701, 730):
        both(m, a, a + 22, 28, 34, 26, BLK)
        if a > 643: both(m, a + 15, a + 37, -6, 0, 30, BLK)
    for a in (701, 730): m.box((-4, -30, Z(a)), (4, -25, Z(a + 22)), BLK)
    screw(m, 776, 531, 30, 4.6, BLK)
    m.box((-10.5, 56, Z(325)), (10.5, 60, Z(752)), REC)
    for i in range(int((Z(750) - Z(326)) / 10)):
        z = Z(326) + 10 * i
        m.prism([(-8, 59), (8, 59), (10.6, 61.5), (8, 64), (-8, 64), (-10.6, 61.5)], z, z + 4.8, REC)
    m.lathe([(BRL, [(Z(595), 11.5), (Z(826), 11.5)])], at=(0, 41), n=20)
    for x in (792, 806, 818):
        for y in (35.5, 46.5): m.box((-11.2, y - 2.2, Z(x) - 2.4), (11.2, y + 2.2, Z(x) + 2.4), BLK)
    bar(m, 825, 859, 15, 26, 57, 6, BRL, 1.5)
    m.lathe([(BLK, [(Z(859), 6), (Z(859) + .4, 6), (Z(859) + .4, 0)])], at=(0, 41), n=12)
    bar(m, 845, 870, 17, -17, 28, 6, BRL, 1.5)
    m.lathe([(BRL, [(Z(546), 0), (Z(546), 17), (Z(830), 16), (Z(845), 14.5), (Z(900), 14.5), (Z(900), 12.4)]),
             (BLK, [(Z(900), 12.4), (Z(973), 12.4)]), (BRL, [(Z(973), 12.4), (Z(973), 17), (Z(992), 17), (Z(992), 12.5), (Z(1004), 12.5)])], n=28)
    m.fins(10, [(11, Z(899)), (15.2, Z(899)), (15.2, Z(974)), (11, Z(974))], 5.2, BRL)
    m.box((-4, 15, Z(973)), (4, 23, Z(984)), BRL)
    for s in (-1, 1):
        a, b = sorted((s * 20, s * 25))
        side(m, [(430, 563), (549, 562), (549, 575), (521, 589), (433, 603)], a, b, REC, 1)
    side(m, [(541, 562), (549, 562), (549, 575), (541, 579)], -20, 20, REC)
    side(m, [(428, 563), (437, 563), (437, 603), (428, 603)], -20, 20, REC)
    side(m, [(318, 566), (398, 565), (396, 573), (320, 573)], -20, 20, REC, 1)
    side(m, [(326, 572), (369, 572), (369, 581), (327, 577)], -14, 14, BLK, 2)
    side(m, [(327, 576), (369, 580), (364, 592), (333, 592)], -15, 15, WOOD, 4)
    side(m, [(332, 590), (365, 590), (352, 640), (346, 648), (326, 647), (320, 638)], -15, 15, WOOD, 5)
    side(m, [(366, 594), (430, 596), (430, 598.5), (366, 596.5)], -8, 8, REC)
    side(m, [(366, 580), (369, 580), (369, 596), (366, 596)], -8, 8, REC)
    side(m, [(428, 601), (434, 601), (428, 616), (424, 616)], -9, 9, BLK, 1)
    for x, y in ((221, 562), (234, 555), (254, 554), (430, 557), (553, 557), (583, 540), (606, 539), (614, 555)): screw(m, x, y, 27)
    screw(m, 407, 562, 27, 3)
    screw(m, 632, 554, 27)
    return m


def brake():
    m = M()
    for s in (-1, 1): m.box((-25, min(s * 11.5, s * 17), Z(1003)), (25, max(s * 11.5, s * 17), Z(1056)), BRL)
    for a, b in ((1003, 1008), (1020, 1023), (1035, 1038), (1051, 1056)): m.box((-25, -12, Z(a)), (25, 12, Z(b)), BRL)
    m.lathe([(BLK, [(Z(1056), 7.5), (Z(1056) + .4, 7.5), (Z(1056) + .4, 0)])], n=14)
    return m


def carrier():
    m = M()
    side(m, [(431, 506), (548, 503), (548, 527), (431, 529)], -13, 18, CARR)
    side(m, [(495, 504), (548, 503), (548, 527), (495, 528)], -19, -13, CARR, 1)
    side(m, [(432, 522), (495, 521), (495, 528), (432, 530)], -19, -13, CARR)
    side(m, [(483, 521.5), (495, 510), (495, 521.5)], -19, -13, CARR)
    side(m, [(431, 521), (440, 506), (445, 506), (438, 523), (431, 529)], -19, -13, STEEL)
    m.box((-19.4, 26, Z(497)), (-18.8, 29, Z(531)), BLK)
    m.lathe([(STEEL, [(Z(440), 0), (Z(440), 12), (Z(543), 12), (Z(543), 14), (Z(548) - 1, 14), (Z(548) - 1, 0)])], n=18)
    m.turned([(CARR, [(0, 6), (28, 5), (28, 8), (31, 9), (43, 9), (46, 7), (46, 0)])], (-18, Y(543, 511), Z(543)), (-1, 0, 0), 14)
    return m


def trigger():
    m = M()
    side(m, [(378, 571), (384, 571), (386, 583), (381, 584)], -3.5, 3.5, STEEL)
    side(m, [(381, 583), (386, 583), (392, 588), (389, 590)], -3.5, 3.5, STEEL)
    return m


REAR, FRONT, LINE = -285., 262., 101.


def iron(z, front):
    m = M()
    m.prism([(-13, 58), (13, 58), (13, 65), (9, 69), (-9, 69), (-13, 65)], z - 15, z + 15, RUB)
    for s in (-1, 1): m.box((min(s * 7, s * 11), 68, z - 4), (max(s * 7, s * 11), 108, z + 4), RUB)
    if front: m.box((-1, 68, z - 2), (1, LINE, z + 2), BLK)
    else:
        m.box((-7, 68, z - 3), (7, 92, z + 3), RUB)
        r = [((np.cos(a) * 5, np.sin(a) * 5), (np.cos(a) * 9, np.sin(a) * 9)) for a in np.linspace(0, 2 * np.pi, 13)]
        for (a, b), (c, d) in zip(r, r[1:]):
            m.hexa([(q[0], q[1] + LINE, k) for k in (z - 2, z + 2) for q in (a, b, d, c)], RUB)
    return m


G = lambda p: np.array(p, float) * [-1, 1, -1] / 1000


def main():
    parts = [('ak50 body', body()), ('ma_muzzle_device', brake()), ('ak50 sight rear', iron(REAR, False)),
             ('ak50 sight front', iron(FRONT, True)), ('ak50 carrier', carrier()), ('ak50 trigger', trigger())]
    cs = list(dict.fromkeys(c for _, m in parts for c in m.C))
    pivot = {'ak50 carrier': (0, 28, Z(495)), 'ak50 trigger': (0, Y(381, 571), Z(381))}
    g, meshes, nodes, tris = Glb(), [], [dict(name='ak50', children=[], extras=dict(mineassaultRole='root', mineassaultMotionTarget='weapon'))], 0
    for i, (name, m) in enumerate(parts):
        p, q, c, idx, own = m.arrays()
        meshes.append(dict(name=name, primitives=[g.prim(G(p) - G(pivot.get(name, (0, 0, 0))), q * [-1, 1, -1],
                      [((cs.index(own[k]) + .5) / len(cs), .5) for k in c], idx, 0)]))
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
    role('charging_grab', (-56, Y(543, 511), Z(543)))
    role('trigger', pivot['ak50 trigger'], mesh='ak50 trigger')
    role('sight_rear', (0, LINE, REAR))
    role('sight_front', (0, LINE, FRONT))
    role('rail_top_start', (0, 64, Z(327)), 'top', key='rail_start')
    role('rail_top_end', (0, 64, Z(750)), 'top', key='rail_end')
    for s in ('right', 'left'): nodes.append(dict(name=f'mineassault_hand_{s}_target', extras=dict(mineassaultMotionTarget='hand_' + s)))
    owned = {c for n in nodes for c in n.get('children', [])}
    nodes[0]['children'] = [i for i in range(1, len(nodes)) if i not in owned]
    g.write(P / 'ma_defaults_snipers/assets/ma_snipers/models/ak50.glb',
            dict(nodes=nodes, meshes=meshes, **look('ma_snipers', [('gun', .6, ('textures/gun/ak50.png', cs))])))
    print(tris, 'tris')


if __name__ == '__main__':
    main()
