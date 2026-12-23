"""Torso yaw of a baked gun set's `*_upper` clips held near one blade, gun side back."""
from __future__ import annotations

import math
from pathlib import Path

import numpy as np

# deg. Below 40 the support hand misses the handguard on long guns (180 stocked guns: gap p90 6 cm at 35, 0 at 45);
# A3 strafe-left turns the chest away from the gun (+25), run ~0.
BLADE, RUN = 45.0, 30.0
# share of the clip's own yaw replaced; rest = gait sway
HOLD = 0.85


def _mul(p, q):
    x1, y1, z1, w1 = np.moveaxis(p, -1, 0)
    x2, y2, z2, w2 = np.moveaxis(q, -1, 0)
    return np.stack([w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2, w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
                     w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2, w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2], -1)


def _ry(a):
    z = np.zeros_like(a)
    return np.stack([z, np.sin(a / 2), z, np.cos(a / 2)], -1)


def blade(path: Path):
    import json
    import struct
    data = bytearray(path.read_bytes())
    size = struct.unpack('<I', data[12:16])[0]
    doc = json.loads(data[20:20 + size])

    def view(index):
        a = doc['accessors'][index]
        v = doc['bufferViews'][a['bufferView']]
        width = {'SCALAR': 1, 'VEC3': 3, 'VEC4': 4}[a['type']]
        at = 28 + size + v.get('byteOffset', 0) + a.get('byteOffset', 0)
        return np.frombuffer(data, '<f4', a['count'] * width, at).reshape(-1, width)

    users = {}
    for clip in doc['animations']:
        for s in clip['samplers']:
            users.setdefault(s['output'], set()).add(clip['name'])
    for clip in doc['animations']:
        name = clip['name'].removesuffix('_mirror')
        if not name.endswith('_upper'):
            continue
        tracks = {doc['nodes'][c['target']['node']]['name']: clip['samplers'][c['sampler']]
                  for c in clip['channels'] if c['target']['path'] == 'rotation'}
        torso = tracks['torso']
        if users[torso['output']] != {clip['name']}:
            raise ValueError(f"{path.name} {clip['name']}: torso track shared")
        q = view(torso['output'])
        x, y, z, w = q.T
        goal = math.radians(RUN if name.startswith('run') else BLADE) * (1 if clip['name'] != name else -1)
        turn = (goal - np.arctan2(2 * (x * z + w * y), 1 - 2 * (x * x + y * y))) * HOLD
        q[:] = _mul(_ry(turn), q)
        if 'waist' in tracks:
            # bend axis lives in the torso frame: lean direction kept
            waist = tracks['waist']
            if users[waist['output']] != {clip['name']}:
                raise ValueError(f"{path.name} {clip['name']}: waist track shared")
            k = view(waist['output'])
            back = np.interp(view(waist['input'])[:, 0], view(torso['input'])[:, 0], turn)
            k[:] = _mul(_mul(_ry(-back), k), _ry(back))
    path.write_bytes(data)
