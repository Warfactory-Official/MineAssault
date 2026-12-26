"""Extrusions with rounded corners, rounded ends and smooth normals, for `javelin_clu.M`."""
import numpy as np


def outline(pts, radii, end=0.):
    """Counter-clockwise points + normals; concave corners become fillets."""
    p = np.array(pts, float)
    r = np.broadcast_to(np.array(radii, float), len(p))
    if np.sum(p[:, 0] * np.roll(p[:, 1], -1) - np.roll(p[:, 0], -1) * p[:, 1]) < 0: p, r = p[::-1], r[::-1]
    at, normal = [], []
    for i in range(len(p)):
        a, b = p[i] - p[i - 1], p[(i + 1) % len(p)] - p[i]
        la, lb = np.linalg.norm(a), np.linalg.norm(b)
        a, b = a / la, b / lb
        turn = np.arctan2(a[0] * b[1] - a[1] * b[0], a @ b)
        t = np.tan(abs(turn) / 2)
        k = min(r[i], .49 * min(la, lb) / max(t, 1e-6))
        assert turn < 0 or k >= end - 1e-6, f'corner {tuple(p[i])}: radius {k:.2f} < end rounding {end}'
        n = np.array([a[1], -a[0]])
        s = np.sign(turn)
        centre = p[i] - a * k * t - s * n * k
        steps = max(1, int(np.ceil(abs(turn) / (np.pi / 2) * (2 if k < 3 else 4 if k < 9 else 6) - 1e-6)))
        for w in np.linspace(0, turn, steps + 1):
            m = np.array([n[0] * np.cos(w) - n[1] * np.sin(w), n[0] * np.sin(w) + n[1] * np.cos(w)])
            at.append(centre + s * m * k), normal.append(m)
    return np.array(at), np.array(normal)


def ears(p, loop):
    """Triangles over the indices in `loop`, counter-clockwise, bridges may repeat an index."""
    loop, out = list(loop), []
    cross = lambda a, b, c: (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
    while len(loop) > 3:
        best = None
        for i in range(len(loop)):
            a, b, c = loop[i - 1], loop[i], loop[(i + 1) % len(loop)]
            area = cross(p[a], p[b], p[c])
            if area < -1e-9: continue
            if any(np.abs(p[k] - p[[a, b, c]]).max(1).min() > 1e-6 and cross(p[a], p[b], p[k]) >= 0 and cross(p[b], p[c], p[k]) >= 0
                   and cross(p[c], p[a], p[k]) >= 0 for k in loop): continue
            score = area / (1e-9 + np.sum((p[a] - p[c]) ** 2))
            if best is None or score > best[0]: best = score, i
        assert best, 'outline crosses itself'
        i = best[1]
        out.append((loop[i - 1], loop[i], loop[(i + 1) % len(loop)]))
        loop.pop(i)
    return out + [tuple(loop)]


def soft(m, pts, a, b, c, ax=0, r=3., end=1., holes=(), depth=4., floor=None):
    """Outline extruded from a to b along `ax` (`M.prism` axes); `end`: rounding per end; holes: (points, radius)."""
    p, n = outline(pts, r, np.max(end))
    roll = {2: 0, 0: 1, 1: 2}[ax]
    turn = lambda xy, z: np.roll(np.c_[xy, np.broadcast_to(z, len(xy))], roll, 1)

    def strip(pa, za, na, wa, pb, zb, nb, wb):
        k, j = len(m.P), np.r_[np.arange(len(pa)), 0]
        q = np.stack([turn(na, wa)[j], turn(nb, wb)[j]], 1)
        m.P += map(tuple, np.stack([turn(pa, za)[j], turn(pb, zb)[j]], 1).reshape(-1, 3))
        m.Q += map(tuple, (q / np.linalg.norm(q, axis=2)[..., None]).reshape(-1, 3))
        m.C += [c] * (2 * len(j))
        for i in range(k, k + 2 * len(pa), 2): m.I += [(i, i + 2, i + 3), (i, i + 3, i + 1)]

    def cap(p, loop, z, s, colour):
        k = len(m.P)
        m.P += map(tuple, turn(p, z)); m.Q += map(tuple, turn(0 * p, s)); m.C += [colour] * len(p)
        m.I += [tuple(k + i for i in t) for t in ears(p, loop)]

    e0, e1 = np.broadcast_to(end, 2)
    rows = []
    for z, s, e in ((a, 1, e0), (b, -1, e1)):
        f = np.linspace(0, np.pi / 2, 3) if e else np.array([np.pi / 2])
        row = [(p - n * e * (1 - np.sin(w)), z + s * e * (1 - np.cos(w)), n * np.sin(w), -s * np.cos(w)) for w in f]
        rows += row if s > 0 else row[::-1]
    for u, v in zip(rows, rows[1:]): strip(*u, *v)
    for (at, z, _, _), s in ((rows[0], -1), (rows[-1], 1)):
        loop, every = list(range(len(at))), at
        for h, k in sorted(holes, key=lambda h: -np.max(np.array(h[0])[:, 1])):
            q, qn = outline(h, k)
            i0 = len(every)
            every = np.r_[every, q]
            j = int(np.argmax(q[:, 1]))
            i = min(range(len(loop)), key=lambda i: (every[loop[i]][1] <= q[j][1], np.sum((every[loop[i]] - q[j]) ** 2)))
            ring = [i0 + (j - x) % len(q) for x in range(len(q) + 1)]
            loop = loop[:i + 1] + ring + loop[i:]
            strip(q, z, -qn, 0, q, z - s * depth, -qn, 0)
            cap(q, range(len(q)), z - s * depth, s, floor)
        cap(every, loop, z, s, c)
