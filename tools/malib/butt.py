"""`butt` (shoulder contact) from the stock mesh at rest: buttplate = rear profile (max depth along muzzle -> breech per
BIN of height) run around the rearmost point; butt = run centre on the plate surface, lateral centre of the plate.
`ma.py butt`, `assetcheck` warning, add-on Place butt, wfap `place_butt`.

Measured 2026-11-27, 194 default guns, 171 shipped butts: offset (side / up / back) p50 0 / 13 / 4 mm, p90 1 / 48 /
10 mm (Sketchfab prior = bore height); golden AKs <= 16 mm. Flagged: stg44, mp38 (butt in air off the mesh), sten,
thompson, owen, vz61 (above the plate), r700; mac10 stocked without butt. Launchers (tube behind the shoulder) and
stockless guns (rear of `grip_right` < STOCK m: pistols <= 0.112, Sten 0.134) => none.
"""
from __future__ import annotations

from datetime import datetime, timezone
import os
from pathlib import Path
import shutil

import numpy as np

from glb_format import read_doc, replace_doc
from malib import assetcheck, irons, preview
from malib.gltf import Gltf, quaternion_from_rotation
from malib.grips import BACKUPS
from malib.reference import metres_per_unit

# m: plate = rear profile run within RUN of the rearmost point (gaps <= 2 BIN), lateral bbox of its last SLICE
BIN, RUN, SLICE, REGION = 0.005, 0.06, 0.01, 0.15
STOCK = 0.12
# barycentric samples per triangle: sparse low-poly plates leave whole bins empty
WEIGHTS = np.array([(i, j, 8 - i - j) for i in range(9) for j in range(9 - i)], dtype=np.float64) / 8
# m: shipped butt farther off the probe => off the stock (vertical: past the slice half-height)
DEPTH, LATERAL = 0.02, 0.02
# subtrees not part of the resting gun outline
LOOSE = ('mag_drop', 'held_round', 'bipod')


def load(path):
    return Gltf(path, *assetcheck.buffer_bytes(path))


def launcher(definition):
    return definition.get('flash') == 'launcher' or \
        (definition.get('thirdPerson') or {}).get('animation', '').split(':')[-1] == 'rpg'


def probe(model: Gltf, definition: dict):
    """{'at': model-space point, 'rotation': model-space 3x3 (-Z to muzzle, +Y up), 'half': plate half-height m,
    'front': plate centre ahead of the rearmost point m, 'rear': m behind grip_right} | {'stockless': rear} |
    None (no muzzle / breech / mesh, launcher)."""
    world = model.world()
    frames = irons.model_frames(model, world)
    if 'muzzle' not in frames or 'breech' not in frames or launcher(definition):
        return None
    if (definition.get('pose') or {}).get('hold') == 'pistol':
        return {'stockless': 0.0}
    mpu = metres_per_unit(definition)
    scene = {d for r in model.doc['scenes'][model.doc.get('scene', 0)]['nodes'] for d in model.descendants(r)}
    loose = {d for slot, n in enumerate(model.nodes) if (n.get('extras') or {}).get(assetcheck.ROLE) in LOOSE
             for d in model.descendants(slot)} | (set(range(len(model.nodes))) - scene)
    hide = [n for _, n in assetcheck.node_refs('guns', definition)] + \
        [model.nodes[s].get('name') for s in loose if model.nodes[s].get('name')]
    grip = frames.get('grip_right')
    return plate(irons.model_mesh(model, world, hide).tris, frames['breech'][0], frames['muzzle'][0],
                 None if grip is None else grip[0], mpu, np.array([0.0, 1.0, 0.0]))


def plate(tris, breech, muzzle, grip, mpu, vertical):
    """probe over triangles (T, 3, 3) in any space; `vertical` = that space's up (glTF +Y, Blender +Z). Rotation
    columns = (side, up, back)."""
    if not len(tris):
        return None
    back = breech - muzzle
    back /= np.linalg.norm(back)
    up = vertical - back * (back @ vertical)
    up /= np.linalg.norm(up)
    side = np.cross(up, back)
    end = ((tris.reshape(-1, 3) - breech) @ back).max() * mpu
    rear = end - (grip - breech) @ back * mpu if grip is not None else end
    if rear < STOCK:
        return {'stockless': float(rear)}
    tail = tris[(((tris - breech) @ back).max(axis=1) * mpu > end - REGION)]
    rel = np.einsum('wk,tkc->twc', WEIGHTS, tail).reshape(-1, 3) - breech
    s, x, y = rel @ back * mpu, rel @ side * mpu, rel @ up * mpu
    bins = np.floor(y / BIN).astype(np.int64)
    profile = {}
    for b, d in zip(bins, s):
        profile[b] = max(profile.get(b, -np.inf), d)
    start = bins[s.argmax()]
    run = [start, start]
    for step in (-1, 1):
        b = start
        while any(profile.get(b + step * k, -np.inf) >= end - RUN for k in (1, 2)):
            b += step if profile.get(b + step, -np.inf) >= end - RUN else 2 * step
        run[step > 0] = b
    centre = (run[0] + run[1]) // 2
    depth = max(profile.get(centre + k, -np.inf) for k in (-1, 0, 1))
    if not np.isfinite(depth):
        depth = end
    plate = (bins >= run[0]) & (bins <= run[1]) & (s > np.vectorize(profile.get)(bins) - SLICE)
    cx = (x[plate].min() + x[plate].max()) / 2
    lo, hi = run[0] * BIN, (run[1] + 1) * BIN
    at = breech + (back * depth + side * cx + up * (lo + hi) / 2) / mpu
    rotation = np.column_stack([side, up, back])
    return {'at': at, 'rotation': rotation, 'half': float((hi - lo) / 2), 'front': float(end - depth),
            'rear': float(rear)}


def offset(model: Gltf, definition: dict, found: dict):
    """Shipped butt - probe in (lateral, vertical, depth) m; None without a butt."""
    slot = next((i for i, n in enumerate(model.nodes) if (n.get('extras') or {}).get(assetcheck.ROLE) == 'butt'), None)
    if slot is None:
        return None
    d = (model.world()[slot][:3, 3] - found['at']) @ found['rotation'] * metres_per_unit(definition)
    return d


def problems(model: Gltf, definition: dict) -> list[str]:
    """Warnings: stocked gun without butt, butt off the stock, stockless gun with butt."""
    found = probe(model, definition)
    has = any((n.get('extras') or {}).get(assetcheck.ROLE) == 'butt' for n in model.nodes)
    if found is None:
        return []
    if 'stockless' in found:
        return ['butt on a stockless gun (rear of grip_right {:.3f} m < {} m): third person seats the stock end on '
                'the shoulder'.format(found['stockless'], STOCK)] if has else []
    if not has:
        return ['no butt: stock {:.2f} m behind grip_right => pistol pocket + pistol_default set => '
                '`ma.py butt --write`'.format(found['rear'])]
    lateral, vertical, depth = offset(model, definition, found)
    if not -DEPTH <= depth <= found['front'] + DEPTH or abs(lateral) > LATERAL or abs(vertical) > found['half']:
        return [f'butt off the stock end: {lateral:+.3f} / {vertical:+.3f} / {depth:+.3f} m (side / up / back) '
                'from the probe => `ma.py butt --write`']
    return []


def apply(path: Path, definition: dict, stamp: str, move: bool) -> dict | None:
    """Add (or with `move` re-place) the butt frame under the gun root; file rewritten only when changed.
    -> {'added' | 'moved': [x, y, z] model}, None unchanged."""
    model = load(path)
    found = probe(model, definition)
    if found is None or 'stockless' in found:
        return None
    doc = read_doc(path)
    slot = next((i for i, n in enumerate(doc['nodes']) if (n.get('extras') or {}).get(assetcheck.ROLE) == 'butt'), None)
    if slot is not None and (not move or not problems(model, definition)):
        return None
    world = model.world()
    root = next(i for i, n in enumerate(model.nodes) if (n.get('extras') or {}).get(assetcheck.ROLE) == 'root') \
        if slot is None else model.parents[slot]
    parent = world[root] if root >= 0 else np.eye(4)
    target = np.eye(4)
    target[:3, :3], target[:3, 3] = found['rotation'], found['at']
    local = np.linalg.inv(parent) @ target
    basis = local[:3, :3]
    scale = np.linalg.norm(basis, axis=0)
    trs = {'translation': [float(v) for v in local[:3, 3]],
           'rotation': [float(v) for v in quaternion_from_rotation(basis / scale)]}
    if not np.allclose(scale, 1, atol=1e-6):
        trs['scale'] = [float(v) for v in scale]
    if slot is None:
        doc['nodes'].append({'name': 'ma_butt', **trs, 'extras': {assetcheck.ROLE: 'butt'}})
        doc['nodes'][root].setdefault('children', []).append(len(doc['nodes']) - 1)
        verb = 'added'
    else:
        node = doc['nodes'][slot]
        if 'matrix' in node:
            raise ValueError(f'{path}: butt matrix node (TRS expected)')
        node.pop('scale', None)
        node.update(trs)
        verb = 'moved'
    pack, _ = assetcheck.pack_of(path)
    backup = BACKUPS / pack.name / path.relative_to(pack).with_name(f'{path.name}.{stamp}')
    backup.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(path, backup)
    part = path.with_name(path.name + '.part')
    part.write_bytes(replace_doc(path, doc))
    os.replace(part, path)
    return {verb: [float(v) for v in found['at']]}


def command(paths: list[Path], write: bool, move: bool) -> dict:
    """{model: problems | change} over model files / pack folders (gun models)."""
    stamp, scan = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'), object()
    models = sorted({m for p in paths for m in (assetcheck.pack_models(p.resolve()) if p.is_dir() else [p.resolve()])
                     if any(kind == 'guns' and field == 'model' for kind, _, _, _, field in assetcheck.users(m, scan))})
    out = {}
    for m in models:
        _, definition = preview.gun_def(m, scan)
        if write:
            if (done := apply(m, definition, stamp, move)) is not None:
                out[str(m)] = done
        elif found := problems(load(m), definition):
            out[str(m)] = found
    return out
