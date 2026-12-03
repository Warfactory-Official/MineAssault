"""Converted gun defs (TACZ / Modular Warfare): authored recoil curves -> runtime physics facts.

Mechanism / device guessed from `action`, `pose.hold`, `flash`, mass and fire modes (packs may correct them); the
source pitch curve survives as the gun's own `recoils/<gun>.json` unit `shape`; shooter factors kept.
"""
from __future__ import annotations

import json
from pathlib import Path

SHOOTER = ('ads', 'kneel', 'prone', 'rested', 'bipod', 'fatigue', 'firstShot', 'wander')


def mechanism(gun: dict) -> str:
    mass = gun.get('massKg', 3.5)
    if gun.get('flash') == 'launcher':
        return 'recoilless'
    if gun.get('action') == 'manual':
        return 'manual'
    if (gun.get('pose') or {}).get('hold') == 'pistol' or mass < 1.6:
        return 'short_recoil'
    if mass > 12:
        return 'short_recoil' if gun.get('fireModes') == ['semi'] else 'long_stroke'
    if gun.get('action', 'open') == 'open':
        return 'long_stroke' if mass >= 6 else 'blowback'
    return 'short_stroke'


def facts(gun: dict) -> dict:
    mech = mechanism(gun)
    device = 'bare' if mech in ('recoilless', 'short_recoil', 'blowback') or gun.get('flash') in ('pistol', 'shotgun') \
        else 'flash_hider'
    recoil = gun.get('recoil') or {}
    return {'mechanism': mech, 'device': device, **{k: recoil[k] for k in SHOOTER if k in recoil}}


def shape(recoil: dict) -> list | None:
    """Source pitch curve (key midpoints) as unit `[s, gain]` pairs; None if flat."""
    keys = [(k['time'], (k['value'][0] + k['value'][1]) / 2) for k in recoil.get('pitch', [])]
    peak = max((abs(v) for _, v in keys), default=0)
    return [[round(t, 4), round(v / peak, 4)] for t, v in keys] if peak > 0 and len(keys) > 1 else None


def convert(mapack: Path) -> list[dict]:
    """Every gun / attachment weapon under `mapack` with curves -> facts (+ own shape character)."""
    converted = 0
    for path in sorted(mapack.rglob('mineassault/*/*/**/*.json')):
        d = json.loads(path.read_text())
        host = d['weapon'] if isinstance(d.get('weapon'), dict) and 'recoil' in d['weapon'] else d
        recoil = host.get('recoil')
        if not isinstance(recoil, dict) or 'pitch' not in recoil or 'mechanism' in recoil:
            continue
        ns_dir = next(p for p in path.parents if p.parent.name == 'mineassault')
        new = facts(host)
        curve = shape(recoil)
        if curve:
            rel = path.relative_to(ns_dir).with_suffix('')
            name = '/'.join(rel.parts[1:])
            out = ns_dir / 'recoils' / f'{name}.json'
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_text(json.dumps({'shape': curve}) + '\n')
            new['character'] = f'{ns_dir.name}:{name}'
        host['recoil'] = new
        path.write_text(json.dumps(d, separators=(',', ':')) + '\n')
        converted += 1
    return [{'field': 'recoil', 'definitions': converted,
             'reason': 'curves -> physics facts (malib.recoilfacts); source pitch curve kept as recoils/<gun> shape'}] \
        if converted else []
