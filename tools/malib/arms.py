"""First-person player arms: one skinned GLB at a fixed metric size wearing the player skin (vanilla arm box UVs)."""
from __future__ import annotations

import numpy as np

from malib.gltf import Writer
from malib.rig import ROOT

OUT = ROOT.parent / 'WF-Ballistics/src/main/resources/assets/wflib/models/arms/player_arms.glb'

# Arm frame = vanilla PlayerModel arm axes, +Y shoulder -> fist, m. Joints at 0 / UPPER; forearm twist joints at
# UPPER + k/TWISTS FOREARM (wflib PlayerArms.TWISTS), fist rigid with the last.
CAP, UPPER, FOREARM = 0.05, 0.26, 0.33
TWISTS = 6
END = UPPER + FOREARM
PX = 0.9375 / 16
# Bind = vanilla shoulder pivot against a standing eye (view space), hanging: Rz(pi).
SHOULDER_Y = 0.9375 * (1.501 - 2 / 16) - 1.62
# (arm-frame y, X width, Z depth), classic; slim X x 3/4 (3 px skin strip). User 2026-10-23: 11 cm fist "too thick"
# vs vanilla 1P (vanilla fist 0.12 screen height at FOV 70, ours 0.28 at 0.28 m from the eye); 7 cm "noodly".
# User 2026-12-23: shoulder / elbow 0.165 / 0.122 of three filmed; 0.225 / 0.150 fills the lower screen (pistol ADS).
PROFILE = [(-CAP, 0.165, 0.165), (0.0, 0.165, 0.165), (UPPER, 0.122, 0.122), (END, 0.085, 0.090)]
SLEEVE_GROW = 0.006
ELBOW_BLEND = 0.018
# Skin box origins (u, v), px: arm, sleeve.
SKIN_UV = {'right': ((40, 16), (40, 32)), 'left': ((32, 48), (48, 48))}
SIDES = ('right', 'left')
# Skin joint order: upper, lower, twist1.., fist.
JOINTS = ('upper', 'lower', *(f'twist{k}' for k in range(1, TWISTS)), 'fist')


def rings():
    ys = set(np.linspace(-CAP, END, 25).round(6))
    ys |= {round(UPPER + s * o, 6) for o in (0.006, 0.012, 0.02) for s in (-1, 1)}
    return sorted(ys)


def profile(y):
    ys, ws, ds = zip(*PROFILE)
    return float(np.interp(y, ys, ws)), float(np.interp(y, ys, ds))


def smooth(t):
    t = min(max(t, 0.0), 1.0)
    return t * t * (3 - 2 * t)


def weights(y):
    """(joints, weights) of skin joint indices: upper vs forearm by the elbow blend, forearm share between twists."""
    elbow = smooth((y - UPPER + ELBOW_BLEND) / (2 * ELBOW_BLEND))
    x = min(max((y - UPPER) / FOREARM, 0.0), 1.0) * TWISTS
    k = min(int(x), TWISTS - 1)
    f = x - k
    return (0, 1 + k, 2 + k, 0), (1 - elbow, elbow * (1 - f), elbow * f, 0.0)


def box(uv, width_px, grow, slim):
    """Arm-frame vertices (position, normal, uv px, weights) + triangles; vanilla ModelPart.Cube face UVs."""
    u, v = uv
    w, d, h = width_px, 4, 12
    f4, f5, f6, f8 = u, u + d, u + d + w, u + 2 * d + w
    f10, f11 = v, v + d
    # side face: outward normal, corner params (a along X, b along Z) start -> end, u of (a, b)
    sides = [((-1, 0, 0), (0, 1), (0, 0), lambda a, b: f4 + d * (1 - b)),
             ((0, 0, -1), (0, 0), (1, 0), lambda a, b: f5 + w * a),
             ((1, 0, 0), (1, 0), (1, 1), lambda a, b: f6 + d * b),
             ((0, 0, 1), (1, 1), (0, 1), lambda a, b: f8 + w * (1 - a))]
    ys = rings()
    positions, normals, uvs, skin, triangles = [], [], [], [], []

    def vertex(y_geometry, y_skin, a, b, normal, uv_px):
        width, depth = profile(y_skin)
        if slim:
            width *= 0.75
        width, depth = width + 2 * grow, depth + 2 * grow
        positions.append(((a - 0.5) * width, y_geometry, (b - 0.5) * depth))
        normals.append(normal)
        uvs.append(uv_px)
        skin.append(weights(y_skin))
        return len(positions) - 1

    def quad(corners, outward):
        p = [np.array(positions[i]) for i in corners]
        a, b, c, e = corners
        if np.dot(np.cross(p[1] - p[0], p[2] - p[0]), outward) < 0:
            a, b, c, e = e, c, b, a
        triangles.extend([(a, b, c), (a, c, e)])

    def geometry_y(y):
        return y - grow if y == ys[0] else y + grow if y == ys[-1] else y

    for normal, start, end, u_of in sides:
        strip = []
        for y in ys:
            row = (y + CAP) / (END + CAP) * h
            strip.append([vertex(geometry_y(y), y, a, b, normal, (u_of(a, b), f11 + row)) for a, b in (start, end)])
        for (p0, p1), (q0, q1) in zip(strip, strip[1:]):
            quad((p0, p1, q1, q0), normal)
    for y, normal, u0 in ((ys[0], (0, -1, 0), f5), (ys[-1], (0, 1, 0), f6)):
        corners = [vertex(geometry_y(y), y, a, b, normal, (u0 + w * a, f10 + d * (1 - b)))
                   for a, b in ((0, 0), (1, 0), (1, 1), (0, 1))]
        quad(corners, normal)
    return positions, normals, uvs, skin, triangles


def bind(side):
    """Joint bind globals (view space, m), JOINTS order."""
    rest = np.diag([-1.0, -1.0, 1.0, 1.0])
    rest[:3, 3] = ((1 if side == 'right' else -1) * 5 * PX, SHOULDER_Y, 0)
    result = [rest, rest @ shift(UPPER)]
    return result + [result[1] @ shift(FOREARM * k / TWISTS) for k in range(1, TWISTS + 1)]


def shift(y):
    step = np.eye(4)
    step[1, 3] = y
    return step


MATERIALS = ['player_arm', 'player_arm_slim', 'player_sleeve_right', 'player_sleeve_left',
             'player_sleeve_right_slim', 'player_sleeve_left_slim']


def build() -> bytes:
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py player-arms'}, 'scene': 0,
           'nodes': [{'name': 'player_arms', 'children': []}], 'meshes': [], 'skins': [],
           'materials': [{'name': m, 'extras': {'textureSlot': m},
                          'pbrMetallicRoughness': {'metallicFactor': 0.0, 'roughnessFactor': 1.0},
                          **({'alphaMode': 'MASK', 'alphaCutoff': 0.1, 'doubleSided': True}
                             if 'sleeve' in m else {})} for m in MATERIALS]}
    writer = Writer(doc)
    nodes = doc['nodes']
    for side in SIDES:
        globals_ = bind(side)
        joints = []
        for index, name in enumerate(JOINTS):
            # upper under the root, lower under upper, twists + fist under lower.
            parent = 0 if index == 0 else joints[min(index - 1, 1)]
            local = globals_[0] if index == 0 else np.linalg.inv(globals_[min(index - 1, 1)]) @ globals_[index]
            node = {'name': f'arm_{side}_{name}', 'translation': [float(t) for t in local[:3, 3]]}
            if index == 0:
                node['rotation'] = [0.0, 0.0, 1.0, 0.0]
            nodes.append(node)
            joints.append(len(nodes) - 1)
            nodes[parent].setdefault('children', []).append(joints[-1])
        inverse = [np.linalg.inv(g).T.reshape(-1) for g in globals_]
        doc['skins'].append({'name': f'arm_{side}', 'joints': joints, 'skeleton': joints[0],
                             'inverseBindMatrices': writer.accessor(inverse, 'MAT4')})
        arm_uv, sleeve_uv = SKIN_UV[side]
        primitives = []
        for uv, grow, slim, material in ((arm_uv, 0, False, 'player_arm'), (arm_uv, 0, True, 'player_arm_slim'),
                                         (sleeve_uv, SLEEVE_GROW, False, f'player_sleeve_{side}'),
                                         (sleeve_uv, SLEEVE_GROW, True, f'player_sleeve_{side}_slim')):
            positions, normals, uvs, skin, triangles = box(uv, 3 if slim else 4, grow, slim)
            to_bind = globals_[0]
            points = np.c_[np.asarray(positions), np.ones(len(positions))] @ to_bind.T
            normal_bind = np.asarray(normals, dtype=float) @ to_bind[:3, :3].T
            points = points[:, :3]
            primitives.append({
                'attributes': {
                    'POSITION': writer.accessor(points, 'VEC3', points.min(0), points.max(0)),
                    'NORMAL': writer.accessor(normal_bind, 'VEC3'),
                    'TEXCOORD_0': writer.accessor(np.asarray(uvs) / 64.0, 'VEC2'),
                    'JOINTS_0': writer.accessor([j for j, _ in skin], 'VEC4', component=5123),
                    'WEIGHTS_0': writer.accessor([w for _, w in skin], 'VEC4')},
                'indices': writer.accessor(np.asarray(triangles).reshape(-1), 'SCALAR', component=5123),
                'material': MATERIALS.index(material)})
        doc['meshes'].append({'name': f'arm_{side}', 'primitives': primitives})
        nodes.append({'name': f'arm_{side}_mesh', 'mesh': len(doc['meshes']) - 1, 'skin': len(doc['skins']) - 1})
        nodes[0]['children'].append(len(nodes) - 1)
    doc['scenes'] = [{'nodes': [0]}]
    return writer.encode()


TEST_SKIN = ROOT.parent / 'WF-Ballistics/src/main/resources/assets/wflib/textures/entity/arm_test_skin.png'
TEST_SCALE = 16
# Arm faces by joint-frame outward normal (bind = joint frame: +Z elbow point, +Y shoulder -> fist).
FACE_COLOURS = {'-X': (230, 200, 40), '-Z': (220, 50, 50), '+X': (50, 170, 70), '+Z': (50, 90, 220)}
# Fist = hand frame (MotionTraceTest holds, both sides: hand +X view-left, +Z down).
FIST = {'right': {'+X': 'PALM', '-X': 'BACK', '-Z': 'THUMB', '+Z': 'PINKY'},
        'left': {'-X': 'PALM', '+X': 'BACK', '-Z': 'THUMB', '+Z': 'PINKY'}}
FIST_COLOURS = {'PALM': (240, 60, 240), 'BACK': (250, 250, 250), 'THUMB': (255, 140, 0), 'PINKY': (0, 220, 230)}
ARM_LABELS = {'-Z': 'IN', '+Z': 'ELB', '+X': '+X', '-X': '-X'}


def test_skin() -> bytes:
    """Wide-layout skin, `TEST_SCALE` px per skin px: arm faces coloured by joint-frame side (upper light, forearm
    full), elbow line + labels, fist band + end cap by hand side (palm / back / thumb / pinky / knuckles)."""
    from io import BytesIO
    from PIL import Image, ImageDraw, ImageFont
    s = TEST_SCALE
    image = Image.new('RGBA', (64 * s, 64 * s), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    font = ImageFont.load_default(size=int(s * 1.1))
    small = ImageFont.load_default(size=int(s * 0.7))

    def row(y):
        return (y + CAP) / (END + CAP) * 12

    elbow, fist = row(UPPER), row(UPPER + FOREARM * (TWISTS - 1) / TWISTS)
    for side in SIDES:
        u, v = SKIN_UV[side][0]
        d, w = 4, 4
        columns = {'-X': u, '-Z': u + d, '+X': u + d + w, '+Z': u + 2 * d + w}
        top = (v + d) * s
        for face, u0 in columns.items():
            x0, x1 = u0 * s, (u0 + d) * s
            light = tuple(c + (255 - c) // 2 for c in FACE_COLOURS[face])
            draw.rectangle((x0, top, x1 - 1, top + elbow * s), fill=light)
            draw.rectangle((x0, top + elbow * s, x1 - 1, top + fist * s), fill=FACE_COLOURS[face])
            hand = FIST[side][face]
            draw.rectangle((x0, top + fist * s, x1 - 1, top + 12 * s - 1), fill=FIST_COLOURS[hand])
            draw.text(((x0 + x1) / 2, top + (fist + 12) / 2 * s), hand, fill=(0, 0, 0), font=small, anchor='mm')
            draw.line((x0 + d * s / 2, top, x0 + d * s / 2, top + fist * s), fill=(20, 20, 20), width=max(1, s // 4))
            draw.rectangle((x0, top + elbow * s - s // 4, x1 - 1, top + elbow * s + s // 4), fill=(0, 0, 0))
            for at in (elbow / 2, (elbow + fist) / 2):
                draw.text(((x0 + x1) / 2, top + at * s), ARM_LABELS[face], fill=(0, 0, 0), font=font, anchor='mm',
                          stroke_width=2, stroke_fill=(255, 255, 255))
            draw.text(((x0 + x1) / 2, top + (elbow - 0.9) * s), side[0].upper(), fill=(0, 0, 0), font=font,
                      anchor='mm', stroke_width=2, stroke_fill=(255, 255, 255))
        # caps: shoulder (u + d) grey, fist end (u + d + w) = knuckles
        draw.rectangle(((u + d) * s, v * s, (u + d + w) * s - 1, (v + d) * s - 1), fill=(120, 120, 120))
        draw.rectangle(((u + d + w) * s, v * s, (u + d + 2 * w) * s - 1, (v + d) * s - 1), fill=(30, 30, 30))
        draw.text(((u + d + w + w / 2) * s, (v + d / 2) * s), 'KNUCKLE', fill=(255, 255, 255), font=small,
                  anchor='mm')
    out = BytesIO()
    image.save(out, 'PNG')
    return out.getvalue()


def write():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(build())
    TEST_SKIN.parent.mkdir(parents=True, exist_ok=True)
    TEST_SKIN.write_bytes(test_skin())
    return OUT, TEST_SKIN
