"""Per-gun barrel heat: `barrel.perShot` / `barrel.tau` from calibre charge and gun mass, anchored on the M4."""
from __future__ import annotations

import json
from pathlib import Path

from malib.recoil import LOADS

# M4A1 (5.56x45, 3.0 kg) = WFLib default 2 degC/shot, 120 s; user-tuned SAW (7.5 kg) 1.2 / 150 falls out of the same law
ANCHOR_PER_SHOT = 2.0
ANCHOR_TAU = 120
ANCHOR_MASS = 3.0
ANCHOR_CHARGE = LOADS['5.56x45'][2]
# rise ~ charge / effective mass^0.5; cooling constant ~ effective mass^(1/3)
HEAT_MASS_EXP = 0.5
COOL_MASS_EXP = 1 / 3
# heavier-than-class barrel: multiplier on effective mass (also scales sniper / marksman fixed barrels)
HEAVY = {'rpk': 1.4, 'rpd': 1.3, 'mk12': 1.3, 'mk14': 1.2, 'm110': 1.2, 'sr25': 1.2, 'svd': 1.2, 'svds': 1.2,
         'pkm': 1.6, 'm60': 1.6, 'mg42': 1.6, 'mg3': 1.6, 'm240b': 1.6, 'hk21e': 1.6, 'bren': 1.4, 'lewis': 1.3,
         'dp27': 1.3, 'bar': 1.2}
# hand-tuned: gun -> barrel keys, win over the law
OVERRIDES: dict[str, dict] = {}
EXCLUDED = {'12ga'}
# user-detachable barrels, source-backed only (docs/GUN-PARTS.md); absent => fixed barrel. SCAR / MCX Spear (torque wrench), RPD, RPK, ACR, Bren 2 FORBIDDEN
QUICK_CHANGE = {'m249', 'm60', 'mg42', 'pkm', 'hk21e', 'm240b', 'mg3', 'ultimax', 'bren', 'aug', 'arx160', 'hk433'}
# swap seconds ~ 3 + 0.3 * mass; coop = 0.4 * self
SWAP_BASE = 3.0
SWAP_PER_KG = 0.3
SWAP_COOP = 0.4


def quick_change(ns: str, gun_id: str, mass_kg: float) -> dict:
    if gun_id not in QUICK_CHANGE:
        return {}
    own = round(SWAP_BASE + SWAP_PER_KG * mass_kg, 1)
    return {'type': f'{ns}:{gun_id}', 'swap': {'self': own, 'coop': round(own * SWAP_COOP, 1)}}


def spec(gun_id: str, calibre: str, mass_kg: float) -> dict | None:
    if calibre not in LOADS or calibre in EXCLUDED:
        return None
    if gun_id in OVERRIDES:
        return OVERRIDES[gun_id]
    mass = mass_kg * HEAVY.get(gun_id, 1)
    per_shot = ANCHOR_PER_SHOT * (LOADS[calibre][2] / ANCHOR_CHARGE) * (ANCHOR_MASS / mass) ** HEAT_MASS_EXP
    tau = ANCHOR_TAU * (mass / ANCHOR_MASS) ** COOL_MASS_EXP
    return {'perShot': round(max(per_shot, 0.1), 2), 'tau': round(tau)}


def apply_packs(root: Path, specs: Path, write: bool) -> list[tuple[str, dict, dict | None]]:
    calibres: dict[str, set[str]] = {}
    for path in specs.glob('*.json'):
        for gid, g in json.loads(path.read_text()).get('guns', {}).items():
            if isinstance(g, dict) and 'calibre' in g:
                calibres.setdefault(gid, set()).add(g['calibre'])
    rows = []
    for path in sorted(root.glob('ma_defaults_*/mineassault/*/guns/*.json')):
        gun = json.loads(path.read_text())
        found = calibres.get(path.stem, set())
        if len(found) != 1 or 'massKg' not in gun:
            continue
        want = spec(path.stem, next(iter(found)), gun['massKg'])
        if want is None:
            continue
        want = {**want, **quick_change(path.parent.parent.name, path.stem, gun['massKg'])}
        have = gun.get('barrel')
        merged = {**(have or {}), **want}
        if merged == have:
            continue
        rows.append((f'{path.parent.parent.name}/{path.stem}', want, have))
        if write:
            gun['barrel'] = merged
            path.write_text(json.dumps(gun, indent=2) + '\n')
    return rows


if __name__ == '__main__':
    import sys
    root = Path(__file__).resolve().parents[2] / 'content/packs'
    for name, want, have in apply_packs(root, Path(__file__).parent / 'specs', '--write' in sys.argv):
        print(f'{name:30} perShot {want["perShot"]:5.2f}  tau {want["tau"]:3d}')
