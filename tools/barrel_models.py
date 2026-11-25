#!/usr/bin/env python3
"""Gun glb -> barrel assembly glb `<model>_barrel.glb` beside it (same materials / textures): muzzle back to receiver front.

usage: barrel_models.py [--plot dir] [gun json ...]  (no json => the guns listed in barrel_models.used: models the barrel items resolve to, WearGameTest.everyShippedBarrelHasAModel)
Cut: slice median lateral radius (bore axis = muzzle -> breech) jumps vs the thin front; fail => cut at 0.6 of muzzle-breech.
"""
import glob
import json
import os
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).parent))
import glb_format  # noqa: E402
from glb_mesh import Glb  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent / 'content/packs'
JUMP = 2.4
CUT = {'mas38': 0.5, 'bren': 0.5, 'hk21e': 0.55, 'm60': 0.45, 'mg42': 0.4, 'mg3': 0.45, 'pkm': 0.55, 'ultimax': 0.45, 'm240b': 0.4}
SLICES = 240


def axis(g):
    w = g.world()
    m = w[g.role('muzzle')][:3, 3]
    b = w[g.role('breech')][:3, 3]
    ln = np.linalg.norm(m - b)
    return m, (b - m) / ln, ln


def cut_distance(P, m, d, ln):
    v = P.reshape(-1, 3) - m
    s = v @ d
    lat = np.linalg.norm(v - np.outer(s, d), axis=1)
    edges = np.linspace(0, ln, SLICES + 1)
    med = np.full(SLICES, np.nan)
    idx = np.digitize(s, edges) - 1
    for i in range(SLICES):
        sel = lat[idx == i]
        if len(sel) >= 3:
            med[i] = np.median(sel)
    lo, hi = int(SLICES * 0.06), int(SLICES * 0.3)
    ref = np.nanmin(med[lo:hi]) if np.isfinite(med[lo:hi]).any() else None
    if ref is None:
        return 0.6 * ln
    ref = max(ref, 1e-6 * ln)
    run = 0
    for i in range(lo, int(SLICES * 0.9)):
        run = run + 1 if med[i] > JUMP * ref else 0
        if run >= 8:
            return max((i - 7) * ln / SLICES, 0.2 * ln)
    return 0.6 * ln


def clip_plane(tris, nrm, uv, mat, d, m, s0):
    """Keep s >= ... here s = (v - m) . d <= s0 (muzzle side); Sutherland-Hodgman on triangles."""
    out_p, out_n, out_u, out_m = [], [], [], []
    sd = (tris - m) @ d - s0
    for t in range(len(tris)):
        dist = sd[t]
        inside = dist <= 0
        if inside.all():
            out_p.append(tris[t]); out_n.append(nrm[t]); out_u.append(uv[t]); out_m.append(mat[t])
            continue
        if not inside.any():
            continue
        poly = []
        for i in range(3):
            j = (i + 1) % 3
            if inside[i]:
                poly.append((tris[t][i], nrm[t][i], uv[t][i]))
            if inside[i] != inside[j]:
                k = dist[i] / (dist[i] - dist[j])
                poly.append((tris[t][i] + k * (tris[t][j] - tris[t][i]),
                             nrm[t][i] + k * (nrm[t][j] - nrm[t][i]),
                             uv[t][i] + k * (uv[t][j] - uv[t][i])))
        for i in range(1, len(poly) - 1):
            for p in (poly[0], poly[i], poly[i + 1]):
                pass
            out_p.append(np.array([poly[0][0], poly[i][0], poly[i + 1][0]]))
            out_n.append(np.array([poly[0][1], poly[i][1], poly[i + 1][1]]))
            out_u.append(np.array([poly[0][2], poly[i][2], poly[i + 1][2]]))
            out_m.append(mat[t])
    return (np.array(out_p), np.array(out_n), np.array(out_u), np.array(out_m))


def write(src, dst, tris, nrm, uv, mat, m, d):
    """New glb: node `barrel_root`, one primitive per material; shared images / materials of `src`."""
    doc = src.doc
    # origin = bbox centre, longest side = 1 (gun frame kept: muzzle -Z)
    centre = (tris.reshape(-1, 3).min(0) + tris.reshape(-1, 3).max(0)) / 2
    ext = (tris.reshape(-1, 3).max(0) - tris.reshape(-1, 3).min(0)).max()
    binary = bytearray()
    views, accs, prims = [], [], []

    def add(arr, comp, typ, target, bounds=False):
        data = np.ascontiguousarray(arr).tobytes()
        off = len(binary)
        binary.extend(data + b'\0' * (-len(data) % 4))
        views.append({'buffer': 0, 'byteOffset': off, 'byteLength': len(data), 'target': target})
        a = {'bufferView': len(views) - 1, 'componentType': comp, 'count': len(arr), 'type': typ}
        if bounds:
            a['min'] = arr.min(0).tolist()
            a['max'] = arr.max(0).tolist()
        accs.append(a)
        return len(accs) - 1

    for mi in sorted(set(mat.tolist())):
        sel = mat == mi
        p = ((tris[sel] - centre) / ext).reshape(-1, 3).astype('<f4')
        n = nrm[sel].reshape(-1, 3)
        n = (n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)).astype('<f4')
        u = uv[sel].reshape(-1, 2).astype('<f4')
        rows = np.concatenate([p, n, u], axis=1)
        _, first, inv = np.unique(rows.round(6), axis=0, return_index=True, return_inverse=True)
        p, n, u = p[first], n[first], u[first]
        i = inv.reshape(-1).astype('<u4')
        attrs = {'POSITION': add(p, 5126, 'VEC3', 34962, True), 'NORMAL': add(n, 5126, 'VEC3', 34962),
                 'TEXCOORD_0': add(u, 5126, 'VEC2', 34962)}
        pr = {'attributes': attrs, 'indices': add(i, 5125, 'SCALAR', 34963)}
        if mi >= 0:
            pr['material'] = int(mi)
        prims.append(pr)
    out = {k: doc[k] for k in ('asset', 'materials', 'textures', 'images', 'samplers') if k in doc}
    out['scene'] = 0
    out['scenes'] = [{'nodes': [0]}]
    out['nodes'] = [{'name': 'barrel_root', 'mesh': 0, 'extras': {k: v for k, v in
                     (doc['nodes'][0].get('extras') or {}).items() if k == 'credits'}}]
    out['meshes'] = [{'primitives': prims}]
    out['buffers'] = [{'byteLength': len(binary)}]
    out['bufferViews'] = views
    out['accessors'] = accs
    dst.write_bytes(glb_format.encode(out, binary))


def plot(path, tris, full, name):
    import matplotlib
    matplotlib.use('Agg')
    import matplotlib.pyplot as plt
    from matplotlib.collections import PolyCollection
    fig, ax = plt.subplots(2, 1, figsize=(12, 5))
    for k, (a, b) in enumerate([(2, 1), (2, 0)]):
        ax[k].add_collection(PolyCollection(full[:, :, [a, b]], facecolors='none', edgecolors='#bbb', linewidths=0.15))
        ax[k].add_collection(PolyCollection(tris[:, :, [a, b]], facecolors='none', edgecolors='r', linewidths=0.3))
        ax[k].autoscale()
        ax[k].set_aspect('equal')
    fig.suptitle(name)
    fig.savefig(path, dpi=60)
    plt.close(fig)


USED = {tuple(x.split(':models/')) for x in Path(__file__).with_name('barrel_models.used').read_text().split()}


def gun_paths(only):
    for f in sorted(glob.glob(str(ROOT / '*/mineassault/*/guns/*.json'))):
        if only and os.path.basename(f) not in only:
            continue
        g = json.load(open(f))
        model = g.get('display', {}).get('model') or g.get('model')
        if not model:
            continue
        ns, path = model.split(':')
        if not only and (ns, os.path.basename(path)[:-4] + '_barrel.glb') not in USED:
            continue
        pack = f.split('/mineassault/')[0]
        yield f, Path(f'{pack}/assets/{ns}/{path}')


def main(argv):
    plots = None
    if argv[:1] == ['--plot']:
        plots = Path(argv[1])
        plots.mkdir(parents=True, exist_ok=True)
        argv = argv[2:]
    done = 0
    for f, glb in gun_paths(set(argv)):
        try:
            g = Glb(glb)
            P, N, U, M = g.triangles()
            m, d, ln = axis(g)
        except Exception as e:  # noqa: BLE001
            print('SKIP', glb.name, e)
            continue
        cut = CUT[glb.stem] * ln if glb.stem in CUT else cut_distance(P, m, d, ln)
        tp, tn, tu, tm = clip_plane(P, N, U, M, d, m, cut)
        # keep the side ahead of the cut: s = (v - m).d with d rearward => s in [0, cut]; drop the muzzle-front side
        tp, tn, tu, tm = clip_plane_front(tp, tn, tu, tm, d, m)
        if len(tp) < 12:
            print('SKIP', glb.name, 'empty', len(tp))
            continue
        write(g, glb.with_name(glb.stem + '_barrel.glb'), tp, tn, tu, tm, m, d)
        print(glb.name, 'cut %.2f of %.2f' % (cut / ln, 1), 'tris', len(tp))
        if plots:
            plot(plots / (glb.stem + '.png'), tp, P, glb.stem)
        done += 1
    print(done, 'barrels')


def clip_plane_front(tris, nrm, uv, mat, d, m):
    """Drop geometry past the muzzle plane (s < 0): keep s >= 0 by clipping with the flipped axis."""
    return clip_plane(tris, nrm, uv, mat, -d, m, 0.0)


if __name__ == '__main__':
    main(sys.argv[1:])
