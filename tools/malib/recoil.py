"""Per-gun recoil calibration: free-recoil impulse / mass^0.4, anchored on the M4."""
from __future__ import annotations

import copy
import json
from pathlib import Path

# calibre -> (bullet g, muzzle m/s, powder charge g); impulse = v * (bullet + 1.5 charge) / 1000 Ns
LOADS = {
    '5.56x45': (4.0, 940, 1.7), '5.45x39': (3.4, 900, 1.5), '5.8x42': (4.2, 930, 1.7),
    '7.62x39': (7.9, 715, 1.6), '7.62x33': (7.1, 600, 0.9), '7.92x33': (8.1, 685, 1.6),
    '7.62x51': (9.7, 840, 2.8), '7.62x54r': (9.6, 830, 3.0), '7.62x63': (9.7, 850, 3.3),
    '7.92x57': (12.8, 760, 3.0), '7.7x56r': (11.3, 745, 3.0), '6.8x51': (8.7, 910, 3.0),
    '9.3x64': (18.5, 790, 4.5), '8.6x70': (16.2, 900, 5.5), '12.7x99': (42, 890, 14),
    '12.7x108': (48, 820, 17), '12.7x33': (20, 450, 1.2),    '11.43x23': (14.9, 255, 0.35), '9x19': (8.0, 380, 0.4), '9x18': (6.1, 330, 0.25),
    '9x39': (16.2, 290, 1.0), '4.6x30': (2.0, 700, 0.5), '5.7x28': (2.0, 715, 0.45),
    '7.62x25': (5.5, 500, 0.5), '7.65x17': (4.6, 290, 0.2), '7.65x20': (5.4, 350, 0.25),
    '8x22': (6.5, 320, 0.3),
    '9x33r': (10.2, 440, 1.0), '11.43x33r': (18, 580, 2.5),
    '14.5x114': (64, 1000, 22), '20x82': (90, 900, 25), '25x59b': (110, 750, 30),
}
# built-in mitigation (brake, recoil-operated action, hydraulic buffer): gun -> factor on the target, both directions
DAMPING = {'m82a1': 0.5, 'xm109': 0.5, 'gm6_lynx': 0.55, 'hecate2': 0.6, 'ntw20': 0.5, 'm93': 0.65, 'trex': 0.6}
# M4A1: 5.56x45, 3.0 kg, peak pitch 1.44 deg; shotguns excluded (pellet model)
ANCHOR_DEG = 1.44
MASS_EXP = 0.4


def impulse(calibre: str) -> float:
    bullet, v, charge = LOADS[calibre]
    return v * (bullet + 1.5 * charge) / 1000


def target_pitch(calibre: str, mass_kg: float) -> float:
    return ANCHOR_DEG * (impulse(calibre) / mass_kg ** MASS_EXP) / (impulse('5.56x45') / 3.0 ** MASS_EXP)


def peak_pitch(recoil: dict) -> float:
    return max(abs(v) for key in recoil['pitch'] for v in key['value'])


def calibrate(recoil: dict, calibre: str, mass_kg: float, damping: float | None = None) -> dict:
    """Curves scaled up (never down) to the calibre / mass target peak pitch; `damping` => set to target x damping.
    Idempotent."""
    if calibre not in LOADS or 'flip' in recoil:
        return recoil
    ratio = target_pitch(calibre, mass_kg) * (damping or 1) / peak_pitch(recoil)
    if (abs(ratio - 1) < 0.01) if damping else (ratio <= 1.01):
        return recoil
    out = copy.deepcopy(recoil)
    for axis in ('pitch', 'yaw'):
        for key in out[axis]:
            key['value'] = [round(v * ratio, 6) for v in key['value']]
    return out


# Handguns: recoil goes through the arms, so the muzzle flips (weapon-only `flip`) while the camera climbs less and
# returns fast. Camera curve: time x CAMERA_TIME, pitch x CAMERA_PITCH, yaw x CAMERA_YAW. Flip pitch = FLIP_DEG at the
# 9x19 / 0.95 kg reference, x impulse / sqrt(mass) ratio. Marker = `recoil.flip` present => profiled once.
HANDGUN_FAMILIES = {'pistol', 'python', 'python_gb', 'python_nk', 'rhino', 'agl'}
CAMERA_TIME = 0.65
CAMERA_PITCH = 0.6
CAMERA_YAW = 0.4
FLIP_DEG = 3.0
FLIP_YAW_SHARE = 0.25
FLIP_ATTACK = 0.03
FLIP_DECAY = 0.06


def handgun(recoil: dict, calibre: str, mass_kg: float) -> dict:
    if 'flip' in recoil or calibre not in LOADS:
        return recoil
    out = copy.deepcopy(recoil)
    for axis, scale in (('pitch', CAMERA_PITCH), ('yaw', CAMERA_YAW)):
        for key in out[axis]:
            key['time'] = round(key['time'] * CAMERA_TIME, 6)
            key['value'] = [round(v * scale, 6) for v in key['value']]
    ratio = (impulse(calibre) / mass_kg ** 0.5) / (impulse('9x19') / 0.95 ** 0.5)
    pitch = round(FLIP_DEG * ratio, 2)
    out['flip'] = {'pitch': pitch, 'yaw': round(pitch * FLIP_YAW_SHARE, 2), 'attack': FLIP_ATTACK,
                   'decay': FLIP_DECAY}
    out['visual'] = {'kick': {'gain': 0.0048, 'omega': 45, 'rise': 0.8}, 'roll': {'gain': 0.96}}  # no shoulder push
    return out


# Shotguns: donor camera curves are mild (pellet model) => viewmodel `visual` sized by absolute shove, not by camera
# degrees. 12ga pump at 3.6 kg: KICK_M / ROLL_DEG; x (3.6 / mass)^MASS_EXP; x SELF_LOADING_SHARE off pump.
SHOTGUN_VISUAL = {'12ga': (0.06, 4.2), '23x75r': (0.096, 6.0)}
SELF_LOADING_SHARE = 0.6
VISUAL_CAP = 1.25


def shotgun(recoil: dict, calibre: str, mass_kg: float, pump: bool) -> dict:
    if 'visual' in recoil or calibre not in SHOTGUN_VISUAL:
        return recoil
    kick, roll = (v * (3.6 / mass_kg) ** MASS_EXP * (1 if pump else SELF_LOADING_SHARE) for v in SHOTGUN_VISUAL[calibre])
    peak = peak_pitch(recoil)
    out = copy.deepcopy(recoil)
    out['visual'] = {'kick': {'gain': round(kick / peak, 5), 'max': round(kick * VISUAL_CAP, 4)},
                     'roll': {'gain': round(roll / peak, 4), 'max': round(roll * VISUAL_CAP, 2)}}
    return out


def apply_packs(root: Path, specs: Path, write: bool) -> list[tuple[str, float, float]]:
    calibres: dict[str, set[str]] = {}
    families: dict[str, set[str]] = {}
    for spec in specs.glob('*.json'):
        for gid, g in json.loads(spec.read_text()).get('guns', {}).items():
            if isinstance(g, dict) and 'calibre' in g:
                calibres.setdefault(gid, set()).add(g['calibre'])
                families.setdefault(gid, set()).add(g.get('family'))
    rows = []
    for path in sorted(root.glob('ma_defaults_*/mineassault/*/guns/*.json')):
        gun = json.loads(path.read_text())
        found = calibres.get(path.stem, set())
        if 'recoil' not in gun or len(found) != 1 or 'massKg' not in gun:
            continue
        before = peak_pitch(gun['recoil'])
        if families[path.stem] <= HANDGUN_FAMILIES:
            scaled = handgun(gun['recoil'], next(iter(found)), gun['massKg'])
        elif found <= set(SHOTGUN_VISUAL):
            scaled = shotgun(gun['recoil'], next(iter(found)), gun['massKg'], families[path.stem] == {'pump'})
        else:
            scaled = calibrate(gun['recoil'], next(iter(found)), gun['massKg'], DAMPING.get(path.stem))
        if scaled is gun['recoil']:
            continue
        rows.append((f'{path.parent.parent.name}/{path.stem}', before, peak_pitch(scaled)))
        if write:
            gun['recoil'] = scaled
            path.write_text(json.dumps(gun, indent=2) + '\n')
    return rows


if __name__ == '__main__':
    import sys
    root = Path(__file__).resolve().parents[2] / 'content/packs'
    for name, a, b in apply_packs(root, Path(__file__).parent / 'specs', '--write' in sys.argv):
        print(f'{name:28} {a:5.2f} -> {b:5.2f}  x{b / a:.2f}')
