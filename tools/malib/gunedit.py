"""Shipped default guns (content/packs/ma_defaults_*: glb + def = source; spec `guns` entries only seed new guns) edited
by named ops: all-or-nothing, backed up, journaled (specs/gun_edits/<pack>.jsonl), gun checks before / after.
Positions: root frame, mm (+Y up, -Z forward)."""
from __future__ import annotations

from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil

import numpy as np

from malib import assetcheck, irons
from malib.gltf import decompose, quaternion_from_rotation, quaternion_matrix
from malib.rig import ROOT, front_end, knob_end, left_end, load_def, metres_per_unit, rear_end, right_end

PACKS = ROOT / 'content/packs'
JOURNAL = Path(__file__).resolve().parent / 'specs/gun_edits'
BACKUP = ROOT / 'build/gun-edit-backups'
FEATURES = {'left_end': left_end, 'right_end': right_end, 'knob_end': knob_end, 'rear_end': rear_end, 'front_end': front_end,
            'centre': lambda p: (p.min(0) + p.max(0)) / 2}
SPECS = Path(__file__).resolve().parent / 'specs'
# selector: lever tip side-plane angle (deg about +X, 0 = rear) detents; mode targets along rear -> down -> forward
DETENTS = (-90.0, 0.0, 90.0, 180.0)
MODE_DEG = {'semi': 90.0, 'burst': 135.0, 'auto': 180.0}
# grip_right fist end vs the trigger guard opening (rear z, top y), mm: pistol grip / straight wrist
TRIGGER_HOLD = {'pg': (-12.0, -36.0), 'sw': (-15.0, -25.0)}


class Gun:
    """One shipped gun (`gun` or `<pack short name>/<gun>`): def + Body of its glb, written back atomically."""

    def __init__(self, gun: str):
        from malib.sketchfab import Body
        pack, _, name = gun.rpartition('/')
        found = sorted(PACKS.glob(f'ma_defaults_{pack or "*"}/mineassault/*/guns/{name}.json'))
        if len(found) != 1:
            raise SystemExit(f'gun {gun}: {len(found)} defs under {PACKS}/ma_defaults_* (<pack>/<gun> picks one)')
        self.id, self.def_path = name, found[0]
        self.pack = next(p for p in self.def_path.parents if p.parent == PACKS)
        self.definition = json.loads(self.def_path.read_text())
        ns, rel = self.definition['model'].split(':', 1)
        self.glb = self.pack / 'assets' / ns / rel
        self.body = Body(self.glb, metres_per_unit(load_def(self.def_path)))
        self.mm = self.body.metres * 1000
        self.extra: dict[Path, bytes] = {}  # other pack files an op rewrote (magazine models)

    # root frame <-> nodes
    def slot(self, role: str) -> int:
        role, _, interface = role.partition(':')
        hits = [i for i, n in enumerate(self.body.doc['nodes']) if self.body.role(n) == role
                and (n.get('extras') or {}).get('mineassaultInterface') == (interface or None)]
        if len(hits) != 1:
            raise ValueError(f'{self.id}: {len(hits)} nodes with role {role}{":" + interface if interface else ""}')
        return hits[0]

    def to_root(self, slot: int) -> np.ndarray:
        w = self.body.scene.world
        return np.linalg.inv(w[self.body.root]) @ w[slot]

    def parent(self, slot: int) -> int:
        return self.body.scene.parents[slot]

    def at(self, slot: int) -> np.ndarray:
        return self.to_root(slot)[:3, 3] * self.mm

    def place(self, slot: int, at_mm):
        """Node origin -> `at_mm` (root frame), rotation / scale kept."""
        self.body.trs(slot)
        local = np.linalg.inv(self.to_root(self.parent(slot))) @ np.r_[np.asarray(at_mm, float) / self.mm, 1]
        self.body.doc['nodes'][slot]['translation'] = local[:3].tolist()
        self.body.rescan()

    def points(self, slots) -> np.ndarray:
        return self.body.points(slots) * self.mm

    def wrap(self, slots: list[int], name: str, role: str, pivot_mm) -> int:
        """New root child `name` (role) at `pivot_mm`; `slots` moved under it, world kept."""
        from malib.sketchfab import reparent
        pivot = np.asarray(pivot_mm, float) / self.mm
        node = self.body.frame(name, role, pivot)
        slot = len(self.body.doc['nodes']) - 1
        for s in slots:
            reparent(self.body, s, node, pivot)
        self.body.rescan()
        for s in slots:
            self.body.trs(s)
        return slot

    def clip(self, name: str, tracks):
        """Animation `name` replaced: [(slot, path, times, values)] LINEAR."""
        samplers, channels = [], []
        for slot, path, times, values in tracks:
            samplers.append({'input': self.body.floats(times, 'SCALAR'),
                             'output': self.body.floats(values, 'VEC4' if path == 'rotation' else 'VEC3'),
                             'interpolation': 'LINEAR'})
            channels.append({'sampler': len(samplers) - 1, 'target': {'node': slot, 'path': path}})
        animations = self.body.doc.setdefault('animations', [])
        animations[:] = [a for a in animations if a.get('name') != name]
        animations.append({'name': name, 'samplers': samplers, 'channels': channels})

    def turned(self, slot: int, axis, deg: float) -> list[float]:
        """Local rotation of `slot` turned `deg` about root-frame `axis` through its origin."""
        self.body.trs(slot)
        node = self.body.doc['nodes'][slot]
        rest = self.to_root(slot)[:3, :3]
        local_axis = (rest / np.linalg.norm(rest, axis=0)).T @ np.asarray(axis, float)
        local_axis /= np.linalg.norm(local_axis)
        a = np.radians(deg)
        q = np.r_[local_axis * np.sin(a / 2), np.cos(a / 2)]
        return quaternion_from_rotation(quaternion_matrix(node.get('rotation', [0, 0, 0, 1]))
                                        @ quaternion_matrix(q)).tolist()

    def checks(self) -> tuple[list[str], list[str]]:
        data = self.definition
        errors, warnings = assetcheck.iron_sight(self.glb, data)
        rig_errors, rig_warnings = assetcheck.gun_rig(self.glb, data)
        return errors + rig_errors, warnings + rig_warnings

    def write(self):
        stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
        for path, data in ((self.glb, self.body.encode()),
                           (self.def_path, (json.dumps(self.definition, indent=2, ensure_ascii=False) + '\n').encode()),
                           *self.extra.items()):
            backup = BACKUP / stamp / path.relative_to(PACKS)
            backup.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, backup)
            tmp = path.with_name(path.name + '.tmp')
            tmp.write_bytes(data)
            os.replace(tmp, path)


# ops: (gun, **args) -> human summary; the Gun is written only when every op of the call succeeded and checks hold

def op_frame(gun: Gun, role: str, at=None, by=None, rotation=None, like=None, on=None, feature=None):
    """Role frame moved; absent => created at `at` (`role:interface`: fixed sight mount of a built-in optic; plain:
    SCAR `bolt_grab`). `on` role + `feature` (FEATURES) => `at` = that feature of the role's points (grab on its knob)."""
    if feature is not None:
        at = FEATURES[feature](gun.points([gun.slot(on)])).tolist()
    base, _, interface = role.partition(':')
    if not any(gun.body.role(n) == base and (n.get('extras') or {}).get('mineassaultInterface') == (interface or None)
               for n in gun.body.doc['nodes']):
        gun.body.frame(f'ma_{base}_{interface}' if interface else f'ma_{base}', base, np.asarray(at, float) / gun.mm,
                       **({'interface': interface} if interface else {}))
        gun.body.rescan()
        return f'{role} created at {at}'
    slot = gun.slot(role)
    before = gun.at(slot)
    out = role
    if at is not None or by is not None:
        target = np.asarray(at, float) if at is not None else before + np.asarray(by, float)
        gun.place(slot, target)
        out += f' {np.round(before, 2).tolist()} -> {np.round(target, 2).tolist()}'
    if like is not None:  # `like` gun id: that gun's root-frame rotation of the same role (family sibling)
        other = Gun(like)
        R = other.to_root(other.slot(role))[:3, :3]
        rotation = quaternion_from_rotation(R / np.linalg.norm(R, axis=0)).tolist()
    if rotation is not None:  # root-frame quaternion [x, y, z, w]
        gun.body.trs(slot)
        parent = gun.to_root(gun.parent(slot))[:3, :3]
        local = (parent / np.linalg.norm(parent, axis=0)).T @ quaternion_matrix(rotation)[:3, :3]
        gun.body.doc['nodes'][slot]['rotation'] = quaternion_from_rotation(local).tolist()
        gun.body.rescan()
        out += f' rotation {np.round(rotation, 4).tolist()}' + (f' (as {like})' if like else '')
    return out


def op_part(gun: Gun, role: str, nodes=None, pivot=None, pivot_at='centre', grab=None, op=None):
    """`nodes` (Body.find patterns) wrapped under new `ma_<role>`; no `nodes`: existing role node re-pivoted (children
    world kept). `grab` feature => grab frame (charging_grab / <role>_grab) on the part's points; `op` => def operation added."""
    body = gun.body
    if nodes:
        slots = body.find(nodes)
        if not slots:
            raise ValueError(f'{gun.id}: {nodes} matched nothing')
        if any(body.role(n) == role for n in body.doc['nodes']):
            raise ValueError(f'{gun.id}: role {role} exists; re-pivot it without --nodes')
        pts = gun.points(slots)
        centre = np.asarray(pivot, float) if pivot is not None else FEATURES[pivot_at](pts)
        slot = gun.wrap(slots, f'ma_{role}', role, centre)
    else:
        slot = gun.slot(role)
        children = list(body.doc['nodes'][slot].get('children', []))
        pts = gun.points([slot])
        centre = np.asarray(pivot, float) if pivot is not None else FEATURES[pivot_at](pts)
        kept = {c: gun.to_root(c) for c in children}
        gun.place(slot, centre)
        frame = gun.to_root(slot)
        for c in children:
            body.trs(c)
            t, r, s = decompose(np.linalg.inv(frame) @ kept[c])
            body.doc['nodes'][c].update(translation=t.tolist(), rotation=r.tolist(), scale=s.tolist())
        body.rescan()
    out = f'{role} at {np.round(centre, 2).tolist()} over {len(pts)} points'
    if grab:
        name = 'charging_grab' if role == 'charging_handle' else f'{role}_grab'
        existing = [i for i, n in enumerate(body.doc['nodes']) if body.role(n) == name]
        at = FEATURES[grab](gun.points([slot]))
        if existing:
            gun.place(existing[0], at)
        else:
            body.frame(f'ma_{name}', name, at / gun.mm)
            body.rescan()
        out += f'; {name} {grab} {np.round(at, 2).tolist()}'
    if op and op not in gun.definition['operations']:
        gun.definition['operations'].append(op)
        out += f'; op {op}'
    return out


def mode_angles(modes: list[str]) -> list[float]:
    """Detent per mode: auto / burst alone take the forward stop."""
    return [180.0 if (m == 'auto' and 'burst' not in modes) or (m == 'burst' and 'auto' not in modes)
            else MODE_DEG.get(m, 90.0) for m in modes]


def op_selector(gun: Gun, node: str | None = None, pivot=None, axis='x', degs=None):
    """Lever (`node` pattern; none => existing `selector` role) under `ma_selector` at `pivot` (default: node origin
    when on its mesh, else centre), rest = first fire mode; `degs` default: tip angle snapped to a detent, modes along
    rear -> down -> forward (axis y: rotary disc, 90 deg steps). Writes `selector_data` (no clips)."""
    body, d = gun.body, gun.definition
    modes = d.get('fireModes', [])
    if len(modes) < 2:
        raise ValueError(f'{gun.id}: fireModes {modes}: nothing to select')
    if node:
        slots = body.find(node)
        if len(slots) != 1:
            raise ValueError(f'{gun.id}: /{node}/ matched {[body.names[i] for i in slots]}, need one')
        lever = slots[0]
        pts = gun.points([lever])
        origin = gun.at(lever)
        inside = np.all((origin >= pts.min(0) - 1) & (origin <= pts.max(0) + 1))
        hub = np.asarray(pivot, float) if pivot is not None else origin if inside else FEATURES['centre'](pts)
        sel = gun.wrap([lever], 'ma_selector', 'selector', hub)
    else:
        sel = gun.slot('selector')
        hub = gun.at(sel) if pivot is None else np.asarray(pivot, float)
        if pivot is not None:
            op_part(gun, 'selector', pivot=hub)
        pts = gun.points([sel])
    vector = {'x': (1.0, 0.0, 0.0), 'y': (0.0, 1.0, 0.0)}[axis]
    if degs is None:
        if axis == 'y':
            degs = [90.0 * i for i in range(len(modes))]
        else:
            tip = pts[np.argmax(np.linalg.norm((pts - hub)[:, 1:], axis=1))] - hub
            phi = float(np.degrees(np.arctan2(-tip[1], tip[2])))
            snap = min(DETENTS, key=lambda a: abs((phi - a + 180) % 360 - 180))
            base = -90.0 if snap == -90.0 else 0.0
            degs = [a + base - snap for a in mode_angles(modes)]
    if len(degs) != len(modes):
        raise ValueError(f'{gun.id}: {len(degs)} angles for modes {modes}')
    body.doc['nodes'][sel]['rotation'] = gun.turned(sel, vector, degs[0])
    body.rescan()
    rest = gun.to_root(sel)[:3, :3]
    local = (rest / np.linalg.norm(rest, axis=0)).T @ np.asarray(vector)
    if 'selector' not in d['operations']:
        d['operations'].append('selector')
    return f'selector hub {np.round(hub, 1).tolist()} modes {modes} deg {degs}; ' + \
        selector_data(gun, sel, local / np.linalg.norm(local), [a - degs[0] for a in degs])


# paddle = lever tip on one side of the bore reaching >= this share of the longest tip (AK axle stub 20 / 105 mm),
# >= PADDLE_MM off the axis (TKB-408: no lever mesh)
PADDLE_SHARE, PADDLE_MM = 0.5, 8.0


def selector_data(gun: Gun, sel: int, axis, detents) -> str:
    """Selector node extras `mineassaultSelectorAxis` (local), `mineassaultDetents` (deg per fire mode),
    `mineassaultPaddles` (lever tip per bore side, local units; `PADDLE_SHARE`, `PADDLE_MM`); baked `selector` /
    `mode_switch` clips + def `animations.selector` / `modeSwitch` removed (procedural at runtime)."""
    body, d = gun.body, gun.definition
    hub, bore = gun.at(sel), gun.at(gun.slot('breech'))
    R = gun.to_root(sel)[:3, :3]
    axr = (R / np.linalg.norm(R, axis=0)) @ np.asarray(axis, float)
    pts = gun.points([sel])
    rel = pts - hub
    reach = np.linalg.norm(rel - np.outer(rel @ axr, axr), axis=1)
    tips = []
    for side in (1, -1):
        m = np.sign(pts[:, 0] - bore[0]) == side
        if m.any():
            tips.append((float(reach[m].max()), pts[m][np.argmax(reach[m])]))
    longest = max((r for r, _ in tips), default=0.0)
    inv = np.linalg.inv(gun.to_root(sel))
    paddles = [(inv @ np.r_[p / gun.mm, 1])[:3].round(6).tolist() for r, p in tips if r >= max(PADDLE_SHARE * longest, PADDLE_MM)]
    extras = body.doc['nodes'][sel].setdefault('extras', {})
    extras['mineassaultSelectorAxis'] = np.round(np.asarray(axis, float), 6).tolist()
    extras['mineassaultDetents'] = [round(float(a), 3) for a in detents]
    extras['mineassaultPaddles'] = paddles
    body.doc['animations'] = [a for a in body.doc.get('animations', []) if a.get('name') not in ('selector', 'mode_switch')]
    if not body.doc['animations']:
        del body.doc['animations']
    for key in ('selector', 'modeSwitch'):
        d.get('animations', {}).pop(key, None)
    if 'animations' in d and not d['animations']:
        del d['animations']
    body.rescan()
    return f'detents {extras["mineassaultDetents"]} axis {extras["mineassaultSelectorAxis"]} paddles {len(paddles)}'


def op_selector_data(gun: Gun):
    """Baked `selector` clip -> `selector_data`: axis + detents = clip rotation at mode / (n - 1) vs mode 0."""
    from malib.gltf import Gltf, sample_track
    seg = (gun.definition.get('animations') or {}).get('selector')
    if seg is None:
        raise ValueError(f'{gun.id}: no animations.selector')
    sel, n = gun.slot('selector'), len(gun.definition['fireModes'])
    t, v, interp = Gltf(gun.glb).animation(seg['clip'])[(sel, 'rotation')]
    qs = [np.asarray(sample_track(t, v, seg['start'] + (seg['end'] - seg['start']) * k / (n - 1), interp), float)
          for k in range(n)]
    r0 = quaternion_matrix(qs[0])[:3, :3]
    turns = [r0.T @ quaternion_matrix(q)[:3, :3] for q in qs]
    angles, axes = [], []
    for m in turns:
        a = float(np.degrees(np.arccos(np.clip((np.trace(m) - 1) / 2, -1, 1))))
        w = np.array([m[2, 1] - m[1, 2], m[0, 2] - m[2, 0], m[1, 0] - m[0, 1]])
        axes.append(w / np.linalg.norm(w) if np.linalg.norm(w) > 1e-9 else None)
        angles.append(a)
    axis = next((x for x in axes if x is not None), None)
    if axis is None:
        raise ValueError(f'{gun.id}: selector clip never turns')
    detents = [0.0 if x is None else a * float(np.sign(x @ axis)) for a, x in zip(angles, axes)]
    if any(x is not None and abs(abs(x @ axis) - 1) > 1e-3 for x in axes):
        raise ValueError(f'{gun.id}: selector clip turns about several axes')
    gun.body.trs(sel)
    gun.body.doc['nodes'][sel]['rotation'] = [float(c) for c in qs[0]]
    gun.body.rescan()
    return selector_data(gun, sel, axis, detents)


def op_irons(gun: Gun, rear=None, front=None, centre: bool = True):
    """sight_rear / sight_front: given mm, else (`centre`) moved onto the bore's vertical plane, then irons.align
    (aperture centre, post top). Centring first escapes a frame seated on a hood ear (picture centred, line yawed)."""
    rs, fs = gun.slot('sight_rear'), gun.slot('sight_front')
    before = gun.at(rs), gun.at(fs)
    for slot, given in ((rs, rear), (fs, front)):
        if given is not None:
            gun.place(slot, given)
    roles = {r: gun.at(gun.slot(r)) / gun.mm for r in ('breech', 'muzzle', 'cheek')
             if any(gun.body.role(n) == r for n in gun.body.doc['nodes'])}
    if centre and 'breech' in roles and 'muzzle' in roles:
        b, m = roles['breech'], roles['muzzle']
        for slot, given in ((rs, rear), (fs, front)):
            if given is None:
                p = gun.at(slot) / gun.mm
                x = b[0] + (m[0] - b[0]) * (p[2] - b[2]) / (m[2] - b[2])
                gun.place(slot, np.r_[x, p[1:]] * gun.mm)
    if rear is not None and front is not None:  # both given: placed as is (rear wider than the check window)
        return (f'rear {np.round(before[0], 2).tolist()} -> {np.round(gun.at(rs), 2).tolist()}, front '
                f'{np.round(before[1], 2).tolist()} -> {np.round(gun.at(fs), 2).tolist()}')
    up = gun.to_root(rs)[:3, 1]
    r, f, report, passes = irons.align(drawn_mesh(gun), gun.at(rs) / gun.mm, up / np.linalg.norm(up),
                                       gun.at(fs) / gun.mm, roles.get('cheek'), roles.get('breech'), roles.get('muzzle'),
                                       gun.body.metres, move_rear=rear is None, move_front=front is None,
                                       front_kind=(gun.body.doc['nodes'][fs].get('extras') or {}).get(irons.FRONT_KEY,
                                                                                                     'post'),
                                       rear_kind=(gun.body.doc['nodes'][rs].get('extras') or {}).get(irons.REAR_KEY))
    gun.place(rs, r * gun.mm)
    gun.place(fs, f * gun.mm)
    return (f'rear {np.round(before[0], 2).tolist()} -> {np.round(r * gun.mm, 2).tolist()}, front '
            f'{np.round(before[1], 2).tolist()} -> {np.round(f * gun.mm, 2).tolist()}; pitch '
            f'{report.get("pitch_mrad", float("nan")):+.2f} yaw {report.get("yaw_mrad", float("nan")):+.2f} mrad, '
            f'{passes} passes')


def drawn_mesh(gun: Gun) -> irons.Mesh:
    """Root-frame triangles minus def `hide` subtrees (as the game and irons.check_model draw it)."""
    sc, doc = gun.body.scene, gun.body.doc
    hidden = {d for name in gun.definition.get('hide', ()) for slot, n in enumerate(doc['nodes'])
              if n.get('name') == name for d in sc.subtree(slot)}
    tris = [sc.positions(slot, prim)[sc.triangles(prim).reshape(-1, 3)] for slot in sc.subtree(gun.body.root)
            if 'mesh' in sc.nodes[slot] and slot not in hidden for prim in doc['meshes'][sc.nodes[slot]['mesh']]['primitives']]
    return irons.Mesh(np.concatenate(tris), ['mesh'] * sum(len(t) for t in tris))


def guard_opening(gun: Gun) -> dict:
    """Trigger guard opening in the side view (z, y mm): flood fill from just above the trigger's lowest point, mesh
    slice 2 px/mm. -> {rear, top, front, bottom}; ValueError when the guard is open / missing."""
    from PIL import Image, ImageDraw
    scale = 2.0
    trigger = gun.slot('trigger')
    owned = set(gun.body.scene.subtree(trigger))
    s = gun.body.scene
    t = np.concatenate([s.positions(slot, prim)[s.triangles(prim).reshape(-1, 3)]
                        for slot in s.subtree(gun.body.root) if 'mesh' in s.nodes[slot] and slot not in owned
                        for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']]) * gun.mm
    pts = gun.points([trigger])
    seed = pts[np.argmin(pts[:, 1])] if len(pts) > 1 and np.ptp(pts[:, 2]) < 150 else gun.at(trigger)
    z0, y0, width, height = seed[2] - 200, seed[1] - 200, int(450 * scale), int(330 * scale)
    image = Image.new('L', (width, height), 0)
    draw = ImageDraw.Draw(image)
    px = lambda z, y: ((z - z0) * scale, height - 1 - (y - y0) * scale)  # noqa: E731
    near = (t[:, :, 2].max(1) > z0) & (t[:, :, 2].min(1) < z0 + 450) & (t[:, :, 1].max(1) > y0) \
        & (t[:, :, 1].min(1) < y0 + 330)
    for tri in t[near]:
        draw.polygon([px(v[2], v[1]) for v in tri], fill=255)
    sx, sy = (int(v) for v in px(seed[2], seed[1] + 1.0))
    a = np.array(image)
    empty = np.argwhere(a == 0)
    if not len(empty):
        raise ValueError(f'{gun.id}: no opening near the trigger')
    sy, sx = empty[np.argmin(np.hypot(empty[:, 0] - sy, empty[:, 1] - sx))]
    ImageDraw.floodfill(image, (int(sx), int(sy)), 128)
    ys, xs = np.nonzero(np.array(image) == 128)
    if xs.min() == 0 or xs.max() == width - 1 or ys.min() == 0 or ys.max() == height - 1:
        raise ValueError(f'{gun.id}: trigger guard open in the side view')
    z, y = z0 + xs / scale, y0 + (height - 1 - ys) / scale
    rear = z.max()
    return {'rear': float(rear), 'top': float(y[z > rear - 8].max()), 'front': float(z.min()), 'bottom': float(y.min())}


def op_grip_trigger(gun: Gun, style: str = 'pg'):
    """grip_right fist end -> TRIGGER_HOLD[style] off the guard opening's rear-top corner; x kept."""
    hole = guard_opening(gun)
    slot = gun.slot('grip_right')
    before = gun.at(slot)
    dz, dy = TRIGGER_HOLD[style]
    target = np.array([before[0], hole['top'] + dy, hole['rear'] + dz])
    gun.place(slot, target)
    return f'grip_right {np.round(before, 1).tolist()} -> {np.round(target, 1).tolist()} (guard {hole})'


def op_def(gun: Gun, path: str, value):
    """Def value at dotted `path` (null => removed)."""
    keys = path.split('.')
    node = gun.definition
    for k in keys[:-1]:
        node = node.setdefault(k, {})
    if value is None:
        node.pop(keys[-1], None)
    else:
        node[keys[-1]] = value
    return f'def {path} = {json.dumps(value)}'


def op_leaf(gun: Gun, **spec):
    """`sketchfab.tangent_leaf` with gun spec `leaf` keys (hinge leaf / `slide` aperture); def `ads.ladder` via `def`."""
    from malib.sketchfab import tangent_leaf
    tangent_leaf(gun.body, spec)
    return f'leaf {json.dumps(spec)}: sight_rear {np.round(gun.at(gun.slot("sight_rear")), 2).tolist()}'


def op_drop(gun: Gun, material: str):
    """Primitives whose material name matches `material` removed (a node left with none: mesh dropped)."""
    doc = gun.body.doc
    hit = {i for i, m in enumerate(doc.get('materials', [])) if re.search(material, m.get('name') or '')}
    if not hit:
        raise ValueError(f'{gun.id}: no material /{material}/')
    dropped = 0
    for mesh in doc['meshes']:
        kept = [p for p in mesh['primitives'] if p.get('material') not in hit]
        dropped += len(mesh['primitives']) - len(kept)
        mesh['primitives'] = kept
    for node in doc['nodes']:
        if 'mesh' in node and not doc['meshes'][node['mesh']]['primitives']:
            del node['mesh']
    gun.body.rescan()
    return f'{dropped} primitives of /{material}/ dropped'


def op_copy(gun: Gun, node, name: str):
    """Mesh node `node` (Body.find, one match) duplicated as `name`, same mesh + local TRS, same parent: state variant
    (PKM dust cover open, shown via def `magazineRender`)."""
    import copy
    slots = gun.body.find(node)
    if len(slots) != 1:
        raise ValueError(f'{gun.id}: {node} matched {len(slots)} nodes, need 1')
    doc = gun.body.doc
    src = doc['nodes'][slots[0]]
    dup = {k: copy.deepcopy(v) for k, v in src.items() if k not in ('children', 'name', 'extras')}
    dup['name'] = name
    doc['nodes'].append(dup)
    new = len(doc['nodes']) - 1
    parent = gun.parent(slots[0])
    if parent is not None and parent >= 0:
        doc['nodes'][parent]['children'].append(new)
    else:
        doc['scenes'][doc.get('scene', 0)]['nodes'].append(new)
    gun.body.rescan()
    return f'{src.get("name")} -> {name}'


def op_turn(gun: Gun, nodes, deg: float, about, axis='y'):
    """Subtrees of `nodes` (Body.find) turned `deg` about root-frame `axis` through `about` mm (mesh modelled
    backwards: StG 44 / MP38 barrel at +Z => 180 about y)."""
    from malib.gltf import compose
    slots = gun.body.find(nodes)
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    vector = {'x': (1.0, 0, 0), 'y': (0, 1.0, 0), 'z': (0, 0, 1.0)}[axis] if isinstance(axis, str) else axis
    v = np.asarray(vector, float) / np.linalg.norm(vector)
    a = np.radians(deg)
    turn = compose(np.zeros(3), np.r_[v * np.sin(a / 2), np.cos(a / 2)], np.ones(3))
    centre = np.asarray(about, float) / gun.mm
    M = np.eye(4)
    M[:3, 3] = centre
    M = M @ turn
    M[:3, 3] -= turn[:3, :3] @ centre
    for slot in slots:
        node = gun.body.doc['nodes'][slot]
        local = np.linalg.inv(gun.to_root(gun.parent(slot))) @ M @ gun.to_root(slot)
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            node.pop(key, None)
        node['matrix'] = local.T.reshape(-1).tolist()
    gun.body.rescan()
    return f'{[gun.body.names[s] for s in slots]} turned {deg} deg about {axis} through {about}'


def op_cut(gun: Gun, box, nodes=None, islands=False):
    """Triangles wholly inside `box` [[lo], [hi]] (root mm) removed from every mesh (or the `nodes` matches): the
    built-in optic cut out to its own attachment (attachments spec `within` = same box). `islands`: welded islands
    whose vertex centroid is inside, whole (`withinIslands`; XM8 ISM clamp wraps the rail it sits on)."""
    body, sc = gun.body, gun.body.scene
    lo, hi = (np.asarray(v, float) for v in box)
    only = set(body.find(nodes)) if nodes else None
    if only == set():
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    removed = 0
    for slot in sc.subtree(body.root):
        node = body.doc['nodes'][slot]
        if 'mesh' not in node or (only is not None and slot not in only):
            continue
        mesh = body.doc['meshes'][node['mesh']]
        emptied = []
        for prim in mesh['primitives']:
            tri = sc.triangles(prim).reshape(-1, 3)
            p = sc.positions(slot, prim) * gun.mm
            inside = island_mask(tri, p, lo, hi) if islands else np.all((p[tri] >= lo) & (p[tri] <= hi), axis=(1, 2))
            if inside.any():
                if sum(1 for n in body.doc['nodes'] if n.get('mesh') == node['mesh']) > 1:
                    raise ValueError(f'{gun.id}: mesh {node["mesh"]} shared; cut would hit its other users')
                if inside.all():
                    emptied.append(prim)
                else:
                    prim['indices'] = body.indices(tri[~inside])
                removed += int(inside.sum())
        if emptied:  # empty primitive => gltfpack drops it, compress check fails
            mesh['primitives'] = [q for q in mesh['primitives'] if all(q is not e for e in emptied)]
            if not mesh['primitives']:
                del node['mesh']
    body.rescan()
    return f'{removed} triangles inside {box} removed'


def op_dedupe(gun: Gun):
    """Repeated raw node names -> `name N` (2nd+; norm_name strips it): duplicate glTF node => model unreadable."""
    seen, renamed = {}, 0
    for node in gun.body.doc['nodes']:
        name = node.get('name')
        if not name:
            continue
        seen[name] = seen.get(name, 0) + 1
        if seen[name] > 1:
            node['name'] = f'{name} {seen[name]}'
            renamed += 1
    gun.body.rescan()
    return f'{renamed} nodes renamed'


def op_trs(gun: Gun, nodes):
    """Matrix nodes matching `nodes` (Body.find) -> TRS: posable, scale-hidden (roundNodes)."""
    slots = [s for s in gun.body.find(nodes) if 'matrix' in gun.body.doc['nodes'][s]]
    if not slots:
        raise ValueError(f'{gun.id}: no matrix node matches {nodes}')
    for slot in slots:
        gun.body.trs(slot)
    gun.body.rescan()
    return f'{len(slots)} nodes -> TRS {[gun.body.names[s] for s in slots]}'


def op_unlink(gun: Gun, node):
    """Childless node `node` (Body.find, one match) deleted, node indices remapped (children, scene roots, skins,
    animation targets): superseded state variant (PKM dust cover baked open)."""
    slots = gun.body.find(node)
    if len(slots) != 1:
        raise ValueError(f'{gun.id}: {node} matched {len(slots)} nodes, need 1')
    doc, k = gun.body.doc, slots[0]
    if doc['nodes'][k].get('children'):
        raise ValueError(f'{gun.id}: {node} has children')
    name = doc['nodes'][k].get('name')
    shift = lambda i: i - (i > k)
    for nd in doc['nodes']:
        if 'children' in nd:
            nd['children'] = [shift(c) for c in nd['children'] if c != k]
    for sc in doc['scenes']:
        sc['nodes'] = [shift(c) for c in sc['nodes'] if c != k]
    for skin in doc.get('skins', []):
        if k in skin['joints'] or skin.get('skeleton') == k:
            raise ValueError(f'{gun.id}: {node} is a skin joint')
        skin['joints'] = [shift(c) for c in skin['joints']]
        if 'skeleton' in skin:
            skin['skeleton'] = shift(skin['skeleton'])
    for anim in doc.get('animations', []):
        anim['channels'] = [c for c in anim['channels'] if c['target'].get('node') != k]
        for c in anim['channels']:
            if 'node' in c['target']:
                c['target']['node'] = shift(c['target']['node'])
    del doc['nodes'][k]
    gun.body.rescan()
    return f'{name} deleted'


def op_prune(gun: Gun):
    """Primitives with no triangles dropped (empty => gltfpack drops it, compress check fails); meshless => mesh key gone."""
    doc, dropped = gun.body.doc, 0
    for node in doc['nodes']:
        if 'mesh' not in node:
            continue
        mesh = doc['meshes'][node['mesh']]
        kept = [q for q in mesh['primitives'] if 'indices' not in q or doc['accessors'][q['indices']]['count'] > 0]
        dropped += len(mesh['primitives']) - len(kept)
        mesh['primitives'] = kept
        if not kept:
            del node['mesh']
    gun.body.rescan()
    return f'{dropped} empty primitives dropped'


def op_reparent(gun: Gun, to: str, role: str | None = None, node: str | None = None):
    """`role` node (or the one node matching `node`) moved under the node matching `to` (Body.find), world pose kept:
    moving part nested under another (GM6 Lynx handle under its bolt => both channels' travel stacks)."""
    from malib.gltf import decompose
    if node is not None:
        found = gun.body.find(node)
        if len(found) != 1:
            raise ValueError(f'{gun.id}: /{node}/ matched {[gun.body.names[i] for i in found]}, need one')
        slot = found[0]
    else:
        slot = gun.slot(role)
    hits = gun.body.find(to)
    if len(hits) != 1:
        raise ValueError(f'{gun.id}: /{to}/ matched {[gun.body.names[i] for i in hits]}, need one')
    doc = gun.body.doc
    t, r, sc = decompose(np.linalg.inv(gun.to_root(hits[0])) @ gun.to_root(slot))
    old = gun.parent(slot)
    doc['nodes'][old]['children'].remove(slot)
    doc['nodes'][hits[0]].setdefault('children', []).append(slot)
    node = doc['nodes'][slot]
    node.pop('matrix', None)
    node.update(translation=t.tolist(), rotation=r.tolist(), scale=sc.tolist())
    gun.body.rescan()
    return f'{role or gun.body.names[slot]} {gun.body.names[old]} -> {gun.body.names[hits[0]]}'


def op_piece(gun: Gun, name: str, box, proud=None, under=None, nodes=None, islands=False, pivot=None):
    """Triangles wholly inside `box` (root mm) split off to new node `name` beside their mesh node (same transform):
    welded part (lever fused into the receiver: Beryl). `box` list of boxes => every vertex in one of them (L-shaped
    PKM carry handle). `proud` mm: only triangles reaching |x| >= proud (part raised off a side face; its walls come
    along, the face under it stays). `under` role: node parented there, world pose kept (GB SCAR handle knob welded
    into the receiver => rides the `bolt`). `nodes`: only those meshes; `islands`: welded islands whose vertex centroid
    is inside, whole (MG3 cover shell + feed arm). `pivot` mm: `name` = empty root-frame node there, split meshes
    (`name mesh`) under it, world kept (def `jiggle` swings about it); `name` existing at `pivot` => joined."""
    body, sc = gun.body, gun.body.scene
    boxes = [np.asarray(b, float) for b in (box if np.ndim(box) == 3 else [box])]
    lo, hi = boxes[0]
    only = set(body.find(nodes)) if nodes else None
    made = []
    label_of = f'{name} mesh' if pivot is not None else name
    if only == set():
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    found = 0
    for slot in list(sc.subtree(body.root)):
        node = body.doc['nodes'][slot]
        if 'mesh' not in node or (only is not None and slot not in only):
            continue
        mesh = body.doc['meshes'][node['mesh']]
        split = []
        target = sc.parents[slot] if under is None else gun.slot(under)
        local = np.linalg.inv(sc.world[target]) @ sc.world[slot]
        _, rot, scale = decompose(local)
        # skinned, or local not positive-scale TRS (mirror, shear): vertices baked into `target` frame
        bake = 'skin' in node or (under is not None and not np.allclose(
            quaternion_matrix(rot) * scale, local[:3, :3], atol=1e-6 * np.abs(local[:3, :3]).max()))
        for prim in mesh['primitives']:
            tri = sc.triangles(prim).reshape(-1, 3)
            p = sc.positions(slot, prim) * gun.mm
            if islands:
                inside = island_mask(tri, p, lo, hi)
            else:
                held = np.zeros(tri.shape, bool)
                for b_lo, b_hi in boxes:
                    held |= np.all((p[tri] >= b_lo) & (p[tri] <= b_hi), axis=2)
                inside = held.all(1)
            if proud is not None:
                inside &= np.abs(p[tri][:, :, 0]).max(1) >= proud
            if not inside.any():
                continue
            if sum(1 for n in body.doc['nodes'] if n.get('mesh') == node['mesh']) > 1:
                raise ValueError(f'{gun.id}: mesh {node["mesh"]} shared; split would hit its other users')
            piece_prim, faces = {**prim}, tri[inside]
            if bake:
                frame = np.linalg.inv(sc.world[target]) @ sc.vertex_matrices(slot, prim)
                if np.linalg.det(frame[0, :3, :3]) < 0:  # mirror baked => winding flips
                    faces = faces[:, ::-1]
                attrs = {k: v for k, v in prim['attributes'].items() if not k.startswith(('JOINTS_', 'WEIGHTS_', 'TANGENT'))}
                baked = np.einsum('vij,vj->vi', frame[:, :3, :3], sc.floats(prim['attributes']['POSITION'])) + frame[:, :3, 3]
                attrs['POSITION'] = body.floats(baked, 'VEC3')
                body.doc['accessors'][-1].update(min=baked.min(0).tolist(), max=baked.max(0).tolist())
                if 'NORMAL' in attrs:
                    n = np.einsum('vji,vj->vi', np.linalg.inv(frame[:, :3, :3]), sc.floats(prim['attributes']['NORMAL']))
                    attrs['NORMAL'] = body.floats(n / np.linalg.norm(n, axis=1, keepdims=True).clip(1e-12), 'VEC3')
                piece_prim['attributes'] = attrs
            piece_prim['indices'] = body.indices(faces)
            split.append(piece_prim)
            prim['indices'] = body.indices(tri[~inside]) if (~inside).any() else None
            found += int(inside.sum())
        if split:
            mesh['primitives'] = [q for q in mesh['primitives'] if q['indices'] is not None]  # emptied => gltfpack drops
            if not mesh['primitives']:
                del node['mesh']
            # several source mesh nodes => `name N` (norm_name strips it; raw glTF names must stay unique)
            taken = sum(1 for n in body.doc['nodes'] if re.fullmatch(re.escape(label_of) + r'( \d+)?', n.get('name') or ''))
            label = label_of if not taken else f'{label_of} {taken + 1}'
            body.doc['meshes'].append({'name': label, 'primitives': split})
            body.doc['nodes'].append({'name': label, 'mesh': len(body.doc['meshes']) - 1, **({} if bake else
                                      {k: node[k] for k in ('matrix', 'translation', 'rotation', 'scale') if k in node})})
            new = len(body.doc['nodes']) - 1
            parent = target
            if under is not None and not bake:
                t, rot, scale = decompose(np.linalg.inv(sc.world[parent]) @ sc.world[slot])
                node_new = body.doc['nodes'][new]
                for k in ('matrix', 'translation', 'rotation', 'scale'):
                    node_new.pop(k, None)
                node_new.update(translation=t.tolist(), rotation=rot.tolist(), scale=scale.tolist())
            body.doc['nodes'][parent].setdefault('children', []).append(new)
            body.rescan()
            made.append(new)
    if not found:
        raise ValueError(f'{gun.id}: no triangles inside {box}' + (f' reaching {proud} mm' if proud else ''))
    if pivot is not None:
        frame = next((i for i, n in enumerate(body.doc['nodes']) if n.get('name') == name), None)
        if frame is None:
            at = np.asarray(pivot, float) / gun.mm
            body.doc['nodes'].append({'name': name, 'translation': at.tolist(), 'children': []})
            frame = len(body.doc['nodes']) - 1
            body.doc['nodes'][body.root].setdefault('children', []).append(frame)
            body.rescan()
        elif np.abs(gun.at(frame) - np.asarray(pivot, float)).max() > 1e-3:
            raise ValueError(f'{gun.id}: node {name} exists at {np.round(gun.at(frame), 3).tolist()}, not {pivot}')
        sc = body.scene
        for s in made:
            t, rot, scale = decompose(np.linalg.inv(sc.world[frame]) @ sc.world[s])
            for n in body.doc['nodes']:
                if s in n.get('children', []):
                    n['children'].remove(s)
            node_new = body.doc['nodes'][s]
            for k in ('matrix', 'translation', 'rotation', 'scale'):
                node_new.pop(k, None)
            node_new.update(translation=t.tolist(), rotation=rot.tolist(), scale=scale.tolist())
            body.doc['nodes'][frame]['children'].append(s)
        body.rescan()
    return f'{found} triangles -> {name}' + (f' pivoted at {np.round(pivot, 2).tolist()}' if pivot is not None else '')


def island_mask(tri: np.ndarray, p: np.ndarray, lo, hi) -> np.ndarray:
    """Triangles of welded islands whose vertex centroid lies in [lo, hi]."""
    from malib.sketchfab_attachments import components
    mask = np.zeros(len(tri), bool)
    for faces in components(tri, p):
        c = p[np.unique(tri[faces])].mean(0)
        if np.all((c >= lo) & (c <= hi)):
            mask[faces] = True
    return mask


def op_held_round(gun: Gun):
    """`ma_held_round` (role held_round) at the `load_socket` frame, same parent: mesh nodes = the first `roundNodes`
    node's meshes at their seated root pose (round channel => the seated round carried from the hand)."""
    body = gun.body
    if any(body.role(n) == 'held_round' for n in body.doc['nodes']):
        raise ValueError(f'{gun.id}: held_round exists')
    first = min(gun.definition['roundNodes'].items(), key=lambda kv: kv[1])[0]
    seat = body.one(f'raw:^{re.escape(first)}$')
    socket = gun.slot('load_socket')
    body.trs(socket)
    held = {k: v for k, v in body.doc['nodes'][socket].items() if k in ('translation', 'rotation', 'scale')}
    held.update(name='ma_held_round', extras={'mineassaultRole': 'held_round'}, children=[])
    body.doc['nodes'].append(held)
    slot = len(body.doc['nodes']) - 1
    body.doc['nodes'][gun.parent(socket)]['children'].append(slot)
    body.rescan()
    frame = np.linalg.inv(gun.to_root(slot))
    for k, mesh in enumerate(s for s in body.scene.subtree(seat) if 'mesh' in body.doc['nodes'][s]):
        body.doc['nodes'].append({'name': f'ma_held_round_mesh{k}', 'mesh': body.doc['nodes'][mesh]['mesh'],
                                  'matrix': (frame @ gun.to_root(mesh)).T.reshape(-1).tolist()})
        held['children'].append(len(body.doc['nodes']) - 1)
    body.rescan()
    return f'held_round at load_socket {np.round(gun.at(slot), 2).tolist()}: {len(held["children"])} meshes of {first}'


def op_round_ring(gun: Gun, n: int, ccw: bool = True):
    """Indexed drum: round k at (k + 1) * 360 / n about the cylinder +Z from the bore chamber (`ccw`: firing turns it
    counter-clockwise seen from the rear); cylinder `mineassaultIndex`; `load_socket` turned to the next load chamber
    (one step). One `roundNodes` node (bore chamber) => under `cylinder` (world kept) + `n - 1` copies; `n` nodes (each
    chamber modelled) => counts by angle, bore = nearest the muzzle axis. Def `roundNodes` = those, count k."""
    from malib.gltf import compose
    body = gun.body
    cylinder = gun.slot('cylinder')
    step = 360 / n * (1 if ccw else -1)
    turn = lambda deg: compose(np.zeros(3), np.r_[0, 0, np.sin(np.radians(deg) / 2), np.cos(np.radians(deg) / 2)],
                               np.ones(3))
    drum = gun.to_root(cylinder)
    nodes = gun.definition['roundNodes']
    if len(nodes) == n:
        slots = {name: body.one(f'raw:^{re.escape(name)}$') for name in nodes}
        if any(s not in body.scene.subtree(cylinder) for s in slots.values()):
            raise ValueError(f'{gun.id}: roundNodes not all under the cylinder')
        local = {name: (np.linalg.inv(drum) @ np.r_[(lambda q: (q.min(0) + q.max(0)) / 2)(
            gun.points(list(body.scene.subtree(s)))) / gun.mm, 1])[:2] for name, s in slots.items()}
        bore = (np.linalg.inv(drum) @ np.r_[gun.at(gun.slot('muzzle')) / gun.mm, 1])[:2]
        first = min(local, key=lambda k: np.linalg.norm(local[k] - bore))
        angle = lambda k: np.degrees(np.arctan2(*local[k][::-1]) - np.arctan2(*local[first][::-1]))
        names = {name: int(round(angle(name) / step - 1)) % n for name in nodes}
        if sorted(names.values()) != list(range(n)):
            raise ValueError(f'{gun.id}: chambers not {n} evenly spaced: {names}')
    elif len(nodes) == 1:
        first = next(iter(nodes))
        seat = body.one(f'raw:^{re.escape(first)}$')
        op_reparent(gun, f'raw:^{re.escape(body.doc["nodes"][cylinder]["name"])}$', node=f'raw:^{re.escape(first)}$')
        node = body.doc['nodes'][seat]
        local = compose(np.asarray(node['translation']), np.asarray(node['rotation']), np.asarray(node['scale']))
        names = {first: n - 1}
        for k in range(n - 1):
            t, r, sc = decompose(turn((k + 1) * step) @ local)
            name = f'{first} {k + 1}'
            body.doc['nodes'].append({'name': name, 'translation': t.tolist(), 'rotation': r.tolist(),
                                      'scale': sc.tolist(), 'children': []})
            copy = len(body.doc['nodes']) - 1
            body.doc['nodes'][cylinder]['children'].append(copy)
            for c in node.get('children', []):
                taken = {m.get('name') for m in body.doc['nodes']}
                child = next(f'{body.doc["nodes"][c]["name"]} {suffix}' for suffix in (k + 1, f'ring {k + 1}')
                             if f'{body.doc["nodes"][c]["name"]} {suffix}' not in taken)
                body.doc['nodes'].append({**{key: v for key, v in body.doc['nodes'][c].items() if key != 'children'},
                                          'name': child})
                body.doc['nodes'][copy]['children'].append(len(body.doc['nodes']) - 1)
            names[name] = k
    else:
        raise ValueError(f'{gun.id}: {len(nodes)} roundNodes, need 1 or {n}')
    body.doc['nodes'][cylinder].setdefault('extras', {})['mineassaultIndex'] = -step
    body.rescan()
    socket = gun.slot('load_socket')
    gun.place(socket, (drum @ turn(step) @ np.linalg.inv(drum) @ np.r_[gun.at(socket) / gun.mm, 1])[:3] * gun.mm)
    gun.definition['roundNodes'] = dict(sorted(names.items(), key=lambda kv: kv[1]))
    return (f'{first} x {n}, index {-step} deg; load_socket -> {np.round(gun.at(socket), 2).tolist()}; '
            f'roundNodes {gun.definition["roundNodes"]}')


def op_move(gun: Gun, nodes, by):
    """Nodes matching `nodes` (Body.find) translated `by` mm (root frame), subtrees with them."""
    slots = gun.body.find(nodes)
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    for slot in slots:
        gun.place(slot, gun.at(slot) + np.asarray(by, float))
    return f'{len(slots)} nodes {[gun.body.names[s] for s in slots]} moved {by} mm'


RIGID = ('mbus3', 'kac_micro')  # grafted stock irons: placed, never deformed


def _accessor(gun: Gun, index: int) -> tuple[np.ndarray, int]:
    doc, a = gun.body.doc, gun.body.doc['accessors'][index]
    view = doc['bufferViews'][a['bufferView']]
    width = {'VEC3': 3, 'VEC4': 4}[a['type']]
    if a['componentType'] != 5126 or view.get('byteStride', 4 * width) != 4 * width or a.get('sparse'):
        raise ValueError(f'{gun.id}: accessor {index} not tight float {a["type"]}')
    at = view.get('byteOffset', 0) + a.get('byteOffset', 0)
    return np.frombuffer(bytes(gun.body.binary[at:at + a['count'] * width * 4]), '<f4').reshape(-1, width).astype(
        np.float64), at


def op_rescale(gun: Gun, factor: float):
    """Whole gun `factor` x its size: def display scales (metresPerUnit = thirdPerson scale), thirdPerson re-seated on
    `grip_right`; model units untouched (MP7: prepared stock collapsed, sized as extended => 415 / 638)."""
    from grenades import third_person
    display = gun.definition['display']
    hand = display['thirdPerson']['scale'][0] * factor
    display['thirdPerson'] = third_person(gun.at(gun.slot('grip_right')) / gun.mm, hand)
    for key in ('ground', 'frame'):
        display[key]['scale'] = [v * factor for v in display[key]['scale']]
    gun.mm *= factor
    gun.body.metres *= factor
    return f'x {factor}: metres / unit {gun.body.metres:.6g}'


def op_scale(gun: Gun, factor, axis: str = 'x'):
    """Model stretched along `axis` by `factor` about the bore (muzzle line), root frame: vertex data (positions,
    normals, tangents), node origins, translation keys; RIGID grafts only re-placed; display.thirdPerson re-seated on the
    moved grip. Galil 1 / 1.38, Type 81 1 / 1.67 (barrel section w / h)."""
    from grenades import third_person
    body, doc = gun.body, gun.body.doc
    k = 'xyz'.index(axis)
    bore = gun.at(gun.slot('muzzle')) / gun.mm
    A = np.eye(4)
    A[k, k] = factor
    A[k, 3] = bore[k] * (1 - factor)
    old_grip = gun.at(gun.slot('grip_right')) / gun.mm
    world = {sl: gun.to_root(sl) for sl in body.scene.subtree(body.root)}
    order = [sl for sl in body.scene.subtree(body.root) if sl != body.root]
    new = {body.root: world[body.root]}
    for sl in order:  # parents first (subtree is pre-order)
        w = world[sl].copy()
        w[:3, 3] = (A @ np.r_[w[:3, 3], 1])[:3]
        new[sl] = w
        local = np.linalg.inv(new[gun.parent(sl)]) @ w
        node = doc['nodes'][sl]
        if 'matrix' in node:
            node['matrix'] = local.T.reshape(-1).tolist()
        else:
            node['translation'] = local[:3, 3].tolist()
    rigid = {sl for sl in order if any(body.names[sl].startswith(r) or body.names[a].startswith(r)
                                       for r in RIGID for a in [sl, *self_and_ancestors(gun, sl)])}
    done: dict[int, np.ndarray] = {}
    for sl in order:
        node = doc['nodes'][sl]
        if 'mesh' not in node or sl in rigid:
            continue
        T = np.linalg.inv(new[sl]) @ A @ world[sl]  # node local -> new node local
        mesh = doc['meshes'][node['mesh']]
        accessors = [acc for prim in mesh['primitives'] for name, acc in prim['attributes'].items()
                     if name in ('POSITION', 'NORMAL', 'TANGENT')]
        if any(acc in done and not np.allclose(done[acc], T) for acc in accessors):
            raise ValueError(f'{gun.id}: mesh {node["mesh"]} shared under different transforms')
        linear, normal = T[:3, :3], np.linalg.inv(T[:3, :3]).T
        for prim in mesh['primitives']:
            for name, acc in prim['attributes'].items():
                if name not in ('POSITION', 'NORMAL', 'TANGENT') or acc in done:
                    continue
                values, at = _accessor(gun, acc)
                if name == 'POSITION':
                    values = values @ linear.T + T[:3, 3]
                    doc['accessors'][acc].update(min=values.min(0).tolist(), max=values.max(0).tolist())
                else:
                    xyz = values[:, :3] @ (normal if name == 'NORMAL' else linear).T
                    values[:, :3] = xyz / np.maximum(np.linalg.norm(xyz, axis=1, keepdims=True), 1e-12)
                body.binary[at:at + values.size * 4] = values.astype('<f4').tobytes()
                done[acc] = T
    for animation in doc.get('animations', []):
        for channel in animation['channels']:
            sl = channel['target']['node']
            if channel['target']['path'] != 'translation' or sl == body.root:
                continue
            acc = animation['samplers'][channel['sampler']]['output']
            values, at = _accessor(gun, acc)
            parent = gun.parent(sl)
            M = np.linalg.inv(new[parent]) @ A @ world[parent]
            values = values @ M[:3, :3].T + M[:3, 3]
            body.binary[at:at + values.size * 4] = values.astype('<f4').tobytes()
            doc['accessors'][acc].update(min=values.min(0).tolist(), max=values.max(0).tolist())
    body.rescan()
    third = gun.definition['display']['thirdPerson']
    hand = third['scale'][0]
    before, after = third_person(old_grip, hand), third_person(gun.at(gun.slot('grip_right')) / gun.mm, hand)
    third['translate'] = [round(t + a - b, 5) for t, a, b in zip(third['translate'], after['translate'],
                                                                 before['translate'])]
    return f'{axis} x {factor:.4f} about the bore; {len(done)} accessors, rigid {sorted(body.names[s] for s in rigid)}'


def self_and_ancestors(gun: Gun, slot: int) -> list[int]:
    out = []
    while slot != gun.body.root and slot in gun.body.scene.parents and gun.body.scene.parents[slot] >= 0:
        slot = gun.body.scene.parents[slot]
        out.append(slot)
    return out


def op_mag_scale(gun: Gun, factor, mag: str, axis: str = 'x'):
    """Magazine `mag` (id) model stretched along `axis` by `factor` about its `mount` (feed lips): clearance in a well
    modelled flush round it (SIG 550: coplanar walls fight, rock-in cuts through)."""
    from malib.glbedit import Glb
    ns, path = mag.split(':', 1)
    found = sorted(PACKS.glob(f'*/mineassault/{ns}/magazines/{path}.json'))
    if len(found) != 1:
        raise ValueError(f'magazine {mag}: {len(found)} defs')
    definition = json.loads(found[0].read_text())
    pack = next(p for p in found[0].parents if p.parent == PACKS)
    file = pack / 'assets' / definition['model'].replace(':', '/', 1)
    glb = Glb(pending(gun, file))
    from malib.gltf import Gltf
    model = Gltf(file)
    world = model.world()
    mount = next(i for i, n in enumerate(glb.nodes) if (n.get('extras') or {}).get('mineassaultRole') == 'mount')
    k = 'xyz'.index(axis)
    A = np.eye(4)
    A[k, k] = factor
    A = world[mount] @ A @ np.linalg.inv(world[mount])  # about the mount, in its axes
    done = set()
    for slot, node in enumerate(glb.nodes):
        if 'mesh' not in node:
            continue
        T = np.linalg.inv(world[slot]) @ A @ world[slot]
        for prim in glb.doc['meshes'][node['mesh']]['primitives']:
            for name in ('POSITION', 'NORMAL'):
                acc = prim['attributes'].get(name)
                if acc is None or acc in done:
                    continue
                a = glb.doc['accessors'][acc]
                view = glb.doc['bufferViews'][a['bufferView']]
                at = view.get('byteOffset', 0) + a.get('byteOffset', 0)
                values = np.frombuffer(bytes(glb.binary[at:at + a['count'] * 12]), '<f4').reshape(-1, 3).astype(float)
                if name == 'POSITION':
                    values = values @ T[:3, :3].T + T[:3, 3]
                    a.update(min=values.min(0).tolist(), max=values.max(0).tolist())
                else:
                    values = values @ np.linalg.inv(T[:3, :3])
                    values /= np.maximum(np.linalg.norm(values, axis=1, keepdims=True), 1e-12)
                glb.binary[at:at + values.size * 4] = values.astype('<f4').tobytes()
                done.add(acc)
    gun.extra[file] = glb.encode()
    return f'{mag} {axis} x {factor} about its mount ({len(done)} accessors); {file.name}'


def pending(gun: Gun, file: Path) -> Path:
    """`file` as an earlier op of this run left it (`gun.extra`), else on disk: chained box edits see each other."""
    if file not in gun.extra:
        return file
    out = BACKUP.parent / 'gun-edit-pending' / file.name
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(gun.extra[file])
    return out


def magazine_file(mag: str) -> tuple[dict, Path]:
    ns, path = mag.split(':', 1)
    found = sorted(PACKS.glob(f'*/mineassault/{ns}/magazines/{path}.json'))
    if len(found) != 1:
        raise ValueError(f'magazine {mag}: {len(found)} defs')
    definition = json.loads(found[0].read_text())
    pack = next(p for p in found[0].parents if p.parent == PACKS)
    return definition, pack / 'assets' / definition['model'].replace(':', '/', 1)


def box_top(tris: np.ndarray, cell: float) -> tuple[np.ndarray, np.ndarray]:
    """Highest surface y per (z, x) cell of triangles (T, 3, 3) mm; nan = no surface. -> (grid, lo xyz)."""
    lo = tris.reshape(-1, 3).min(0)
    hi = tris.reshape(-1, 3).max(0)
    grid = np.full((int((hi[2] - lo[2]) / cell) + 1, int((hi[0] - lo[0]) / cell) + 1), -np.inf)
    for a, b, c in tris:
        n = max(2, int(max(np.linalg.norm(b - a), np.linalg.norm(c - a)) / (cell / 2)) + 1)
        u, w = np.meshgrid(np.linspace(0, 1, n), np.linspace(0, 1, n))
        m = u + w <= 1
        q = a + np.outer(u[m], b - a) + np.outer(w[m], c - a)
        np.maximum.at(grid, (((q[:, 2] - lo[2]) / cell).astype(int), ((q[:, 0] - lo[0]) / cell).astype(int)), q[:, 1])
    grid[np.isneginf(grid)] = np.nan
    return grid, lo


def lid_holes(grid: np.ndarray, cell: float, depth: float = 15, reach: float = 30) -> list[np.ndarray]:
    """Interior troughs of a top height map: cells >= `depth` below the median top and below the highest surface within
    `reach` along x (belt run) on both sides, 4-connected, not touching the footprint edge. -> [(n, 2) cell (z, x)]."""
    r = int(reach / cell)
    nz, nx = grid.shape
    filled = np.where(np.isnan(grid), -np.inf, grid)
    left = np.full_like(filled, -np.inf)
    right = np.full_like(filled, -np.inf)
    for k in range(1, r + 1):
        left[:, k:] = np.maximum(left[:, k:], filled[:, :-k])
        right[:, :-k] = np.maximum(right[:, :-k], filled[:, k:])
    low = ~np.isnan(grid) & (filled <= np.minimum(np.minimum(left, right), np.nanmedian(grid)) - depth)
    seen = np.zeros_like(low)
    holes = []
    for start in zip(*np.nonzero(low)):
        if seen[start]:
            continue
        stack, cells, edge = [start], [], False
        seen[start] = True
        while stack:
            z, x = stack.pop()
            cells.append((z, x))
            for dz, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                v, u = z + dz, x + dx
                if not (0 <= v < nz and 0 <= u < nx) or np.isnan(grid[v, u]):
                    edge = True
                elif low[v, u] and not seen[v, u]:
                    seen[v, u] = True
                    stack.append((v, u))
        if not edge:
            holes.append(np.array(cells))
    return holes


def op_belt_mouth(gun: Gun, mag: str, at=None, into=None):
    """Box `mag` (id) `belt_mouth` frame as seated in `gun`: lid opening, origin over it; along the feed's +Z the
    link's cartridge span centred on the box (feed belt line: PKM / M60 tips 6-7 mm through the box front), height =
    highest top within 30 mm on the feed side (lip / wall the belt clears), axes = gun's (-Y into the box).
    `at` (mm) overrides the opening search (`lid_holes`, >= 8 mm across, nearest the feed along x); `into` (gun axes,
    side port, e.g. drum) = -Y, Z kept nearest the gun's."""
    from malib.glbedit import Glb
    from malib.sketchfab import Body
    definition, file = magazine_file(mag)
    metres = metres_per_unit(definition)
    body = Body(pending(gun, file), metres)
    mount = next(i for i, n in enumerate(body.doc['nodes']) if body.role(n) == 'mount')
    to_root = np.linalg.inv(body.scene.world[body.root]) @ body.scene.world[mount]
    seat = gun.to_root(gun.slot('mag_socket')) @ np.diag([metres / gun.body.metres] * 3 + [1]) @ np.linalg.inv(to_root)
    feed = gun.at(gun.slot('belt_feed'))
    if at is None:
        cell = 2.0
        tris = body.triangles().tris.reshape(-1, 3)
        tris = ((np.c_[tris, np.ones(len(tris))] @ seat.T)[:, :3] * gun.mm).reshape(-1, 3, 3)
        grid, lo = box_top(tris, cell)
        holes = [h for h in lid_holes(grid, cell) if np.ptp(h[:, 0]) * cell >= 8 and np.ptp(h[:, 1]) * cell >= 8]
        if not holes:
            raise ValueError(f'{mag} in {gun.id}: no lid opening (pass at)')
        hole = min(holes, key=lambda h: abs(lo[0] + (h[:, 1].mean() + .5) * cell - feed[0]))
        z = int(np.clip(round((feed[2] - lo[2]) / cell), hole[:, 0].min(), hole[:, 0].max()))
        row = hole[hole[:, 0] == z, 1]
        side = 1 if feed[0] > lo[0] + (row.mean() + .5) * cell else -1
        edge = row.max() + 1 if side > 0 else row.min() - 1
        rim = grid[z, edge:edge + side * int(30 / cell):side]
        x = lo[0] + ((row.min() + row.max()) / 2 + .5) * cell
        at = np.array([x, float(np.nanmax(rim)), lo[2] + (z + .5) * cell])
        ns, rel = definition['belt']['link'].split(':', 1)
        span = Body(next(PACKS.glob(f'*/assets/{ns}/{rel}')), 1.0).triangles().tris.reshape(-1, 3)[:, 2] * 1000
        axis = gun.to_root(gun.slot('belt_feed'))[:3, 2]
        axis /= np.linalg.norm(axis)
        box = tris.reshape(-1, 3) @ axis
        at = (at + ((box.min() + box.max()) / 2 - at @ axis - (span.min() + span.max()) / 2) * axis).tolist()
    world = np.eye(4)
    world[:3, 3] = np.asarray(at, float) / gun.mm
    if into is not None:
        y = -np.asarray(into, float) / np.linalg.norm(into)
        z = np.array([0.0, 0, 1]) - y[2] * y
        z /= np.linalg.norm(z)
        world[:3, :3] = np.column_stack((np.cross(y, z), y, z))
    local = np.linalg.inv(seat) @ world
    local[:3, :3] /= np.linalg.norm(local[:3, :3], axis=0)
    glb = Glb(pending(gun, file))
    slot = next((i for i, n in enumerate(glb.nodes) if (n.get('extras') or {}).get('mineassaultRole') == 'belt_mouth'),
                None)
    if slot is None:
        slot = glb.add_node('ma belt mouth', body.root, extras={'mineassaultRole': 'belt_mouth'})
    glb.set_local(slot, local)
    gun.extra[file] = glb.encode()
    return (f'{mag} belt_mouth at {np.round(at, 1).tolist()} mm' + (f' into {into}' if into is not None else '')
            + f' (feed {np.round(feed, 1).tolist()}); {file.name}')


def op_box_lid(gun: Gun, mag: str, box, hinge, axis, deg: float, faces: bool = False):
    """Box `mag` (id) lid welded into its mesh: islands whose vertex centroid lies in `box` (box model mm) split to
    node `ma lid`, turned `deg` about box-model `axis` through `hinge` (mm): drawn open (RPD drum: source's in-use
    drum has it open, belt out through it). `faces`: triangles by centroid instead (lid fused to the box: M60); up
    faces on the box floor plane kept (rim under the lid)."""
    from malib.sketchfab import Body
    from malib.sketchfab_attachments import components
    definition, file = magazine_file(mag)
    body = Body(pending(gun, file), metres_per_unit(definition))
    sc, mm = body.scene, body.metres * 1000
    lo, hi = (np.asarray(v, float) for v in box)
    found, lid = 0, None
    for slot in list(sc.subtree(body.root)):
        node = body.doc['nodes'][slot]
        if 'mesh' not in node:
            continue
        mesh = body.doc['meshes'][node['mesh']]
        split = []
        for prim in mesh['primitives']:
            tri = sc.triangles(prim).reshape(-1, 3)
            pos = sc.positions(slot, prim)
            inside = np.zeros(len(tri), bool)
            if faces:
                q = pos[tri] * mm
                c = q.mean(1)
                n = np.cross(q[:, 1] - q[:, 0], q[:, 2] - q[:, 0])
                rim = (n[:, 1] > 0.9 * np.linalg.norm(n, axis=1)) & (np.abs(c[:, 1] - lo[1]) < 0.5)
                inside = np.all((c >= lo) & (c <= hi), axis=1) & ~rim
            else:
                for island in components(tri, pos * 1000):  # lid seam within 1e-5 of the body at mm scale
                    c = pos[np.unique(tri[island])].mean(0) * mm
                    inside[island] = np.all((c >= lo) & (c <= hi))
            if not inside.any():
                continue
            split.append({**prim, 'indices': body.indices(tri[inside])})
            prim['indices'] = body.indices(tri[~inside])
            found += int(inside.sum())
        if split:
            if lid is not None:
                raise ValueError(f'{mag}: lid islands in several mesh nodes')
            body.doc['meshes'].append({'name': 'ma lid', 'primitives': split})
            parent = sc.parents[slot]
            a = np.asarray(axis, float) / np.linalg.norm(axis)
            turn = np.eye(4)
            k, th = np.array([[0, -a[2], a[1]], [a[2], 0, -a[0]], [-a[1], a[0], 0]]), np.radians(deg)
            turn[:3, :3] = np.eye(3) + np.sin(th) * k + (1 - np.cos(th)) * k @ k
            h = np.asarray(hinge, float) / mm
            turn[:3, 3] = h - turn[:3, :3] @ h
            t, r, scale = decompose(np.linalg.inv(sc.world[parent]) @ sc.world[body.root] @ turn
                                    @ np.linalg.inv(sc.world[body.root]) @ sc.world[slot])
            body.doc['nodes'].append({'name': 'ma lid', 'mesh': len(body.doc['meshes']) - 1,
                                      'translation': t.tolist(), 'rotation': r.tolist(), 'scale': scale.tolist()})
            lid = len(body.doc['nodes']) - 1
            body.doc['nodes'][parent].setdefault('children', []).append(lid)
            body.rescan()
    if not found:
        raise ValueError(f'{mag}: no islands centred in {box}')
    gun.extra[file] = body.encode()
    return f'{mag} lid: {found} triangles -> ma lid, {deg} deg about {list(axis)} at {list(hinge)} mm; {file.name}'


def op_extras(gun: Gun, role: str, key: str, value):
    """Role node extras `key` = `value` (null => removed); e.g. sight_front `frontSight` (irons.FRONT_KINDS)."""
    extras = gun.body.doc['nodes'][gun.slot(role)].setdefault('extras', {})
    if value is None:
        extras.pop(key, None)
    else:
        extras[key] = value
    return f'{role} extras {key} = {json.dumps(value)}'


def op_well(gun: Gun, rock: bool, depth=None):
    """mag_socket `mineassaultWellDepth` (measured unless `depth` mm), `mineassaultMagBase` (first accepted
    magazine) + `rock` => `mineassaultWellHinge` at its front lug (AK rock-in), else removed (straight slide); metres,
    socket axes."""
    from malib import magwell
    m = magwell.measure(gun.glb, gun.definition, PACKS)
    d = m['depth'] if depth is None else float(depth)
    if not d > 0:
        raise ValueError(f'{gun.id}: no walled well measured round {m["mag"]}')
    extras = gun.body.doc['nodes'][gun.slot('mag_socket')].setdefault('extras', {})
    extras['mineassaultWellDepth'] = round(d / 1000, 4)
    extras['mineassaultMagBase'] = [round(v / 1000, 4) for v in m['base']]
    extras.pop('mineassaultMagLength', None)
    if rock:
        extras['mineassaultWellHinge'] = [round(v / 1000, 4) for v in m['hinge']]
    else:
        extras.pop('mineassaultWellHinge', None)
    return (f'well {d:.1f} mm (measured {m["depth"]:.1f} round {m["mag"]}, base {[round(v, 1) for v in m["base"]]})'
            + (f', hinge {[round(v, 1) for v in m["hinge"]]} mm' if rock else ', slide'))


def op_mag_base(gun: Gun):
    """mag_socket `mineassaultMagBase`: first accepted magazine's floor plate centre, socket axes, metres."""
    from malib import magwell
    from malib.rig import mag_base
    mag_id = gun.definition['feed']['magazine']['accepts'][0]
    base = [round(float(v) / 1000, 4) for v in mag_base(magwell.surface(magwell.magazine(mag_id, PACKS)))]
    extras = gun.body.doc['nodes'][gun.slot('mag_socket')].setdefault('extras', {})
    extras['mineassaultMagBase'] = base
    extras.pop('mineassaultMagLength', None)
    return f'mag base {[round(v * 1000, 1) for v in base]} mm ({mag_id})'


def op_release(gun: Gun, move=None, turn=None, axis=None):
    """mag_release `mineassaultPress` from root-frame `move` mm (button) and / or `turn` deg about root-frame `axis`
    (lever), written in the node's local units / axes."""
    slot = gun.slot('mag_release')
    rest = gun.to_root(slot)
    press = {}
    if move is not None:
        local = np.linalg.inv(rest[:3, :3]) @ (np.asarray(move, float) / gun.mm)
        press['move'] = [round(float(v), 6) for v in local]
    if turn is not None:
        a = np.linalg.inv(rest[:3, :3]) @ np.asarray(axis, float)
        press['turn'] = float(turn)
        press['axis'] = [round(float(v), 6) for v in a / np.linalg.norm(a)]
    if not press:
        raise ValueError(f'{gun.id}: release needs move or turn')
    gun.body.doc['nodes'][slot].setdefault('extras', {})['mineassaultPress'] = press
    return f'mag_release press {press}'


def op_stroke(gun: Gun, mm: float, why: str, floor: bool = True):
    """Charging handle (+ bolt) travel = `mm`, at least `stroke.floor` (round clears the feed; `floor: false` => receiver
    end stop wins, SKS carrier 73 mm free): `mineassaultTravel` =
    mm / family `charge` source stroke (`malib/stroke.py`); `why` = the evidence (port length off the depth map, ...)."""
    from malib import stroke
    source = stroke.source_stroke(gun.glb, gun.definition)
    if not source:
        raise ValueError(f'{gun.id}: family has no charge clip with a charging_handle channel')
    least = stroke.floor(gun.def_path, gun.definition) if floor else None
    if least is not None and mm < least:
        mm, why = round(least, 1), f'{why}; raised to round floor {stroke.FLOOR:.2f} x OAL'
    factor = round(float(mm) / source, 4)
    for role in ('charging_handle', 'bolt'):
        try:
            slot = gun.slot(role)
        except ValueError:
            continue
        gun.body.doc['nodes'][slot].setdefault('extras', {})['mineassaultTravel'] = factor
    return f'stroke {mm} mm = source {source:.1f} x {factor} ({why})'


def op_gate(gun: Gun, nodes, tube, latch: float = 8.0, clear: float = 1.0):
    """Tube port carrier / lifter `nodes` -> `ma_load_gate` (role load_gate) hinged on its rear top edge; `tube` = tube
    axis [x, y] mm (bore along z). `mineassaultLift` = least front-up turn (round enters from below), else front-down,
    0.25 deg steps <= 30, clearing the held round + `clear` mm over one round length behind the mouth (the rear never
    meets a round); `mineassaultMouth` = front edge centre. load_socket + held_round onto the axis, rim `latch` mm past
    the mouth; held_round `mineassaultRoundBase` / `Nose` = rim (wider end) / tip centres."""
    from malib import magwell
    body = gun.body
    s = body.scene
    slots = body.find(nodes)
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    tris = np.concatenate([s.positions(n, prim)[s.triangles(prim).reshape(-1, 3)] for top in slots
                           for n in s.subtree(top) if 'mesh' in s.nodes[n]
                           for prim in s.doc['meshes'][s.nodes[n]['mesh']]['primitives']]) * gun.mm
    pts = magwell.surface(tris, 1.0)
    rear = pts[pts[:, 2] >= pts[:, 2].max() - 10]
    hinge = np.array([(pts[:, 0].min() + pts[:, 0].max()) / 2, rear[:, 1].max(), pts[:, 2].max()])
    front = pts[pts[:, 2] <= pts[:, 2].min() + 3]
    mouth = np.array([hinge[0], (front[:, 1].min() + front[:, 1].max()) / 2, pts[:, 2].min()])
    held = gun.slot('held_round')
    meshes = [n for n in s.subtree(held) if 'mesh' in s.nodes[n]]
    local = np.linalg.inv(gun.to_root(held))
    rp = np.concatenate([(local @ np.c_[s.positions(n, prim), np.ones(len(s.positions(n, prim)))].T).T[:, :3]
                         for n in meshes for prim in s.doc['meshes'][s.nodes[n]['mesh']]['primitives']])
    radius = np.hypot(rp[:, 0], rp[:, 1])
    lo, hi = rp[:, 2].min(), rp[:, 2].max()
    ends = {z: radius[np.abs(rp[:, 2] - z) < 0.02 * (hi - lo)].max() for z in (lo, hi)}
    rim = hi if ends[hi] >= ends[lo] else lo
    tip = lo if rim == hi else hi
    scale = np.linalg.norm(gun.to_root(held)[:3, :3], axis=0)[0] * gun.mm
    r = radius.max() * scale + clear
    length = (hi - lo) * scale
    axis = np.array([tube[0], tube[1]], float)
    lift = None  # signed, +: front up (about root +X)
    for a in (np.radians(0.25 * k) * sign for sign in (1, -1) for k in range(1, 121)):
        rel = pts - hinge
        y = rel[:, 1] * np.cos(a) - rel[:, 2] * np.sin(a)
        z = rel[:, 1] * np.sin(a) + rel[:, 2] * np.cos(a)
        moved = np.c_[pts[:, 0], y + hinge[1], z + hinge[2]]
        span = (moved[:, 2] >= mouth[2]) & (moved[:, 2] <= mouth[2] + length)
        if not (np.hypot(moved[span, 0] - axis[0], moved[span, 1] - axis[1]) < r).any():
            lift = a
            break
    if lift is None:
        raise ValueError(f'{gun.id}: gate never clears a {r:.1f} mm round within 30 deg either way')
    if any(body.role(n) == 'load_gate' for n in body.doc['nodes']):
        raise ValueError(f'{gun.id}: role load_gate exists')
    frame = gun.to_root(held)[:3, :3]
    if not np.allclose(frame / np.linalg.norm(frame, axis=0), np.eye(3), atol=1e-4):
        raise ValueError(f'{gun.id}: held_round not root-aligned (rim along its +-Z assumed)')
    slot = gun.wrap(slots, 'ma_load_gate', 'load_gate', hinge)
    x = gun.to_root(slot)[:3, 0]
    extras = body.doc['nodes'][slot]['extras']
    extras['mineassaultLift'] = round(float(np.sign(x[0]) * lift), 5)  # wrap frame: root axes
    extras['mineassaultMouth'] = [round(float(v), 6) for v in
                                  (np.linalg.inv(gun.to_root(slot)) @ np.r_[mouth / gun.mm, 1])[:3]]
    seat = np.array([axis[0], axis[1], mouth[2] - latch - rim * scale])
    for role in ('load_socket', 'held_round'):
        gun.place(gun.slot(role), seat)
    held_extras = body.doc['nodes'][held].setdefault('extras', {})
    held_extras['mineassaultRoundBase'] = [0.0, 0.0, round(float(rim), 6)]
    held_extras['mineassaultRoundNose'] = [0.0, 0.0, round(float(tip), 6)]
    return (f'gate hinge {np.round(hinge, 1).tolist()}, mouth z {mouth[2]:.1f}, lift {np.degrees(lift):+.2f} deg '
            f'(round r {r - clear:.1f} mm); socket -> {np.round(seat, 1).tolist()}')


def op_pump_stop(gun: Gun, nodes, margin: float = 1.0):
    """Pump end stop: forend shell `nodes` (action bars inside the receiver left out) slid rearward (+Z) onto the first
    fixed surface behind it, per 1 mm (x, y) cell; cell with fixed surface inside the shell's z span = tube / barrel
    through the shell, skipped. `mineassaultStop` = distance - `margin` mm, metres, on `pump` + `bolt` (one stroke)."""
    from malib import magwell, stroke
    body = gun.body
    s = body.scene
    shell = {n for top in body.find(nodes) for n in s.subtree(top)}
    if not shell:
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    moving = set()
    for i, n in enumerate(body.doc['nodes']):
        if body.role(n) in (*stroke.MOVING, 'pump', 'load_gate', 'held_round'):
            moving |= set(s.subtree(i))

    def points(slots):
        return magwell.surface(np.concatenate([s.positions(n, prim)[s.triangles(prim).reshape(-1, 3)]
                                               for n in slots if 'mesh' in s.nodes[n]
                                               for prim in s.doc['meshes'][s.nodes[n]['mesh']]['primitives']])
                               * gun.mm, 0.5)

    def cells(p):
        return np.floor(p[:, 0]).astype(np.int64) * 1_000_000 + np.floor(p[:, 1]).astype(np.int64)

    w = points(shell)
    fixed = points(set(s.subtree(body.root)) - moving - shell)
    wk, fk = cells(w), cells(fixed)
    keys, inverse = np.unique(wk, return_inverse=True)
    lo = np.full(len(keys), np.inf)
    hi = np.full(len(keys), -np.inf)
    np.minimum.at(lo, inverse, w[:, 2])
    np.maximum.at(hi, inverse, w[:, 2])
    at = np.searchsorted(keys, fk)
    hit = (at < len(keys)) & (keys[np.minimum(at, len(keys) - 1)] == fk)
    at, z = at[hit], fixed[hit, 2]
    through = np.zeros(len(keys), bool)
    through[at[(z > lo[at] + 0.5) & (z < hi[at] - 0.5)]] = True
    gap = z - hi[at]
    keep = ~through[at] & (gap >= -0.5)
    if not keep.any():
        raise ValueError(f'{gun.id}: nothing fixed behind {nodes}')
    clear = float(gap[keep].min())
    mm = clear - margin
    if mm <= 0:
        raise ValueError(f'{gun.id}: {nodes} {clear:.1f} mm off the body (modelled back?)')
    for role in ('pump', 'bolt'):
        try:
            slot = gun.slot(role)
        except ValueError:
            continue
        body.doc['nodes'][slot].setdefault('extras', {})['mineassaultStop'] = round(mm / 1000, 5)
    return f'pump stop {mm:.1f} mm (forend {clear:.1f} mm off the body - {margin} mm)'


def op_chamber(gun: Gun, radius: float = 15.0):
    """`held_round` `mineassaultChamberRim` (its local units): chambered round's rim centre = closed bolt face on the bore
    (muzzle -> breech line): first `bolt` surface along it from the muzzle; ray missing the bolt (face beside the axis)
    => bolt's frontmost point within `radius` mm of the axis, on the axis. `breech` = bore line end, not the chamber."""
    from malib.stroke import first_hit
    body = gun.body
    s = body.scene
    muzzle, breech = (gun.to_root(gun.slot(r))[:3, 3] * gun.mm for r in ('muzzle', 'breech'))
    axis = (breech - muzzle) / np.linalg.norm(breech - muzzle)
    bolt = gun.slot('bolt')
    tris = np.concatenate([s.positions(n, prim)[s.triangles(prim).reshape(-1, 3)] for n in s.subtree(bolt)
                           if 'mesh' in s.nodes[n] for prim in s.doc['meshes'][s.nodes[n]['mesh']]['primitives']]) * gun.mm
    t = float(first_hit(tris, muzzle[None], axis)[0])
    how = 'bolt face on the bore'
    if not np.isfinite(t):
        pts = tris.reshape(-1, 3) - muzzle
        along = pts @ axis
        off = np.linalg.norm(pts - along[:, None] * axis, axis=1)
        if not (off <= radius).any():
            raise ValueError(f'{gun.id}: no bolt surface within {radius} mm of the bore')
        t, how = float(along[off <= radius].min()), f'bolt front within {radius} mm'
    rim = muzzle + t * axis
    held = gun.slot('held_round')
    local = np.linalg.inv(gun.to_root(held)) @ np.r_[rim / gun.mm, 1]
    body.doc['nodes'][held].setdefault('extras', {})['mineassaultChamberRim'] = [round(float(v), 6) for v in local[:3]]
    return f'chamber rim {np.round(rim, 1).tolist()} mm ({how}, {t:.1f} mm from the muzzle)'


OPS = {'frame': op_frame, 'part': op_part, 'selector': op_selector, 'irons': op_irons,
       'grip-trigger': op_grip_trigger, 'def': op_def, 'leaf': op_leaf, 'drop': op_drop, 'extras': op_extras, 'move': op_move, 'scale': op_scale, 'cut': op_cut, 'selector-data': op_selector_data, 'mag-scale': op_mag_scale, 'turn': op_turn, 'well': op_well, 'mag-base': op_mag_base, 'release': op_release, 'stroke': op_stroke, 'piece': op_piece, 'belt-mouth': op_belt_mouth, 'box-lid': op_box_lid, 'reparent': op_reparent, 'prune': op_prune, 'unlink': op_unlink, 'dedupe': op_dedupe, 'trs': op_trs,
       'held-round': op_held_round, 'rescale': op_rescale, 'round-ring': op_round_ring, 'copy': op_copy, 'gate': op_gate, 'pump-stop': op_pump_stop, 'chamber': op_chamber}


def apply(gun_id: str, ops: list[dict], write: bool, force: bool = False, journal: bool = True) -> list[str]:
    """[{op, ...args}] on one gun; checks before / after; new errors => nothing written unless `force`; journaled
    unless replayed."""
    gun = Gun(gun_id)
    before = gun.checks()
    log = [f'{gun.id} ({gun.pack.name})']
    for o in ops:
        args = {k: v for k, v in o.items() if k != 'op'}
        log.append(f'  {o["op"]}: ' + OPS[o['op']](gun, **args))
    if not write:
        return log + ['  dry run: nothing written']
    gun.write()
    after = gun.checks()
    new = [e for e in after[0] if e not in before[0]]
    log += [f'  check error: {e}' for e in after[0]] + [f'  check warning: {w}' for w in after[1] if w not in before[1]]
    fixed = [e for e in before[0] if e not in after[0]]
    log += [f'  fixed: {e}' for e in fixed]
    if new and not force:
        restore_last(gun)
        return log + [f'  REVERTED: {len(new)} new check error(s) (--force keeps)']
    if not journal:
        return log + ['  written (replay)']
    JOURNAL.mkdir(parents=True, exist_ok=True)
    with open(JOURNAL / f'{gun.pack.name}.jsonl', 'a') as out:
        for o in ops:
            out.write(json.dumps({'gun': gun.id, **o, 'time': datetime.now(timezone.utc).isoformat(timespec='seconds')})
                          + '\n')
    return log + ['  written; arm gate: gradlew test --tests *ArmGateTest -ParmGateUpdate=' + gun.id]


def restore_last(gun: Gun):
    latest = max(p for p in BACKUP.iterdir() if (p / gun.def_path.relative_to(PACKS)).exists())
    for path in (gun.glb, gun.def_path, *gun.extra):
        shutil.copy2(latest / path.relative_to(PACKS), path)


def replay(pack: str, guns: list[str], write: bool) -> list[str]:
    """Journal ops of `pack` (every gun, or `guns`) re-applied in order (after a rebuild of the pack)."""
    out = []
    entries = [json.loads(l) for l in (JOURNAL / f'{pack}.jsonl').read_text().splitlines() if l.strip()]
    for gun in dict.fromkeys(e['gun'] for e in entries):
        if guns and gun not in guns:
            continue
        ops = [{k: v for k, v in e.items() if k not in ('gun', 'time')} for e in entries if e['gun'] == gun]
        out += apply(gun, ops, write, force=True, journal=False)
    return out


def check_command(guns: list[str], quiet: bool) -> bool:
    clean = True
    for path in sorted(PACKS.glob('ma_defaults_*/mineassault/*/guns/*.json')):
        if guns and path.stem not in guns:
            continue
        definition = json.loads(path.read_text())
        if 'model' not in definition:
            continue
        pack = next(p for p in path.parents if p.parent == PACKS)
        glb = pack / 'assets' / definition['model'].replace(':', '/', 1)
        errors, warnings = assetcheck.iron_sight(glb, definition)
        rig_errors, rig_warnings = assetcheck.gun_rig(glb, definition)
        errors, warnings = errors + rig_errors, warnings + rig_warnings
        clean &= not errors
        if errors or (warnings and not quiet):
            print(f'{pack.name[len("ma_defaults_"):]}/{path.stem}: ' + '; '.join(
                [f'ERROR {e}' for e in errors] + ([] if quiet else [f'warn {w}' for w in warnings])))
    return clean
