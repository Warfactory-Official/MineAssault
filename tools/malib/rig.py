"""Gun-geometry probes shared by motion extraction, target preparation and comparison (canonical metres)."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib.gltf import Gltf

THIRD_PERSON_UNIT = 0.09375
# Hand frame = arm-model node x ARM_BASIS at its fist end: +Y forearm -> fist, X/Z vanilla arm cube axes. ARM_BASIS =
# rotation of the MW / TACZ converters' ARM_MAP (vanilla arm px -> arm-model local); fist end = vanilla (0, 10, 0) px.
ARM_BASIS = np.array([[0.0, 1.0, 0.0], [-1.0, 0.0, 0.0], [0.0, 0.0, 1.0]])
FIST_LOCAL = (10.0, 0.0, 0.0)
ROOT = Path(__file__).resolve().parents[2]


def metres_per_unit(definition: dict) -> float:
    scale = definition['display']['thirdPerson']['scale']
    if len(set(scale)) != 1:
        raise ValueError('display.thirdPerson.scale must be uniform')
    return THIRD_PERSON_UNIT * scale[0]


def segment(definition: dict, action: str) -> dict:
    value = definition['animations'][action]
    if isinstance(value, list):
        if len(value) != 1:
            raise ValueError(f'animations.{action}: expected one segment, found {len(value)}')
        value = value[0]
    return value


def load_def(path) -> dict:
    return json.loads(Path(path).read_text())


class Pose:
    """One sampled scene: node matrices in canonical axes, source units ({@code canonical @ world})."""

    def __init__(self, gltf: Gltf, canonical: np.ndarray, animation, time):
        self.gltf = gltf
        self.time = time
        self.world = [canonical @ m for m in gltf.world(animation, time)]

    def node(self, name):
        return self.world[self.gltf.slot(name)]

    def point(self, name, offset=(0, 0, 0)):
        return (self.node(name) @ np.r_[offset, 1])[:3]

    def mesh_points(self, roots, exclude=()):
        """Vertices of meshes under {@code roots}, skipping subtrees named in {@code exclude}."""
        gltf = self.gltf
        hidden = {s for name in exclude for s in gltf.by_name.get(name, [])}
        result = []
        for root in roots:
            for slot in gltf.descendants(gltf.slot(root)):
                if 'mesh' not in gltf.nodes[slot] or any(a in hidden for a in gltf.ancestors(slot)):
                    continue
                points = gltf.mesh_points(gltf.nodes[slot]['mesh'])
                result.append((np.c_[points, np.ones(len(points))] @ self.world[slot].T)[:, :3])
        if not result:
            raise ValueError(f'{gltf.path}: no meshes under {roots}')
        return np.concatenate(result)

    def hand(self, arm):
        """Hand frame of arm-model node {@code arm}: orthonormal (+Y exact, sheared arm nodes), origin at the fist end."""
        node = self.node(arm)
        m = node[:3, :3] / np.linalg.norm(node[:3, :3], axis=0) @ ARM_BASIS
        y = m[:, 1] / np.linalg.norm(m[:, 1])
        x = m[:, 0] - (m[:, 0] @ y) * y
        x /= np.linalg.norm(x)
        frame = np.eye(4)
        frame[:3, :3] = np.column_stack((x, y, np.cross(x, y)))
        frame[:3, 3] = (node @ np.r_[FIST_LOCAL, 1])[:3]
        return frame

    def feature(self, spec):
        """Contact point from a spec: hand fist end ({@code arm}), node origin (+offset) or a mesh bbox feature."""
        if 'arm' in spec:
            return self.hand(spec['arm'])[:3, 3]
        if 'node' in spec:
            return self.point(spec['node'], spec.get('offset', (0, 0, 0)))
        points = self.mesh_points(spec['meshes'], spec.get('exclude', ()))
        lo, hi = points.min(0), points.max(0)
        if spec['feature'] == 'top_front':
            return np.array([(lo[0] + hi[0]) / 2, hi[1], lo[2]])
        if spec['feature'] == 'right_end':
            return right_end(points)
        if spec['feature'] == 'rear_end':
            return rear_end(points)
        raise ValueError(f'unknown feature {spec["feature"]!r}')


def right_end(points: np.ndarray) -> np.ndarray:
    """Centre of the outermost +X fifth of {@code points} (AK charging-handle knob on its carrier)."""
    lo, hi = points.min(0), points.max(0)
    knob = points[points[:, 0] >= hi[0] - 0.2 * (hi[0] - lo[0])]
    return (knob.min(0) + knob.max(0)) / 2


def rear_end(points: np.ndarray) -> np.ndarray:
    """Centre of the rearmost (+Z, canonical) fifth of {@code points} (AR charging-handle T)."""
    lo, hi = points.min(0), points.max(0)
    latch = points[points[:, 2] >= hi[2] - 0.2 * (hi[2] - lo[2])]
    return (latch.min(0) + latch.max(0)) / 2


def proportions(pose: Pose, metres: float, body: dict, contacts: dict) -> dict:
    """Body length (m) + extents and contact positions as fractions of it, measured from the muzzle end."""
    points = pose.mesh_points(body['meshes'], body.get('exclude', ())) * metres
    lo, hi = points.min(0), points.max(0)
    length = hi[2] - lo[2]
    result = {'length': float(length), 'heightToLength': float((hi[1] - lo[1]) / length),
              'widthToLength': float((hi[0] - lo[0]) / length)}
    for name, spec in body.get('parts', {}).items():
        part = pose.mesh_points(spec['meshes'], spec.get('exclude', ())) * metres
        result[f'{name}.front'] = float((part.min(0)[2] - lo[2]) / length)
        result[f'{name}.rear'] = float((part.max(0)[2] - lo[2]) / length)
    for role, point in contacts.items():
        result[f'{role}.along'] = float((point[2] * metres - lo[2]) / length)
        result[f'{role}.below'] = float((hi[1] - point[1] * metres) / length)
    return result
