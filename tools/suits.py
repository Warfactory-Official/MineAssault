"""Builds the original suits and mask of pack ma_suits: boxes on the armour frame, one 128x128 sheet each. python3 tools/suits.py [suit...]

Units: vanilla model pixels. Vest shells start at body z +-2.9: anything flatter hides under a worn carrier.
"""
import json
import struct
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).parent))
from glb_format import encode

ROOT = Path(__file__).resolve().parent.parent
PACK = ROOT / 'content/packs/ma_suits'
NS = 'ma_suits'
SHEET = 128
DENSITY = 2
OVERLAP = .02
PIVOT = {'head': (0, 0, 0), 'body': (0, 0, 0), 'right_arm': (5, -2, 0), 'left_arm': (-5, -2, 0),
         'right_leg': (1.9, -12, 0), 'left_leg': (-1.9, -12, 0)}
MIRROR = {'right_arm': 'left_arm', 'right_leg': 'left_leg'}
FACES = {'front': ((0, 0, -1), (0, 1, 0)), 'back': ((0, 0, 1), (0, 1, 0)), 'outer': ((1, 0, 0), (0, 1, 0)),
         'inner': ((-1, 0, 0), (0, 1, 0)), 'top': ((0, 1, 0), (0, 0, 1)), 'bottom': ((0, -1, 0), (0, 0, 1))}


def rgb(value):
    return np.array(tuple(bytes.fromhex(value)), dtype=float)


class Material:
    def __init__(self, base, light, dark, deep):
        self.base, self.light, self.dark, self.deep = map(rgb, (base, light, dark, deep))


class Box:
    def __init__(self, bone, x, y, z, paint, skip=(), top=(0, 0), bottom=(0, 0), front=(0, 0), outer=(0, 0)):
        self.bone, self.paint, self.skip = bone, paint, set(skip)
        self.lo = np.array([x[0], y[0], z[0]], float)
        self.hi = np.array([x[1], y[1], z[1]], float)
        self.inset = (top, bottom, front, outer)

    def corner(self, sign):
        mid, half = (self.lo + self.hi) / 2, (self.hi - self.lo) / 2
        top, bottom, front, outer = self.inset
        x, y, z = half
        if sign[1] > 0:
            x, z = x - top[0], z - top[1]
        else:
            x, z = x - bottom[0], z - bottom[1]
        if sign[2] < 0:
            x, y = x - front[0], y - front[1]
        if sign[0] > 0:
            y, z = y - outer[0], z - outer[1]
        return mid + np.array(sign) * (x, y, z)

    def quads(self):
        for name, (normal, up) in FACES.items():
            if name in self.skip:
                continue
            n, u = np.array(normal), np.array(up)
            r = np.cross(-n, u)
            points = [self.corner(tuple(n + a * r + b * u)) for a, b in ((-1, 1), (-1, -1), (1, -1), (1, 1))]
            size = self.hi - self.lo
            yield name, points, (abs(size @ r), abs(size @ u))


class Face:
    """Texel canvas of one box face; (0, 0) = top left seen from outside."""

    def __init__(self, name, width, height):
        self.name, self.w, self.h = name, width, height
        self.px = np.zeros((height, width, 3))

    def rect(self, x, y, w, h, colour):
        x, y = (x + self.w if x < 0 else x), (y + self.h if y < 0 else y)
        self.px[max(y, 0):max(y + h, 0), max(x, 0):max(x + w, 0)] = colour

    def fill(self, material, rim=True):
        base = {'top': material.light, 'bottom': material.deep}.get(self.name, material.base)
        self.px[:] = base
        if rim and self.name not in ('top', 'bottom'):
            self.rect(0, 0, self.w, 1, material.light)
            self.rect(0, self.h - 1, self.w, 1, material.dark)

    def fold(self, x, y, material, flip=False):
        for row, (start, length) in enumerate(((0, 5), (2, 5), (4, 3))):
            left = x - start - length if flip else x + start
            self.rect(max(left, 0), y + row, length + min(left, 0), 1, material.dark)

    def frame(self, x, y, w, h, light, dark):
        self.rect(x, y, w, 1, light)
        self.rect(x, y, 1, h, light)
        self.rect(x, y + h - 1, w, 1, dark)
        self.rect(x + w - 1, y, 1, h, dark)

    def dashes(self, x, y, length, colour, vertical=False):
        for i in range(0, length, 2):
            self.rect(x if vertical else x + i, y + i if vertical else y, 1, 1, colour)


def islands(boxes):
    result = []
    for box in boxes:
        for name, points, (w, h) in box.quads():
            face = Face(name, max(1, round(w * DENSITY)), max(1, round(h * DENSITY)))
            box.paint(face)
            result.append((box, points, face))
    return result


def pack(faces):
    sheet = np.zeros((SHEET, SHEET, 4), np.uint8)
    sky, placed, seen = [0] * SHEET, {}, {}
    for i in sorted(range(len(faces)), key=lambda i: (-faces[i][2].h, -faces[i][2].w)):
        face = faces[i][2]
        key = (face.w, face.h, face.px.tobytes())
        if key in seen:
            placed[i] = placed[seen[key]]
            continue
        y, x = min((max(sky[x:x + face.w]), x) for x in range(SHEET - face.w + 1))
        if y + face.h > SHEET:
            raise SystemExit('texture sheet is full')
        sheet[y:y + face.h, x:x + face.w, :3] = face.px.clip(0, 255).round()
        sheet[y:y + face.h, x:x + face.w, 3] = 255
        sky[x:x + face.w] = [y + face.h] * face.w
        placed[i], seen[key] = (x, y), i
    return sheet, placed, max(sky)


def geometry(faces, placed):
    meshes = {}
    for i, (box, points, face) in enumerate(faces):
        x, y = placed[i]
        uv = np.array([(x, y), (x, y + face.h), (x + face.w, y + face.h), (x + face.w, y)], float) / SHEET
        for mirrored in ((False, True) if box.bone in MIRROR else (False,)):
            p = np.array(points)
            if mirrored:
                p = p * (-1, 1, 1) + (0, 0, OVERLAP)
            bone = MIRROR[box.bone] if mirrored else box.bone
            p = (p - PIVOT[bone]) / 16
            order = (0, 2, 1, 0, 3, 2) if mirrored else (0, 1, 2, 0, 2, 3)
            a, b, c = p[order[0]], p[order[1]], p[order[2]]
            normal = np.cross(b - a, c - a)
            normal /= np.linalg.norm(normal)
            pos, nor, tex, idx = meshes.setdefault(bone, ([], [], [], []))
            idx += [len(pos) + k for k in order]
            pos += list(p)
            nor += [normal] * 4
            tex += list(uv)
    return meshes


def glb(name, meshes):
    binary, views, accessors, nodes, out = bytearray(), [], [], [], []

    def accessor(values, kind, component, fmt, bounds=False):
        data = np.array(values, fmt)
        binary.extend(b'\0' * (-len(binary) % 4))
        views.append({'buffer': 0, 'byteOffset': len(binary), 'byteLength': data.nbytes})
        binary.extend(data.tobytes())
        entry = {'bufferView': len(views) - 1, 'componentType': component, 'count': len(data), 'type': kind}
        if bounds:
            entry.update(min=data.min(0).tolist(), max=data.max(0).tolist())
        accessors.append(entry)
        return len(accessors) - 1

    for bone, (pos, nor, tex, idx) in meshes.items():
        attributes = {'POSITION': accessor(pos, 'VEC3', 5126, '<f4', True), 'NORMAL': accessor(nor, 'VEC3', 5126, '<f4'),
                      'TEXCOORD_0': accessor(tex, 'VEC2', 5126, '<f4')}
        out.append({'name': bone, 'primitives': [{'attributes': attributes, 'indices': accessor(idx, 'SCALAR', 5123, '<u2'),
                                                  'material': 0}]})
        nodes.append({'name': bone, 'mesh': len(out) - 1, 'translation': [v / 16 for v in PIVOT[bone]]})
    path = f'textures/armor/{name}.png'
    doc = {'asset': {'version': '2.0', 'generator': 'tools/suits.py'}, 'scene': 0, 'scenes': [{'nodes': list(range(len(nodes)))}],
           'nodes': nodes, 'meshes': out,
           'materials': [{'name': 'suit', 'pbrMetallicRoughness': {'metallicFactor': 0.0, 'roughnessFactor': 1.0,
                                                                   'baseColorTexture': {'index': 0}}}],
           'samplers': [{'magFilter': 9728, 'minFilter': 9728}], 'textures': [{'source': 0, 'sampler': 0}],
           'images': [{'uri': f'../../{path}', 'mimeType': 'image/png', 'extras': {'resourceLocation': f'{NS}:{path}'}}],
           'accessors': accessors, 'bufferViews': views, 'buffers': [{'byteLength': len(binary)}]}
    return encode(doc, binary)


CANVAS = Material('645a42', '756a50', '51482f', '3d3624')
TROUSER = Material('48463c', '56534a', '3a382f', '2b2a23')
LEATHER = Material('5e412a', '745238', '472f1d', '332114')
STEEL = Material('70767a', '8d9498', '565c60', '3f4447')
BOOT = Material('332c26', '433a32', '251f1a', '191512')
GLOVE = Material('40342a', '514337', '30261e', '231b15')
STITCH = rgb('a8956c')
BRASS = rgb('b08a3c')


def jacket(f):
    f.fill(CANVAS)
    if f.name == 'front':
        f.rect(8, 1, 2, f.h - 1, CANVAS.dark)
        f.dashes(7, 2, f.h - 3, STITCH, True)
    elif f.name == 'back':
        f.fold(1, 16, CANVAS)
        f.fold(f.w - 1, 18, CANVAS, True)
    elif f.name in ('outer', 'inner'):
        f.fold(1, 7, CANVAS)
        f.fold(f.w - 1, 14, CANVAS, True)


def collar(f):
    f.fill(CANVAS)
    if f.name in ('front', 'back'):
        f.rect(0, f.h - 2, f.w, 1, CANVAS.deep)


def belt(f):
    f.fill(BOOT)
    if f.name == 'front':
        f.rect(f.w // 2 - 2, 0, 4, f.h, BRASS)
        f.rect(f.w // 2 - 1, 1, 2, max(f.h - 2, 1), BOOT.deep)


def pouch(f):
    f.fill(LEATHER)
    if f.name in ('front', 'back'):
        f.rect(0, 2, f.w, 1, LEATHER.deep)
        f.rect(f.w // 2, 2, 1, 1, BRASS)


def sleeve(f):
    f.fill(CANVAS)
    if f.name in ('front', 'back', 'outer', 'inner'):
        f.rect(0, f.h - 2, f.w, 1, CANVAS.deep)
        f.fold(1, 9, CANVAS)
        f.fold(f.w, 13, CANVAS, True)


def glove(f):
    f.fill(GLOVE)
    if f.name in ('front', 'back', 'outer', 'inner'):
        f.rect(0, 1, f.w, 1, GLOVE.dark)
    if f.name == 'outer':
        f.rect(2, 3, f.w - 4, 2, LEATHER.light)
        for x in range(3, f.w - 1, 3):
            f.rect(x, 5, 1, f.h - 5, GLOVE.dark)


def trousers(f):
    f.fill(TROUSER, False)
    if f.name == 'outer':
        f.rect(f.w // 2, 0, 1, f.h, TROUSER.dark)
    elif f.name in ('front', 'back'):
        f.fold(1, 3, TROUSER)
        f.fold(f.w, 11, TROUSER, True)


def pocket(f):
    f.fill(TROUSER)
    if f.name == 'outer':
        f.rect(0, 2, f.w, 1, TROUSER.deep)
        f.rect(f.w // 2, 2, 1, 1, STITCH)


def strap(f):
    f.fill(BOOT, False)


def boot(f):
    f.fill(BOOT)
    if f.name == 'front':
        for y in range(1, f.h - 3, 2):
            f.rect(f.w // 2 - 2, y, 4, 1, STITCH * .7)
    if f.name in ('front', 'back', 'outer', 'inner'):
        f.rect(0, f.h - 1, f.w, 1, BOOT.deep)


def toe(f):
    f.fill(BOOT)
    if f.name == 'front':
        f.rect(0, f.h - 1, f.w, 1, BOOT.deep)


def gunfight_light():
    def chest(f):
        f.fill(LEATHER)
        if f.name != 'front':
            return
        f.frame(0, 0, f.w, f.h, LEATHER.light, LEATHER.deep)
        f.dashes(1, 1, f.w - 2, STITCH)
        f.dashes(1, f.h - 2, f.w - 2, STITCH)
        x, y, w, h = 2, 3, f.w - 4, f.h - 6
        f.rect(x, y, w, h, STEEL.base)
        f.rect(x, y, w, 1, STEEL.light)
        f.rect(x, y + h // 2, w, 1, STEEL.deep)
        f.rect(x, y + h // 2 + 1, w, 1, STEEL.light)
        f.rect(x, y + h - 1, w, 1, STEEL.dark)
        f.rect(x + 2, y + 1, 3, 1, STEEL.dark)
        f.rect(x + w - 5, y + h - 2, 3, 1, STEEL.dark)
        for rx in (x, x + w - 1):
            for ry in (y, y + h - 1):
                f.rect(rx, ry, 1, 1, STEEL.deep)

    def backplate(f):
        f.fill(LEATHER)
        if f.name == 'back':
            f.frame(0, 0, f.w, f.h, LEATHER.light, LEATHER.deep)
            f.dashes(1, 1, f.w - 2, STITCH)
            f.rect(f.w // 2, 2, 1, f.h - 4, LEATHER.dark)
            f.rect(2, f.h // 2, f.w - 4, 1, LEATHER.dark)

    def shoulder(f):
        f.fill(LEATHER)
        if f.name in ('outer', 'front', 'back'):
            f.dashes(0, f.h - 2, f.w, STITCH)
            f.rect(0, f.h // 2, f.w, 1, LEATHER.dark)

    def splint(f):
        f.fill(LEATHER)
        if f.name == 'outer':
            for x in range(1, f.w - 1, 3):
                f.rect(x, 1, 1, f.h - 2, STEEL.light)
                f.rect(x + 1, 1, 1, f.h - 2, STEEL.dark)
            for y in (2, f.h - 3):
                f.rect(0, y, f.w, 1, LEATHER.deep)

    def knee(f):
        f.fill(LEATHER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, LEATHER.light, LEATHER.deep)
            f.rect(1, 2, f.w - 2, 2, STEEL.base)
            f.rect(1, 2, f.w - 2, 1, STEEL.light)

    return [
        Box('body', (-4.55, 4.55), (-12.4, .35), (-2.55, 2.55), jacket),
        Box('body', (-3.4, 3.4), (-1.5, .3), (-3.5, -2.5), collar, ('back',), front=(.6, 0)),
        Box('body', (-3.7, 3.7), (-2.6, .3), (2.5, 4.4), collar, ('front',), bottom=(.5, .5)),
        Box('body', (-3.6, 3.6), (-8, -1.8), (-2.85, -2.5), chest, ('back',), front=(.15, .15)),
        Box('body', (-3.6, 3.6), (-9, -2.8), (2.5, 2.85), backplate, ('front',)),
        Box('body', (-4.8, 4.8), (-11.5, -10), (-2.8, 2.8), belt, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (4.8, 9.1), (-3.4, 1), (-2.9, 2.9), shoulder, ('inner', 'bottom'), top=(.6, .6)),
        Box('right_arm', (8.45, 9), (-8.6, -4), (-1.9, 1.9), splint, ('inner',), outer=(.2, .2)),
        Box('right_arm', (3.65, 8.35), (-12.4, -8.9), (-2.4, 2.4), glove, ('top',)),
        Box('right_leg', (-.4, 4.3), (-20, -11.7), (-2.45, 2.45), trousers),
        Box('right_leg', (.7, 3.5), (-15.3, -12.5), (-3.6, -2.4), pouch, ('back',)),
        Box('right_leg', (4.25, 4.9), (-17, -13.6), (-1.6, 1.6), pocket, ('inner',)),
        Box('right_leg', (.2, 3.7), (-19.3, -16), (-3.2, -2.4), knee, ('back',), front=(.4, .4)),
        Box('right_leg', (-.5, 4.4), (-17.9, -17.1), (-2.55, 2.55), strap, ('top', 'bottom')),
        Box('right_leg', (-.45, 4.4), (-24.35, -19.4), (-2.65, 2.6), boot),
        Box('right_leg', (-.2, 4.15), (-24.35, -22.2), (-3.6, -2.6), toe, ('back',), front=(.3, .2)),
    ]


IRON = Material('5d5751', '7b736b', '463f3a', '2c2724')
RUST = Material('7a4829', '915a36', '5d351d', '43260f')
PADDING = Material('6a5a41', '7c6b4f', '544631', '3d3222')
RUBBER = Material('4f6a63', '608078', '3e5550', '2c3d39')
BLACK_RUBBER = Material('2b2d2e', '3e4142', '1f2122', '141516')
LENS = Material('1d3034', '5f8286', '14232a', '0c161a')
CANISTER = Material('5b6147', '70775a', '474c37', '323626')
TAPE = Material('b39a35', 'c9b04a', '8f7a28', '6b5b1c')
DUCK = Material('8a6f43', 'a08455', '6e5733', '4c3b22')
HOOD = Material('4a443d', '5b544b', '3a352f', '282420')
HELMET = Material('6b2a22', '85392e', '521f19', '361410')
REFLECTIVE = Material('b9b48f', 'd2cda6', '8f8a68', '6a664b')
OILSKIN = Material('4c5361', '5d6575', '3c424e', '2a2e37')
WEBBING = Material('8a7a52', 'a08f63', '6b5e3e', '4a402a')
COMPOSITE = Material('5a5f4c', '6e745d', '474b3b', '32352a')
GAUGE = rgb('9fb36a')
WELD = rgb('a59c90')
SIDES = ('front', 'back', 'outer', 'inner')


def plain(material):
    return lambda f: f.fill(material)


def gas_mask():
    def shell(f):
        f.fill(BLACK_RUBBER)
        if f.name in ('outer', 'inner'):
            f.rect(0, 3, f.w, 2, BLACK_RUBBER.light)
        elif f.name == 'front':
            f.rect(f.w // 2 - 1, 0, 2, 3, BLACK_RUBBER.light)
            f.rect(1, f.h - 3, f.w - 2, 1, BLACK_RUBBER.deep)

    def lens(f):
        f.fill(STEEL)
        if f.name == 'front':
            f.rect(1, 1, f.w - 2, f.h - 2, LENS.base)
            f.rect(1, 1, 2, 1, LENS.light)
            f.rect(1, 2, 1, 1, LENS.light)

    def valve(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)
            for y in range(1, f.h - 1, 2):
                f.rect(1, y, f.w - 2, 1, BLACK_RUBBER.deep)

    def canister(f):
        f.fill(CANISTER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, CANISTER.light, CANISTER.deep)
            f.rect(2, 2, f.w - 4, f.h - 4, CANISTER.deep)
        elif f.name in SIDES:
            f.rect(1, 0, 1, f.h, TAPE.base)

    def strap(f):
        f.fill(LEATHER, False)

    return [
        Box('head', (-4.3, 4.3), (-.3, 6.2), (-4.45, -.4), shell, ('back',), front=(.3, .2)),
        Box('head', (-4.25, 4.25), (3.8, 4.8), (-.5, 4.25), strap, ('front', 'top', 'bottom')),
        Box('head', (-.7, .7), (6, 8.25), (-4.3, 4.3), strap, ('bottom',)),
        Box('head', (.6, 3.6), (2.9, 5.5), (-5, -4.3), lens, ('back',), front=(.2, .2)),
        Box('head', (-3.6, -.6), (2.9, 5.5), (-5, -4.3), lens, ('back',), front=(.2, .2)),
        Box('head', (-1.3, 1.3), (.3, 2.6), (-5.4, -4.3), valve, ('back',), front=(.3, .3)),
        Box('head', (-4.7, -1.8), (-.6, 2.2), (-6.3, -4.2), canister, ('back',), front=(.3, .3)),
    ]


def primitive_heavy():
    def rivets(f, material=IRON):
        for x in (1, f.w - 2):
            for y in (1, f.h - 2):
                f.rect(x, y, 1, 1, material.deep)
                f.rect(x, y - 1, 1, 1, material.light)

    def rust(f, x, y, w):
        f.rect(x, y, w, 1, RUST.base)
        f.rect(x + 1, y + 1, max(w - 2, 1), 1, RUST.dark)

    def plate(patches=(), seam=None):
        def paint(f):
            f.fill(IRON)
            if f.name not in SIDES:
                return
            f.frame(0, 0, f.w, f.h, IRON.light, IRON.deep)
            for x, y, w in patches:
                rust(f, int(x * f.w), int(y * f.h), w)
            if seam is not None:
                y = int(seam * f.h)
                f.rect(1, y, f.w - 2, 1, IRON.deep)
                f.dashes(1, y, f.w - 2, WELD)
            if f.w > 5 and f.h > 5:
                rivets(f)
        return paint

    def helmet(f):
        plate(((.1, .7, 5), (.6, .25, 4)), .55 if f.name != 'front' else None)(f)
        if f.name == 'top':
            f.rect(f.w // 2 - 1, 0, 2, f.h, IRON.dark)
            f.dashes(f.w // 2 - 1, 0, f.h, WELD, True)

    def visor(f):
        f.fill(IRON)
        if f.name != 'front':
            return
        f.frame(0, 0, f.w, f.h, IRON.light, IRON.deep)
        f.rect(2, 4, f.w - 4, 2, rgb('0d0c0b'))
        f.rect(2, 3, f.w - 4, 1, IRON.deep)
        f.rect(2, 6, f.w - 4, 1, IRON.light)
        for x in range(f.w // 2 + 2, f.w - 3, 2):
            for y in (9, 11):
                f.rect(x, y, 1, 1, IRON.deep)
        rust(f, 3, 10, 5)
        rust(f, 11, 1, 4)
        rivets(f)

    def padding(f):
        f.fill(PADDING)
        if f.name in SIDES:
            for x in range(3, f.w, 4):
                f.rect(x, 0, 1, f.h, PADDING.dark)
            for y in range(4, f.h, 5):
                f.dashes(0, y, f.w, PADDING.deep)

    def chest(f):
        plate(((.08, .62, 5), (.62, .2, 4)))(f)
        if f.name == 'front':
            x = f.w // 2 + 1
            f.rect(x, 1, 1, f.h - 2, IRON.deep)
            f.dashes(x, 1, f.h - 2, WELD, True)
            f.rect(3, 4, 5, 4, RUST.base)
            f.frame(3, 4, 5, 4, WELD, RUST.deep)

    def belt(f):
        f.fill(LEATHER)
        if f.name == 'front':
            f.rect(f.w // 2 - 3, 0, 6, f.h, IRON.light)
            f.rect(f.w // 2 - 2, 1, 4, max(f.h - 2, 1), IRON.deep)

    def gauntlet(f):
        f.fill(LEATHER)
        if f.name == 'outer':
            f.rect(1, 1, f.w - 2, f.h - 3, IRON.base)
            f.rect(1, 1, f.w - 2, 1, IRON.light)
            f.rect(1, f.h // 2, f.w - 2, 1, IRON.deep)

    def boot(f):
        f.fill(BOOT)

    return [
        Box('head', (-5.3, 5.3), (-.7, 9.3), (-5.2, 5.2), helmet, top=(.5, .5)),
        Box('head', (-4.7, 4.7), (.2, 8), (-5.9, -5.1), visor, ('back',), front=(.4, .4)),
        Box('head', (-5.5, 5.5), (7.6, 8.4), (-6.3, -5), plate(), ('back',)),
        Box('body', (-4.6, 4.6), (-12.5, .3), (-2.6, 2.6), padding),
        Box('body', (-5.1, 5.1), (-2.6, -.75), (-3.7, 3.7), plate(), top=(.5, .5)),
        Box('body', (-4.9, 4.9), (-8.4, -1.6), (-4.1, -2.5), chest, ('back',), front=(.8, .5)),
        Box('body', (-4.3, 4.3), (-10.8, -8.1), (-3.5, -2.5), plate(((.2, .4, 5),)), ('back',), front=(.3, .1)),
        Box('body', (-4.8, 4.8), (-10, -1.6), (2.5, 3.9), plate(((.15, .2, 5), (.55, .7, 5)), .5), ('front',)),
        Box('body', (-4.95, 4.95), (-12.2, -10.6), (-2.95, 2.95), belt),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), padding),
        Box('right_arm', (4.5, 9.6), (-3, 1.5), (-3.4, 3.4), plate(((.2, .5, 4),)), ('inner',), top=(1, .8)),
        Box('right_arm', (5, 9.2), (-4.8, -2.8), (-3, 3), plate(), ('inner', 'top')),
        Box('right_arm', (3.6, 9), (-9.6, -5.8), (-2.95, 2.95), plate(((.3, .5, 4),))),
        Box('right_arm', (3.6, 8.5), (-12.45, -9.3), (-2.55, 2.55), gauntlet),
        Box('right_leg', (-.4, 4.4), (-22.8, -11.7), (-2.5, 2.5), padding),
        Box('right_leg', (.1, 4.5), (-16, -11.9), (-3.5, -2.4), plate(((.3, .5, 4),)), ('back',), front=(.2, .2)),
        Box('right_leg', (4.3, 5.2), (-16, -11.9), (-2.3, 2.3), plate(), ('inner',)),
        Box('right_leg', (.1, 4), (-18.6, -15.9), (-3.9, -2.4), plate(), ('back',), front=(.6, .5)),
        Box('right_leg', (-.05, 4.6), (-22.8, -18.2), (-3.1, 2.8), plate(((.2, .6, 4),), .35)),
        Box('right_leg', (-.45, 4.5), (-24.4, -22.6), (-2.8, 2.7), boot),
        Box('right_leg', (-.3, 4.35), (-24.4, -22.3), (-4, -2.7), plate(), ('back',), front=(.4, .3)),
    ]


def chemical_basic():
    def rubber(f):
        f.fill(RUBBER)

    def coat(f):
        f.fill(RUBBER)
        if f.name in ('back', 'outer', 'inner'):
            f.fold(1, 12, RUBBER)
            f.fold(f.w - 1, 17, RUBBER, True)

    def flap(f):
        f.fill(RUBBER, False)
        if f.name == 'front':
            f.rect(0, 0, 1, f.h, RUBBER.light)
            f.rect(f.w - 1, 0, 1, f.h, RUBBER.deep)
            for y in range(3, f.h - 1, 5):
                f.rect(1, y, f.w - 2, 1, BLACK_RUBBER.base)
                f.rect(f.w // 2, y, 1, 1, STEEL.light)

    def cape(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.dashes(0, f.h - 2, f.w, TAPE.dark)

    def patch(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)

    def rim(f):
        f.fill(BLACK_RUBBER)

    def hood(f):
        f.fill(RUBBER)
        if f.name == 'top':
            f.rect(f.w // 2 - 1, 0, 1, f.h, RUBBER.dark)
        elif f.name == 'back':
            f.rect(f.w // 2 - 1, 0, 1, f.h, RUBBER.dark)
            f.fold(1, 6, RUBBER)
            f.fold(f.w - 1, 10, RUBBER, True)
        elif f.name in SIDES:
            f.fold(1, 9, RUBBER)

    def sleeve(f):
        f.fill(RUBBER)
        if f.name in SIDES:
            f.fold(1, 7, RUBBER)
            f.fold(f.w, 12, RUBBER, True)

    def tape(f):
        f.fill(TAPE, False)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, TAPE.dark)

    def black(f):
        f.fill(BLACK_RUBBER)

    def boot(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.rect(0, f.h - 2, f.w, 1, BLACK_RUBBER.light)
            f.rect(0, f.h - 1, f.w, 1, BLACK_RUBBER.deep)

    return [
        Box('head', (-4.8, 4.8), (-.7, 8.9), (-3.7, 4.8), hood, ('front',), top=(.5, .4)),
        Box('head', (-4.9, 4.9), (7.4, 8.9), (-4.7, -3.6), rim, top=(.5, 0)),
        Box('head', (4.3, 4.95), (-.8, 7.5), (-4.7, -3.6), rim),
        Box('head', (-4.95, -4.3), (-.8, 7.5), (-4.7, -3.6), rim),
        Box('head', (-4.95, 4.95), (-1.2, -.35), (-4.7, 4.7), rim, ('top',)),
        Box('body', (-4.65, 4.65), (-12.6, .35), (-2.6, 2.6), coat),
        Box('body', (-4.75, 4.75), (-3.2, .4), (-2.75, 2.75), cape),
        Box('body', (-1.5, 1.5), (-12, -1), (-2.88, -2.6), flap, ('back',)),
        Box('body', (-4.8, 4.8), (-10.4, -9.5), (-2.8, 2.8), black, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (3.55, 8.65), (-8.8, -7.8), (-2.7, 2.7), tape),
        Box('right_arm', (3.6, 8.55), (-12.4, -8.8), (-2.55, 2.55), black),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), rubber),
        Box('right_leg', (-.5, 4.6), (-15.2, -11.9), (-2.75, 2.75), coat, ('top',)),
        Box('right_leg', (.5, 3.5), (-17.6, -15.3), (-2.9, -2.4), patch, ('back',), front=(.2, .2)),
        Box('right_leg', (-.5, 4.55), (-18.6, -17.7), (-2.7, 2.7), tape),
        Box('right_leg', (-.45, 4.5), (-24.4, -18.6), (-2.65, 2.65), boot),
        Box('right_leg', (-.3, 4.35), (-24.4, -22.4), (-3.5, -2.6), boot, ('back',), front=(.4, .4)),
    ]


def fire_basic():
    def coat(f):
        f.fill(DUCK)
        if f.name in ('back', 'outer', 'inner'):
            f.fold(1, 5, DUCK)
            f.fold(f.w - 1, 11, DUCK, True)
        bands(f, (15,))

    def bands(f, rows):
        if f.name in SIDES:
            for y in rows:
                f.rect(0, y, f.w, 1, REFLECTIVE.light)
                f.rect(0, y + 1, f.w, 1, REFLECTIVE.dark)

    def flap(f):
        f.fill(DUCK, False)
        if f.name == 'front':
            f.rect(0, 0, 1, f.h, DUCK.light)
            f.rect(f.w - 1, 0, 1, f.h, DUCK.deep)
            for y in (3, 9, 19):
                f.rect(0, y, f.w, 2, LEATHER.base)
                f.rect(f.w // 2 - 1, y, 2, 2, STEEL.light)
                f.rect(f.w // 2, y + 1, 1, 1, STEEL.deep)

    def collar(f):
        f.fill(LEATHER)

    def hood(f):
        f.fill(HOOD)
        if f.name in ('back', 'outer', 'inner'):
            for x in range(3, f.w, 5):
                f.rect(x, 0, 1, f.h, HOOD.dark)

    def shell(f):
        f.fill(HELMET)

    def badge(f):
        f.fill(LEATHER, False)
        if f.name == 'front':
            f.rect(0, 0, f.w, f.h, BRASS)
            f.rect(1, 1, f.w - 2, f.h - 2, HELMET.deep)

    def toe(f):
        f.fill(BLACK_RUBBER)

    def brim(f):
        f.fill(HELMET)
        if f.name in SIDES:
            f.rect(0, 0, f.w, 1, HELMET.light)

    def crest(f):
        f.fill(LEATHER, False)
        if f.name == 'top':
            f.dashes(f.w // 2, 0, f.h, STITCH, True)

    def sleeve(f):
        f.fill(DUCK)
        if f.name in SIDES:
            f.fold(1, 5, DUCK)
        bands(f, (13,))

    def glove(f):
        f.fill(LEATHER)
        if f.name in SIDES:
            f.dashes(0, 1, f.w, STITCH)

    def skirt(f):
        f.fill(DUCK)
        if f.name in SIDES:
            f.fold(2, 1, DUCK)
        bands(f, (f.h - 4,))

    def trousers(f):
        f.fill(DUCK)

    def boot(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.rect(0, 0, f.w, 1, REFLECTIVE.dark)
            f.rect(0, f.h - 1, f.w, 1, BLACK_RUBBER.deep)

    return [
        Box('head', (-4.7, 4.7), (-.8, 7), (-3.6, 4.7), hood, ('front', 'top')),
        Box('head', (4.25, 4.8), (-.8, 7), (-4.5, -3.5), hood),
        Box('head', (-4.8, -4.25), (-.8, 7), (-4.5, -3.5), hood),
        Box('head', (-4.8, 4.8), (-1.2, -.35), (-4.5, 4.75), hood, ('top',)),
        Box('head', (-5, 5), (6.7, 9.9), (-5, 5), shell, ('bottom',), top=(1, 1)),
        Box('head', (-5.7, 5.7), (6.3, 6.95), (-6.2, 7), brim),
        Box('head', (-1.25, 1.25), (6.9, 9.6), (-5.3, -4), badge, ('back',)),
        Box('head', (-.7, .7), (9.4, 10.6), (-4.4, 4.6), crest, ('bottom',), top=(.2, .8)),
        Box('body', (-4.65, 4.65), (-12.6, .35), (-2.65, 2.65), coat),
        Box('body', (-1.6, 1.6), (-12.3, -.8), (-2.88, -2.6), flap, ('back',)),
        Box('body', (-4.75, 4.75), (-.9, .45), (-2.8, 2.8), collar),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (3.55, 8.65), (-12.45, -8.8), (-2.72, 2.72), glove),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), trousers),
        Box('right_leg', (-.5, 4.7), (-17, -11.9), (-2.85, 2.85), skirt),
        Box('right_leg', (-.45, 4.5), (-24.4, -19), (-2.65, 2.65), boot),
        Box('right_leg', (-.3, 4.35), (-24.4, -22.4), (-3.5, -2.6), toe, ('back',), front=(.4, .4)),
    ]


def gunfight_medium():
    def steel(f, x, y, w, h):
        f.rect(x, y, w, h, STEEL.base)
        f.frame(x, y, w, h, STEEL.light, STEEL.deep)

    def edged(f):
        f.fill(LEATHER)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, LEATHER.light, LEATHER.deep)

    def chest(f):
        edged(f)
        if f.name != 'front':
            return
        half = f.w // 2
        steel(f, 1, 1, half - 1, 9)
        steel(f, half, 1, f.w - half - 1, 9)
        for y in (11, 15):
            steel(f, 2, y, f.w - 4, 4)
        for x in (2, f.w - 3):
            for y in (2, 8):
                f.rect(x, y, 1, 1, STEEL.deep)
        f.rect(3, 4, 4, 1, STEEL.dark)
        f.rect(half + 3, 6, 4, 1, STEEL.dark)

    def back(f):
        edged(f)
        if f.name == 'back':
            for y in range(1, f.h - 3, 4):
                steel(f, 1, y, f.w - 2, 4)
            for y in range(2, f.h - 3, 4):
                for x in (2, f.w - 3):
                    f.rect(x, y, 1, 1, STEEL.deep)

    def gorget(f):
        f.fill(STEEL)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, STEEL.deep)

    def pauldron(f):
        f.fill(STEEL)
        if f.name in ('outer', 'front', 'back'):
            f.rect(0, f.h // 2, f.w, 1, STEEL.deep)
            f.rect(0, f.h // 2 + 1, f.w, 1, STEEL.light)
            f.rect(0, f.h - 2, f.w, 2, LEATHER.base)
            f.dashes(0, f.h - 1, f.w, STITCH)

    def plate(f):
        edged(f)
        if f.name in ('front', 'outer') and f.w > 4 and f.h > 4:
            steel(f, 1, 1, f.w - 2, f.h - 2)
            f.rect(1, f.h // 2, f.w - 2, 1, STEEL.dark)

    return [
        Box('body', (-4.55, 4.55), (-12.4, .35), (-2.55, 2.55), jacket),
        Box('body', (-3.7, 3.7), (-1.6, .5), (-3.7, -2.5), gorget, ('back',), front=(.7, .2)),
        Box('body', (-3.8, 3.8), (-2.2, .5), (2.5, 4.5), gorget, ('front',), bottom=(.4, .6)),
        Box('body', (-4.2, 4.2), (-9.9, -1.6), (-2.85, -2.5), chest, ('back',), front=(.15, .15)),
        Box('body', (-4.2, 4.2), (-9.9, -2.2), (2.5, 2.85), back, ('front',)),
        Box('body', (-4.8, 4.8), (-11.5, -10), (-2.8, 2.8), belt, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (4.7, 9.4), (-3.4, 1.2), (-3.1, 3.1), pauldron, ('inner', 'bottom'), top=(.8, .7)),
        Box('right_arm', (8.4, 9.1), (-5.6, -3.7), (-2.3, 2.3), edged, ('inner',), outer=(.2, .2)),
        Box('right_arm', (5, 9), (-9.4, -5.9), (-2.85, 2.85), plate, ('inner',)),
        Box('right_arm', (3.65, 8.35), (-12.4, -8.9), (-2.4, 2.4), glove, ('top',)),
        Box('right_leg', (-.4, 4.3), (-20, -11.7), (-2.45, 2.45), trousers),
        Box('right_leg', (.3, 4), (-15.9, -12.2), (-3.2, -2.4), plate, ('back',), front=(.3, .2)),
        Box('right_leg', (4.25, 5.1), (-16.6, -12.6), (-1.9, 1.9), pouch, ('inner',)),
        Box('right_leg', (.2, 3.9), (-18.9, -16.1), (-3.6, -2.4), gorget, ('back',), front=(.6, .5)),
        Box('right_leg', (-.5, 4.4), (-17.9, -17.1), (-2.55, 2.55), strap, ('top', 'bottom')),
        Box('right_leg', (-.45, 4.4), (-24.35, -19.4), (-2.65, 2.6), boot),
        Box('right_leg', (.2, 3.9), (-22.6, -19), (-3.1, -2.6), plate, ('back',), front=(.3, .2)),
        Box('right_leg', (-.2, 4.15), (-24.35, -22.3), (-3.6, -2.6), toe, ('back',), front=(.3, .2)),
    ]


def field_basic():
    def parka(f):
        f.fill(OILSKIN)
        if f.name == 'front':
            x = f.w // 2
            f.rect(x - 1, 0, 1, f.h, OILSKIN.light)
            f.rect(x, 0, 1, f.h, OILSKIN.deep)
            for left in (2, f.w - 8):
                f.frame(left, 14, 6, 6, OILSKIN.light, OILSKIN.deep)
                f.rect(left, 16, 6, 1, OILSKIN.deep)
        elif f.name in SIDES:
            f.fold(1, 9, OILSKIN)
            f.fold(f.w - 1, 16, OILSKIN, True)

    def rolled(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.rect(0, f.h // 2, f.w, 1, OILSKIN.deep)
            f.rect(0, f.h - 1, f.w, 1, OILSKIN.deep)

    def webbing(f):
        f.fill(WEBBING, False)
        if f.name in ('front', 'back'):
            f.rect(f.w - 1, 0, 1, f.h, WEBBING.dark)

    def band(f):
        f.fill(WEBBING)
        if f.name == 'front':
            f.rect(f.w // 2 - 2, 0, 4, f.h, STEEL.base)
            f.rect(f.w // 2 - 1, 1, 2, max(f.h - 2, 1), STEEL.deep)

    def pack(f):
        f.fill(WEBBING)
        if f.name in SIDES:
            f.rect(0, 2, f.w, 1, WEBBING.deep)
            f.rect(f.w // 2 - 1, 2, 2, 2, STEEL.base)

    def meter(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'inner':
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)
            f.rect(1, 1, f.w - 2, 3, GAUGE)
            f.rect(f.w // 2, 1, 1, 2, BLACK_RUBBER.deep)
            f.rect(1, f.h - 2, 1, 1, TAPE.light)

    def arm(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.fold(1, 7, OILSKIN)
            f.fold(f.w, 12, OILSKIN, True)

    def patch(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)

    def cuff(f):
        f.fill(WEBBING, False)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, WEBBING.deep)

    def mitt(f):
        f.fill(BLACK_RUBBER)

    def leg(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.fold(1, 4, OILSKIN)

    def gaiter(f):
        f.fill(HOOD)
        if f.name in SIDES:
            for y in range(3, f.h, 4):
                f.rect(0, y, f.w, 1, HOOD.deep)

    return [
        Box('body', (-4.6, 4.6), (-12.5, .35), (-2.6, 2.6), parka),
        Box('body', (-4.1, 4.1), (-1.2, .9), (-3.8, -2.5), rolled, ('back',), front=(.5, .3)),
        Box('body', (-4.4, 4.4), (-3.2, .9), (2.5, 5), rolled, ('front',), top=(.3, .4), bottom=(.6, .7)),
        Box('body', (2.1, 3.3), (-10.4, 0), (-2.8, -2.5), webbing, ('back', 'top')),
        Box('body', (-3.3, -2.1), (-10.4, 0), (-2.8, -2.5), webbing, ('back', 'top')),
        Box('body', (2.1, 3.3), (-10.4, 0), (2.5, 2.8), webbing, ('front', 'top')),
        Box('body', (-3.3, -2.1), (-10.4, 0), (2.5, 2.8), webbing, ('front', 'top')),
        Box('body', (-4.8, 4.8), (-11.4, -10), (-2.85, 2.85), band, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), arm),
        Box('right_arm', (8.4, 8.9), (-7.4, -4.6), (-1.6, 1.6), patch, ('inner',), outer=(.2, .2)),
        Box('right_arm', (3.55, 8.65), (-9.4, -8.5), (-2.65, 2.65), cuff),
        Box('right_arm', (3.6, 8.45), (-12.4, -8.9), (-2.5, 2.5), mitt, ('top',)),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), leg),
        Box('right_leg', (4.3, 5.4), (-16.6, -12.6), (-1.8, 1.8), pack, ('inner',)),
        Box('right_leg', (-.5, 4.5), (-14.6, -13.8), (-2.6, 2.6), webbing, ('top', 'bottom')),
        Box('right_leg', (.4, 3.7), (-18.4, -15.8), (-3.1, -2.4), patch, ('back',), front=(.3, .3)),
        Box('right_leg', (-.5, 4.5), (-22.4, -18.7), (-2.75, 2.7), gaiter),
        Box('right_leg', (-.45, 4.45), (-24.35, -22.3), (-2.65, 2.65), boot),
        Box('right_leg', (-.2, 4.2), (-24.35, -22.4), (-3.6, -2.6), toe, ('back',), front=(.3, .2)),
        Box('left_arm', (-8.95, -8.4), (-3.9, -1.3), (-1.4, 1.4), meter, ('outer',)),
    ]


def gunfight_heavy():
    def rivets(f, x, y, w, h):
        for rx in (x, x + w - 1):
            for ry in (y, y + h - 1):
                f.rect(rx, ry, 1, 1, STEEL.deep)

    def slab(f, x, y, w, h):
        f.rect(x, y, w, h, STEEL.base)
        f.frame(x, y, w, h, STEEL.light, STEEL.deep)

    def edged(f):
        f.fill(LEATHER)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, LEATHER.light, LEATHER.deep)

    def cuirass(f):
        f.fill(STEEL)
        if f.name not in ('front', 'back'):
            return
        f.frame(0, 0, f.w, f.h, STEEL.light, STEEL.deep)
        if f.name == 'front':
            f.rect(f.w // 2 - 1, 1, 1, 10, STEEL.light)
            f.rect(f.w // 2, 1, 1, 10, STEEL.dark)
            f.rect(2, 3, 4, 1, STEEL.dark)
            f.rect(f.w - 7, 6, 4, 1, STEEL.dark)
        else:
            f.rect(f.w // 2 - 2, 1, 4, 10, STEEL.dark)
            for y in range(2, 11, 3):
                f.rect(f.w // 2 - 2, y, 4, 1, STEEL.light)
        for y in range(11, f.h - 1, 3):
            f.rect(0, y, f.w, 1, STEEL.deep)
            f.rect(1, y + 1, f.w - 2, 1, STEEL.light)
        rivets(f, 2, 2, f.w - 4, 8)

    def gorget(f):
        f.fill(STEEL)
        if f.name in SIDES:
            f.rect(0, f.h - 3, f.w, 1, STEEL.deep)
            f.rect(0, f.h - 2, f.w, 1, STEEL.light)
            f.rect(0, f.h - 1, f.w, 1, LEATHER.base)

    def pauldron(f):
        f.fill(STEEL)
        if f.name in ('outer', 'front', 'back'):
            f.rect(0, f.h - 1, f.w, 1, STEEL.deep)
            f.rect(1, 2, 1, 1, STEEL.deep)
            f.rect(f.w - 2, 2, 1, 1, STEEL.deep)

    def lame(f):
        f.fill(STEEL)
        if f.name in ('outer', 'front', 'back'):
            f.rect(0, f.h - 2, f.w, 2, LEATHER.base)
            f.dashes(0, f.h - 1, f.w, STITCH)

    def bracer(f):
        edged(f)
        if f.name in ('front', 'back', 'outer'):
            slab(f, 1, 1, f.w - 2, f.h - 2)
            f.rect(1, f.h // 2, f.w - 2, 1, STEEL.dark)

    def cop(f):
        f.fill(STEEL)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, STEEL.deep)

    def handplate(f):
        f.fill(STEEL)
        if f.name == 'outer':
            f.rect(0, f.h // 2, f.w, 1, STEEL.deep)

    def tasset(f):
        edged(f)
        if f.name in ('front', 'outer'):
            for y in range(1, f.h - 3, 3):
                slab(f, 1, y, f.w - 2, 3)

    def greave(f):
        f.fill(STEEL)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, STEEL.light, STEEL.deep)
            if f.name == 'front':
                f.rect(f.w // 2 - 1, 1, 1, f.h - 2, STEEL.light)
                f.rect(f.w // 2, 1, 1, f.h - 2, STEEL.dark)
            else:
                f.rect(0, 2, f.w, 1, LEATHER.base)
                f.rect(0, f.h - 3, f.w, 1, LEATHER.base)

    return [
        Box('body', (-4.55, 4.55), (-12.4, .35), (-2.55, 2.55), jacket),
        Box('body', (-4.25, 4.25), (-2, 1), (-4.3, -2.5), gorget, ('back',), front=(.6, .1)),
        Box('body', (-4.25, 4.25), (-2.4, 1.2), (2.5, 4.8), gorget, ('front',), bottom=(.4, .6)),
        Box('body', (-4.4, 4.4), (-10.2, -1.2), (-2.87, -2.5), cuirass, ('back',), front=(.15, .15)),
        Box('body', (-4.4, 4.4), (-10.2, -1.6), (2.5, 2.87), cuirass, ('front',)),
        Box('body', (-4.8, 4.8), (-11.7, -10.2), (-2.88, 2.88), belt, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (4.5, 9.8), (-2, 1.7), (-3.4, 3.4), pauldron, ('inner', 'bottom'), top=(1, .9)),
        Box('right_arm', (4.8, 9.5), (-4.3, -1.6), (-3.1, 3.1), lame, ('inner', 'bottom'), top=(.1, .1)),
        Box('right_arm', (7.9, 9.3), (-6.4, -4.5), (-2, 2), cop, ('inner',), outer=(.4, .5)),
        Box('right_arm', (4.6, 9), (-9.6, -6), (-2.9, 2.9), bracer, ('inner',)),
        Box('right_arm', (3.65, 8.35), (-12.4, -8.9), (-2.4, 2.4), glove, ('top',)),
        Box('right_arm', (8.3, 8.8), (-11.7, -9.7), (-2.1, 2.1), handplate, ('inner',), outer=(.2, .3)),
        Box('right_leg', (-.4, 4.3), (-20, -11.7), (-2.45, 2.45), trousers),
        Box('right_leg', (0, 4.2), (-16.4, -11.9), (-3.3, -2.4), tasset, ('back',), front=(.2, .2)),
        Box('right_leg', (4.2, 5.2), (-16.6, -12), (-2.4, 2.4), tasset, ('inner',), outer=(.2, .3)),
        Box('right_leg', (0, 4.1), (-19.2, -16.2), (-3.9, -2.4), cop, ('back',), front=(.7, .6)),
        Box('right_leg', (-.5, 4.4), (-17.9, -17.1), (-2.55, 2.55), strap, ('top', 'bottom')),
        Box('right_leg', (-.45, 4.4), (-24.35, -19.4), (-2.65, 2.6), boot),
        Box('right_leg', (-.5, 4.65), (-22.7, -18.9), (-3.15, 2.85), greave),
        Box('right_leg', (-.3, 4.3), (-24.35, -22.6), (-3.7, -2.6), cop, ('back',), front=(.3, .5)),
    ]


def field_advanced():
    def seams(f):
        f.fill(OILSKIN)
        if f.name == 'front':
            f.rect(f.w // 2 - 1, 0, 1, f.h, OILSKIN.light)
            f.rect(f.w // 2, 0, 1, f.h, OILSKIN.deep)
        elif f.name in SIDES:
            f.fold(1, 9, OILSKIN)
            f.fold(f.w - 1, 16, OILSKIN, True)

    def rolled(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.rect(0, f.h // 2, f.w, 1, OILSKIN.deep)
            f.rect(0, f.h - 1, f.w, 1, BLACK_RUBBER.base)

    def shell(f):
        f.fill(COMPOSITE)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, COMPOSITE.light, COMPOSITE.deep)

    def chest(f):
        shell(f)
        if f.name == 'front':
            f.rect(1, 8, f.w - 2, 1, COMPOSITE.deep)
            f.rect(1, 9, f.w - 2, 1, COMPOSITE.light)
            f.rect(2, 2, 5, 4, BLACK_RUBBER.deep)
            f.rect(3, 3, 3, 2, GAUGE)
            f.rect(f.w - 6, 3, 4, 1, REFLECTIVE.base)
        elif f.name == 'back':
            for y in range(4, f.h - 2, 4):
                f.rect(1, y, f.w - 2, 1, COMPOSITE.deep)
                f.rect(1, y + 1, f.w - 2, 1, COMPOSITE.light)

    def webbing(f):
        f.fill(WEBBING, False)
        if f.name in ('front', 'back'):
            f.rect(f.w - 1, 0, 1, f.h, WEBBING.dark)
            f.rect(0, 2, f.w, 2, STEEL.dark)

    def band(f):
        f.fill(WEBBING)
        if f.name == 'front':
            f.rect(f.w // 2 - 2, 0, 4, f.h, STEEL.base)
            f.rect(f.w // 2 - 1, 1, 2, max(f.h - 2, 1), STEEL.deep)

    def pack(f):
        f.fill(WEBBING)
        if f.name in SIDES:
            f.rect(0, 2, f.w, 1, WEBBING.deep)
            f.rect(f.w // 2 - 1, 2, 2, 2, STEEL.base)

    def meter(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'inner':
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)
            f.rect(1, 1, f.w - 2, 3, GAUGE)
            f.rect(f.w // 2, 1, 1, 2, BLACK_RUBBER.deep)
            f.rect(1, f.h - 2, 1, 1, TAPE.light)

    def arm(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.fold(1, 9, OILSKIN)

    def cap(f):
        shell(f)
        if f.name == 'outer':
            f.rect(2, f.h - 3, f.w - 4, 1, REFLECTIVE.base)

    def guard(f):
        shell(f)
        if f.name in ('front', 'outer') and f.h > 5:
            f.rect(1, f.h // 2, f.w - 2, 1, COMPOSITE.deep)

    def cuff(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, BLACK_RUBBER.deep)

    def leg(f):
        f.fill(OILSKIN)
        if f.name in SIDES:
            f.fold(1, 6, OILSKIN)

    def wader(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            f.rect(0, 2, f.w, 1, WEBBING.dark)
            f.rect(0, f.h - 2, f.w, 2, BLACK_RUBBER.deep)

    return [
        Box('body', (-4.6, 4.6), (-12.5, .35), (-2.6, 2.6), seams),
        Box('body', (-4.1, 4.1), (-1.2, .9), (-3.8, -2.5), rolled, ('back',), front=(.5, .3)),
        Box('body', (-4.4, 4.4), (-3.2, .9), (2.5, 5), rolled, ('front',), top=(.3, .4), bottom=(.6, .7)),
        Box('body', (-3.9, 3.9), (-8.4, -1.6), (-2.85, -2.5), chest, ('back',), front=(.15, .15)),
        Box('body', (-3.9, 3.9), (-8.8, -3), (2.5, 2.85), chest, ('front',)),
        Box('body', (2.1, 3.3), (-10.4, -8.3), (-2.8, -2.5), webbing, ('back', 'top')),
        Box('body', (-3.3, -2.1), (-10.4, -8.3), (-2.8, -2.5), webbing, ('back', 'top')),
        Box('body', (2.1, 3.3), (-10.4, -8.7), (2.5, 2.8), webbing, ('front', 'top')),
        Box('body', (-3.3, -2.1), (-10.4, -8.7), (2.5, 2.8), webbing, ('front', 'top')),
        Box('body', (-4.8, 4.8), (-11.4, -10), (-2.85, 2.85), band, ('top', 'bottom')),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), arm),
        Box('right_arm', (5, 9.1), (-2.9, 1), (-2.9, 2.9), cap, ('inner', 'bottom'), top=(.6, .6)),
        Box('right_arm', (8.4, 9), (-8.3, -4.8), (-1.9, 1.9), guard, ('inner',), outer=(.2, .2)),
        Box('right_arm', (3.55, 8.65), (-9.6, -8.5), (-2.7, 2.7), cuff),
        Box('right_arm', (3.6, 8.45), (-12.4, -8.9), (-2.5, 2.5), plain(BLACK_RUBBER), ('top',)),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), leg),
        Box('right_leg', (4.3, 5.4), (-16.6, -12.6), (-1.8, 1.8), pack, ('inner',)),
        Box('right_leg', (-.5, 4.5), (-14.6, -13.8), (-2.6, 2.6), webbing, ('top', 'bottom')),
        Box('right_leg', (.2, 3.9), (-17.5, -14.7), (-3, -2.4), guard, ('back',), front=(.3, .3)),
        Box('right_leg', (-.5, 4.5), (-24.35, -18.9), (-2.75, 2.7), wader),
        Box('right_leg', (.2, 3.9), (-22.4, -19.6), (-3.1, -2.7), guard, ('back',), front=(.3, .3)),
        Box('right_leg', (-.2, 4.2), (-24.35, -22.5), (-3.6, -2.7), plain(BLACK_RUBBER), ('back',), front=(.3, .2)),
        Box('left_arm', (-9.4, -8.9), (-7.9, -5.3), (-1.4, 1.4), meter, ('outer',)),
    ]


COVERALL = Material('4a4e52', '5a5f63', '3b3e42', '2b2e31')
SAFETY = Material('b5832a', 'd09d3f', '8c631f', '5f4214')
GUNMETAL = Material('3b4044', '535a5f', '2c3033', '1c1f21')
ARMOUR = Material('565b47', '6c725a', '424637', '2c2f25')
AMBER = Material('e08a2c', 'ffc46a', 'a8561a', '6b3310')
AZURE = Material('3f8fc4', '9fdcf5', '2a6391', '173a58')


def strut(material):
    def paint(f):
        f.fill(material, False)
        if f.name in SIDES and f.h > f.w:
            f.rect(0, 0, 1, f.h, material.light)
            f.rect(f.w - 1, 0, 1, f.h, material.dark)
            for y in range(2, f.h - 1, 4):
                f.rect(f.w // 2, y, 1, 2, material.deep)
    return paint


def piston(f):
    f.fill(STEEL, False)
    if f.name in SIDES:
        f.rect(0, 0, 1, f.h, STEEL.light)
        f.rect(0, f.h // 2, f.w, f.h - f.h // 2, GUNMETAL.base)
        f.rect(0, f.h // 2, f.w, 1, GUNMETAL.deep)


def actuator(material):
    def paint(f):
        f.fill(material)
        if f.name == 'outer':
            f.frame(0, 0, f.w, f.h, material.light, material.deep)
            f.rect(f.w // 2 - 1, f.h // 2 - 1, 2, 2, STEEL.light)
            f.rect(f.w // 2, f.h // 2, 1, 1, STEEL.deep)
        elif f.name in SIDES:
            f.rect(0, f.h // 2, f.w, 1, material.deep)
    return paint


def crystal(f, x, y, w, h, glow):
    f.rect(x - 1, y - 1, w + 2, h + 2, GUNMETAL.deep)
    f.rect(x, y, w, h, glow.base)
    f.rect(x, y, 1, h, glow.light)
    f.rect(x + w - 1, y + h // 2, 1, h - h // 2, glow.dark)


def exosuit_work():
    def coverall(f):
        f.fill(COVERALL)
        if f.name == 'front':
            f.rect(f.w // 2, 0, 1, f.h, COVERALL.deep)
        elif f.name in SIDES:
            f.fold(1, 9, COVERALL)
            f.fold(f.w - 1, 15, COVERALL, True)

    def collar(f):
        f.fill(COVERALL)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, COVERALL.deep)

    def harness(f):
        f.fill(BLACK_RUBBER, False)
        if f.name in ('front', 'back'):
            f.rect(0, 0, 1, f.h, BLACK_RUBBER.light)
            f.rect(0, 4, f.w, 2, STEEL.base)

    def console(f):
        f.fill(SAFETY)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, SAFETY.light, SAFETY.deep)
            f.rect(2, 2, 5, 3, BLACK_RUBBER.deep)
            f.rect(2, 3, 3, 1, GAUGE)
            f.rect(f.w - 4, 2, 2, 2, HELMET.light)
            f.rect(2, f.h - 3, f.w - 4, 1, SAFETY.dark)

    def hips(f):
        f.fill(SAFETY)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, SAFETY.deep)
        if f.name == 'front':
            f.rect(f.w // 2 - 3, 0, 6, f.h, GUNMETAL.base)
            f.rect(f.w // 2 - 1, 1, 2, max(f.h - 2, 1), STEEL.light)

    def power(f):
        f.fill(SAFETY)
        if f.name == 'back':
            f.frame(0, 0, f.w, f.h, SAFETY.light, SAFETY.deep)
            crystal(f, f.w // 2 - 2, 3, 4, 5, AMBER)
            for y in range(f.h - 5, f.h - 1, 2):
                f.rect(2, y, f.w - 4, 1, SAFETY.deep)
        elif f.name in ('outer', 'inner'):
            for y in range(3, f.h - 2, 3):
                f.rect(1, y, f.w - 2, 1, SAFETY.deep)

    def spine(f):
        f.fill(GUNMETAL)
        if f.name in SIDES:
            for y in range(2, f.h, 3):
                f.rect(0, y, f.w, 1, GUNMETAL.deep)

    def yoke(f):
        f.fill(SAFETY)
        if f.name == 'back':
            for x in (2, f.w - 4):
                f.rect(x, 1, 2, max(f.h - 2, 1), STEEL.dark)

    def sleeve(f):
        f.fill(COVERALL)
        if f.name in SIDES:
            f.fold(1, 6, COVERALL)
            f.fold(f.w, 12, COVERALL, True)

    def cuff(f):
        f.fill(BLACK_RUBBER)
        if f.name in ('front', 'back'):
            f.rect(f.w // 2 - 1, 0, 2, f.h, STEEL.dark)

    def grip(f):
        f.fill(SAFETY)
        if f.name == 'outer':
            for x in range(1, f.w, 3):
                f.rect(x, 1, 1, f.h - 1, SAFETY.deep)

    def leg(f):
        f.fill(COVERALL)
        if f.name in SIDES:
            f.fold(1, 4, COVERALL)

    def knee(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, BLACK_RUBBER.light, BLACK_RUBBER.deep)
            f.rect(2, f.h // 2, f.w - 4, 1, BLACK_RUBBER.light)

    def stirrup(f):
        f.fill(GUNMETAL)
        if f.name in SIDES:
            for x in range(0, f.w, 4):
                f.rect(x, f.h - 1, 2, 1, GUNMETAL.deep)

    def toecap(f):
        f.fill(SAFETY)
        if f.name == 'front':
            for x in range(1, f.w, 4):
                f.rect(x, 0, 2, f.h, BLACK_RUBBER.base)

    return [
        Box('body', (-4.55, 4.55), (-12.5, .35), (-2.55, 2.55), coverall),
        Box('body', (-3.9, 3.9), (-1.3, .6), (-3.5, -2.5), collar, ('back',), front=(.6, .2)),
        Box('body', (2.2, 3.6), (-10.4, .45), (-2.9, -2.5), harness, ('back',)),
        Box('body', (-3.6, -2.2), (-10.4, .45), (-2.9, -2.5), harness, ('back',)),
        Box('body', (-2.9, 2.9), (-7.2, -3.4), (-3.7, -2.5), console, ('back',), front=(.2, .2)),
        Box('body', (-5, 5), (-12.2, -10.3), (-3.1, 3.1), hips),
        Box('body', (-1.1, 1.1), (-10.6, .6), (2.5, 3.6), spine, ('front',)),
        Box('body', (-3.3, 3.3), (-9.4, -2.9), (3, 5.4), power, ('front',), bottom=(.4, .5)),
        Box('body', (-6.9, 6.9), (-2.1, -.5), (2.95, 4.35), yoke),
        Box('right_arm', (3.7, 8.5), (-9.3, .5), (-2.5, 2.5), sleeve),
        Box('right_arm', (5.2, 9.3), (-.6, 1.3), (-2.1, 3), yoke, ('bottom',), top=(.5, .5)),
        Box('right_arm', (8.45, 9.8), (-2.2, .9), (-1.6, 1.6), actuator(SAFETY), ('inner',), outer=(.3, .3)),
        Box('right_arm', (8.7, 9.5), (-5.2, -2.1), (-1.2, -.1), strut(SAFETY)),
        Box('right_arm', (8.8, 9.4), (-5.2, -2.1), (.5, 1.2), piston),
        Box('right_arm', (8.45, 9.8), (-7.3, -5), (-1.5, 1.5), actuator(GUNMETAL), ('inner',), outer=(.3, .3)),
        Box('right_arm', (8.7, 9.5), (-10.2, -7.2), (-.6, .6), strut(SAFETY)),
        Box('right_arm', (3.55, 8.75), (-4.3, -3.2), (-2.7, 2.7), cuff, ('top', 'bottom')),
        Box('right_arm', (3.55, 8.75), (-9.4, -8.2), (-2.7, 2.7), cuff),
        Box('right_arm', (3.6, 8.45), (-12.4, -9.2), (-2.45, 2.45), glove, ('top',)),
        Box('right_arm', (8.4, 9.3), (-12.1, -9.9), (-1.9, 1.9), grip, ('inner',), outer=(.3, .3)),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), leg),
        Box('right_leg', (4.3, 5.7), (-15, -12.5), (-1.6, 1.6), actuator(SAFETY), ('inner',), outer=(.3, .3)),
        Box('right_leg', (4.5, 5.3), (-17.3, -14.9), (-1.2, -.1), strut(SAFETY)),
        Box('right_leg', (4.6, 5.2), (-17.3, -14.9), (.5, 1.2), piston),
        Box('right_leg', (4.3, 5.7), (-19.3, -17.1), (-1.5, 1.5), actuator(GUNMETAL), ('inner',), outer=(.3, .3)),
        Box('right_leg', (4.5, 5.3), (-23.6, -19.2), (-.6, .6), strut(SAFETY)),
        Box('right_leg', (-.5, 4.6), (-15.9, -14.9), (-2.7, 2.7), cuff, ('top', 'bottom')),
        Box('right_leg', (.3, 3.7), (-19.1, -16.5), (-3.2, -2.4), knee, ('back',), front=(.3, .3)),
        Box('right_leg', (-.45, 4.4), (-23.8, -19.4), (-2.65, 2.6), boot),
        Box('right_leg', (-.5, 4.6), (-21.9, -20.9), (-2.8, 2.75), cuff, ('top', 'bottom')),
        Box('right_leg', (-.5, 5.4), (-24.4, -23.4), (-3.4, 3.1), stirrup),
        Box('right_leg', (-.3, 4.25), (-23.7, -21.9), (-3.8, -2.6), toecap, ('back',), front=(.3, .4)),
    ]


def exosuit_combat():
    def plate(f):
        f.fill(ARMOUR)
        if f.name in SIDES:
            f.frame(0, 0, f.w, f.h, ARMOUR.light, ARMOUR.deep)

    def bolts(f, x, y, w, h):
        for bx in (x, x + w - 1):
            for by in (y, y + h - 1):
                f.rect(bx, by, 1, 1, ARMOUR.deep)

    def seam(f, y):
        f.rect(1, y, f.w - 2, 1, ARMOUR.deep)
        f.rect(1, y + 1, f.w - 2, 1, ARMOUR.light)

    def underlayer(f):
        f.fill(BLACK_RUBBER)
        if f.name in SIDES:
            for y in range(3, f.h, 4):
                f.rect(0, y, f.w, 1, BLACK_RUBBER.deep)

    def helmet(f):
        f.fill(ARMOUR)
        if f.name in SIDES:
            f.rect(0, f.h - 4, f.w, 1, ARMOUR.deep)
            f.rect(0, f.h - 3, f.w, 3, GUNMETAL.base)
            if f.name == 'back':
                f.frame(4, 2, f.w - 8, 6, ARMOUR.deep, ARMOUR.light)
                bolts(f, 2, 2, f.w - 4, 6)

    def dome(f):
        f.fill(ARMOUR)
        if f.name == 'top':
            f.rect(f.w // 2 - 2, 0, 1, f.h, ARMOUR.dark)
            f.rect(f.w // 2 + 1, 0, 1, f.h, ARMOUR.dark)
        elif f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, ARMOUR.deep)

    def mitt(f):
        f.fill(BLACK_RUBBER)

    def brace(f):
        f.fill(STEEL, False)
        if f.name in SIDES:
            f.rect(f.w - 1, 0, 1, f.h, STEEL.dark)
            for y in range(2, f.h - 1, 4):
                f.rect(0, y, f.w, 1, GUNMETAL.deep)

    def face(f):
        f.fill(GUNMETAL)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, GUNMETAL.light, GUNMETAL.deep)
            for x in (2, f.w - 4):
                for y in range(f.h - 6, f.h - 1, 2):
                    f.rect(x, y, 2, 1, GUNMETAL.deep)

    def visor(f):
        f.fill(GUNMETAL)
        if f.name == 'front':
            f.rect(0, 0, f.w, f.h, LENS.deep)
            f.rect(1, 1, f.w - 2, f.h - 2, LENS.base)
            f.rect(2, 1, 4, 1, LENS.light)
            f.rect(1, 2, 2, 1, LENS.light)
            f.rect(f.w // 2 - 1, 0, 2, f.h, GUNMETAL.dark)

    def respirator(f):
        f.fill(BLACK_RUBBER)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, GUNMETAL.light, BLACK_RUBBER.deep)
            for y in range(2, f.h - 1, 2):
                f.rect(2, y, f.w - 4, 1, BLACK_RUBBER.deep)

    def earpiece(f):
        f.fill(GUNMETAL)
        if f.name in ('outer', 'inner'):
            f.frame(0, 0, f.w, f.h, GUNMETAL.light, GUNMETAL.deep)
            f.rect(f.w // 2 - 1, f.h // 2 - 1, 2, 2, AZURE.base)

    def chest(f):
        plate(f)
        if f.name == 'front':
            half = f.w // 2
            f.rect(half - 1, 1, 1, f.h - 2, ARMOUR.light)
            f.rect(half, 1, 1, f.h - 2, ARMOUR.deep)
            bolts(f, 2, 2, f.w - 4, f.h - 4)
            f.rect(3, 5, 4, 1, ARMOUR.dark)
            f.rect(f.w - 7, 8, 4, 1, ARMOUR.dark)
            f.rect(f.w - 7, 4, 3, 1, AZURE.base)

    def abdomen(f):
        f.fill(ARMOUR)
        if f.name in SIDES:
            for y in range(2, f.h, 3):
                f.rect(0, y, f.w, 1, ARMOUR.deep)
                f.rect(0, y + 1, f.w, 1, ARMOUR.light)

    def gorget(f):
        plate(f)
        if f.name in SIDES:
            f.rect(1, f.h - 2, f.w - 2, 1, GUNMETAL.deep)

    def reactor(f):
        f.fill(GUNMETAL)
        if f.name == 'back':
            f.frame(0, 0, f.w, f.h, GUNMETAL.light, GUNMETAL.deep)
            f.rect(f.w // 2 - 4, 1, 8, f.h - 2, ARMOUR.base)
            f.rect(f.w // 2 - 4, 1, 8, 1, ARMOUR.light)
            crystal(f, f.w // 2 - 2, 4, 4, 6, AZURE)
            f.rect(f.w // 2 - 3, f.h - 4, 6, 1, ARMOUR.deep)
        elif f.name in ('outer', 'inner'):
            for y in range(3, f.h - 2, 2):
                f.rect(1, y, f.w - 3, 1, GUNMETAL.deep)

    def tank(f):
        f.fill(GUNMETAL)
        if f.name in SIDES:
            f.rect(0, 0, 1, f.h, GUNMETAL.light)
            f.rect(0, 3, f.w, 1, STEEL.base)
            f.rect(0, f.h - 4, f.w, 1, STEEL.base)

    def hips(f):
        f.fill(GUNMETAL)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, GUNMETAL.deep)
        if f.name == 'front':
            f.rect(f.w // 2 - 3, 0, 6, f.h, ARMOUR.base)
            f.frame(f.w // 2 - 3, 0, 6, f.h, ARMOUR.light, ARMOUR.deep)

    def pauldron(f):
        plate(f)
        if f.name in ('front', 'back', 'outer'):
            seam(f, f.h // 2)
            bolts(f, 2, 2, f.w - 4, 1)

    def lame(f):
        f.fill(GUNMETAL)
        if f.name in ('front', 'back', 'outer'):
            f.rect(0, f.h - 2, f.w, 1, GUNMETAL.deep)

    def gauntlet(f):
        plate(f)
        if f.name in ('front', 'back', 'outer'):
            seam(f, f.h - 4)
            if f.name == 'outer':
                bolts(f, 2, 2, f.w - 4, f.h - 7)

    def knuckles(f):
        f.fill(GUNMETAL)
        if f.name == 'outer':
            for x in range(2, f.w, 3):
                f.rect(x, 1, 1, f.h - 1, GUNMETAL.deep)

    def thigh(f):
        plate(f)
        if f.name in ('front', 'outer'):
            seam(f, f.h // 2)

    def cop(f):
        f.fill(ARMOUR)
        if f.name == 'front':
            f.frame(0, 0, f.w, f.h, ARMOUR.light, ARMOUR.deep)
            f.rect(2, f.h // 2, f.w - 4, 1, ARMOUR.light)

    def greave(f):
        plate(f)
        if f.name == 'front':
            f.rect(f.w // 2 - 1, 1, 1, f.h - 2, ARMOUR.light)
            f.rect(f.w // 2, 1, 1, f.h - 2, ARMOUR.dark)
        elif f.name == 'back':
            f.rect(f.w // 2 - 2, 1, 4, f.h - 2, GUNMETAL.base)
            f.rect(f.w // 2 - 1, 2, 1, f.h - 4, STEEL.light)
            f.rect(f.w // 2, 2, 1, f.h - 4, STEEL.dark)

    def sabaton(f):
        f.fill(GUNMETAL)
        if f.name in SIDES:
            f.rect(0, f.h - 1, f.w, 1, GUNMETAL.deep)

    return [
        Box('head', (-4.9, 4.9), (-.5, 6.6), (-4.8, 5), helmet, ('top',)),
        Box('head', (-4.85, 4.85), (6.6, 9.2), (-4.75, 4.95), dome, ('bottom',), top=(1, 1.2)),
        Box('head', (-4.2, 4.2), (-.7, 7), (-5.7, -4.7), face, ('back',), front=(.5, .3)),
        Box('head', (-4.95, 4.95), (6.2, 7.4), (-6.1, -4.5), plate, ('back',), front=(.5, .1)),
        Box('head', (-3.7, 3.7), (3.6, 6), (-6, -5.5), visor, ('back',), front=(.2, .2)),
        Box('head', (-1.9, 1.9), (-.9, 2.5), (-6.8, -5.5), respirator, ('back',), front=(.4, .4)),
        Box('head', (4.7, 5.7), (1.8, 5.6), (-1.7, 1.9), earpiece, ('inner',), outer=(.3, .3)),
        Box('head', (-5.7, -4.7), (1.8, 5.6), (-1.7, 1.9), earpiece, ('outer',)),
        Box('body', (-4.6, 4.6), (-12.5, .3), (-2.6, 2.6), underlayer),
        Box('body', (-5.1, 5.1), (-2.5, -.75), (-4.4, 4.2), gorget, top=(.4, .4)),
        Box('body', (-4.9, 4.9), (-7.9, -1.8), (-4.7, -2.5), chest, ('back',), front=(.7, .5)),
        Box('body', (-4.4, 4.4), (-10.7, -7.6), (-3.7, -2.5), abdomen, ('back',), front=(.3, .1)),
        Box('body', (-5.1, 5.1), (-12.4, -10.4), (-3.2, 3.2), hips),
        Box('body', (-4, 4), (-10, -1.4), (2.5, 5.9), reactor, ('front',), top=(.3, .4), bottom=(.5, .6)),
        Box('body', (2.3, 4.3), (-8.6, -.6), (4.6, 6.6), tank),
        Box('body', (-4.3, -2.3), (-8.6, -.6), (4.6, 6.6), tank),
        Box('right_arm', (3.65, 8.5), (-9.3, .5), (-2.5, 2.5), underlayer),
        Box('right_arm', (4.6, 10.2), (-2.6, 1.9), (-3.7, 3.7), pauldron, ('inner',), top=(1.1, 1)),
        Box('right_arm', (4.9, 9.4), (-4.4, -2.4), (-3.1, 3.1), lame, ('inner', 'top')),
        Box('right_arm', (8.4, 9.9), (-6.7, -4.3), (-1.6, 1.6), actuator(GUNMETAL), ('inner',), outer=(.3, .3)),
        Box('right_arm', (3.6, 9.3), (-10.2, -6.4), (-3, 3), gauntlet),
        Box('right_arm', (9.2, 9.8), (-9.9, -6.6), (-.6, .6), brace, ('inner',)),
        Box('right_arm', (3.66, 8.5), (-12.45, -10.1), (-2.5, 2.5), mitt, ('top',)),
        Box('right_arm', (8.4, 9.2), (-12, -10.1), (-2.2, 2.2), knuckles, ('inner',), outer=(.3, .3)),
        Box('right_leg', (-.4, 4.35), (-20, -11.7), (-2.5, 2.5), underlayer),
        Box('right_leg', (0, 4.4), (-16.5, -12), (-3.7, -2.4), thigh, ('back',), front=(.3, .3)),
        Box('right_leg', (4.3, 5.4), (-16.6, -12.6), (-2.5, 2.5), thigh, ('inner',), outer=(.3, .3)),
        Box('right_leg', (4.3, 5.8), (-19, -16.8), (-1.5, 1.5), actuator(GUNMETAL), ('inner',), outer=(.3, .3)),
        Box('right_leg', (5.3, 5.9), (-16.9, -12.9), (-.6, .6), brace, ('inner',), top=(.2, 0)),
        Box('right_leg', (4.8, 5.6), (-22.6, -18.9), (-.6, .6), brace, ('inner',)),
        Box('right_leg', (.9, 3.3), (-16.6, -12.2), (2.4, 3.1), thigh, ('front',)),
        Box('right_leg', (1.6, 2.6), (-19.3, -14.6), (2.9, 3.6), piston, ('front',)),
        Box('right_leg', (.05, 4.2), (-19.4, -16.3), (-4.3, -2.4), cop, ('back',), front=(.7, .7)),
        Box('right_leg', (-.5, 4.9), (-22.9, -19.1), (-3.3, 3.1), greave),
        Box('right_leg', (-.45, 4.7), (-24.4, -22.7), (-3, 2.9), sabaton),
        Box('right_leg', (-.3, 4.55), (-24.35, -22.4), (-4.3, -2.9), cop, ('back',), front=(.4, .5)),
    ]


SUITS = {'gunfight_light': gunfight_light, 'gunfight_medium': gunfight_medium, 'gunfight_heavy': gunfight_heavy,
         'primitive_heavy': primitive_heavy, 'field_basic': field_basic, 'field_advanced': field_advanced,
         'chemical_basic': chemical_basic, 'fire_basic': fire_basic, 'gas_mask': gas_mask,
         'exosuit_work': exosuit_work, 'exosuit_combat': exosuit_combat}


def main(names):
    for folder in ('models/armor', 'textures/armor'):
        (PACK / 'assets' / NS / folder).mkdir(parents=True, exist_ok=True)
    for name in names or SUITS:
        faces = islands(SUITS[name]())
        sheet, placed, used = pack(faces)
        meshes = geometry(faces, placed)
        Image.fromarray(sheet).save(PACK / f'assets/{NS}/textures/armor/{name}.png', optimize=True)
        (PACK / f'assets/{NS}/models/armor/{name}.glb').write_bytes(glb(name, meshes))
        print(name, sum(len(m[3]) for m in meshes.values()) // 3, 'triangles, sheet used to row', used)


if __name__ == '__main__':
    main(sys.argv[1:])
