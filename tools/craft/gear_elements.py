"""gear_elements.py: worn-gear GLB (one node of cubes) -> block model elements."""
import json
import math
import struct
from itertools import product

import numpy as np

DTYPES = {5123: '<u2', 5125: '<u4', 5126: '<f4'}
WIDTH = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3}
ANGLES = (-45, -22.5, 0, 22.5, 45)
# FaceInfo corner order; 0 = min, 1 = max per axis
CORNERS = {
    'down': ((0, 0, 1), (0, 0, 0), (1, 0, 0), (1, 0, 1)), 'up': ((0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0)),
    'north': ((1, 1, 0), (1, 0, 0), (0, 0, 0), (0, 1, 0)), 'south': ((0, 1, 1), (0, 0, 1), (1, 0, 1), (1, 1, 1)),
    'west': ((0, 1, 0), (0, 0, 0), (0, 0, 1), (0, 1, 1)), 'east': ((1, 1, 1), (1, 0, 1), (1, 0, 0), (1, 1, 0))}


def triangles(path, node):
    """(n, 3, 5): x y z u v."""
    raw = path.read_bytes()
    size, = struct.unpack_from('<I', raw, 12)
    doc, blob = json.loads(raw[20:20 + size]), raw[28 + size:]

    def read(index):
        a = doc['accessors'][index]
        view, dtype, width = doc['bufferViews'][a['bufferView']], DTYPES[a['componentType']], WIDTH[a['type']]
        start = view.get('byteOffset', 0) + a.get('byteOffset', 0)
        stride = view.get('byteStride', np.dtype(dtype).itemsize * width)
        return np.array([np.frombuffer(blob, dtype, width, start + i * stride) for i in range(a['count'])], float)

    mesh = doc['meshes'][next(n['mesh'] for n in doc['nodes'] if n.get('name') == node)]
    out = []
    for prim in mesh['primitives']:
        at = prim['attributes']
        out.append(np.hstack([read(at['POSITION']), read(at['TEXCOORD_0'])])[read(prim['indices']).astype(int).ravel()])
    return np.vstack(out).reshape(-1, 3, 5)


def turn(points, axis, degrees):
    a, (i, j) = math.radians(degrees), {0: (1, 2), 1: (2, 0), 2: (0, 1)}[axis]
    out = points.copy()
    out[..., i] = points[..., i] * math.cos(a) - points[..., j] * math.sin(a)
    out[..., j] = points[..., i] * math.sin(a) + points[..., j] * math.cos(a)
    return out


def tilt(cube):
    """(axis, degrees) that squares the cube up, vanilla steps only."""
    best = (0., 0, 0)
    for axis, degrees in product(range(3), ANGLES):
        p = turn(cube[..., :3], axis, -degrees)
        n = np.cross(p[:, 1] - p[:, 0], p[:, 2] - p[:, 0])
        n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
        score = np.abs(n).max(1).sum() - (1e-6 if degrees else 0)
        if score > best[0] + 1e-9:
            best = (score, axis, degrees)
    return best[1:]


def elements(path, node, texture, scale, at, spin=0):
    """Cubes scaled in px per block, bottom centre moved to `at`; spin about y in 90 degree steps."""
    tris = triangles(path, node)
    if len(tris) % 12:
        raise ValueError(f'{path}: {len(tris)} triangles')
    tris[..., :3] = turn(tris[..., :3] * scale, 1, spin)
    low, high = tris[..., :3].min((0, 1)), tris[..., :3].max((0, 1))
    tris[..., :3] += np.array(at) - [(low[0] + high[0]) / 2, low[1], (low[2] + high[2]) / 2]
    return spread([e for c in tris.reshape(-1, 12, 3, 5) for e in cube(c, texture)])


def spread(cubes, gap=.03):
    """Same-facing overlapping faces < gap px apart z-fight: outer one moves out."""
    square = [e for e in cubes if 'rotation' not in e]
    for name in CORNERS:
        ax, sign = 'weduns'.index(name[0]) // 2, 1 if CORNERS[name][0]['weduns'.index(name[0]) // 2] else -1
        side = 'to' if sign > 0 else 'from'
        facing = sorted((e for e in square if name in e['faces']), key=lambda e: e[side][ax] * sign)
        for i, outer in enumerate(facing):
            for inner in facing[:i]:
                over = all(min(outer['to'][k], inner['to'][k]) - max(outer['from'][k], inner['from'][k]) > .05
                           for k in range(3) if k != ax)
                if over and (outer[side][ax] - inner[side][ax]) * sign < gap:
                    moved = round(inner[side][ax] + gap * sign, 4)
                    for corner in ('from', 'to') if len(outer['faces']) == 1 else (side,):
                        outer[corner][ax] = moved
    return cubes


def cube(tris, texture):
    """One element; an inside-out cube (lining) => one plane per face, else its faces land on the opposite side."""
    axis, degrees = tilt(tris)
    centre = (tris[..., :3].min((0, 1)) + tris[..., :3].max((0, 1))) / 2
    flat = tris.copy()
    flat[..., :3] = turn(tris[..., :3] - centre, axis, -degrees) + centre
    low, high = flat[..., :3].min((0, 1)), flat[..., :3].max((0, 1))
    normals = np.cross(flat[:, 1, :3] - flat[:, 0, :3], flat[:, 2, :3] - flat[:, 0, :3])
    middles = flat[..., :3].mean(1) - centre
    lining = (normals * middles).sum() < 0
    faces = {}
    for name, corners in CORNERS.items():
        ax = {'d': 1, 'u': 1, 'n': 2, 's': 2, 'w': 0, 'e': 0}[name[0]]
        sign = 1 if corners[0][ax] else -1
        mine = flat[[int(np.abs(n).argmax()) == ax and n[ax] * sign > 1e-9 for n in normals]].reshape(-1, 5)
        if not len(mine):
            continue
        want = [np.where(c, high, low) for c in corners]
        if lining:
            for w in want:
                w[ax] = low[ax] if sign > 0 else high[ax]
        uv = [mine[np.linalg.norm(mine[:, :3] - w, axis=1).argmin(), 3:] * 16 for w in want]
        faces[name] = face(uv, texture)
    rotation = {'rotation': {'origin': rounded(centre), 'axis': 'xyz'[axis], 'angle': degrees}} if degrees else {}
    if not lining:
        return [{'from': rounded(low), 'to': rounded(high), 'faces': faces} | rotation]
    out = []
    for name, f in faces.items():
        ax, plane = 'weduns'.index(name[0]) // 2, (low.copy(), high.copy())
        for corner in plane:
            corner[ax] = (high if name in ('west', 'down', 'north') else low)[ax]
        out.append({'from': rounded(plane[0]), 'to': rounded(plane[1]), 'faces': {name: f}} | rotation)
    return out


def rounded(v):
    return [round(float(x), 4) for x in v]


def face(uv, texture):
    for turns in range(4):
        a, b = uv[-turns % 4], uv[(2 - turns) % 4]
        box = [a[0], a[1], b[0], b[1]]
        got = [(box[0 if (i + turns) % 4 in (0, 1) else 2], box[1 if (i + turns) % 4 in (0, 3) else 3]) for i in range(4)]
        if np.abs(np.array(got) - uv).max() < 1e-2:
            return {'uv': [round(float(v), 3) for v in box], 'texture': f'#{texture}'} | (
                {'rotation': turns * 90} if turns else {})
    raise ValueError(f'sheared UV {uv}')
