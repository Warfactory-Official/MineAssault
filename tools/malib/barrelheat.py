"""Per-gun barrel heat: `barrel.perShot` / `barrel.tau` from calibre charge and gun mass, anchored on the M4."""
from __future__ import annotations

import json
from pathlib import Path

# calibre -> powder charge g
# TODO: duplicate of RecoilPhysics.CHARGE_G until barrel heat moves to the runtime
CHARGE_G = {
    '5.56x45': 1.7, '5.45x39': 1.5, '5.8x42': 1.7, '7.62x39': 1.6, '7.62x33': 0.9, '7.92x33': 1.6,
    '7.62x51': 3.0, '7.62x54r': 3.1, '7.62x63': 3.3, '7.92x57': 3.0, '7.7x56r': 3.0, '6.8x51': 3.0,
    '9.3x64': 4.5, '8.6x70': 5.5, '12.7x99': 15.2, '12.7x108': 17.0, '12.7x33': 1.2, '11.43x23': 0.35,
    '9x19': 0.39, '9x18': 0.25, '9x39': 0.7, '9x21_gyurza': 0.43, '4.6x30': 0.5, '5.7x28': 0.45, '7.62x25': 0.5,
    '7.65x17': 0.2, '7.65x20': 0.25, '8x22': 0.3, '9x33r': 1.0, '11.43x33r': 2.5, '14.5x114': 22.0,
    '20x82': 25.0, '25x59b': 30.0, '13.9x99b': 13.0, '13.2x92sr': 13.0, '12.7x55': 2.5, '20x138b': 43.0,
    '20x110': 31.0, '40x53': 4.0, '40x46': 0.33, '12ga': 1.8, '23x75r': 3.0,
}

# M4A1 (5.56x45, 3.0 kg) = WFLib default 2 degC/shot, 120 s; user-tuned SAW (7.5 kg) 1.2 / 150 falls out of the same law
ANCHOR_PER_SHOT = 2.0
ANCHOR_TAU = 120
ANCHOR_MASS = 3.0
ANCHOR_CHARGE = CHARGE_G['5.56x45']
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
# value = spare barrel kg (`spareKg`; barrel + handle, M60 + gas cylinder / bipod); manufacturer / manual figures, ultimax
# hk433 arx160 aug estimated
QUICK_CHANGE = {'m249': 1.5, 'm60': 3.7, 'mg42': 1.8, 'pkm': 2.4, 'hk21e': 1.7, 'm240b': 3.0, 'mg3': 1.8,
                'ultimax': 1.0, 'bren': 2.7, 'aug': 1.1, 'arx160': 1.0, 'hk433': 1.0}
# swap seconds ~ 3 + 0.3 * mass; coop = 0.4 * self
SWAP_BASE = 3.0
SWAP_PER_KG = 0.3
SWAP_COOP = 0.4


def quick_change(ns: str, gun_id: str, mass_kg: float) -> dict:
    if gun_id not in QUICK_CHANGE:
        return {}
    own = round(SWAP_BASE + SWAP_PER_KG * mass_kg, 1)
    return {'type': f'{ns}:{gun_id}', 'swap': {'self': own, 'coop': round(own * SWAP_COOP, 1)},
            'spareKg': QUICK_CHANGE[gun_id]}


def spec(gun_id: str, calibre: str, mass_kg: float) -> dict | None:
    if calibre not in CHARGE_G or calibre in EXCLUDED:
        return None
    if gun_id in OVERRIDES:
        return OVERRIDES[gun_id]
    mass = mass_kg * HEAVY.get(gun_id, 1)
    per_shot = ANCHOR_PER_SHOT * (CHARGE_G[calibre] / ANCHOR_CHARGE) * (ANCHOR_MASS / mass) ** HEAT_MASS_EXP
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
