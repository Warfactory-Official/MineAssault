"""Legacy (HEAD 0f29f01) runtime geometry: MW transforms, viewmodel, ADS eye, derived butt. Model units throughout."""
from __future__ import annotations

from collections import defaultdict
import math
import re

import numpy as np

K = 0.5
NOT_BODY = re.compile(r'(?i).*(arm|hand|finger|sleeve|socket_|flash|shell|bullet|ammo|camera|controller|sprint).*')
BUTT_BAND = 0.03
STOCKED_M = 0.4
NOTES = defaultdict(list)


def note(kind, what):
    NOTES[kind].append(what)


def rx(deg):
    a = math.radians(deg)
    m = np.eye(4)
    m[1:3, 1:3] = [[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]
    return m


def ry(deg):
    a = math.radians(deg)
    m = np.eye(4)
    m[0, 0], m[0, 2], m[2, 0], m[2, 2] = math.cos(a), math.sin(a), -math.sin(a), math.cos(a)
    return m


def rz(deg):
    a = math.radians(deg)
    m = np.eye(4)
    m[0:2, 0:2] = [[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]
    return m


def t(v):
    m = np.eye(4)
    m[:3, 3] = v
    return m


def s(v):
    return np.diag([*np.broadcast_to(np.asarray(v, dtype=np.float64), 3), 1.0])


IDENTITY = {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [1, 1, 1]}


def tf(value):
    return {**IDENTITY, **(value or {})}


def mw(transform):
    """MW {@code applyTransform}: {@code T S Ry Rx Rz}."""
    x = tf(transform)
    r = x['rotate']
    return t(x['translate']) @ s(x['scale']) @ ry(r[1]) @ rx(r[0]) @ rz(r[2])


def viewmodel(vm, aim_offset=None, aim_rotate=None):
    """Full ADS, no sprint: {@code Ry90 S(K) Ry90 T(base) S(base) Ry-90 R(base) R(hip+aim; X,Y,Z) T(hip+aim)} + sight."""
    vm = vm or {}
    base, hip, aim = tf(vm.get('base')), tf(vm.get('hip')), tf(vm.get('aim'))
    br = base['rotate']
    out = ry(90) @ s(K) @ ry(90) @ t(base['translate']) @ s(base['scale']) @ ry(-90) @ ry(br[1]) @ rx(br[0]) @ rz(br[2])
    rot = np.add(hip['rotate'], aim['rotate'])
    out = out @ rx(rot[0]) @ ry(rot[1]) @ rz(rot[2]) @ t(np.add(hip['translate'], aim['translate']))
    if aim_offset is not None:
        out = out @ t(aim_offset)
    if aim_rotate is not None:
        out = out @ ry(aim_rotate[1]) @ rx(aim_rotate[0]) @ rz(aim_rotate[2])
    return out


def rotation_of(m):
    """JOML getUnnormalizedRotation: rotation of a uniformly scaled matrix."""
    r = m[:3, :3] / np.linalg.norm(m[:3, :3], axis=0)
    u, _, vt = np.linalg.svd(r)
    return u @ vt


def aligned(vm, aim_frame):
    """SightAlign (oriented frame): {@code T(-c.xy) q vm}, q turns vm * frame upright onto the view axis."""
    vf = vm @ aim_frame
    q = np.eye(4)
    q[:3, :3] = rotation_of(vf).T
    c = q[:3, :3] @ vf[:3, 3]
    return t([-c[0], -c[1], 0]) @ q @ vm


def mounted(gun_aim, point, cant):
    """SightAlign.mounted: gun aim frame axes at {@code point}, rolled by -cant."""
    out = gun_aim.copy()
    out[:3, 3] = point
    return out @ rz(-cant)


def view_line(view):
    """Model-space eye, forward, up of a model -> view matrix (eye at the view origin, -Z forward)."""
    inv = np.linalg.inv(view)
    eye = (inv @ [0, 0, 0, 1])[:3]
    forward = inv[:3, :3] @ [0, 0, -1]
    up = inv[:3, :3] @ [0, 1, 0]
    return eye, forward / np.linalg.norm(forward), up / np.linalg.norm(up)


def body_points(gltf, world, hidden, exclude=NOT_BODY):
    """Mesh bbox corners (model space) of body nodes: no {@link NOT_BODY} names, no hidden subtree."""
    hidden_slots = set()
    for name in hidden:
        for slot in gltf.by_name.get(name, []):
            hidden_slots.update(gltf.descendants(slot))
    points = []
    for slot, node in enumerate(gltf.nodes):
        if 'mesh' not in node or slot in hidden_slots or exclude.match(node.get('name') or ''):
            continue
        lo, hi = gltf.mesh_bounds(node['mesh'])
        corners = np.array([[lo[0] if k & 1 == 0 else hi[0], lo[1] if k & 2 == 0 else hi[1],
                             lo[2] if k & 4 == 0 else hi[2], 1] for k in range(8)])
        points.append((corners @ world[slot].T)[:, :3])
    return np.concatenate(points) if points else np.zeros((0, 3))


def butt(points, aligned_view, metres):
    """GunRig.deriveButt: rear band of the body in view axes. -> (butt model point, body length m)."""
    homogeneous = np.c_[points, np.ones(len(points))]
    view = (homogeneous @ aligned_view.T)[:, :3]
    z_min, z_max = view[:, 2].min(), view[:, 2].max()
    length = (z_max - z_min) / float(np.cbrt(abs(np.linalg.det(aligned_view[:3, :3])))) * metres
    band = z_max - BUTT_BAND * (z_max - z_min)
    rear = view[view[:, 2] >= band]
    point = np.array([rear[:, 0].mean(), rear[:, 1].mean(), z_max, 1])
    return (np.linalg.inv(aligned_view) @ point)[:3], length
