"""Gun `ballistics.barrelLength` (mm): real spec by gun id (`specs/barrels.json`), else model estimate.

Model: `breech` off the `cheek` plane (authored, e.g. Nakara) => breech -> muzzle. Synthesized breech (on the cheek
plane: every MW / TACZ real-world gun) unusable; estimate (survey 2026-10-06, 90 real guns): chamber node (`bullet_in_barrel` / `bullet_in_chamber` / `chamber`) -> muzzle along the bore, median 0.98,
82% within 20%; else `mag_socket` -> muzzle / 1.10, 57% within 20%; clamped to [0.29, 0.58] x butt -> muzzle (real
p10..p90); else 0.44 x butt -> muzzle. No butt and no estimate => field left absent (calibre reference barrel).
An authored `barrelLength` is kept.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib.gltf import Gltf

SPEC = json.loads((Path(__file__).parent / 'specs' / 'barrels.json').read_text())
CHAMBER = ('bullet_in_barrel', 'bullet_in_chamber', 'chamber')
MAG_BIAS = 1.10
RATIO = (0.29, 0.58)
RATIO_MEDIAN = 0.44


def estimate(glb: Path, metres_per_unit: float):
    """(mm, source) or (None, reason)."""
    g = Gltf(glb)
    world = g.world()
    roles, names = {}, {}
    for i, n in enumerate(g.nodes):
        role = (n.get('extras') or {}).get('mineassaultRole')
        if role:
            roles.setdefault(role, i)
        names.setdefault(n.get('name', '').lower(), i)
    if 'muzzle' not in roles or 'breech' not in roles:
        return None, 'no bore'
    at = lambda i: world[i][:3, 3]
    muzzle = at(roles['muzzle'])
    bore = muzzle - at(roles['breech'])
    u = bore / np.linalg.norm(bore)
    mm = lambda i: float((muzzle - at(i)) @ u) * metres_per_unit * 1000
    oal = mm(roles['butt']) if 'butt' in roles else None
    chamber = next((names[k] for k in CHAMBER if k in names), None)
    authored = 'cheek' in roles and abs(float((at(roles['cheek']) - at(roles['breech'])) @ u)) * metres_per_unit > 1e-3
    if authored:
        value, source = float(np.linalg.norm(bore)) * metres_per_unit * 1000, 'breech'
    elif chamber is not None:
        value, source = mm(chamber), 'chamber'
    elif 'mag_socket' in roles:
        value, source = mm(roles['mag_socket']) / MAG_BIAS, 'magazine'
    elif oal is not None:
        return round(RATIO_MEDIAN * oal), 'ratio'
    else:
        return None, 'no estimate'
    if oal is not None and not authored:
        value = min(max(value, RATIO[0] * oal), RATIO[1] * oal)
    return (round(value), source) if value > 0 else (None, 'behind muzzle')


def apply(pack: Path):
    """Writes `ballistics.barrelLength` into every gun def of `pack`; report {source: [ids]}."""
    report = {}
    for f in sorted(pack.glob('mineassault/*/guns/**/*.json')):
        d = json.loads(f.read_text())
        gid = f.stem
        ballistics = d.setdefault('ballistics', {})
        if 'barrelLength' in ballistics:
            report.setdefault('authored', []).append(gid)
            continue
        if gid in SPEC:
            value, source = SPEC[gid], 'spec'
        else:
            ns, path = d['model'].split(':', 1)
            scale = ((d.get('display') or {}).get('thirdPerson') or {}).get('scale', [1])[0]
            value, source = estimate(pack / 'assets' / ns / path, 0.09375 * scale)
        report.setdefault(source, []).append(gid)
        if value is None:
            if not ballistics:
                del d['ballistics']
            continue
        ballistics['barrelLength'] = value
        f.write_text(json.dumps(d, indent=1, ensure_ascii=False) + '\n')
    return report
