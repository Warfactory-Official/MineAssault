"""Per-gun barrel heat: `barrel.perShot` / `barrel.tau` from calibre charge and gun mass, anchored on the M4."""
from __future__ import annotations

import json
import math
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

# Barrel = steel tube: bore = calibre diameter, OD from its profile class, length = `ballistics.barrelLength`.
# Lumped: rise/shot = eta Q / (m c) => ~ charge / mass; tau = m c / (h A) => ~ (OD^2 - bore^2) / OD (length cancels);
# equilibrium under fire ~ 1 / area. Heat spread (thermal bow) angle ~ curvature L = alpha dT L / OD => ~ L / OD.
# Anchor M4A1 (5.56x45 standard, 368 mm) = WFLib default 2 degC/shot, 120 s, spread 0.35 / wear 0.3 deg.
ANCHOR = ('5.56x45', 368)
ANCHOR_PER_SHOT = 2.0
ANCHOR_TAU = 120
SPREAD = 0.35
WEAR_SPREAD = 0.3
# mean OD under the handguard, mm (bore 5-9 mm rifles); M4 government 0.75 / 0.625 in, AKM ~15.5, HBAR / RPK ~20,
# bolt varmint 0.85 in. Estimates, no per-gun survey.
OD_MM = {'pencil': 15.5, 'standard': 17.5, 'battle': 18.5, 'heavy': 20.0, 'mg': 22.0, 'sniper': 22.5}
# pistol-calibre barrels: wall mm (Glock 17 OD ~13.5, MP5 ~16); class `big` (bore >= 12 mm long guns): OD = ratio x bore
# (M82 ~33)
WALL_MM = {'pistol': 2.3, 'smg': 3.5}
BIG_BORE = 12.0
BIG_RATIO = 2.6
PISTOL_CALIBRES = {'9x19', '9x18', '11.43x23', '7.62x25', '7.65x17', '7.65x20', '8x22', '9x21_gyurza', '4.6x30',
                   '5.7x28', '9x39', '12.7x33'}
LONG_CALIBRES = {'7.62x51', '7.62x54r', '7.92x57', '7.62x63', '7.7x56r', '6.8x51', '8.6x70', '9.3x64'}
# namespace -> class when the calibre rules leave a choice
BY_NS = {'ma_marksman': 'heavy', 'ma_snipers': 'sniper', 'ma_gpmg': 'mg', 'ma_crew': 'mg'}
BELT_LMG = 'mg'
# gun -> class, wins over the rules
CLASS = {'rpk': 'heavy', 'rpk74m': 'heavy', 'l86a2': 'heavy', 'ultimax': 'heavy', 'bar': 'heavy', 'mk12': 'heavy',
         'm249': 'mg', 'm60': 'mg', 'mg42': 'mg', 'pkm': 'mg', 'bren': 'mg', 'lewis': 'mg', 'dp27': 'mg', 'rpd': 'mg',
         'fal': 'battle', 'g3': 'battle', 'm14': 'battle', 'm14_du': 'battle', 'sks': 'pencil', 'vss': 'smg',
         'm1903a1': 'battle', 'fg42': 'battle'}
# gun -> OD mm, wins (MK19: low-pressure 40 mm tube, ratio law => 104 mm)
OD_GUN = {'mk19': 55.0}
# barrels sharing the heat (rotary)
BARRELS = {'m134': 6}
STEEL_KG_M3 = 7850
EXCLUDED = {'12ga', '40x46'}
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


def bore_mm(calibre: str) -> float:
    return float(calibre.split('x')[0])


def profile(ns: str, gun_id: str, calibre: str) -> str:
    if gun_id in CLASS:
        return CLASS[gun_id]
    if ns == 'ma_pistols':
        return 'pistol'
    if bore_mm(calibre) >= BIG_BORE:
        return 'big'
    if calibre in PISTOL_CALIBRES:
        return 'smg'
    if ns in BY_NS:
        return BY_NS[ns]
    if calibre in LONG_CALIBRES:
        return 'battle'
    if calibre in ('7.62x39', '5.45x39', '7.62x33', '7.92x33'):
        return 'pencil'
    return 'standard'


def tube(ns: str, gun_id: str, calibre: str, length_mm: float) -> tuple[float, float, float]:
    """(kg, m2 outer area, OD mm) of the barrel(s)."""
    bore, kind = bore_mm(calibre), profile(ns, gun_id, calibre)
    od = OD_GUN.get(gun_id) or (bore + 2 * WALL_MM[kind] if kind in WALL_MM else BIG_RATIO * bore if kind == 'big'
                                 else OD_MM[kind])
    n = BARRELS.get(gun_id, 1)
    kg = n * STEEL_KG_M3 * math.pi / 4 * (od ** 2 - bore ** 2) * 1e-6 * length_mm * 1e-3
    return kg, n * math.pi * od * 1e-3 * length_mm * 1e-3, od


def spec(ns: str, gun_id: str, calibre: str, length_mm: float) -> dict | None:
    if calibre not in CHARGE_G or calibre in EXCLUDED:
        return None
    kg, area, od = tube(ns, gun_id, calibre, length_mm)
    kg0, area0, od0 = tube('', '', ANCHOR[0], ANCHOR[1])
    per_shot = ANCHOR_PER_SHOT * (CHARGE_G[calibre] / CHARGE_G[ANCHOR[0]]) * (kg0 / kg)
    tau = ANCHOR_TAU * (kg / area) / (kg0 / area0)
    bow = (length_mm / od) / (ANCHOR[1] / od0)
    out = {'perShot': round(max(per_shot, 0.1), 2), 'tau': round(tau)}
    if round(bow, 2) != 1:
        out['spread'] = {'from': 150, 'to': 600, 'value': round(SPREAD * bow, 3)}
        out['wear'] = {'spread': round(WEAR_SPREAD * bow, 3)}
    return out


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
        want = spec(path.parent.parent.name, path.stem, next(iter(found)), gun['ballistics']['barrelLength'])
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
        print(f'{name:30} perShot {want["perShot"]:5.2f}  tau {want["tau"]:3d}  spread {want.get("spread", {}).get("value", SPREAD)}')
