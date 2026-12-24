"""Prepared Sketchfab attachments (tools/sketchfab_prepare.py output) -> metric MAPack incoming candidate.

Geometry baked into one root frame (1 unit = 1 m, -Z forward, +Y up); role frames from the geometry per slot."""
from __future__ import annotations

from datetime import datetime, timezone
import json
from pathlib import Path
import re

import numpy as np

from grenades import third_person, MW_UNIT
from malib import policy
from malib.clamp import centre as clamp_centre
from malib.gltf import Writer, quaternion_from_rotation, quaternion_matrix
from malib.rig import ROOT
from malib.sketchfab import DOVETAIL, SKETCH, flat_materials
from underbarrel import M203_CLIPS, SHOTGUN_CLIPS, animations

FLIP = np.diag([-1.0, 1.0, -1.0])  # 180 deg about +Y
OUTWARD = np.diag([-1.0, -1.0, 1.0])  # 180 deg about +Z: rail mount frame +Y = out of the host (body hangs below)
POST_HALF = 0.0008  # m: front post tip search half width
APERTURE_STEP = 0.0002  # m
TOP_BAND = 0.15  # of the height


class Part:
    """One source primitive in the attachment frame: name path, material, triangles."""

    def __init__(self, path, material, p, n, uv, tri):
        self.path, self.material, self.p, self.n, self.uv, self.tri = path, material, p, n, uv, tri


def gather(glb: Path) -> tuple[dict, list[Part]]:
    from sketchfab_prepare import Scene
    scene = Scene(glb)
    parts = []
    for slot in scene.mesh_slots():
        names, s = [], slot
        while s >= 0:
            names.append(scene.nodes[s].get('name') or '')
            s = scene.parents[s]
        world = scene.world[slot]
        normal = np.linalg.inv(world[:3, :3]).T
        for prim in scene.doc['meshes'][scene.nodes[slot]['mesh']]['primitives']:
            tri = scene.triangles(prim)
            p = scene.positions(slot, prim)
            a = prim['attributes']
            n = scene.floats(a['NORMAL']) @ normal.T if 'NORMAL' in a else np.tile([0.0, 1.0, 0.0], (len(p), 1))
            n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
            uv = scene.floats(a['TEXCOORD_0']) if 'TEXCOORD_0' in a else np.zeros((len(p), 2))
            parts.append(Part(' / '.join(reversed(names)), prim.get('material'), p, n, uv, tri))
    return scene, parts


def components(tri: np.ndarray, p: np.ndarray) -> list[np.ndarray]:
    """Triangle index sets of welded (position-rounded) connected components."""
    key = {}
    vid = np.array([key.setdefault(tuple(np.round(v, 5)), len(key)) for v in p])
    parent = list(range(len(key)))

    def find(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i
    for a, b, c in vid[tri]:
        for x, y in ((a, b), (b, c)):
            rx, ry = find(x), find(y)
            if rx != ry:
                parent[rx] = ry
    roots = np.array([find(vid[t[0]]) for t in tri])
    return [np.nonzero(roots == r)[0] for r in np.unique(roots)]


def ray_up(tris: np.ndarray, x: float, z: float) -> np.ndarray:
    """y of every triangle crossed by the vertical line through (x, z)."""
    a, b, c = tris[:, 0], tris[:, 1], tris[:, 2]
    d = (b[:, 2] - c[:, 2]) * (a[:, 0] - c[:, 0]) + (c[:, 0] - b[:, 0]) * (a[:, 2] - c[:, 2])
    ok = np.abs(d) > 1e-15
    d = np.where(ok, d, 1)
    u = ((b[:, 2] - c[:, 2]) * (x - c[:, 0]) + (c[:, 0] - b[:, 0]) * (z - c[:, 2])) / d
    v = ((c[:, 2] - a[:, 2]) * (x - c[:, 0]) + (a[:, 0] - c[:, 0]) * (z - c[:, 2])) / d
    w = 1 - u - v
    hit = ok & (u >= 0) & (v >= 0) & (w >= 0)
    return (u * a[:, 1] + v * b[:, 1] + w * c[:, 1])[hit]


def sub(part: Part, faces: np.ndarray) -> Part:
    used, inverse = np.unique(part.tri[faces].reshape(-1), return_inverse=True)
    return Part(part.path, part.material, part.p[used], part.n[used], part.uv[used], inverse.reshape(-1, 3))


def points(parts) -> np.ndarray:
    return np.concatenate([q.p[np.unique(q.tri)] for q in parts])


EYEPIECE_SLAB = 0.003  # m: rear-end slab whose bounds give the eyepiece ring
EYEPIECE_FILL = 0.85  # lens radius / ring radius
EYEPIECE_RING = 0.5  # min ring width / body section width
EYEPIECE_SIDES = 24
EYEPIECE = 'eyepiece'  # disc material key: dark glass (flat_materials => translucent)


def disc(c: np.ndarray, r: float) -> Part:
    """Lens disc facing +Z, centre `c`, radius `r` (m)."""
    a = np.linspace(0, 2 * np.pi, EYEPIECE_SIDES, endpoint=False)
    p = np.vstack([c, np.column_stack([c[0] + r * np.cos(a), c[1] + r * np.sin(a), np.full(len(a), c[2])])])
    tri = np.array([[0, 1 + k, 1 + (k + 1) % EYEPIECE_SIDES] for k in range(EYEPIECE_SIDES)])
    return Part('disc', EYEPIECE, p, np.tile([0.0, 0.0, 1.0], (len(p), 1)), np.zeros((len(p), 2)), tri)


def eyepiece(pts: np.ndarray) -> Part:
    """Lens disc in the rear end ring (no glass modelled): centre = rear EYEPIECE_SLAB bounds centre, facing +Z;
    slab stepped forward past overhangs thinner than EYEPIECE_RING of the body section (SRS flip-up cap tip)."""
    end, width = pts[:, 2].max(), np.ptp(pts[:, :2], axis=0).min()
    while True:
        ring = pts[(pts[:, 2] > end - EYEPIECE_SLAB) & (pts[:, 2] <= end)]
        if len(ring) and np.ptp(ring[:, :2], axis=0).min() >= EYEPIECE_RING * width:
            break
        end -= EYEPIECE_SLAB / 2
        if end < pts[:, 2].min():
            raise ValueError('eyepiece: no rear ring')
    c = (ring.min(0) + ring.max(0)) / 2
    r = EYEPIECE_FILL * np.ptp(ring[:, :2], axis=0).min() / 2
    a = np.linspace(0, 2 * np.pi, EYEPIECE_SIDES, endpoint=False)
    p = np.vstack([[c[0], c[1], end - EYEPIECE_SLAB / 3],
                   np.column_stack([c[0] + r * np.cos(a), c[1] + r * np.sin(a), np.full(len(a), end - EYEPIECE_SLAB / 3)])])
    tri = np.array([[0, 1 + k, 1 + (k + 1) % EYEPIECE_SIDES] for k in range(EYEPIECE_SIDES)])
    return Part('eyepiece', EYEPIECE, p, np.tile([0.0, 0.0, 1.0], (len(p), 1)), np.zeros((len(p), 2)), tri)


class Model:
    """Spec entry -> grouped metric geometry + role frames."""

    def __init__(self, key: str, entry: dict):
        self.key, self.entry = key, entry
        # `local`: repo folder holding <name>.glb (own models, tools/blender_attachments.py) instead of a `source`
        source = ROOT / entry['local'] if 'local' in entry else SKETCH / entry['source']
        self.source = source
        # `part`: prepared part file of that gun (optic split off its scene); `gun`: shipped default gun model (skinned
        # source rebaked + edited in place => prepared frames differ), scale default = its metres per unit
        gun = None
        if 'gun' in entry:
            from malib.gunedit import Gun
            gun = Gun(entry['gun'])
        self.scene, parts = gather(gun.glb if gun else source / 'parts' / f'{entry["part"]}.glb' if 'part' in entry
                                   else source / f'{source.name}.glb')
        names = [m.get('name', '') for m in self.scene.doc.get('materials', [])]
        drop = re.compile(entry['drop'], re.I) if 'drop' in entry else None
        keep = re.compile(entry['keep'], re.I) if 'keep' in entry else None
        groups = [(g, re.compile(rx, re.I)) for g, rx in entry.get('groups', {}).items()]
        lens = re.compile(entry['lens']['material'], re.I) if 'material' in entry.get('lens', {}) else None
        # `roll` deg about +Z after `flip`: source clamp above the body (light under a rail) => 180
        roll = np.radians(entry.get('roll', 0))
        # `mirror`: source modelled left-right swapped (AS Val set: dovetail + optics on the right) => x negated first
        mirror = bool(entry.get('mirror'))
        turn = np.array([[np.cos(roll), -np.sin(roll), 0], [np.sin(roll), np.cos(roll), 0], [0, 0, 1]]) \
            @ (FLIP if entry.get('flip') else np.eye(3)) @ (np.diag([-1.0, 1.0, 1.0]) if mirror else np.eye(3))
        self.groups, lens_parts = {}, []
        for q in parts:
            label = f'{q.path} | {names[q.material] if q.material is not None else ""}'
            if drop and drop.search(label) or keep and not keep.search(label):
                continue
            q.p, q.n = q.p @ turn.T, q.n @ turn.T
            if mirror:
                q.tri = q.tri[:, ::-1]
            if lens and lens.search(label):
                lens_parts.append(q)
                continue
            group = next((g for g, rx in groups if rx.search(label)), 'body')
            self.groups.setdefault(group, []).append(q)
        everything = points([q for g in self.groups.values() for q in g] + lens_parts)
        # `scale` = host gun metres per unit (part kept from a gun scene); neither => source metric (GoldbergR)
        scale = entry['lengthMm'] / 1000 / np.ptp(everything[:, 2]) if 'lengthMm' in entry \
            else entry.get('scale', gun.body.metres if gun else 1.0)
        for q in [q for g in self.groups.values() for q in g] + lens_parts:
            q.p = q.p * scale
        if 'within' in entry:  # optic welded into a gun mesh: triangles wholly inside this box (mm), others dropped
            lo, hi = (np.asarray(v, float) / 1000 for v in entry['within'])
            if entry.get('withinIslands'):  # welded islands by vertex centroid (`gun-edit cut islands`)
                from malib.gunedit import island_mask
                inside = lambda q: np.nonzero(island_mask(q.tri, q.p, lo, hi))[0]
            else:
                inside = lambda q: np.nonzero(np.all((q.p[q.tri] >= lo) & (q.p[q.tri] <= hi), axis=(1, 2)))[0]
            self.groups = {g: kept for g, qs in self.groups.items()
                           if (kept := [sub(q, f) for q in qs if len(f := inside(q))])}
            lens_parts = [sub(q, f) for q in lens_parts if len(f := inside(q))]
        self.graft(entry.get('graft', []))
        self.lenses = self.extra(entry.get('parts', []), scale, names)
        for interface, d in entry.get('discs', {}).items():  # lensless channel (irons on a carry handle): disc at `at` mm
            self.lenses[interface] = disc(np.asarray(d['at'], float) / 1000, d['radiusMm'] / 1000)
        self.boxes(entry.get('cut', []), entry.get('pieces', {}), entry.get('cutExact', False))
        # `hinge` {group, at mm, axis}: that group's node origin (swing clips turn about it)
        self.hinge = np.asarray(entry['hinge']['at'], float) / 1000 if 'hinge' in entry else None
        self.lens = None
        self.channel = None
        if lens_parts:
            # lens = one welded glass piece: rearmost (eyepiece) or frontmost by spec
            pieces = [sub(q, f) for q in lens_parts for f in components(q.tri, q.p)]
            pieces.sort(key=lambda q: points([q])[:, 2].mean())
            self.lens = pieces[-1] if entry['lens'].get('pick', 'rear') == 'rear' else pieces[0]
            if not entry['lens'].get('dropOthers'):  # opaque source glass => would draw as a solid disc
                self.groups.setdefault('glass', []).extend(q for q in pieces if q is not self.lens)
            field = entry['lens'].get('fieldMm')
            if field:  # rectangular window: PiP field stop = half the lens box width => 0.3 mm triangles in the
                # housing walls at +-fieldMm (glbpack strips zero-area ones)
                q = self.lens
                c = (q.p.min(0) + q.p.max(0)) / 2
                n = len(q.p)
                q.p = np.vstack([q.p, *(c + np.array([[sx * field, 0, 0], [sx * (field - 0.3), 0, 0],
                                                  [sx * field, 0.3 * sx, 0]]) / 1000 for sx in (-1, 1))])
                q.n = np.vstack([q.n, np.tile([0.0, 0.0, 1.0], (6, 1))])
                q.uv = np.vstack([q.uv, np.zeros((6, 2))])
                q.tri = np.vstack([q.tri, [[n, n + 1, n + 2], [n + 3, n + 4, n + 5]]])
        elif entry.get('lens', {}).get('disc'):
            self.lens = eyepiece(self.all())
        self.frames = {}
        getattr(self, entry['kind'])()
        for role, mm in entry.get('frames', {}).items():
            self.frame(role, *np.asarray(mm) / 1000)
        for role, deg in entry.get('cant', {}).items():  # roll about +Z, deg
            a = np.radians(deg)
            self.frames[role][:2, :2] = [[np.cos(a), -np.sin(a)], [np.sin(a), np.cos(a)]]
        origin = self.frames['mount'][:3, 3].copy()
        # `hold` {at mm off MOUNT, rotation [x, y, z, w]}: host left-hand grip frame (vertical grip)
        hold = entry.get('hold')
        if hold:
            self.frame('grip_left', *(origin + np.asarray(hold['at']) / 1000))
            self.frames['grip_left'][:3, :3] = quaternion_matrix(hold['rotation'])[:3, :3]
        for q in [q for g in self.groups.values() for q in g] + ([self.lens] if self.lens else []) \
                + list(self.lenses.values()):
            q.p = q.p - origin
        for f in self.frames.values():
            f[:3, 3] -= origin
        if self.hinge is not None:
            self.hinge -= origin
        # `shift` {xMm, yMm?, ramp [y0, y1], xRamp? [y0, y1] mm off MOUNT}: optic body moved over the bracket
        # (bore-centred eye, cover clearance). y += yMm * clamp((y - y0) / (y1 - y0)) over `ramp`, then x += xMm * same
        # over `xRamp` (default `ramp`) on the lifted y => clamp stays, arm rises then crosses above the cover; eye /
        # lens frames move whole
        shift = entry.get('shift')
        if shift:
            ramp = lambda y, r: np.clip((y - r[0] / 1000) / ((r[1] - r[0]) / 1000), 0, 1)
            for q in [q for g in self.groups.values() for q in g] + ([self.lens] if self.lens else []):
                q.p = q.p.copy()
                q.p[:, 1] += shift.get('yMm', 0.0) / 1000 * ramp(q.p[:, 1], shift['ramp'])
                q.p[:, 0] += shift['xMm'] / 1000 * ramp(q.p[:, 1], shift.get('xRamp', shift['ramp']))
            for role in ('sight_eye', 'sight_lens'):
                if role in self.frames:
                    self.frames[role][:2, 3] += np.array([shift['xMm'], shift.get('yMm', 0.0)]) / 1000
        self.body = points([q for g in self.groups.values() for q in g])

    def frame(self, role, x, y, z):
        m = np.eye(4)
        m[:3, 3] = (x, y, z)
        self.frames[role] = m

    def all(self):
        return points([q for g in self.groups.values() for q in g])

    def graft(self, grafts):
        """`graft` [{source, keep (regex), group, flip, lengthMm (of that model) | scale, shift mm, color rgba}]: another
        prepared model's parts (kit piece this one lacks), flat `color` (its materials stay in its scene)."""
        for g in grafts:
            d = SKETCH / g['source']
            scene, parts = gather(d / f'{d.name}.glb')
            names = [m.get('name', '') for m in scene.doc.get('materials', [])]
            turn = FLIP if g.get('flip') else np.eye(3)
            scale = g['lengthMm'] / 1000 / np.ptp((points(parts) @ turn.T)[:, 2]) if 'lengthMm' in g \
                else g.get('scale', 1.0)
            keep = re.compile(g['keep'], re.I)
            for q in parts:
                if keep.search(f'{q.path} | {names[q.material] if q.material is not None else ""}'):
                    q.p = q.p @ turn.T * scale + np.asarray(g.get('shift', (0, 0, 0))) / 1000
                    q.n = q.n @ turn.T
                    q.material = ('graft', tuple(g['color']))
                    self.groups.setdefault(g['group'], []).append(q)

    def extra(self, specs, scale, names):
        """`parts` [{part, interface, lens (material regex), drop (material regex)}]: prepared part files split off this
        source, placed at their report bounds; materials matched by name to the scene's, else flat `colors` entry; rearmost
        `lens` piece = that interface's channel lens; `drop` pieces left out (modelled dot: the reticle draws it).
        -> {interface: lens}."""
        from malib.sketchfab import report_row
        row = report_row(self.source) if specs else None
        lenses = {}
        for spec in specs:
            scene, parts = gather(self.source / 'parts' / f'{spec["part"]}.glb')
            bounds = next(p['bounds'] for p in row['parts'] if p['name'] == spec['part'])
            shift = np.asarray(bounds[0], float) - points(parts).min(0)
            own = [m.get('name', '') for m in scene.doc.get('materials', [])]
            lens = re.compile(spec['lens'], re.I)
            drop = re.compile(spec.get('drop', '(?!)'), re.I)
            glass = []
            for q in parts:
                name = own[q.material] if q.material is not None else ''
                if drop.search(name):
                    continue
                q.p = (q.p + shift) * scale
                q.material = names.index(name) if name in names else ('graft', tuple(self.entry['colors'][name]))
                (glass if lens.search(name) else self.groups.setdefault('body', [])).append(q)
            pieces = sorted((sub(q, f) for q in glass for f in components(q.tri, q.p)),
                            key=lambda q: points([q])[:, 2].mean())
            lenses[spec['interface']] = pieces[-1]
            self.groups.setdefault('glass', []).extend(pieces[:-1])
        return lenses

    def boxes(self, cut, pieces, exact=False):
        """`cut` [box] / `pieces` {group: [box]} (box [[x, y, z], [x, y, z]] mm, this frame before the mount shift): welded
        components wholly inside dropped / moved to that group (standalone stock off; barrel / leaf / pump off a fused
        mesh). First matching box wins. `cutExact`: per-triangle instead of per-connected-component (single-mesh source
        where stock/grip/barrel share one island; leaves a raw edge at the box boundary)."""
        rules = [(None, b) for b in cut] + [(g, b) for g, bs in pieces.items() for b in bs]
        if not rules:
            return
        out = {}
        for group, parts in self.groups.items():
            for q in parts:
                faces = {}
                tri_groups = [np.array([i]) for i in range(len(q.tri))] if exact else components(q.tri, q.p)
                for f in tri_groups:
                    p = q.p[np.unique(q.tri[f])] * 1000
                    target = next((g for g, (lo, hi) in rules if np.all(p >= lo) and np.all(p <= hi)), group)
                    faces.setdefault(target, []).append(f)
                for target, fs in faces.items():
                    if target is not None:
                        out.setdefault(target, []).append(sub(q, np.concatenate(fs)))
        self.groups = out

    def rail(self, face_top: bool):
        """Clamp footprint: longest z run of faces within `bandMm` of the clamp face (bottom: sight, top: grip /
        launcher); levers / caps touching the face elsewhere are not the clamp. `clampMm`: footprint length instead."""
        parts = self.groups[self.entry.get('clamp', 'body')]
        pts = points(parts)
        band = self.entry.get('bandMm', 6) / 1000
        face = pts[:, 1].max() if face_top else pts[:, 1].min()
        spans = sorted((t[:, 2].min(), t[:, 2].max()) for q in parts for t in q.p[q.tri]
                       if np.all(np.abs(t[:, 1] - face) <= band))
        runs = [list(spans[0])]
        for lo, hi in spans[1:]:
            if lo <= runs[-1][1] + 1e-4:
                runs[-1][1] = max(runs[-1][1], hi)
            else:
                runs.append([lo, hi])
        # `span`: several clamps (ring mounts) => first to last run
        front, rear = (runs[0][0], runs[-1][1]) if self.entry.get('span') else max(runs, key=lambda r: r[1] - r[0])
        sel = np.concatenate([t.reshape(-1, 3) for q in parts for t in q.p[q.tri]
                              if np.all(np.abs(t[:, 1] - face) <= band) and front - 1e-4 <= t[:, 2].min()
                              and t[:, 2].max() <= rear + 1e-4])
        cx = (sel[:, 0].min() + sel[:, 0].max()) / 2
        y = face
        if not face_top:
            # bottom clamp: mount at the channel's mid height (rail frames sit at the rail section's middle)
            tris = np.concatenate([q.p[q.tri] for q in parts])
            roofs = [r[r > face + 0.0005].min() for z in np.linspace(front, rear, 7)[1:-1]
                     for r in [ray_up(tris, cx, z)] if (r > face + 0.0005).any()]
            channel = float(np.median(roofs)) - face if roofs else DOVETAIL
            self.channel = channel if channel <= 0.02 else DOVETAIL
            y = face + self.channel / 2
            jaws = clamp_centre(tris, y, front, rear, cx, mm=1000)
            if jaws is not None:
                cx = jaws
        clamp = self.entry.get('clampMm')
        if clamp:  # grabber shorter than the flat base: centred on it, body overhangs the rail
            mid = (front + rear) / 2
            front, rear = mid - clamp / 2000, mid + clamp / 2000
        self.frame('mount', cx, y, rear)
        self.frame('mount_end', cx, y, front)

    def sight(self):
        if 'mount' not in self.entry.get('frames', {}):  # else fixed socket mount (welded optic, no clamp)
            self.rail(face_top=False)
        lens = points([self.lens])
        c = (lens.min(0) + lens.max(0)) / 2
        self.frame('sight_eye', c[0], c[1], self.all()[:, 2].max() + self.entry.get('eyeMm', 0) / 1000)
        self.frame('sight_lens', *c)
        for interface, glass in self.lenses.items():  # frame key `<role>#<interface>`
            g = points([glass])
            c = (g.min(0) + g.max(0)) / 2
            self.frame(f'sight_eye#{interface}', c[0], c[1], self.all()[:, 2].max() + self.entry.get('eyeMm', 0) / 1000)
            self.frame(f'sight_lens#{interface}', *c)

    def adapter(self):
        """Bottom rail clamp; children on spec `frames` `mount_socket#<slot>` (`cant` deg)."""
        self.rail(face_top=False)

    def magnifier(self):
        """Bottom rail clamp of group `clamp`; group `magnifier` folds (def `magnifier.folded`)."""
        self.rail(face_top=False)

    def grip(self):
        self.rail(face_top=True)
        for role in ('mount', 'mount_end'):
            self.frames[role][:3, :3] = OUTWARD

    def flashlight(self):
        """Bottom rail clamp; light frame on the lens: front EYEPIECE_SLAB bounds centre, beam -Z."""
        self.rail(face_top=False)
        pts = self.all()
        head = pts[pts[:, 2] < pts[:, 2].min() + EYEPIECE_SLAB]
        c = (head.min(0) + head.max(0)) / 2
        self.frame('flashlight', c[0], c[1], pts[:, 2].min())

    def irons(self):
        """Stock BUIS half (spec `sight`: rear / front): bottom rail clamp; centre line x = top TOP_BAND's bounds
        centre (ring / post + ears; knobs skew the clamp footprint), mounts moved onto it; rear => `sight_rear` at the aperture centre
        (first gap below the top on the centre line along z), front => `sight_front` at the post tip."""
        self.rail(face_top=False)
        tris = np.concatenate([q.p[q.tri] for g in self.groups.values() for q in g])
        pts = tris.reshape(-1, 3)
        upper = pts[pts[:, 1] > pts[:, 1].max() - TOP_BAND * np.ptp(pts[:, 1])]
        cx = (upper[:, 0].min() + upper[:, 0].max()) / 2
        for role in ('mount', 'mount_end'):
            self.frames[role][0, 3] = cx
        if self.entry['sight'] == 'front':
            post = pts[np.abs(pts[:, 0] - cx) < POST_HALF]
            tip = post[post[:, 1].argmax()]
            self.frame('sight_front', cx, tip[1], tip[2])
            return
        along = tris[:, :, [0, 2, 1]]  # ray_up on (x, y) => z hits
        ys = np.arange(pts[:, 1].max(), pts[:, 1].min(), -APERTURE_STEP)
        hit = [len(ray_up(along, cx, y)) > 0 for y in ys]
        top = hit.index(True)
        hole = top + hit[top:].index(False)
        floor = hole + hit[hole:].index(True)
        z = ray_up(along, cx, ys[hole - 1])
        self.frame('sight_rear', cx, (ys[hole] + ys[floor - 1]) / 2, (z.min() + z.max()) / 2)

    def laser(self):
        """Bottom rail clamp (spec `frames.mount` => fixed socket, no clamp); beam frame on the front face, `beamMm`
        [x, y] off the face centre."""
        if 'mount' not in self.entry.get('frames', {}):
            self.rail(face_top=False)
        pts = self.all()
        c = (pts.min(0) + pts.max(0)) / 2 + np.r_[np.asarray(self.entry.get('beamMm', (0, 0))) / 1000, 0]
        self.frame('laser', c[0], c[1], pts[:, 2].min())

    def barrel(self):
        pts = self.all()
        c = (pts.min(0) + pts.max(0)) / 2
        self.frame('mount', c[0], c[1], pts[:, 2].max())
        self.frame('muzzle', c[0], c[1], pts[:, 2].min())

    def launcher(self):
        """Rail clamp on top; no `barrel` group (one welded mesh) => fixed `mount` + bore frames from spec `frames`. No
        `grip_left`: armed launcher => left hand on the host's magazine."""
        if self.entry.get('fixed'):
            return
        self.rail(face_top=True)
        bore = points(self.groups['barrel'])
        lo, hi = bore.min(0), bore.max(0)
        axis = (lo + hi) / 2
        length = hi[2] - lo[2]
        self.frame('muzzle', axis[0], axis[1], lo[2])
        self.frame('grab', axis[0], lo[1], lo[2] + 0.3 * length)
        self.frame('eject', hi[0], axis[1], hi[2])
        trigger = points(self.groups['trigger']) if 'trigger' in self.groups else self.all()
        t = trigger.min(0) * [0, 1, 0] + (trigger.min(0) + trigger.max(0)) / 2 * [1, 0, 1]
        self.frame('grip_right', *t)

    def rear_mm(self) -> float:
        return round(float(self.body[:, 2].max() * 1000), 1)

    def mount_mm(self) -> float:
        return round(float(np.linalg.norm(self.frames['mount_end'][:3, 3] - self.frames['mount'][:3, 3]) * 1000), 1) \
            if 'mount_end' in self.frames else 0.0


# frames parented to the moving barrel (launcher clips slide it); spec `parents` {role: group} adds / overrides
ON_BARREL = ('muzzle', 'grab')
# muzzle loader: no moving part, clips time the right hand's load path
GP25_CLIPS = {'loadStart': [(0, 0), (1.6, 0)], 'unload': [(0, 0), (1.2, 0)]}
# side-opening breech: deg about the spec `hinge` axis
M320_OPEN = 25
M320_CLIPS = {'loadStart': [(0, 0), (0.45, M320_OPEN), (1.8, M320_OPEN)],
              'loadEnd': [(0, M320_OPEN), (0.4, 0), (0.6, 0)],
              'unload': [(0, 0), (0.45, M320_OPEN), (1.2, M320_OPEN), (1.6, 0)]}
# clips -> (table, channel): translation = z slide m, rotation = deg about `hinge` axis; spec `clipGroup` (default barrel)
CLIPS = {'m203': (M203_CLIPS, 'translation'), 'gp25': (GP25_CLIPS, 'translation'),
         'shotgun': (SHOTGUN_CLIPS, 'translation'), 'm320': (M320_CLIPS, 'rotation')}


def build_glb(model: Model, ns: str, textures: Path) -> bytes:
    src = model.scene.doc
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py sketchfab-attachments',
                     'copyright': src['asset']['copyright']}, 'scene': 0, 'scenes': [{'nodes': [0]}],
           'nodes': [{'name': model.key, 'children': [], 'extras': {'mineassaultRole': 'root'}}],
           'meshes': [], 'materials': []}
    writer = Writer(doc)
    material_map = {}

    def material(index):
        if index not in material_map:
            m = {'name': 'eyepiece glass', 'pbrMetallicRoughness': {'baseColorFactor': [0.05, 0.07, 0.08, 1.0]}} \
                if index == EYEPIECE else dict(src['materials'][index]) if isinstance(index, int) else {'name': 'default'}
            if isinstance(index, tuple):  # graft: flat colour
                m = {'name': f'{index[0]} {len(material_map)}', 'pbrMetallicRoughness': {'baseColorFactor': list(index[1])}}
            pbr = dict(m.get('pbrMetallicRoughness', {}))
            texture = pbr.pop('baseColorTexture', None)
            pbr.pop('metallicRoughnessTexture', None)
            m = {k: v for k, v in m.items() if k in ('name', 'alphaMode', 'alphaCutoff', 'doubleSided')}
            if m.get('name') in model.entry.get('colors', {}):
                pbr['baseColorFactor'] = model.entry['colors'][m['name']]
            if texture is not None:
                image = src['images'][src['textures'][texture['index']]['source']]
                if 'uri' in image:  # `gun` source: pack texture beside the shipped model
                    data = (model.scene.path.parent / image['uri']).read_bytes()
                else:
                    view = src['bufferViews'][image['bufferView']]
                    data = model.scene.buffers[0][view.get('byteOffset', 0):view.get('byteOffset', 0) + view['byteLength']]
                name = f'{model.key}_tex{texture["index"]}.png'
                textures.mkdir(parents=True, exist_ok=True)
                (textures / name).write_bytes(bytes(data))
                doc.setdefault('images', []).append({'uri': f'../textures/sketchfab/{name}', 'mimeType': 'image/png',
                                                     'extras': {'resourceLocation': f'{ns}:textures/sketchfab/{name}'}})
                doc.setdefault('samplers', [{'magFilter': 9728, 'minFilter': 9728}])
                doc.setdefault('textures', []).append({'source': len(doc['images']) - 1, 'sampler': 0})
                pbr['baseColorTexture'] = {'index': len(doc['textures']) - 1}
            m['pbrMetallicRoughness'] = pbr
            doc['materials'].append(m)
            material_map[index] = len(doc['materials']) - 1
        return material_map[index]

    def mesh(name, parts, offset=np.zeros(3)):
        prims = []
        for q in parts:
            p = q.p - offset
            prims.append({'attributes': {
                'POSITION': writer.accessor(p, 'VEC3', p.min(0), p.max(0)),
                'NORMAL': writer.accessor(q.n, 'VEC3'), 'TEXCOORD_0': writer.accessor(q.uv, 'VEC2')},
                'indices': writer.accessor(q.tri.reshape(-1), 'SCALAR', component=5125),
                'material': material(q.material)})
        doc['meshes'].append({'name': name, 'primitives': prims})
        return len(doc['meshes']) - 1

    def node(parent, name, **fields):
        doc['nodes'].append({'name': name, **fields})
        doc['nodes'][parent].setdefault('children', []).append(len(doc['nodes']) - 1)
        return len(doc['nodes']) - 1

    parents, offsets = {}, {}
    hinge = model.entry.get('hinge', {}).get('group')
    for group, parts in model.groups.items():
        offsets[group] = model.hinge if group == hinge else np.zeros(3)
        fields = {'translation': [float(v) for v in offsets[group]]} if group == hinge else {}
        if group == 'magnifier':
            fields['extras'] = {'mineassaultRole': group}
        parents[group] = node(0, group, mesh=mesh(group, parts, offsets[group]), **fields)
    role_groups = {**{r: 'barrel' for r in ON_BARREL}, **model.entry.get('parents', {})}
    slides = model.entry.get('slides', {})
    for key, f in model.frames.items():
        role, _, interface = key.partition('#')
        fields = {'extras': {'mineassaultRole': role}}
        if role in ('sight_eye', 'sight_lens', 'laser', 'flashlight', 'mount_socket'):
            fields['extras']['mineassaultInterface'] = interface or 'main'
        if role == 'sight_lens':
            fields['mesh'] = mesh(f'lens {interface}' if interface else 'lens',
                                  [model.lenses[interface] if interface else model.lens], f[:3, 3])
        group = role_groups.get(role)
        parent = parents[group] if group in parents else 0
        t = f[:3, 3] - (offsets[group] if group in parents else 0)
        if role in slides:  # ladder aperture: slides along its parent's +Y => axis frame along the leaf
            up = np.asarray(slides[role], float)
            up /= np.linalg.norm(up)
            axis = np.cross([0.0, 1.0, 0.0], up)
            angle = np.arccos(np.clip(up[1], -1, 1))
            q = [0.0, 0.0, 0.0, 1.0] if np.linalg.norm(axis) < 1e-9 else \
                [*(axis / np.linalg.norm(axis) * np.sin(angle / 2)), np.cos(angle / 2)]
            parent = node(parent, f'{role}_axis', translation=[float(v) for v in t], rotation=[float(v) for v in q])
            t = np.zeros(3)
        if np.linalg.norm(t) > 0:
            fields['translation'] = [float(v) for v in t]
        if not np.allclose(f[:3, :3], np.eye(3)):
            fields['rotation'] = [float(v) for v in quaternion_from_rotation(f[:3, :3])]
        node(parent, f'{role} {interface}' if interface else role, **fields)
    if model.entry.get('clips'):
        clip_table, path = CLIPS[model.entry['clips']]
        group = model.entry.get('clipGroup', 'barrel')
        target = parents.get(group, next(iter(parents.values())))
        rest = offsets.get(group, np.zeros(3))
        axis = np.asarray(model.entry.get('hinge', {}).get('axis', (0, 0, 1)), float)
        axis /= np.linalg.norm(axis)
        for name, keys in clip_table.items():
            times = writer.accessor(np.array([[t] for t, _ in keys]), 'SCALAR', [keys[0][0]], [keys[-1][0]])
            if path == 'rotation':
                values = writer.accessor(np.array([[*(axis * np.sin(np.radians(a) / 2)), np.cos(np.radians(a) / 2)]
                                                   for _, a in keys]), 'VEC4')
            else:
                values = writer.accessor(np.array([rest + [0, 0, z] for _, z in keys]), 'VEC3')
            doc.setdefault('animations', []).append({'name': name, 'samplers': [
                {'input': times, 'output': values, 'interpolation': 'LINEAR'}],
                'channels': [{'sampler': 0, 'target': {'node': target, 'path': path}}]})
    if model.entry['kind'] != 'irons':  # stock parts: factor-only, host gun's colour pass bakes them
        flat_materials(doc, writer.binary, ns, model.key, textures)
    return writer.encode()


def display():
    hand = 1 / MW_UNIT
    return {'thirdPerson': third_person((0, 0, 0), hand), 'gui': {'rotate': [0, -90, 0]},
            'ground': {'scale': [10, 10, 10]}, 'frame': {'scale': [20, 20, 20]}}


def definition(model: Model, ns: str) -> dict:
    e = model.entry
    d = {'slot': e['slot'], 'model': f'{ns}:models/{model.key}.glb', 'display': display(), **e.get('def', {})}
    if e['kind'] in ('sight', 'grip', 'laser', 'flashlight', 'magnifier') and model.rear_mm() > 0:
        d['rear'] = model.rear_mm()
    if 'weapon' in d and e.get('clips'):
        d['weapon']['animations'] = animations(CLIPS[e['clips']][0])
    return d


def build(spec: dict, out_root: Path) -> tuple[Path, list[dict]]:
    ns = spec['namespace']
    out = out_root / spec['pack']
    models = out / 'assets' / ns / 'models'
    models.mkdir(parents=True, exist_ok=True)
    textures = out / 'assets' / ns / 'textures' / 'sketchfab'
    lang, credits, rows = {}, [], []
    for key, entry in spec['attachments'].items():
        model = Model(key, entry)
        if entry['kind'] == 'irons':
            (models / 'irons').mkdir(exist_ok=True)
            (models / 'irons' / f'{key}.glb').write_bytes(build_glb(model, ns, textures))
            credits.append(f'- `models/irons/{key}.glb`: {model.scene.doc["asset"]["copyright"]}')
            rows.append({'id': f'{ns}:irons/{key}', 'channelMm': round(model.channel * 1000, 1),
                         **{r: np.round(f[:3, 3] * 1000, 1).tolist() for r, f in model.frames.items()}})
            continue
        (models / f'{key}.glb').write_bytes(build_glb(model, ns, textures))
        f = out / 'mineassault' / ns / 'attachments' / f'{key}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(definition(model, ns), indent=2) + '\n')
        lang[f'item.{ns}.{key}'] = entry['name']
        credits.append(f'- `models/{key}.glb`: {model.scene.doc["asset"]["copyright"]}')
        rows.append({'id': f'{ns}:{key}', 'slot': entry['slot'], 'mountMm': model.mount_mm(),
                     'channelMm': None if model.channel is None else round(model.channel * 1000, 1),
                     'rearMm': model.rear_mm() if entry['kind'] in ('sight', 'grip', 'laser', 'flashlight') else None})
    (out / 'assets' / ns / 'lang').mkdir(parents=True, exist_ok=True)
    (out / 'assets' / ns / 'lang' / 'en_us.json').write_text(json.dumps(lang, indent=1) + '\n')
    (out / 'CREDITS.md').write_text('# Credit required\n\n' + '\n'.join(credits) + '\n')
    (out / 'pack.mcmeta').write_text(json.dumps({
        'pack': {'pack_format': 34, 'description': spec['description']},
        'mineassault': {'id': spec['pack'], **({'tab': spec['tab']} if 'tab' in spec else {}),
                        'requires': spec.get('requires', [])}}, indent=2) + '\n')
    return out, rows


def add(spec_path: Path, keys: list[str]) -> list[str]:
    """Spec attachments `keys` built alone, merged into `content/packs/<pack>` (other attachments' files untouched)."""
    import tempfile
    from malib import sketchfab_add
    spec = json.loads(spec_path.read_text())
    unknown = [k for k in keys if k not in spec['attachments']]
    if unknown:
        raise SystemExit(f'not in {spec_path.name}: {unknown}')
    sub = {**spec, 'attachments': {k: spec['attachments'][k] for k in keys}}
    with tempfile.TemporaryDirectory(prefix='ma-attach-') as temp:
        built, _ = build(sub, Path(temp))
        sketchfab_add.merge(built, ROOT / 'content/packs' / spec['pack'], spec['namespace'], keys, {})
    return [f'{spec["namespace"]}:{k}' for k in keys]


def command(spec_path: Path) -> Path:
    spec = json.loads(spec_path.read_text())
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    out, rows = build(spec, ROOT / 'content/incoming' / f'{stamp}-sketchfab-{spec_path.stem}' / 'MAPack' / 'sketchfab')
    for row in rows:
        print(json.dumps(row))
    policy.register(out, 'T2', f'tools/ma.py sketchfab-attachments {spec_path.stem}')
    return out
