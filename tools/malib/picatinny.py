"""Picatinny rails of a gun model from its outer surface: per face (top / bottom / left / right) an outermost height map
over (z, lateral); a rail = >= MIN_SLOTS cross slots at PITCH_MM over >= MIN_WIDTH_MM of lateral columns, or (low poly:
flat top, teeth = edge notches) two notched edges RAIL_WIDTH_MM apart."""
from __future__ import annotations

import numpy as np

from malib.gltf import Gltf

RES_MM = 0.5
SLOT_DEPTH_MM = (1.0, 5.0)
# edge notch: surface under it may lie far below the crest
NOTCH_DEPTH_MM = (1.0, 40.0)
RAIL_WIDTH_MM = (12.0, 28.0)
SLOT_LEN_MM = (2.0, 8.0)
PITCH_MM = (7.0, 13.0)
PITCH_JITTER_MM = 1.6
MIN_SLOTS = 3
MIN_WIDTH_MM = 7.0
CREST_WINDOW_MM = 14.0
# rail frame below the crest (mount clamp plane) without a gun `top` rail to calibrate on
CLAMP_MM = 3.5
# side / bottom rails end this far ahead of grip_right (grip grooves, stock); side rail this near a top / bottom crest
# height = that rail's flank teeth
GRIP_CLEAR_MM = 30.0
FLANK_MM = 14.0
# rails start this far behind the muzzle (flash hider / compensator teeth); extra top rails >= TOP_WIDTH_MM wide
MUZZLE_CLEAR_MM = 60.0
TOP_WIDTH_MM = 12.0
# calibrated clamp depth above this => that gun `top` sits on another level (riser): CLAMP_MM instead
CLAMP_MAX_MM = 9.0
# face -> (outward axis, lateral axis): world axes as (index, sign)
FACES = {'top': ((1, 1), (0, 1)), 'bottom': ((1, -1), (0, 1)), 'left': ((0, -1), (1, 1)), 'right': ((0, 1), (1, 1))}
# rail frame rotation per face (quaternion x, y, z, w): +Y out of the gun, rail runs -Z
ROTATION = {'top': [0.0, 0.0, 0.0, 1.0], 'bottom': [0.0, 0.0, 1.0, 0.0],
            'left': [0.0, 0.0, 0.7071067811865476, 0.7071067811865476],
            'right': [0.0, 0.0, -0.7071067811865476, 0.7071067811865476]}


def triangles(glb, metres: float, exclude=()) -> np.ndarray:
    """(n, 3, 3) mm, root frame (`metres` per model unit); nodes named in `exclude` (+ subtrees) skipped."""
    g = Gltf(glb)
    world = g.world()
    skip = set()
    for name in exclude:
        s = g.slot(name)
        skip |= {s, *g.descendants(s)}
    out = []
    for slot, node in enumerate(g.doc['nodes']):
        if 'mesh' not in node or slot in skip:
            continue
        for prim in g.doc['meshes'][node['mesh']]['primitives']:
            p = np.asarray(g.accessor(prim['attributes']['POSITION']), float)
            p = (np.c_[p, np.ones(len(p))] @ world[slot].T)[:, :3] * 1000 * metres
            idx = np.asarray(g.accessor(prim['indices'])).astype(np.int64).reshape(-1, 3) if 'indices' in prim \
                else np.arange(len(p)).reshape(-1, 3)
            out.append(p[idx])
    return np.concatenate(out)


def height_map(tris: np.ndarray, face: str) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Outermost height along the face normal per (z, lateral) cell -> (h [z, u] mm, -inf empty; z centres; u
    centres)."""
    (oa, os), (la, ls) = FACES[face]
    z, u, h = tris[..., 2], tris[..., la] * ls, tris[..., oa] * os
    z0, u0 = z.min() - RES_MM, u.min() - RES_MM
    nz, nu = int(np.ceil((z.max() - z0) / RES_MM)) + 2, int(np.ceil((u.max() - u0) / RES_MM)) + 2
    hm = np.full((nz, nu), -np.inf)
    a = np.stack([(z - z0) / RES_MM, (u - u0) / RES_MM], -1)
    for t in range(len(tris)):
        p = a[t]
        lo, hi = np.floor(p.min(0)).astype(int), np.ceil(p.max(0)).astype(int)
        zs, us = np.meshgrid(np.arange(lo[0], hi[0] + 1), np.arange(lo[1], hi[1] + 1), indexing='ij')
        v0, v1 = p[1] - p[0], p[2] - p[0]
        den = v0[0] * v1[1] - v1[0] * v0[1]
        if abs(den) < 1e-12:
            continue
        dz, du = zs + 0.5 - p[0, 0], us + 0.5 - p[0, 1]
        b1 = (dz * v1[1] - v1[0] * du) / den
        b2 = (v0[0] * du - dz * v0[1]) / den
        inside = (b1 >= -1e-6) & (b2 >= -1e-6) & (b1 + b2 <= 1 + 1e-6)
        if not inside.any():
            continue
        hv = h[t, 0] + b1 * (h[t, 1] - h[t, 0]) + b2 * (h[t, 2] - h[t, 0])
        zi, ui, hv = zs[inside], us[inside], hv[inside]
        np.maximum.at(hm, (zi, ui), hv)
    return hm, z0 + (np.arange(nz) + 0.5) * RES_MM, u0 + (np.arange(nu) + 0.5) * RES_MM


def _runs(mask: np.ndarray) -> list[tuple[int, int]]:
    d = np.diff(np.r_[0, mask.astype(int), 0])
    return list(zip(np.nonzero(d == 1)[0], np.nonzero(d == -1)[0]))


def column_slots(profile: np.ndarray, depth=SLOT_DEPTH_MM) -> list[tuple[float, float, float]]:
    """Slot runs of one column (cells): (start, end, crest h)."""
    finite = np.isfinite(profile)
    if finite.sum() < 10:
        return []
    p = np.where(finite, profile, -1e9)
    w = int(CREST_WINDOW_MM / RES_MM)
    pad = np.pad(p, w, mode='edge')
    crest = np.lib.stride_tricks.sliding_window_view(pad, 2 * w + 1).max(1)
    deep = (crest - p >= depth[0]) & ((crest - p <= depth[1]) | ~finite)
    out = []
    for a, b in _runs(deep):
        length = (b - a) * RES_MM
        if SLOT_LEN_MM[0] <= length <= SLOT_LEN_MM[1]:
            out.append((a, b, float(crest[(a + b) // 2])))
    return out


def toothed(slots) -> list[list]:
    """Chains of slots at a steady pitch, >= MIN_SLOTS."""
    chains, cur = [], []
    for s in slots:
        if cur:
            pitch = (s[0] + s[1] - cur[-1][0] - cur[-1][1]) / 2 * RES_MM
            ok = PITCH_MM[0] <= pitch <= PITCH_MM[1] and (len(cur) < 2 or abs(
                pitch - (cur[-1][0] + cur[-1][1] - cur[-2][0] - cur[-2][1]) / 2 * RES_MM) <= PITCH_JITTER_MM)
            if not ok:
                if len(cur) >= MIN_SLOTS:
                    chains.append(cur)
                cur = []
        cur.append(s)
    if len(cur) >= MIN_SLOTS:
        chains.append(cur)
    return chains


def groups(hm: np.ndarray, depth) -> list[dict]:
    """Toothed column chains merged over adjacent columns: {u0, u1 (cells), lo, hi (z cells), crest, slots}."""
    hits = []
    for ui in range(hm.shape[1]):
        for chain in toothed(column_slots(hm[:, ui], depth)):
            hits.append((ui, chain[0][0], chain[-1][1], float(np.median([c[2] for c in chain])), len(chain)))
    out, used = [], [False] * len(hits)
    for i, h in enumerate(hits):
        if used[i]:
            continue
        group, used[i] = [h], True
        for j in range(i + 1, len(hits)):
            g = hits[j]
            if used[j] or g[0] - group[-1][0] > 2:
                continue
            if min(g[2], h[2]) - max(g[1], h[1]) > 0.5 * (h[2] - h[1]) and abs(g[3] - h[3]) < 1.5:
                group.append(g)
                used[j] = True
        out.append({'u0': group[0][0], 'u1': group[-1][0], 'lo': int(np.median([g[1] for g in group])),
                    'hi': int(np.median([g[2] for g in group])), 'crest': float(np.median([g[3] for g in group])),
                    'slots': int(np.median([g[4] for g in group]))})
    return out


def _overlap(a: dict, b: dict) -> float:
    return (min(a['hi'], b['hi']) - max(a['lo'], b['lo'])) / max(1, min(a['hi'] - a['lo'], b['hi'] - b['lo']))


def rails(tris: np.ndarray, face: str) -> list[dict]:
    """Rails on `face`: {face, lateral mm, crest mm (along the outward axis), rear / front z mm, width mm, slots}."""
    hm, zc, uc = height_map(tris, face)
    found = [g for g in groups(hm, SLOT_DEPTH_MM) if (g['u1'] - g['u0'] + 1) * RES_MM >= MIN_WIDTH_MM]
    edges = groups(hm, NOTCH_DEPTH_MM)
    for i, a in enumerate(edges):
        for b in edges[i + 1:]:
            sep = ((b['u0'] + b['u1']) - (a['u0'] + a['u1'])) / 2 * RES_MM
            if RAIL_WIDTH_MM[0] <= abs(sep) <= RAIL_WIDTH_MM[1] and _overlap(a, b) > 0.5 \
                    and abs(a['crest'] - b['crest']) < 1.5:
                pair = {'u0': min(a['u0'], b['u0']), 'u1': max(a['u1'], b['u1']), 'lo': min(a['lo'], b['lo']),
                        'hi': max(a['hi'], b['hi']), 'crest': max(a['crest'], b['crest']),
                        'slots': max(a['slots'], b['slots'])}
                if not any(_overlap(pair, f) > 0.5 and f['u0'] <= (pair['u0'] + pair['u1']) / 2 <= f['u1']
                           for f in found):
                    found.append(pair)
    out = []
    for g in found:
        lo, hi, crest = g['lo'], g['hi'], g['crest']
        col = hm[:, (g['u0'] + g['u1']) // 2]
        # rail ends: crest level continues past the outer slots for at most one pitch
        pitch = (hi - lo) / max(1, g['slots'] - 1)
        a = lo
        while a > 0 and lo - a < pitch and col[a - 1] >= crest - SLOT_DEPTH_MM[0] / 2:
            a -= 1
        b = hi
        while b < len(col) - 1 and b - hi < pitch and col[b] >= crest - SLOT_DEPTH_MM[0] / 2:
            b += 1
        out.append({'face': face, 'lateral': float((uc[g['u0']] + uc[g['u1']]) / 2), 'crest': crest,
                    'rear': float(zc[min(b, len(zc) - 1)]), 'front': float(zc[a]),
                    'width': (g['u1'] - g['u0'] + 1) * RES_MM, 'slots': g['slots']})
    return out


def frames(rail: dict, name: str) -> dict:
    """`specs/mounts.json` frames of `rail`: rail_start (rear) / rail_end (front) at the clamp plane."""
    (oa, os), (la, ls) = FACES[rail['face']]
    out = {}
    for role, z in (('rail_start', rail['rear']), ('rail_end', rail['front'])):
        p = [0.0, 0.0, round(z, 2)]
        p[oa] = round(os * (rail['crest'] - rail.get('clamp', CLAMP_MM)), 2)
        p[la] = round(ls * rail['lateral'], 2)
        out[f'{role}:{name}'] = p if rail['face'] == 'top' else {'at': p, 'rotation': ROTATION[rail['face']]}
    return out


def roles(glb, metres: float) -> dict:
    """(role, interface) -> world position mm."""
    g = Gltf(glb)
    world = g.world()
    out = {}
    for slot, node in enumerate(g.doc['nodes']):
        e = node.get('extras') or {}
        if 'mineassaultRole' in e:
            out[(e['mineassaultRole'], e.get('mineassaultInterface'))] = world[slot][:3, 3] * 1000 * metres
    return out


def propose(tris: np.ndarray, frames_mm: dict) -> dict:
    """Named rails of a gun: existing gun `top` (frames_mm `rail_start:top`) kept and calibrates the clamp depth; one
    more top rail (longest); side / bottom rails forward of `grip_right` - GRIP_CLEAR_MM and off the top / bottom rail
    flanks; none starting within MUZZLE_CLEAR_MM of the muzzle.
    -> {name: rail dict + 'clamp' mm}."""
    muzzle = frames_mm[('muzzle', None)][2]
    found = {f: [r for r in rails(tris, f) if r['rear'] > muzzle + MUZZLE_CLEAR_MM] for f in FACES}
    grip = frames_mm[('grip_right', None)][2]
    top_rear = frames_mm.get(('rail_start', 'top'))
    top_front = frames_mm.get(('rail_end', 'top'))
    clamp = CLAMP_MM
    out = {}
    tops = sorted(found['top'], key=lambda r: -r['rear'])
    for r in tops:
        if top_rear is not None and r['front'] < top_rear[2] and r['rear'] > top_rear[2] - 80 \
                and abs(r['lateral'] - top_rear[0]) < 4:
            clamp = r['crest'] - top_rear[1] if r['crest'] - top_rear[1] <= CLAMP_MAX_MM else CLAMP_MM
            r['existing'] = True
    named = []
    for r in tops:
        if r.get('existing'):
            continue
        overlap = top_rear is not None and r['front'] < top_rear[2] + 5 and r['rear'] > top_front[2] - 5
        if not overlap and r['width'] >= TOP_WIDTH_MM:
            named.append(r)
    if named:
        r = max(named, key=lambda r: r['rear'] - r['front'])
        out['top' if top_rear is None else 'top_front' if r['rear'] < top_rear[2] else 'top_rear'] = r
    flank_y = [r['crest'] for r in found['top']] + [-r['crest'] for r in found['bottom']]
    for face in ('bottom', 'left', 'right'):
        best = None
        for r in found[face]:
            if r['rear'] > grip - GRIP_CLEAR_MM:
                continue
            if face != 'bottom' and any(abs(r['lateral'] - y) < FLANK_MM for y in flank_y):
                continue
            if best is None or r['rear'] - r['front'] > best['rear'] - best['front']:
                best = r
        if best is not None:
            out[face] = best
    for r in out.values():
        r['clamp'] = clamp
    return out
