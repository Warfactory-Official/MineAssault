#!/usr/bin/env python3
"""
Built-in underbarrel pack ``ma_underbarrel`` (content/T1/ma_underbarrel): placeholder models, defs, lang; attachment
``weapon`` fired from its own ``muzzle`` (PACK_FORMAT Attachment). Rounds = WFLib ``40x46`` / ``12ga``.

Models procedural, metric (display thirdPerson 1/0.09375 => 1 unit = 1 m). ``mount`` = rail contact (top), -Z forward;
``mount_end`` 0.1 m ahead (rail footprint); ``muzzle`` at the bore exit, ``grab`` / ``pump_grab`` support hand in its
actions, ``grip_left`` / ``grip_right`` hands while armed, ``eject`` breech. M203 ladder sight: ``aperture``
(``sight_rear``, slides up ``leaf``) -> ``post`` (``sight_front``). Clips move ``barrel`` (M203) / ``pump`` (Masterkey).

``--tacz DIR``: also fit both to TACZ rifles' ``grip`` slot (``RIFLES``; vertical-grip placement copied) and add the
``requires``; the testing view links an ``incoming`` candidate => rerun after a reconversion.

  python3 tools/underbarrel.py [--out DIR] [--tacz content/testing/tz_tacz.tacz_default_gun]
"""
from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

import numpy as np

from grenades import Doc, Mesh, box, cylinder, swatch_png, third_person, MW_UNIT

ROOT = Path(__file__).resolve().parents[1]
PACK = 'ma_underbarrel'
NS = 'ma_underbarrel'
DARK = 0x2B2D2A
STEEL = 0x5A5D5E
TAN = 0x7A6A4F
RIFLES = ['m4a1', 'hk416d', 'm16a4', 'scar_l', 'g36k']
# Placement of the vertical grip the underbarrel replaces (rail handguard shown).
PLACEMENT_FROM = 'tz_tacz:attachment/grip_vertical_military'


def tube_z(m: Mesh, r, z0, z1, k, y=0.0, x=0.0):
    """Cylinder along Z from z0 to z1, axis at (x, y): grenades' Y cylinder turned -90 deg about X."""
    tmp = Mesh()
    cylinder(tmp, r, -z0, -z1, k, centre=(x, y))
    p, n, uv, idx = tmp.arrays()
    turn = np.array([[1, 0, 0], [0, 0, 1], [0, -1, 0]], np.float32)
    m.add(p @ turn.T, n @ turn.T, uv, idx.astype(np.uint32))


# Clip -> (t s, moving node z m) keys. M203: barrel slides forward to open the breech (case falls clear), round in,
# slides back. Masterkey: pump travel back.
M203_OPEN, PUMP_BACK = -0.09, 0.07
M203_CLIPS = {'loadStart': [(0, 0), (0.45, M203_OPEN), (1.8, M203_OPEN)],
              'loadEnd': [(0, M203_OPEN), (0.4, 0), (0.6, 0)],
              'unload': [(0, 0), (0.45, M203_OPEN), (1.2, M203_OPEN), (1.6, 0)]}
RACK = [(0, 0), (0.18, PUMP_BACK), (0.36, 0)]
SHOTGUN_CLIPS = {'cycle': RACK, 'loadStart': [(0, 0), (0.3, 0)], 'loadLoop': [(0, 0), (0.55, 0)],
                 'loadEnd': RACK, 'unload': [(0, 0), (1.2, 0)]}


def clips(doc: Doc, node, table):
    for name, keys in table.items():
        doc.animation(name, [(node, 'translation', [(t, (0, 0, z)) for t, z in keys])])


def animations(table):
    return {name: {'clip': name, 'start': 0, 'end': keys[-1][0]} for name, keys in table.items()}


# M203 ladder sight right of the handguard (left => support arm across the line): line (SX, SY) from aperture
# (z LEAF_Z) to post (z POST_Z); aperture slides up its leaf (runtime, per zero step), rest = level with the post.
SX, SY, LEAF_Z, POST_Z, LEAF_H = 0.058, 0.045, 0.12, 0.02, 0.10


def m203(doc: Doc, root, mat):
    m = Mesh()
    box(m, (-0.016, -0.014, -0.07), (0.016, 0.0, 0.09), 1)          # rail clamp
    box(m, (-0.027, -0.070, 0.04), (0.027, -0.012, 0.165), 0)        # receiver
    box(m, (-0.005, -0.105, 0.11), (0.005, -0.070, 0.125), 1)        # trigger
    box(m, (-0.004, -0.112, 0.09), (0.004, -0.106, 0.16), 1)         # guard
    box(m, (0.027, -0.035, 0.04), (SX + 0.004, -0.025, 0.07), 1)     # sight bracket
    box(m, (SX - 0.004, -0.035, 0.04), (SX + 0.004, SY - 0.010, 0.07), 1)  # riser
    box(m, (SX - 0.004, SY - 0.016, POST_Z - 0.006), (SX + 0.004, SY - 0.010, LEAF_Z + 0.008), 1)  # sight beam
    box(m, (SX - 0.0015, SY - 0.010, POST_Z - 0.0025), (SX + 0.0015, SY - 0.0003, POST_Z + 0.0025), 2)  # post
    for side in (-1, 1):                                              # post ears
        box(m, (SX + side * 0.0045 - 0.001, SY - 0.010, POST_Z - 0.003),
            (SX + side * 0.0045 + 0.001, SY + 0.004, POST_Z + 0.003), 1)
    b = Mesh()
    tube_z(b, 0.025, 0.10, -0.205, 0, y=-0.040)                      # barrel
    tube_z(b, 0.019, -0.205, -0.215, 1, y=-0.040)                    # crown
    frames(doc, root, mat, m)
    barrel = doc.node('barrel', root, mesh=doc.mesh(b, mat, 'barrel'), t=(0, 0, 0))
    doc.node('muzzle', barrel, t=(0, -0.040, -0.215), role='muzzle')
    doc.node('grab', barrel, t=(0, -0.068, -0.09), role='grab')
    doc.node('grip_left', barrel, t=(0, -0.070, -0.12), role='grip_left')
    doc.node('grip_right', root, t=(0, -0.085, 0.17), role='grip_right')
    doc.node('eject', root, t=(0.03, -0.040, 0.03), role='eject')
    leaf = Mesh()
    for side in (-1, 1):                                              # rails
        box(leaf, (side * 0.005 - 0.001, 0, -0.0012), (side * 0.005 + 0.001, LEAF_H, 0.0012), 1)
    box(leaf, (-0.006, LEAF_H - 0.002, -0.0012), (0.006, LEAF_H, 0.0012), 1)
    for k in range(1, int(LEAF_H / 0.01)):                            # graduations
        box(leaf, (0.006, k * 0.01 - 0.0004, -0.0006), (0.008, k * 0.01 + 0.0004, 0.0006), 2)
    hinge = doc.node('leaf', root, mesh=doc.mesh(leaf, mat, 'leaf'), t=(SX, SY - 0.010, LEAF_Z))
    rear = doc.node('aperture', hinge, t=(0, 0.010, 0), role='sight_rear')
    ring = Mesh()
    for lo, hi in (((-0.004, -0.004), (-0.0012, 0.004)), ((0.0012, -0.004), (0.004, 0.004)),
                   ((-0.0012, 0.0012), (0.0012, 0.004)), ((-0.0012, -0.004), (0.0012, -0.0012))):
        box(ring, (lo[0], lo[1], -0.0015), (hi[0], hi[1], 0.0015), 2)
    doc.node('aperture_ring', rear, mesh=doc.mesh(ring, mat, 'aperture_ring'))
    doc.node('post', root, t=(SX, SY, POST_Z), role='sight_front')
    clips(doc, barrel, M203_CLIPS)


def shotgun(doc: Doc, root, mat):
    m = Mesh()
    box(m, (-0.016, -0.014, -0.08), (0.016, 0.0, 0.10), 1)           # rail clamp
    tube_z(m, 0.013, 0.12, -0.245, 1, y=-0.030)                      # barrel
    tube_z(m, 0.014, 0.08, -0.205, 0, y=-0.062)                      # magazine tube
    box(m, (-0.022, -0.080, 0.06), (0.022, -0.016, 0.20), 0)         # receiver
    box(m, (-0.005, -0.112, 0.15), (0.005, -0.080, 0.165), 1)        # trigger
    p = Mesh()
    box(p, (-0.019, -0.082, -0.12), (0.019, -0.045, -0.01), 2)       # pump
    frames(doc, root, mat, m)
    doc.node('muzzle', root, t=(0, -0.030, -0.245), role='muzzle')
    pump = doc.node('pump', root, mesh=doc.mesh(p, mat, 'pump'), t=(0, 0, 0), role='pump')
    doc.node('pump_grab', pump, t=(0, -0.075, -0.065), role='pump_grab')
    doc.node('grip_left', pump, t=(0, -0.075, -0.075), role='grip_left')
    doc.node('grip_right', root, t=(0, -0.095, 0.19), role='grip_right')
    doc.node('grab', root, t=(0, -0.085, 0.13), role='grab')
    doc.node('eject', root, t=(0.025, -0.035, 0.12), role='eject')
    clips(doc, pump, SHOTGUN_CLIPS)


def frames(doc: Doc, root, mat, m: Mesh):
    doc.node('body', root, mesh=doc.mesh(m, mat, 'body'))
    doc.node('mount', root, t=(0, 0, 0), role='mount')
    doc.node('mount_end', root, t=(0, 0, -0.1), role='mount_end')


def model(out: Path, name: str, colours, build):
    tex_rel = f'textures/{name}.png'
    swatch_png(out / 'assets' / NS / tex_rel, colours)
    doc = Doc('ma tools/underbarrel.py')
    mat = doc.material(f'{NS}:{tex_rel}', f'../{tex_rel}')
    root = doc.node(name, role='root')
    build(doc, root, mat)
    doc.write(out / 'assets' / NS / 'models' / f'{name}.glb')


def display():
    hand = 1 / MW_UNIT
    return {'thirdPerson': third_person((0, 0, 0), hand), 'ground': {'scale': [10, 10, 10]},
            'frame': {'scale': [20, 20, 20]}}


def defs():
    m203 = {
        'slot': 'grip', 'model': f'{NS}:models/m203.glb', 'display': display(), 'massKg': 1.36,
        'modifiers': {'adsTime': {'multiplier': 1.15}, 'recoilPitch': {'multiplier': 0.9}},
        'weapon': {
            'feed': {'internal': {'capacity': 1, 'calibres': ['wflib:40x46'], 'perRound': False}},
            'action': 'open', 'rpm': 60, 'ballistics': {'barrelLength': 305},
            'spread': {'stand': 1.5, 'kneel': 1.0, 'prone': 0.5, 'move': 2.5, 'ads': 0.2},
            'recoil': {'pitch': [{'time': 0, 'value': [6, 8]}], 'yaw': [{'time': 0, 'value': [-1, 1]}]},
            'flash': 'launcher',
            # Real: leaf 50-250 m + quadrant to 400 m; placeholder ladder spans both. Calibrated for M433.
            'ads': {'zeros': [50, 100, 150, 200, 250, 300, 350, 400], 'ladder': 'wflib:40x46/he'},
            'animations': animations(M203_CLIPS),
            'sounds': {'fire': {'event': 'ma_synth:fire.launcher', 'range': 64},
                       'fireDistant': {'event': 'ma_synth:fire_distant.launcher', 'range': 400},
                       'dryFire': {'event': 'ma_synth:dry_fire', 'range': 16},
                       'casing': {'event': 'ma_synth:casing_shotgun', 'range': 16},
                       'loadStart': {'event': 'ma_synth:bolt', 'range': 16},
                       'loadEnd': {'event': 'ma_synth:round_in', 'range': 16}},
        },
    }
    shot = {
        'slot': 'grip', 'model': f'{NS}:models/masterkey.glb', 'display': display(), 'massKg': 1.1,
        'modifiers': {'adsTime': {'multiplier': 1.1}},
        'weapon': {
            'feed': {'internal': {'capacity': 3, 'calibres': ['wflib:12ga']}},
            'action': 'manual', 'rpm': 120, 'ballistics': {'barrelLength': 210},
            'spread': {'stand': 3.6, 'kneel': 3.6, 'prone': 3.45, 'move': 3.65, 'ads': 3.45},
            'recoil': {'pitch': [{'time': 0, 'value': [8, 10]}], 'yaw': [{'time': 0, 'value': [-1.5, 1.5]}]},
            'flash': 'shotgun',
            'animations': animations(SHOTGUN_CLIPS),
            'sounds': {'fire': {'event': 'ma_synth:fire.shotgun', 'range': 64},
                       'fireDistant': {'event': 'ma_synth:fire_distant.shotgun', 'range': 320},
                       'dryFire': {'event': 'ma_synth:dry_fire', 'range': 16},
                       'casing': {'event': 'ma_synth:casing_shotgun', 'range': 16},
                       'cycle': {'event': 'ma_synth:bolt', 'range': 16},
                       'loadLoop': {'event': 'ma_synth:round_in', 'range': 16},
                       'loadEnd': {'event': 'ma_synth:bolt', 'range': 16}},
        },
    }
    return {'attachments/m203': m203, 'attachments/masterkey': shot}


def write(out: Path):
    if out.exists():
        shutil.rmtree(out)
    model(out, 'm203', [DARK, STEEL, TAN], m203)
    model(out, 'masterkey', [DARK, STEEL, TAN], shotgun)
    for path, d in defs().items():
        f = out / 'mineassault' / NS / f'{path}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(d, indent=2) + '\n')
    lang = out / 'assets' / NS / 'lang' / 'en_us.json'
    lang.parent.mkdir(parents=True, exist_ok=True)
    lang.write_text(json.dumps({f'item.{NS}.m203': 'M203 Grenade Launcher (placeholder)',
                                f'item.{NS}.masterkey': 'Underbarrel Shotgun (placeholder)'}, indent=1) + '\n')
    (out / 'pack.mcmeta').write_text(json.dumps({'pack': {'pack_format': 34, 'description': '[MA] Underbarrel'},
                                                 'mineassault': {'id': PACK, 'requires': ['ma_synth']}},
                                                indent=2) + '\n')


def tacz(pack: Path):
    """``RIFLES`` grip slots accept both; placement as ``PLACEMENT_FROM``; pack requires ``ma_underbarrel``."""
    ids = [f'{NS}:{p.split("/", 1)[1]}' for p in defs()]
    for gun in RIFLES:
        f = pack / 'mineassault' / 'tz_tacz' / 'guns' / 'gun' / f'{gun}.json'
        d = json.loads(f.read_text())
        grip = d['slots']['grip']
        grip['accepts'] = [a for a in grip['accepts'] if a not in ids] + ids
        place = grip.get('placement', {}).get(PLACEMENT_FROM)
        if place is not None:
            for a in ids:
                grip['placement'][a] = place
        f.write_text(json.dumps(d, indent=2) + '\n')
    meta = pack / 'pack.mcmeta'
    m = json.loads(meta.read_text())
    req = m['mineassault'].setdefault('requires', [])
    if PACK not in req:
        req.append(PACK)
    meta.write_text(json.dumps(m, indent=2) + '\n')


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=ROOT / 'content' / 'T1' / PACK)
    ap.add_argument('--tacz', type=Path, help='TACZ pack whose RIFLES get both in their grip slot')
    args = ap.parse_args()
    write(args.out)
    if args.tacz:
        tacz(args.tacz.resolve())


if __name__ == '__main__':
    main()
