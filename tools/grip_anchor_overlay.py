#!/usr/bin/env python3
"""Stage two playable grip anchors on the Shining AK-74 test gun.

The converter's gun_hand1/2 targets coincide with the animated left/right hand
in idle. Grip nodes are parented to gunModel at those contacts, so the IK solver
can keep held hands on the receiver as recoil moves the weapon. Reload and
inspect fade back to their authored hand animation.
"""
import argparse
import hashlib
import json
import pathlib
import sys

import numpy as np


ROOT = pathlib.Path(__file__).resolve().parents[1]
PACK = 'mwshining.official'
REL = pathlib.Path('assets/mwshining/models/official/guns/ak74_bone_test.gltf')
GUN = pathlib.Path('mineassault/mwshining/guns/official/tcp.ak74.json')


def patched(source):
    from gltf_pose import Gltf
    raw = (source / REL).read_bytes()
    g = Gltf(source / REL)
    names = g.names
    required = ('gunModel', 'gun_hand1', 'gun_hand2', 'Arm:Right:Hand', 'Arm:Left:Hand')
    if any(names.count(name) != 1 for name in required):
        raise ValueError('Shining AK-74 contact or arm nodes changed')
    if any(name in names for name in ('grip_r', 'grip_l')):
        raise ValueError('Shining AK-74 already has authored grip nodes')
    gun = json.loads((source / GUN).read_text())
    idle = gun['animations']['idle']
    idle = idle[0] if isinstance(idle, list) else idle
    world = g.world(idle['start'], idle['clip'])
    parent = names.index('gunModel')
    info = {}
    for name, contact, hand in (('grip_r', 'gun_hand2', 'Arm:Right:Hand'),
                                ('grip_l', 'gun_hand1', 'Arm:Left:Hand')):
        source_contact = world[names.index(contact)]
        actual_hand = world[names.index(hand)]
        gap = float(np.linalg.norm(source_contact[:3, 3] - actual_hand[:3, 3]))
        if gap > 0.01:
            raise ValueError(f'{name}: converter hand/contact mismatch {gap:.4f} model units')
        local = np.linalg.inv(world[parent]) @ source_contact
        i = len(g.g['nodes'])
        g.g['nodes'].append({'name': name, 'matrix': [float(f'{v:.9g}') for v in local.T.reshape(-1)]})
        g.g['nodes'][parent].setdefault('children', []).append(i)
        info[name] = {'contact': contact, 'idleGapUnits': round(gap, 6),
                      'point': source_contact[:3, 3].round(6).tolist()}
    slots = len(g.g['nodes']) + sum(len(s['joints']) for s in g.g.get('skins', []))
    if slots > 256:
        raise ValueError(f'AK-74 grip nodes exceed palette ({slots} > 256)')
    g.g.setdefault('extras', {})['mineassaultGripAnchorOverlay'] = {
        'version': 1, 'sourceSha256': hashlib.sha256(raw).hexdigest()}
    return raw, json.dumps(g.g, separators=(',', ':')).encode(), info


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source', type=pathlib.Path, default=ROOT.parent / 'modular-archive-gltf' / 'mineassault')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    sys.path.insert(0, str(args.source.parent))
    raw, expected, info = patched(args.source / 'shining/official')
    for side in ('client', 'server'):
        path = ROOT / 'run' / side / 'mineassault/packs' / PACK / REL
        actual = path.read_bytes()
        if args.verify_only:
            if actual != expected:
                raise ValueError(f'{side}: Shining AK-74 grip overlay differs')
        elif actual not in (raw, expected):
            raise ValueError(f'{side}: Shining AK-74 has unrelated local edits')
        elif actual != expected:
            path.write_bytes(expected)
        print(f'{side}: {PACK} AK-74 grip anchors {info}')


if __name__ == '__main__':
    main()
