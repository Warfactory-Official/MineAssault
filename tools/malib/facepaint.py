"""Atlas + painted base colour for meshes built from flat faces and lathe strips (`javelin_clu.M`). mm, +z = bore."""
import os
from multiprocessing import get_context

import numpy as np
from PIL import Image

PAD = 3
AO_STEP, AO_REACH = 9., 80.
WEAR, TIGHT = 1.6, 4.
TRI = CHART = None


class Chart:
    """uv in mm -> point, normal."""

    def __init__(s, p, q, tris, first, colour):
        s.first, s.count, s.colour = first, len(p), colour
        s.flat = np.allclose(q, q[0], atol=1e-6)
        if s.flat:
            s.n = q[0] / np.linalg.norm(q[0])
            edges = np.roll(p, -1, 0) - p
            u = edges[np.argmax(np.linalg.norm(edges, axis=1))]
            u = u / np.linalg.norm(u)
            v = np.cross(s.n, u)
            uv = np.c_[p @ u, p @ v]
            low = uv.min(0)
            s.u, s.v, s.o = u, v, u * low[0] + v * low[1] + s.n * (p[0] @ s.n)
            s.uv = uv - low
        else:
            s.a, s.b, s.qa, s.qb = p[::2], p[1::2], q[::2], q[1::2]
            across = lambda r: np.linalg.norm(np.diff(r, axis=0), axis=1).sum()
            wide = s.a if across(s.a) > across(s.b) else s.b
            step = np.linalg.norm(np.diff(wide, axis=0), axis=1)
            t, h = np.r_[0, np.cumsum(step)], np.linalg.norm(s.b[0] - s.a[0])
            s.t = t
            bend = np.arccos(np.clip((s.qa[1:] * s.qa[:-1]).sum(1), -1, 1))
            out = (np.diff(wide, axis=0) * np.diff(s.qa, axis=0)).sum(1) > 0
            tight = out & (bend > .05) & (step < TIGHT * bend)
            s.edges = np.c_[t[:-1], t[1:]][tight]
            s.rim = h < 4 and s.qa[0] @ s.qb[0] < .99
            s.uv = np.stack([np.repeat(t, 2), np.tile([0, h], len(t))], 1)
        s.size = np.maximum(s.uv.max(0), 1e-3)
        s.rims = s.outline(tris - first)

    def at(s, u, v):
        if s.flat:
            return s.o + u[:, None] * s.u + v[:, None] * s.v, np.broadcast_to(s.n, (len(u), 3))
        x = np.interp(u, s.t, np.arange(len(s.t)))
        i = np.minimum(x.astype(int), len(s.a) - 2)
        f, g = (x - i)[:, None], np.clip(v / s.size[1], 0, 1)[:, None]
        mix = lambda a, b: (a[i] * (1 - f) + a[i + 1] * f) * (1 - g) + (b[i] * (1 - f) + b[i + 1] * f) * g
        n = mix(s.qa, s.qb)
        return mix(s.a, s.b), n / np.linalg.norm(n, axis=1)[:, None]

    def outline(s, tris):
        """uv, outward uv direction, every 4 mm of the border; a lathe strip's seam is none."""
        if not s.flat:
            u = np.linspace(0, s.size[0], int(s.size[0] / 4) + 2)
            return (np.r_[np.c_[u, 0 * u], np.c_[u, 0 * u + s.size[1]]],
                    np.r_[np.tile([0, -1.], (len(u), 1)), np.tile([0, 1.], (len(u), 1))])
        seen = {}
        for t in tris:
            for i in range(3):
                seen.setdefault(frozenset((t[i], t[(i + 1) % 3])), []).append(t[(i + 2) % 3])
        at, out = [], []
        for e, other in seen.items():
            if len(other) > 1:
                continue
            a, b = s.uv[list(e)]
            d = b - a
            length = np.linalg.norm(d)
            o = np.array([d[1], -d[0]]) / max(length, 1e-9)
            o = -o if o @ (s.uv[other[0]] - a) > 0 else o
            t = np.linspace(0, 1, int(length / 4) + 2)[:, None]
            at.append(a + t * d), out.append(np.tile(o, (len(t), 1)))
        return np.concatenate(at), np.concatenate(out)


def charts(p, q, index, colours):
    out, start, top = [], 0, index[0].max()
    for i in range(1, len(index) + 1):
        if i == len(index) or index[i].min() > top:
            t = index[start:i]
            k = t.min()
            out.append(Chart(p[k:t.max() + 1], q[k:t.max() + 1], t, k, colours[k]))
            start = i
        if i < len(index):
            top = max(top, index[i].max()) if start != i else index[i].max()
    return out


def patches(tri, normals, colours):
    """Triangle soup (n,3,3) + corner normals -> `M.arrays()` tuple with one coplanar patch per vertex run, shading normals."""
    face = np.cross(tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0])
    area = np.linalg.norm(face, axis=1)
    keep = area > 1e-4
    tri, normals, colours, face = tri[keep], normals[keep], np.asarray(colours)[keep], face[keep] / area[keep, None]
    back = (face * normals.sum(1)).sum(1) < 0
    tri[back], normals[back], face[back] = tri[back][:, ::-1], normals[back][:, ::-1], -face[back]
    _, weld = np.unique(np.round(tri.reshape(-1, 3) * 50).astype(int), axis=0, return_inverse=True)
    weld = weld.reshape(-1, 3)
    group, edges = np.arange(len(tri)), {}

    def root(i):
        while group[i] != i: group[i] = i = group[group[i]]
        return i
    for i, t in enumerate(weld):
        for k in range(3): edges.setdefault((*sorted((t[k], t[(k + 1) % 3])),), []).append(i)
    for on in edges.values():
        for a in on:
            for b in on:
                if a < b and face[a] @ face[b] > .9998 and colours[a] == colours[b]: group[root(a)] = root(b)
    own = list(dict.fromkeys(colours.tolist()))
    p, q, n, c, index = [], [], [], [], []
    group = np.array([root(i) for i in range(len(tri))])
    for g in np.unique(group):
        on = np.flatnonzero(group == g)
        at, first, idx = np.unique(weld[on].ravel(), return_index=True, return_inverse=True)
        index += (idx.reshape(-1, 3) + len(p)).tolist()
        p += list(tri[on].reshape(-1, 3)[first]); n += list(normals[on].reshape(-1, 3)[first])
        q += [face[on[0]]] * len(at); c += [own.index(colours[on[0]])] * len(at)
    return (np.array(p), np.array(q), c, np.array(index), own), np.array(n)


def _hit(job):
    """Distance to the first triangle, inf = none."""
    o, d, reach = job
    a, e1, e2, low, high = TRI
    near = ((high >= o.min(0) - reach) & (low <= o.max(0) + reach)).all(1)
    if not near.any(): return np.full(len(o), np.inf, np.float32)
    a, e1, e2 = a[near], e1[near], e2[near]
    h = np.cross(d[:, None], e2[None])
    det = (e1[None] * h).sum(2)
    with np.errstate(divide='ignore', invalid='ignore', over='ignore'):
        f = 1 / det
        s = o[:, None] - a[None]
        u = f * (s * h).sum(2)
        k = np.cross(s, e1[None])
        v = f * (d[:, None] * k).sum(2)
        t = f * (e2[None] * k).sum(2)
        t[~((np.abs(det) > 1e-9) & (u >= 0) & (v >= 0) & (u + v <= 1) & (t > 1e-3) & (t < reach))] = np.inf
    return t.min(1)


def cast(pool, o, d, reach):
    o, d = np.asarray(o, np.float32), np.asarray(d, np.float32)
    return np.concatenate(pool.map(_hit, [(o[i:i + 240], d[i:i + 240], reach) for i in range(0, len(o), 240)], chunksize=8))


def noise(p, seed=0):
    """Value noise, 0..1, unit lattice."""
    i = np.floor(p).astype(np.int64)
    f = p - i
    f = f * f * (3 - 2 * f)
    total = 0
    for c in np.ndindex(2, 2, 2):
        k = i + c
        h = (k[:, 0] * 73856093 ^ k[:, 1] * 19349663 ^ k[:, 2] * 83492791 ^ seed * 2654435761) & 0xffffffff
        h = (h ^ h >> 15) * 2246822519 & 0xffffffff
        h = (h ^ h >> 13) * 3266489917 & 0xffffffff
        total = total + np.prod(np.where(c, f, 1 - f), 1) * ((h ^ h >> 16) & 0xffff) / 65535
    return total


def fbm(p, scale, seed=0, octaves=3):
    p = p / np.asarray(scale, float) + 17.3 * seed
    return sum(noise(p * 2 ** i, seed + i) * .5 ** i for i in range(octaves)) / sum(.5 ** i for i in range(octaves))


def ramp(x, a, b):
    x = np.clip((x - a) / (b - a), 0, 1)
    return x * x * (3 - 2 * x)


def scratches(p, seed, width=.012):
    """Thin lines, mostly along the bore."""
    tilt = p @ np.array([[1, 0, 0], [0, 1, 0], [.12, .2, 1]]).T
    line = np.abs(fbm(tilt, (4, 4, 55), seed, 2) - .5)
    return (1 - ramp(line, 0, width)) * ramp(fbm(p, 22, seed + 5), .5, .62)


def pack(sizes, side):
    """Shelves, tallest first; None = does not fit."""
    at, x, y, shelf = np.zeros((len(sizes), 2), int), 0, 0, 0
    for i in np.lexsort((-sizes[:, 0], -sizes[:, 1])):
        w, h = sizes[i]
        if x + w > side:
            x, y, shelf = 0, y + shelf, 0
        if w > side or y + h > side:
            return None
        at[i], x, shelf = (x, y), x + w, max(shelf, h)
    return at


def _paint(i):
    c, (d, (w, h), turned, seen, ao, below, beside), paints, edge = CHART[0][i], CHART[1][i], *CHART[2:]
    x, y = np.meshgrid((np.arange(w) - PAD) / d, (np.arange(h) - PAD) / d)
    u, v = (y.ravel(), x.ravel()) if turned else (x.ravel(), y.ravel())
    p, n = c.at(u, v)
    gv = np.clip(v / c.size[1], 0, 1) * (ao.shape[0] - 1)
    gu = np.clip(u / c.size[0], 0, 1) * (ao.shape[1] - 1)
    iv, iu = np.minimum(gv.astype(int), ao.shape[0] - 2), np.minimum(gu.astype(int), ao.shape[1] - 2)
    fv, fu = gv - iv, gu - iu
    shade = ((ao[iv, iu] * (1 - fu) + ao[iv, iu + 1] * fu) * (1 - fv)
             + (ao[iv + 1, iu] * (1 - fu) + ao[iv + 1, iu + 1] * fu) * fv)
    wear, dirt = np.zeros(len(u)), np.zeros(len(u))
    if seen:
        uv, out = c.rims
        for mask, into, reach in (((below > 2.2) & (beside > 3), wear, edge), (beside <= 3, dirt, 5.)):
            if mask.any():
                near = np.full(len(u), np.inf)
                for (a, b), (x1, y1) in zip(uv[mask], out[mask]):
                    x0, y0 = u - a, v - b
                    np.minimum(near, np.hypot(x0 * x1 + y0 * y1, np.maximum(np.abs(x0 * y1 - y0 * x1) - 2.2, 0)), near)
                into[:] = 1 - np.clip((near - 1) / reach, 0, 1)
        if not c.flat:
            for a, b in c.edges: np.maximum(wear, 1 - np.clip(np.maximum(a - u, u - b) / edge, 0, 1), wear)
            if c.rim: wear[:] = 1
    shade = (.5 + .5 * np.clip(shade * 1.25, 0, 1))[:, None] + np.random.default_rng(i).normal(0, .012, (len(u), 1))
    return np.stack([(f(c.colour, p, n, wear, dirt) * shade).reshape(h, w, 3) for f in paints])


def bake(parts, side, paints, edge=WEAR):
    """parts: `M.arrays()` each, placed. paint(colour, p, n, wear, dirt) -> rgb 0..1. edge: wear reach, mm. => uv per part, image per paint."""
    global TRI, CHART
    corner = np.concatenate([p[i] for p, _, _, i, _ in parts]).astype(np.float32)
    TRI = corner[:, 0], corner[:, 1] - corner[:, 0], corner[:, 2] - corner[:, 0], corner.min(1), corner.max(1)
    every = [(k, c) for k, (p, q, c, i, own) in enumerate(parts) for c in charts(p, q, i, [own[x] for x in c])]
    r, a = np.sqrt((np.arange(24) + .5) / 24), np.arange(24) * 2.39996
    local = np.c_[r * np.cos(a), r * np.sin(a), np.sqrt(1 - r * r)]
    with get_context('fork').Pool(min(8, os.cpu_count())) as pool:
        origins, rays, grids = [], [], []
        for _, c in every:
            nu, nv = (np.ceil(c.size / AO_STEP).astype(int) + 1)
            u, v = np.meshgrid(np.linspace(.02, .98, nu) * c.size[0], np.linspace(.02, .98, nv) * c.size[1])
            p, n = c.at(u.ravel(), v.ravel())
            t = np.cross(n, np.where(np.abs(n[:, :1]) < .8, [[1., 0, 0]], [[0, 1., 0]]))
            t /= np.linalg.norm(t, axis=1)[:, None]
            b = np.cross(n, t)
            d = local[None, :, :1] * t[:, None] + local[None, :, 1:2] * b[:, None] + local[None, :, 2:] * n[:, None]
            origins.append(np.repeat(p + n * .3, 24, 0)), rays.append(d.reshape(-1, 3)), grids.append((nv, nu))
        far = cast(pool, np.concatenate(origins), np.concatenate(rays), AO_REACH).reshape(-1, 24)
        rim_o, rim_d = [], []
        for _, c in every:
            uv, out = c.rims
            p, n = c.at(*uv.T)
            if c.flat:
                o = out[:, :1] * c.u + out[:, 1:] * c.v
            else:
                o = np.repeat((c.b - c.a)[:1] / c.size[1], len(uv), 0) * out[:, 1:]
                o -= n * (o * n).sum(1)[:, None]
                o /= np.maximum(np.linalg.norm(o, axis=1), 1e-6)[:, None]
            rim_o += [p + o * 1.2 + n, p - o * .5 + n * .6]
            rim_d += [-n, o]
        rim = cast(pool, np.concatenate(rim_o), np.concatenate(rim_d), 5.)
    open_, k = [], 0
    for nv, nu in grids:
        f = far[k:k + nv * nu]
        k += nv * nu
        open_.append((np.minimum(f / AO_REACH, 1).mean(1).reshape(nv, nu), np.isinf(f).any()))
    seen = np.array([s for _, s in open_])
    size = np.array([c.size for _, c in every])
    turn = size[:, 1] > size[:, 0]
    size[turn] = size[turn][:, ::-1]

    def rects(density):
        return np.ceil(size * np.where(seen, density, density * .08)[:, None]).astype(int) + 1 + 2 * PAD
    low, high = .1, 8.
    for _ in range(24):
        mid = (low + high) / 2
        low, high = (mid, high) if pack(rects(mid), side) is not None else (low, mid)
    rect, at = rects(low), pack(rects(low), side)
    uvs, jobs, k = [np.zeros((len(p), 2)) for p, *_ in parts], [], 0
    for i, (part, c) in enumerate(every):
        d, n = low if seen[i] else low * .08, len(c.rims[0])
        jobs.append((d, rect[i], turn[i], seen[i], open_[i][0], rim[k:k + n], rim[k + n:k + 2 * n]))
        k += 2 * n
        t = c.uv[:, ::-1] if turn[i] else c.uv
        uvs[part][c.first:c.first + c.count] = (at[i] + PAD + .5 + t * d) / side
    CHART = [c for _, c in every], jobs, paints, edge
    images = np.zeros((len(paints), side, side, 3))
    with get_context('fork').Pool(min(8, os.cpu_count())) as pool:
        for (x, y), (w, h), out in zip(at, rect, pool.imap(_paint, range(len(every)), chunksize=8)):
            images[:, y:y + h, x:x + w] = out
    print(f'{len(every)} charts, {int(seen.sum())} seen, {low:.2f} px/mm, fill {rect.prod(1).sum() / side ** 2:.0%}')
    return uvs, [Image.fromarray((np.clip(x, 0, 1) * 255 + .5).astype(np.uint8)) for x in images]
