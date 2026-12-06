"""Rail clamp channel centre: rays +-X from the mount line at mid channel depth onto both jaws' inner faces. Bounds of
the clamp face are skewed by one-sided levers / nuts / knobs (TA33 7.1 mm, Romeo 8T 5.8 mm off)."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib.stroke import first_hit

JAWS = (17.0, 32.0)  # mm: jaw gap accepted (1913 at mid depth ~21; cross bolts / screws in the channel => narrower)
MIN_RAYS = 3
MAX_SPREAD = 1.0  # mm: median absolute deviation of the per-ray centres
CREST_HALF = 10.6  # mm: jawless base => sight axis within it = over the rail (beyond: side mount, PSO-1 32.6)


def centre(tris: np.ndarray, y: float, z0: float, z1: float, x0: float = 0.0, mm: float = 1.0) -> float | None:
    """Channel centre x in `tris`' frame (X lateral, Y up, clamp along Z over [z0, z1]), rays from `x0` at height `y`
    +-1 mm; `mm` = millimetres per frame unit. None: jaws not found both sides."""
    zs = np.linspace(z0, z1, 13)[1:-1]
    o = np.array([[x0, y + dy / mm, z] for z in zs for dy in (-1.0, 0.0, 1.0)])
    r = first_hit(tris, o, [1.0, 0.0, 0.0]) * mm
    l = first_hit(tris, o, [-1.0, 0.0, 0.0]) * mm
    w = r + l
    ok = np.isfinite(w) & (w > JAWS[0]) & (w < JAWS[1])
    if ok.sum() < MIN_RAYS:
        return None
    c = (r[ok] - l[ok]) / 2
    if np.median(np.abs(c - np.median(c))) > MAX_SPREAD:
        return None
    return x0 + float(np.median(c)) / mm


def shipped(def_path: Path, write: bool, tolerance: float = 0.2) -> str:
    """Shipped rail attachment: `mount` + `mount_end` moved along mount X onto the channel centre, jawless base => onto
    the `sight_lens` axis (mm off > tolerance)."""
    from glb_format import read_doc, replace_doc
    from malib.gltf import Gltf
    from malib.rig import metres_per_unit
    definition = json.loads(def_path.read_text())
    ns, rel = definition['model'].split(':', 1)
    glb = def_path.parents[3] / 'assets' / ns / rel
    model = Gltf(glb)
    world = model.world()
    roles = {}
    for i, n in enumerate(model.nodes):
        role = (n.get('extras') or {}).get('mineassaultRole')
        if role in ('mount', 'mount_end', 'sight_lens'):
            roles.setdefault(role, i)
    name = def_path.stem
    if 'mount_end' not in roles:
        return f'{name}: no mount_end (fixed socket)'
    mm = metres_per_unit(definition) * 1000
    inverse = np.linalg.inv(world[roles['mount']])
    tris = []
    for i, n in enumerate(model.nodes):
        if 'mesh' not in n:
            continue
        m = inverse @ world[i]
        for p in model.doc['meshes'][n['mesh']]['primitives']:
            if 'indices' not in p:
                continue
            v = model.accessor(p['attributes']['POSITION'])
            tris.append((v @ m[:3, :3].T + m[:3, 3])[model.accessor(p['indices']).reshape(-1, 3).astype(int)] * mm)
    end = (inverse @ world[roles['mount_end']])[:3, 3] * mm
    c = centre(np.concatenate(tris), 0.0, 0.0, end[2])
    how = 'channel centre'
    if c is None and 'sight_lens' in roles:
        c, how = float((inverse @ world[roles['sight_lens']])[0, 3] * mm), 'sight axis (no jaws)'
        if abs(c) > CREST_HALF:
            return f'{name}: sight axis {c:+.2f} mm = side mount, kept'
    if c is None:
        return f'{name}: no channel (jaws not both found), kept'
    if abs(c) <= tolerance:
        return f'{name}: centred ({c:+.2f} mm)'
    if write:
        doc = read_doc(glb)
        shift = world[roles['mount']][:3, :3] @ np.array([c / mm, 0.0, 0.0])  # model frame
        parents = {child: p for p, n in enumerate(model.nodes) for child in n.get('children', [])}
        for slot in (roles['mount'], roles['mount_end']):
            if slot == roles['mount_end'] and roles['mount'] in model.ancestors(slot):
                continue  # rides the mount
            node = doc['nodes'][slot]
            if 'matrix' in node:
                raise ValueError(f'{name}: {node["name"]} has a matrix, not TRS')
            parent = parents.get(slot)
            local = shift if parent is None else np.linalg.inv(world[parent][:3, :3]) @ shift
            node['translation'] = [round(float(a + b), 9) for a, b in zip(node.get('translation', [0, 0, 0]), local)]
        tmp = glb.with_suffix('.glb.tmp')
        tmp.write_bytes(replace_doc(glb, doc))
        tmp.replace(glb)
    return f'{name}: mount {c:+.2f} mm off the {how}' + (' -> moved' if write else '')
