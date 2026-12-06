"""Original MineAssault rail attachments, modelled procedurally -> tools/models/attachments/<key>/<key>.glb,
the `local` sources of specs/attachments.json.

    blender --background --factory-startup --python tools/blender_attachments.py -- [key ...] [--preview dir]

Then: python tools/ma.py sketchfab-attachments attachments --add <key ...>

Built to the default guns' fidelity: flat shading, one flat colour per material (no textures, no lettering),
8-12 sided rounds, a few mm per edge, 0.8-2.1k triangles each.

Geometry is written in game mm (+X right, +Y up, +Z rear, bore forward -Z). Origin = MOUNT: rear end of the rail clamp
at the dovetail's widest line, the plane the gun `rail_start` frames sit on. Rail section measured off the default guns
(M4A1 / HK416 / SCAR / AK-12): top flat +-7.6 at y 3.1..3.8, widest +-10.6..11.1 at y 0, lower flank 45 deg to
+-7.8 at y -3."""
from __future__ import annotations

import math
import sys
from pathlib import Path

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'tools/models/attachments'
MM = 0.001
COPYRIGHT = 'Original MineAssault model (tools/blender_attachments.py)'

# sRGB 8 bit, metallic, roughness: the dark greys of the default guns (M4A1 27 / 39, HK416 26..73)
COLOURS = {
    'frame': ((41, 41, 42), 0.5, 0.5),
    'mount': ((28, 28, 29), 0.5, 0.5),
    'trim': ((57, 57, 59), 0.5, 0.5),
    'black': ((20, 20, 20), 0.0, 0.8),
    'rubber': ((33, 33, 34), 0.0, 0.75),
    'fiber': ((165, 26, 26), 0.0, 0.35),
    'fiber clear': ((178, 146, 146), 0.0, 0.3),
    'lens': ((34, 72, 86), 0.0, 0.2),
    'lens ir': ((62, 28, 46), 0.0, 0.2),
    'lens laser': ((34, 128, 60), 0.0, 0.2),
    'solar': ((34, 44, 76), 0.0, 0.3),
    'led': ((196, 30, 28), 0.0, 0.4),
    'label': ((184, 152, 46), 0.0, 0.7),
}
# blended, drawn as their own mesh: sRGB, alpha
GLASS = {'ocular glass': ((12, 22, 28), 0.34), 'window glass': ((118, 158, 168), 0.09)}


def G(p) -> Vector:
    """Game mm -> Blender m (glTF +Y up export turns it back)."""
    return Vector((p[0] * MM, -p[2] * MM, p[1] * MM))


def linear(rgb):
    return tuple(((c / 255) / 12.92 if c / 255 <= 0.04045 else (((c / 255) + 0.055) / 1.055) ** 2.4) for c in rgb)


# ------------------------------------------------------------------------------------------------- geometry


def material(name: str):
    m = bpy.data.materials.get(name)
    if m is not None:
        return m
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    rgb, *rest = COLOURS[name] if name in COLOURS else GLASS[name]
    bsdf = next(n for n in m.node_tree.nodes if n.type == 'BSDF_PRINCIPLED')
    bsdf.inputs['Base Color'].default_value = (*linear(rgb), 1)
    if name in COLOURS:
        bsdf.inputs['Metallic'].default_value, bsdf.inputs['Roughness'].default_value = rest
    else:
        bsdf.inputs['Alpha'].default_value = rest[0]
        bsdf.inputs['Metallic'].default_value = 0.0
        bsdf.inputs['Roughness'].default_value = 0.08
        m.surface_render_method = 'BLENDED'
    return m


def make(name, verts, faces, mats, closed=True):
    """Flat-shaded object from game-mm vertices; `mats` = one material name or one per face."""
    me = bpy.data.meshes.new(name)
    me.from_pydata([G(v) for v in verts], [], faces)
    if isinstance(mats, str):
        mats = [mats] * len(faces)
    names = list(dict.fromkeys(mats))
    for n in names:
        me.materials.append(material(n))
    for poly, n in zip(me.polygons, mats):
        poly.material_index = names.index(n)
        poly.use_smooth = False
    if closed:
        bm = bmesh.new()
        bm.from_mesh(me)
        bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=1e-7)
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        bm.to_mesh(me)
        bm.free()
    me.update()
    ob = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(ob)
    return ob


def lathe(profile, origin=(0, 0, 0), axis=(0, 0, 1), sides=10, mat='frame', closed=False, mod=None, name='lathe'):
    """Prismatic solid of revolution with a flat on top. `profile` [(t, r) | (t, r, {m: material of the band starting
    here, tag})]; point = origin + axis t + (u cos + v sin) r, axis +Z => u = +X, v = +Y. Open profiles start and end on
    the axis; `closed` joins last to first."""
    a = Vector(axis).normalized()
    ref = Vector((0, 1, 0)) if abs(a.y) < 0.9 else Vector((1, 0, 0))
    u = ref.cross(a).normalized()
    v = a.cross(u)
    o = Vector(origin)
    phase = math.pi / sides if sides % 4 == 0 else 0.0
    verts, rings = [], []
    for entry in profile:
        t, r = entry[0], entry[1]
        opts = entry[2] if len(entry) > 2 else {}
        if r <= 1e-9:
            rings.append([len(verts)])
            verts.append(o + a * t)
            continue
        ring = []
        for s in range(sides):
            th = 2 * math.pi * s / sides + phase
            p = o + a * t + (u * math.cos(th) + v * math.sin(th)) * r
            if mod:
                p = mod(p, th, opts)
            ring.append(len(verts))
            verts.append(p)
        rings.append(ring)
    faces, mats = [], []
    n = len(profile)
    for i in range(n if closed else n - 1):
        opts = profile[i][2] if len(profile[i]) > 2 else {}
        A, B = rings[i], rings[(i + 1) % n]
        if len(A) == 1 and len(B) == 1:
            continue
        for s in range(sides):
            q = (s + 1) % sides
            if len(A) == 1:
                faces.append((A[0], B[s], B[q]))
            elif len(B) == 1:
                faces.append((A[s], B[0], A[q]))
            else:
                faces.append((A[s], B[s], B[q], A[q]))
            mats.append(opts.get('m', mat))
    return make(name, [tuple(p) for p in verts], faces, mats)


def disc(centre, axis, radius, length, sides=8, mat='trim', name='disc'):
    """Plain faceted cylinder from `centre` along `axis`."""
    return lathe([(0, 0), (0, radius), (length, radius), (length, 0)], centre, axis, sides, mat, name=name)


def prism(pts, axis, a0, a1, mat='frame', name='prism'):
    """Polygon extruded along `axis`; pts: axis z -> (x, y), x -> (z, y), y -> (x, z)."""
    def p3(p, a):
        return {'z': (p[0], p[1], a), 'x': (a, p[1], p[0]), 'y': (p[0], a, p[1])}[axis]
    n = len(pts)
    verts = [p3(p, a0) for p in pts] + [p3(p, a1) for p in pts]
    faces = [tuple(range(n)), tuple(range(2 * n - 1, n - 1, -1))]
    faces += [(i, (i + 1) % n, (i + 1) % n + n, i + n) for i in range(n)]
    return make(name, verts, faces, mat)


def box(lo, hi, mat='frame', name='box'):
    return prism([(lo[0], lo[1]), (hi[0], lo[1]), (hi[0], hi[1]), (lo[0], hi[1])], 'z', lo[2], hi[2], mat, name)


def chamfered(cx, cy, w, h, c, seg=1):
    """Rectangle with cut (seg 1) or two-step (seg 2) corners."""
    out = []
    for (sx, sy, a0) in ((1, 1, 0), (-1, 1, 90), (-1, -1, 180), (1, -1, 270)):
        ox, oy = cx + sx * (w / 2 - c), cy + sy * (h / 2 - c)
        for k in range(seg + 1):
            t = math.radians(a0 + 90 * k / seg)
            out.append((ox + c * math.cos(t), oy + c * math.sin(t)))
    return out


def ellipse(cx, cy, rx, ry, deg=0.0, n=8):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    out = []
    for k in range(n):
        t = 2 * math.pi * k / n
        x, y = rx * math.cos(t), ry * math.sin(t)
        out.append((cx + x * c - y * s, cy + x * s + y * c))
    return out


def sweep(sections, mats, name='sweep'):
    """`sections` [[(x, y, z)]] equal length, capped; `mats(i)` material of band i."""
    n = len(sections[0])
    verts = [p for s in sections for p in s]
    faces, m = [], []
    for i in range(len(sections) - 1):
        for k in range(n):
            a, b = i * n + k, i * n + (k + 1) % n
            faces.append((a, b, b + n, a + n))
            m.append(mats(i))
    faces.append(tuple(range(n - 1, -1, -1)))
    m.append(mats(0))
    last = (len(sections) - 1) * n
    faces.append(tuple(range(last, last + n)))
    m.append(mats(len(sections) - 2))
    return make(name, verts, faces, m)


def cut(target, *cutters):
    """Boolean difference; cut faces take the cutter's material."""
    for c in cutters:
        mod = target.modifiers.new('cut', 'BOOLEAN')
        mod.operation = 'DIFFERENCE'
        mod.solver = 'EXACT'
        mod.material_mode = 'TRANSFER'
        mod.object = c
        dg = bpy.context.evaluated_depsgraph_get()
        me = bpy.data.meshes.new_from_object(target.evaluated_get(dg), depsgraph=dg)
        old = target.data
        target.modifiers.clear()
        target.data = me
        bpy.data.meshes.remove(old)
        bpy.data.objects.remove(c)
    return target


def quad(corners, mat, name='quad'):
    """One face, corners counter-clockwise seen from its front."""
    return make(name, corners, [tuple(range(len(corners)))], mat, closed=False)


# ------------------------------------------------------------------------------------------------- rail clamp


def clamp(z0, z1, top=9.6, half=13.4):
    """Picatinny grabber: dovetail channel over the rail section, jaws hooking the lower flanks."""
    right = [(7.9, 3.3), (11.15, 0.15), (11.15, -0.2), (8.4, -2.95), (8.4, -3.6), (half - 1.0, -3.6),
             (half, -2.4), (half, top - 3.2), (half - 1.5, top - 1.8), (half - 1.5, top)]
    return prism(right + [(-x, y) for x, y in reversed(right)], 'z', z0, z1, 'mount', 'clamp')


def clamp_bar(x, z0, z1):
    """Movable jaw plate on the left face."""
    prism([(-x + 0.6, -3.3), (-x - 1.1, -2.1), (-x - 1.1, 4.6), (-x + 0.6, 6.0)], 'z', z0, z1, 'trim', 'clamp bar')


def thumb_knob(x, y, z, radius, thick, slot_deg, sides=10):
    """Coin-slot thumb screw on the left face at -x, axis X."""
    left = (-1, 0, 0)
    lathe([(x, 0), (x, radius - 1.0), (x + 1.2, radius), (x + thick - 1.2, radius), (x + thick, radius - 2.2),
           (x + thick, 0)], (0, y, z), left, sides, 'frame', name='knob')
    face = -(x + thick)
    c, s = math.cos(math.radians(slot_deg)), math.sin(math.radians(slot_deg))
    half_l, half_w = radius - 2.4, 1.1
    pts = [(z + u * c - v * s, y + u * s + v * c)
           for u, v in ((-half_l, -half_w), (half_l, -half_w), (half_l, half_w), (-half_l, half_w))]
    prism(pts, 'x', face + 0.4, face - 0.25, 'black', 'slot')
    disc((face + 0.2, y, z), left, 2.4, 0.9, 6, 'black', 'socket')


# ------------------------------------------------------------------------------------------------- ACOG


def acog():
    """Trijicon ACOG TA31 4x32 with fibre collector and TA51 two-thumb-screw flat-top mount."""
    AY = 43.0  # optic axis: 39.7 mm over the rail crest
    LIFT = AY - 41.0

    def hood(p, th, opts):
        if opts.get('tag') == 'front':  # sunshade lip: top reaches furthest forward
            p.z += 7.0 * max(0.0, min(1.0, 0.62 - 0.75 * math.sin(th)))
        return p

    # objective bell + sunshade, hollow down to the tube; the lens closes the bore
    lathe([(-99, 24.0, {'tag': 'front'}), (-70.5, 23.4), (-69.5, 24.8), (-65, 24.8), (-64, 23.2), (-60, 23.2),
           (-52, 18.2), (-52, 15.0, {'m': 'black'}), (-77, 18.0, {'m': 'black'}), (-86, 20.6, {'m': 'black'}),
           (-99, 21.4, {'tag': 'front'})], (0, AY, 0), sides=12, closed=True, mod=hood, name='bell')
    lathe([(-81, 0, {'m': 'lens'}), (-78.5, 18.6, {'m': 'black'}), (-76.5, 18.6, {'m': 'black'}), (-76.5, 0)],
          (0, AY, 0), sides=12, mat='lens', name='objective')

    # main tube + adjuster housing
    lathe([(-52.5, 0), (-52.5, 18.0), (-19, 18.0), (-19, 0)], (0, AY, 0), sides=12, name='tube')
    lathe([(-20, 0), (-20, 19.2), (9.4, 19.2), (9.4, 0)], (0, AY, 0), sides=12, name='housing')
    prism(chamfered(0, -6, 27, 25, 7), 'y', AY + 6, AY + 17.8, 'frame', 'saddle')
    # elevation turret: boss, two stacked caps
    up = (0, 1, 0)
    disc((0, AY + 13, -6), up, 12.6, 12.4, 10, 'frame', 'boss')
    lathe([(AY + 25, 0), (AY + 25, 15.4), (AY + 29.2, 15.4), (AY + 29.2, 13.4), (AY + 30.6, 13.4), (AY + 30.6, 15.4),
           (AY + 34.8, 15.4), (AY + 36.8, 13.6), (AY + 36.8, 0)], (0, 0, -6), up, 12, 'mount', name='elevation')
    # windage adjuster, left
    left = (-1, 0, 0)
    disc((-12, AY - 1, -5), left, 12.0, 10.4, 10, 'frame', 'windage boss')
    lathe([(22.2, 0), (22.2, 9.6), (28.4, 9.6), (29.6, 8.2), (29.6, 0)], (0, AY - 1, -5), left, 10, 'mount',
          name='windage cap')
    box((-20.4, AY - 3.4, 2.0), (-17.4, AY - 0.8, 15.0), 'frame', 'tether rib')

    # eyepiece flange: plate and four lugs with front-entry screws
    prism(chamfered(0, AY, 36, 36, 11), 'z', 9.0, 20.0, 'frame', 'flange')
    for sx in (-1, 1):
        for sy in (-1, 1):
            cx, cy = sx * 15.6, AY + sy * 15.6
            prism(chamfered(cx, cy, 10.4, 10.4, 3.0), 'z', 9.4, 19.4, 'frame', 'lug')
            disc((cx, cy, 9.6), (0, 0, -1), 2.6, 0.5, 6, 'black', 'screw')

    # eyepiece: collar, body, hollow ocular (20 sides: its thin rim frames the scope picture)
    lathe([(19.6, 0), (19.6, 19.2), (24.0, 19.2), (24.0, 16.2), (36.0, 16.2), (37.2, 17.2), (48.0, 17.2),
           (48.0, 14.8), (46.5, 12.4, {'m': 'black'}), (40.0, 12.4, {'m': 'black'}), (40.0, 0)], (0, AY, 0), sides=20,
          name='eyepiece')
    tab = prism([(37.0, AY - 3.2), (45.0, AY - 3.2), (45.0, AY + 3.2), (37.0, AY + 3.2)], 'x', -20.8, -16.2, 'frame',
                'cap tab')
    cut(tab, box((-21.6, AY - 1.2, 39.2), (-19.2, AY + 1.2, 42.8), 'black'))
    # PiP lens, just behind the bore's shoulder
    quad([(12.9 * math.cos(2 * math.pi * k / 20), AY + 12.9 * math.sin(2 * math.pi * k / 20), 44.6)
          for k in range(20)], 'ocular glass', 'LENS')

    # fibre collector along the top: clear nose, red rod dipping into the housing
    path = [(-99.6, 22.2, 3.6), (-95.0, 22.8, 6.0), (-86.0, 22.8, 6.2), (-66.0, 22.8, 6.2), (-56.0, 19.6, 6.0),
            (-45.0, 17.4, 5.8), (-30.0, 17.0, 5.4), (-20.0, 14.6, 4.4)]
    sections = []
    for z, base, r in path:
        sec = [(r * math.cos(math.radians(a)), AY + base + r * 1.05 * math.sin(math.radians(a)), z)
               for a in (0, 45, 90, 135, 180)]
        sections.append(sec + [(-r, AY + base - 3.0, z), (r, AY + base - 3.0, z)])
    sweep(sections, lambda i: 'fiber clear' if path[i][0] < -90 else 'fiber', 'fibre')
    # collector side walls with the front pin
    ear = [(-99.2, AY + 21.0), (-99.2, AY + 29.4), (-96.0, AY + 32.0), (-80, AY + 30.4), (-66, AY + 27.4),
           (-52, AY + 20.8), (-38, AY + 16.4), (-44, AY + 13.0), (-62, AY + 17.0), (-97, AY + 19.0)]
    for x0, x1 in ((-10.4, -7.0), (7.0, 10.4)):
        prism(ear, 'x', x0, x1, 'frame', 'ear')
    disc((-10.3, AY + 26.4, -93.4), left, 1.6, 0.45, 6, 'black', 'pin')

    # integral base: web under the tube, name boss, front arm with its oval window, foot plate
    prism([(-53, 11.5), (11, 11.5), (11, 20.5 + LIFT), (7, 27.0 + LIFT), (-52, 27.0 + LIFT), (-56, 22.0 + LIFT)], 'x',
          -9.2, 9.2, 'frame', 'web')
    prism([(-53.5, 15.2), (-17.0, 15.2), (-15.0, 24.4), (-55.5, 24.4)], 'x', -12.6, -8.4, 'frame', 'name boss')
    arm = prism([(-48, 9.4), (-74, 9.4), (-84.5, 15.6), (-91.0, 23.8), (-87, 27.5), (-70, 26.5), (-48, 27.0)], 'x',
                -7.6, 7.6, 'frame', 'arm')
    cut(arm, prism(ellipse(-72.5, 16.0, 10.0, 3.6, -20), 'x', -12, 12, 'frame'))
    prism([(-77.0, 9.3), (13.0, 9.3), (15.0, 10.8), (15.0, 12.8), (-68, 12.8), (-77.0, 10.6)], 'x', -11.2, 11.2,
          'frame', 'foot')

    # TA51 mount: grabber (nose overhangs the 60 mm footprint), left clamp bar, two thumb screws
    clamp(-74, 1)
    clamp_bar(13.4, -72.0, -0.8)
    for z, slot in ((-60.0, 78), (-12.0, 38)):
        disc((-13.5, -0.6, z), left, 8.2, 6.8, 10, 'mount', 'standoff')
        thumb_knob(20.0, -0.6, z, 10.4, 6.8, slot)
        disc((13.0, -0.6, z), (1, 0, 0), 5.4, 2.2, 6, 'trim', 'nut')


# ------------------------------------------------------------------------------------------------- reflex


def reflex():
    """Open-emitter reflex sight on a lever-lock riser: wide hooded window, solar strip, side buttons."""
    WY = 39.0  # window centre before the riser
    LIFT = 9.0  # window centre 48 mm over MOUNT (Romeo 8T / XPS2 height): rail lasers and irons stay below it
    left = (-1, 0, 0)
    clamp(-46, 0)
    clamp_bar(13.4, -42, -4)
    # throw lever (left) + cross bolt heads (right)
    prism([(-41, 0.2), (-38, -1.9), (-12, -2.4), (-6.0, -2.6), (-4.2, 2.4), (-7.0, 5.0), (-41, 3.0)], 'x', -17.4, -14.2,
          'mount', 'lever')
    for z in (-37.0, -33.5):
        box((-17.8, -1.0, z), (-17.2, 2.6, z + 1.6), 'black', 'grip')
    disc((-13.8, 1.0, -9), left, 3.4, 4.8, 8, 'trim', 'pivot')
    for z in (-34, -12):
        disc((13.2, 1.0, z), (1, 0, 0), 4.6, 2.4, 6, 'trim', 'bolt head')
    prism(chamfered(0, 9.2 + LIFT / 2, 24.0, LIFT + 0.8, 2.5), 'z', -44, -2, 'mount', 'riser')
    body = len(bpy.context.scene.collection.objects)  # everything below stands on the riser

    # chassis deck
    prism([(-59, 9.4), (16, 9.4), (19, 12.4), (19, 16.8), (16, 19.8), (-57, 19.8), (-61, 16.8), (-61, 11.4)], 'x',
          -16.6, 16.6, 'frame', 'deck')

    # window hood: frame ring, then the raked side profile
    hood = prism(chamfered(0, WY + 0.4, 42, 40, 9.5, 2), 'z', -54, -28, 'frame', 'hood')
    cut(hood, prism(chamfered(0, WY, 33.0, 26.6, 5.5, 2), 'z', -58, -24, 'black'))
    cut(hood,
        prism([(-33.0, 27), (-20, 27), (-20, 70), (-43.0, 70), (-42.0, 58.4)], 'x', -25, 25, 'frame'),
        prism([(-60, 51.0), (-50.0, 59.6), (-50.0, 70), (-60, 70)], 'x', -25, 25, 'frame'))
    quad([(x, y, -47.6) for x, y in chamfered(0, WY, 33.4, 27.0, 5.6, 2)], 'window glass', 'LENS')

    # solar strip on the roof, hood-to-deck gussets
    box((-11.0, 58.4, -49.6), (11.0, 60.0, -42.6), 'rubber', 'solar bezel')
    box((-9.6, 59.8, -48.6), (9.6, 60.4, -43.6), 'solar', 'solar cell')
    for sx in (-1, 1):
        prism([(-28.5, 19.4), (-9, 19.4), (-28.5, 31.0)], 'x', sx * 17.0 - 1.9, sx * 17.0 + 1.9, 'frame', 'gusset')

    # emitter housing behind and below the window
    prism([(-9.5, 19.4), (16.4, 19.4), (16.4, 23.4), (11.0, 27.2), (-3.0, 27.2), (-9.5, 22.6)], 'x', -14.2, 14.2,
          'frame', 'emitter')
    disc((0, 23.8, -9.2), (0, 0, -1), 2.8, 0.5, 8, 'black', 'emitter port')
    disc((0, 23.8, -9.6), (0, 0, -1), 1.2, 0.5, 6, 'led', 'led')
    # elevation (top) and windage (right) click screws
    disc((-7.6, 26.8, 4.0), (0, 1, 0), 3.4, 1.4, 8, 'trim', 'elevation')
    box((-10.4, 27.9, 3.4), (-4.8, 28.4, 4.6), 'black', 'elevation slot')
    disc((14.0, 15.2, 9.0), (1, 0, 0), 3.4, 3.6, 8, 'trim', 'windage')
    box((17.4, 14.6, 6.2), (17.8, 15.8, 11.8), 'black', 'windage slot')
    # battery cap (right) with coin slot, brightness buttons (left)
    disc((16.0, 15.0, -33), (1, 0, 0), 7.2, 6.4, 10, 'trim', 'battery')
    box((22.2, 14.2, -38.2), (22.7, 15.8, -27.8), 'black', 'battery slot')
    for z in (6.0, -7.0):
        disc((-16.0, 15.0, z), left, 4.9, 1.4, 8, 'trim', 'button ring')
        disc((-17.2, 15.0, z), left, 3.5, 2.0, 8, 'rubber', 'button')
    for ob in list(bpy.context.scene.collection.objects)[body:]:
        ob.data.transform(Matrix.Translation(G((0, LIFT, 0))))


# ------------------------------------------------------------------------------------------------- laser


def laser():
    """Compact rail aiming laser: emitter + illuminator on the face, click turrets, top fire button, rear selector."""
    left, fwd, back = (-1, 0, 0), (0, 0, -1), (0, 0, 1)
    clamp(-30, 0, half=13.0)
    clamp_bar(13.0, -28.5, -1.5)
    thumb_knob(13.8, 1.0, -15, 7.6, 4.6, 62, sides=8)
    disc((12.8, 1.0, -15), (1, 0, 0), 4.2, 2.2, 6, 'trim', 'nut')
    body = len(bpy.context.scene.collection.objects)  # everything below sits DROP lower over the clamp
    DROP = 2.8  # top turret 31.6 mm (AN/PEQ-15 31.8): stays under a reflex window sharing the rail

    prism(chamfered(0, 20.4, 35.0, 22.0, 4.0), 'z', -50, 16, 'frame', 'body')
    prism(chamfered(0, 20.4, 37.0, 23.6, 4.6), 'z', -53.6, -49.4, 'mount', 'bezel')
    prism(chamfered(0, 20.4, 36.2, 22.9, 4.4), 'z', 11.5, 17.0, 'mount', 'end cap')
    for s in (-1, 1):
        for y in (17.0, 22.8):
            box((s * 17.8 - 0.6, y, -44), (s * 17.8 + 0.6, y + 1.6, 6), 'trim', 'rib')

    # visible laser: shrouded aperture with a green window
    lathe([(53.4, 5.8), (55.6, 5.4), (55.6, 3.5), (53.4, 3.4)], (8.2, 22.4, 0), fwd, 10, 'trim', closed=True,
          name='emitter shroud')
    disc((8.2, 22.4, -53.3), fwd, 3.5, 0.9, 10, 'lens laser', 'laser window')
    # illuminator
    lathe([(53.4, 8.4), (55.2, 7.8), (55.2, 6.5), (53.4, 6.4)], (-7.2, 19.8, 0), fwd, 12, 'trim', closed=True,
          name='illuminator ring')
    disc((-7.2, 19.8, -53.3), fwd, 6.5, 1.0, 12, 'lens ir', 'illuminator window')
    disc((10.8, 13.4, -53.4), fwd, 2.6, 1.0, 8, 'black', 'sensor port')

    # elevation turret (top) and windage turret (right), slotted
    disc((8.0, 30.8, -39), (0, 1, 0), 5.3, 3.3, 8, 'trim', 'turret top')
    box((3.4, 33.8, -39.7), (12.6, 34.4, -38.3), 'black', 'slot')
    disc((17.0, 22.4, -39), (1, 0, 0), 5.3, 3.3, 8, 'trim', 'turret side')
    box((20.0, 21.7, -43.6), (20.6, 23.1, -34.4), 'black', 'slot')
    # fire button pad
    prism(chamfered(0, 4.8, 15.0, 12.0, 3.4), 'y', 30.6, 32.0, 'mount', 'button seat')
    prism(chamfered(0, 4.8, 11.4, 8.8, 2.8), 'y', 31.6, 33.4, 'rubber', 'button')
    # rear: rotary selector with paddle, remote switch plug
    disc((-7.4, 20.6, 16.8), back, 7.2, 4.4, 10, 'trim', 'selector')
    box((-8.4, 20.0, 21.0), (-6.4, 27.4, 22.6), 'rubber', 'selector paddle')
    disc((8.8, 18.4, 16.8), back, 4.4, 3.0, 8, 'rubber', 'plug')

    # warning label on the roof
    quad([(-12.5, 31.53, -9), (12.5, 31.53, -9), (12.5, 31.53, -27), (-12.5, 31.53, -27)], 'label', 'label')
    quad([(-9.0, 31.62, -13), (-2.0, 31.62, -13), (-5.5, 31.62, -23)], 'black', 'warning mark')
    for ob in list(bpy.context.scene.collection.objects)[body:]:
        ob.data.transform(Matrix.Translation(G((0, -DROP, 0))))


MODELS = {'ta31_acog': acog, 'reflex_rds': reflex, 'rail_laser': laser}


# ------------------------------------------------------------------------------------------------- export


def join(objects, name):
    bpy.ops.object.select_all(action='DESELECT')
    for o in objects:
        o.select_set(True)
    bpy.context.view_layer.objects.active = objects[0]
    bpy.ops.object.join()
    ob = bpy.context.view_layer.objects.active
    ob.name = ob.data.name = name
    return ob


def build(key: str) -> Path:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    MODELS[key]()
    objects = list(bpy.context.scene.collection.objects)
    lenses = [o for o in objects if o.name.startswith('LENS')]
    body = join([o for o in objects if o not in lenses], key)
    for o in lenses:
        o.name = o.data.name = f'{key} lens'
    folder = OUT / key
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f'{key}.glb'
    bpy.ops.export_scene.gltf(filepath=str(path), export_format='GLB', export_yup=True, export_apply=True,
                              export_copyright=COPYRIGHT, export_texcoords=False, export_animations=False,
                              export_cameras=False, export_lights=False)
    body.data.calc_loop_triangles()
    co = np.array([v.co for v in body.data.vertices]) / MM
    game = np.stack([co[:, 0], co[:, 2], -co[:, 1]], 1)
    print(f'{key}: {len(body.data.loop_triangles)} tris, mm {game.min(0).round(1).tolist()} .. '
          f'{game.max(0).round(1).tolist()} -> {path.relative_to(ROOT)}')
    return path


# ------------------------------------------------------------------------------------------------- previews


def render(out: Path, name: str, direction, target, span, size=900, lens=85):
    scene = bpy.context.scene
    cam = bpy.data.cameras.new('cam')
    cam.lens = lens
    cam.clip_start = 0.005
    ob = bpy.data.objects.new('cam', cam)
    scene.collection.objects.link(ob)
    d = G(direction).normalized()
    ob.location = G(target) + d * (span * MM * lens / 36)
    ob.rotation_euler = d.to_track_quat('Z', 'Y').to_euler()
    scene.camera = ob
    scene.render.resolution_x = scene.render.resolution_y = size
    scene.render.filepath = str(out / f'{name}.png')
    bpy.ops.render.render(write_still=True)
    bpy.data.objects.remove(ob)


def studio():
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.samples = 32
    scene.cycles.use_denoising = True
    world = bpy.data.worlds.new('w')
    scene.world = world
    world.use_nodes = True
    bg = next(n for n in world.node_tree.nodes if n.type == 'BACKGROUND')
    bg.inputs['Color'].default_value = (0.8, 0.8, 0.82, 1)
    bg.inputs['Strength'].default_value = 1.0
    scene.view_settings.view_transform = 'Standard'
    for direction, power in (((-1.0, 1.2, -0.6), 3.0), ((0.8, 0.5, 1.0), 1.4), ((0.2, 0.2, -1.0), 0.8)):
        light = bpy.data.lights.new('sun', 'SUN')
        light.energy = power
        o = bpy.data.objects.new('sun', light)
        scene.collection.objects.link(o)
        o.rotation_euler = G(direction).normalized().to_track_quat('Z', 'Y').to_euler()


def preview(path: Path, out: Path):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(path))
    meshes = [o for o in bpy.context.scene.objects if o.type == 'MESH']
    pts = np.array([o.matrix_world @ v.co for o in meshes for v in o.data.vertices]) / MM
    game = np.stack([pts[:, 0], pts[:, 2], -pts[:, 1]], 1)
    centre = (game.min(0) + game.max(0)) / 2
    span = float(np.ptp(game, axis=0).max()) * 1.22
    studio()
    for name, direction in (('ref', (-0.72, 0.24, -0.66)), ('left', (-1, 0.0, 0.0001)), ('rear', (-0.35, 0.35, 1.0)),
                            ('front', (0.0001, 0.0001, -1)), ('right', (0.8, 0.45, 0.45))):
        render(out, f'{path.stem}_{name}', direction, centre, span)


def main(argv):
    keys = [a for a in argv if a in MODELS]
    shots = Path(argv[argv.index('--preview') + 1]).resolve() if '--preview' in argv else None
    for key in keys or list(MODELS):
        path = build(key)
        if shots:
            shots.mkdir(parents=True, exist_ok=True)
            preview(path, shots)


if __name__ == '__main__':
    main(sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else [])
