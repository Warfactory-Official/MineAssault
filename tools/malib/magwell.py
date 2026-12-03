"""Magwell geometry of a shipped gun from its mesh + the first magazine it accepts, mag_socket frame, mm (-Z forward):
well depth (socket `mineassaultWellDepth`), rocking-well hinge (`mineassaultWellHinge`)."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib import reference
from malib.gltf import Gltf
from malib.rig import mag_base

ROLE = 'mineassaultRole'
STEP = 2.0  # mm: surface sample spacing, depth band
REACH = 10.0  # mm: wall at most this far outside the magazine side
SHARE = 0.5  # band = well when both sides are walled over this share of the magazine's fore-aft cells
GAP = 8.0  # mm: unwalled run below the deepest walled band that ends the well
HINGE_TOP = 20.0  # mm below the lips: magazine front lug band


def role(model: Gltf, name: str) -> int | None:
    return next((i for i, n in enumerate(model.nodes) if (n.get('extras') or {}).get(ROLE) == name
                 and not (n.get('extras') or {}).get('mineassaultInterface')), None)


def triangles(model: Gltf, frame: np.ndarray, scale: float, skip=()) -> np.ndarray:
    """(n, 3, 3) mesh triangles in `frame`, x `scale`."""
    world = model.world()
    inv = np.linalg.inv(frame)
    out = []
    for i, n in enumerate(model.nodes):
        if 'mesh' not in n or i in skip:
            continue
        m = inv @ world[i]
        for p in model.doc['meshes'][n['mesh']]['primitives']:
            if 'indices' not in p:
                continue
            v = model.accessor(p['attributes']['POSITION'])
            idx = model.accessor(p['indices']).reshape(-1, 3).astype(int)
            out.append((v @ m[:3, :3].T + m[:3, 3])[idx] * scale)
    return np.concatenate(out) if out else np.zeros((0, 3, 3))


def surface(tri: np.ndarray, step: float = STEP) -> np.ndarray:
    """Points over every triangle at most ~`step` apart."""
    edge = np.linalg.norm(tri - np.roll(tri, 1, axis=1), axis=2).max(1)
    out = []
    for n in np.unique(np.clip(np.ceil(edge / step).astype(int), 1, 200)):
        t = tri[np.clip(np.ceil(edge / step).astype(int), 1, 200) == n]
        a = np.linspace(0, 1, n + 1)
        u, v = np.meshgrid(a, a)
        keep = (u + v) <= 1 + 1e-9
        u, v = u[keep], v[keep]
        out.append((t[:, None, 0] * (1 - u - v)[None, :, None] + t[:, None, 1] * u[None, :, None]
                    + t[:, None, 2] * v[None, :, None]).reshape(-1, 3))
    return np.concatenate(out)


def magazine(mag_id: str, packs: Path) -> np.ndarray:
    """Magazine model triangles, mount (= seated socket) frame, mm."""
    ns, path = mag_id.split(':', 1)
    found = sorted(packs.glob(f'*/mineassault/{ns}/magazines/{path}.json'))
    if len(found) != 1:
        raise ValueError(f'magazine {mag_id}: {len(found)} defs')
    definition = json.loads(found[0].read_text())
    model = Gltf(next(packs.glob('*/assets/' + definition['model'].replace(':', '/', 1))))
    mount = role(model, 'mount')
    frame = model.world()[mount] if mount is not None else np.eye(4)
    return triangles(model, frame, reference.metres_per_unit(definition) * 1000)


def sections(mag: np.ndarray):
    """(lo, x0, x1): magazine x extent per (y, z) STEP cell."""
    lo, hi = mag.min(0), mag.max(0)
    shape = (int((hi[1] - lo[1]) / STEP) + 1, int((hi[2] - lo[2]) / STEP) + 1)
    x0, x1 = np.full(shape, np.inf), np.full(shape, -np.inf)
    iy = ((mag[:, 1] - lo[1]) / STEP).astype(int)
    iz = ((mag[:, 2] - lo[2]) / STEP).astype(int)
    np.minimum.at(x0, (iy, iz), mag[:, 0])
    np.maximum.at(x1, (iy, iz), mag[:, 0])
    return lo, x0, x1


def hits(tri: np.ndarray, origin: np.ndarray, direction, reach: float) -> np.ndarray:
    """Per ray from `origin` along `direction`: any triangle within (-1.5, reach) mm (Moller-Trumbore)."""
    e1, e2 = tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0]
    d = np.asarray(direction, float)
    p = np.cross(d, e2)
    det = (e1 * p).sum(-1)
    ok = np.abs(det) > 1e-9
    inv = np.where(ok, 1 / np.where(ok, det, 1), 0)
    s = origin[:, None] - tri[None, :, 0]
    u = (s * p[None]).sum(-1) * inv
    q = np.cross(s, e1[None])
    v = (q * d).sum(-1) * inv
    t = (q * e2[None]).sum(-1) * inv
    return (ok & (u >= 0) & (v >= 0) & (u + v <= 1) & (t > -1.5) & (t < reach)).any(1)


def depth(gun: np.ndarray, mag: np.ndarray) -> float:
    """Deepest band below the lips whose sides are walled (REACH, SHARE), runs of < GAP unwalled bridged; mm."""
    lo, x0, x1 = sections(mag)
    found = 0.0
    for iy in range(x0.shape[0] - 1, -1, -1):
        y = lo[1] + (iy + 0.5) * STEP
        if y > -1:
            continue
        if y < -found - GAP:
            break
        zi = np.nonzero(np.isfinite(x0[iy]) & (x1[iy] - x0[iy] > 4))[0]
        band = gun[(gun[:, :, 1].min(1) < y + 1) & (gun[:, :, 1].max(1) > y - 1)]
        if not len(zi) or not len(band):
            continue
        z = lo[2] + (zi + 0.5) * STEP
        left = hits(band, np.stack([x0[iy, zi], np.full(len(zi), y), z], 1), (-1, 0, 0), REACH)
        right = hits(band, np.stack([x1[iy, zi], np.full(len(zi), y), z], 1), (1, 0, 0), REACH)
        if (left & right).sum() >= SHARE * len(zi):
            found = -y
    return found


def hinge(mag: np.ndarray) -> list[float]:
    """Front lug: magazine's most forward point within HINGE_TOP of the lips, on the socket centre line; mm."""
    top = mag[mag[:, 1] > -HINGE_TOP]
    lug = top[top[:, 2].argmin()]
    return [0.0, float(lug[1]), float(lug[2])]


def measure(glb: Path, definition: dict, packs: Path) -> dict:
    """{depth, hinge, base (floor plate centre) mm, socket frame; mag (first accepted)}."""
    model = Gltf(glb)
    socket = role(model, 'mag_socket')
    if socket is None:
        raise ValueError(f'{glb.name}: no mag_socket')
    mag_id = definition['feed']['magazine']['accepts'][0]
    mag = surface(magazine(mag_id, packs))
    gun = triangles(model, model.world()[socket], reference.metres_per_unit(definition) * 1000)
    lo, hi = mag.min(0), mag.max(0)
    gun = gun[((gun.max(1) > lo - REACH - 2) & (gun.min(1) < hi + REACH + 2)).all(1)]
    return {'depth': depth(gun, mag), 'hinge': hinge(mag), 'base': [float(v) for v in mag_base(mag)], 'mag': mag_id}
