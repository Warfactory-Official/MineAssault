"""Shipped default guns (content/packs/ma_defaults_*: glb + def = source; spec `guns` entries only seed new guns) edited
by named ops: all-or-nothing, backed up, journaled (specs/gun_edits/<pack>.jsonl), gun checks before / after.
Positions: root frame, mm (+Y up, -Z forward)."""
from __future__ import annotations

from datetime import datetime, timezone
import json
import os
from multiprocessing import Pool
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
        self.source = self.def_path.read_bytes()
        self.definition = json.loads(self.source)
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

    def def_bytes(self) -> bytes | None:
        """Def to write, in the file's own line endings; None: no value changed (file left as is)."""
        if json.dumps(self.definition) == json.dumps(json.loads(self.source)):
            return None
        text = json.dumps(self.definition, indent=2, ensure_ascii=False) + '\n'
        return (text.replace('\n', '\r\n') if b'\r\n' in self.source else text).encode()

    def write(self):
        stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
        definition = self.def_bytes()
        self.written: list[tuple[Path, Path | None]] = []  # (file, its backup), for restore_last
        for path, data in ((self.glb, self.body.encode()),
                           *([(self.def_path, definition)] if definition is not None else []),
                           *self.extra.items()):
            backup = None  # a new file (generated texture): removed on revert
            if path.exists():
                backup = BACKUP / stamp / path.relative_to(PACKS)
                backup.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(path, backup)
            self.written.append((path, backup))
            path.parent.mkdir(parents=True, exist_ok=True)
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


def op_part(gun: Gun, role: str, nodes=None, pivot=None, pivot_at='centre', grab=None, op=None, on=None):
    """`nodes` (Body.find patterns) wrapped under new `ma_<role>`; no `nodes`: existing role node re-pivoted (children
    world kept). `grab` feature => grab frame (charging_grab / <role>_grab) on the part's points; `op` => def operation added; `on` role => part is its child."""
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
    if on:
        carrier = gun.slot(on)
        t, r, k = decompose(np.linalg.inv(gun.to_root(carrier)) @ gun.to_root(slot))
        for n in body.doc['nodes']:
            if slot in n.get('children', []):
                n['children'].remove(slot)
        body.doc['nodes'][carrier].setdefault('children', []).append(slot)
        body.doc['nodes'][slot].update(translation=t.tolist(), rotation=r.tolist(), scale=k.tolist())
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


def op_post(gun: Gun, mrad: float = 2.6, share: float = 0.55, reach: float = 3.0, down: float = 12.0):
    """Front post widened across the line to `mrad` from the eye (<= `share` of the rear opening), RIGID grafts too: each
    vertex level under the tip x max(1, target / its width); tip height, centre, wider levels kept. `reach` / `down` mm =
    post extent looked at beside / under the tip."""
    rs, fs = gun.slot('sight_rear'), gun.slot('sight_front')
    rear, front = gun.at(rs) / gun.mm, gun.at(fs) / gun.mm
    up = gun.to_root(rs)[:3, 1]
    up = up / np.linalg.norm(up)
    cheek = next((gun.at(i) / gun.mm for i, n in enumerate(gun.body.doc['nodes']) if gun.body.role(n) == 'cheek'), None)
    f, u, r = irons.basis(front - rear, up)
    at = irons.eye(rear, front, up, cheek)
    mesh = drawn_mesh(gun)
    view = irons.View(mesh, at, f, u, r, irons.near_cut(mesh, at, f, gun.body.metres), gun.body.metres, front, front)
    if irons.rear_sight(view, (gun.body.doc['nodes'][rs].get('extras') or {}).get(irons.REAR_KEY))['status'] == 'none':
        view.rear_depth = float((rear - at) @ f)
    post = irons.front_post(view)
    if post is None:
        raise ValueError(f'{gun.id}: no front post found')
    xs = post['x'] + np.linspace(-0.05, 0.05, 2001)
    rear_hit = np.flatnonzero(view.is_rear(xs, np.full(len(xs), post['z'] - 1.5e-3)))
    left, right = rear_hit[rear_hit < 1000], rear_hit[rear_hit > 1000]
    gap = xs[right[0]] - xs[left[-1]] if len(left) and len(right) and 1000 not in rear_hit else np.inf
    half = min(mrad / 1000, share * gap) * post['depth'] * gun.mm / 2
    if post['width'] * post['depth'] * gun.mm / 2 >= half:
        raise ValueError(f'{gun.id}: post already {post["width"] * 1000:.2f} mrad')
    tip = at + (f + post['x'] * r + post['z'] * u) * post['depth']
    axes = np.array([r, u, f])
    sc, doc = gun.body.scene, gun.body.doc
    near = []  # (node, position accessor, points mm in the tip frame, triangles in reach)
    for slot in sc.subtree(gun.body.root):
        if 'mesh' not in sc.nodes[slot]:
            continue
        for prim in doc['meshes'][sc.nodes[slot]['mesh']]['primitives']:
            p = (sc.positions(slot, prim) - tip) @ axes.T * gun.mm
            t = sc.triangles(prim).reshape(-1, 3)
            inside = (np.abs(p[:, 0]) < reach) & (p[:, 1] < 0.6) & (p[:, 1] > -down) & (np.abs(p[:, 2]) < 10)
            t = t[inside[t].any(1)]
            if len(t):
                near.append((slot, prim['attributes']['POSITION'], p, t, inside))
    key = lambda q: tuple(np.round(q, 2) + 0.0)  # noqa: E731
    links: dict[tuple, set] = {}
    for _, _, p, t, inside in near:
        for tri in t:
            keys = [key(p[i]) for i in tri if inside[i]]
            for k in keys:
                links.setdefault(k, set()).update(keys)
    todo = [k for k in links if abs(k[0]) <= half and k[1] > -0.3 and abs(k[2]) < 2.5]
    found = set(todo)
    while todo:
        fresh = links[todo.pop()] - found
        found |= fresh
        todo += fresh
    levels = sorted({k[1] for k in found}, reverse=True)
    factor, start = {}, 0
    for i in range(1, len(levels) + 1):
        if i == len(levels) or levels[i - 1] - levels[i] > 0.25:
            band = set(levels[start:i])
            width = max(abs(k[0]) for k in found if k[1] in band)
            factor.update({y: max(1.0, half / width) if width > 1e-3 else 1.0 for y in band})
            start = i
    if factor.get(levels[0], 1.0) == 1.0:
        raise ValueError(f'{gun.id}: tip vertices not found')
    moved = set()
    for slot, index, p, t, inside in near:
        users = [n for n in range(len(doc['nodes'])) if 'mesh' in doc['nodes'][n] and any(
            q['attributes']['POSITION'] == index for q in doc['meshes'][doc['nodes'][n]['mesh']]['primitives'])]
        values, offset = _accessor(gun, index)
        inverse = np.linalg.inv(gun.to_root(slot)[:3, :3])
        for i in np.unique(t):
            k = key(p[i])
            if not inside[i] or k not in found or factor[k[1]] == 1.0 or (index, i) in moved:
                continue
            if len(users) != 1:
                raise ValueError(f'{gun.id}: post mesh shared by nodes {users}')
            values[i] += inverse @ (r * p[i, 0] * (factor[k[1]] - 1) / gun.mm)
            moved.add((index, i))
        gun.body.binary[offset:offset + values.size * 4] = values.astype('<f4').tobytes()
        doc['accessors'][index].update(min=values.min(0).tolist(), max=values.max(0).tolist())
    gun.body.rescan()
    return (f'post {post["width"] * 1000:.2f} -> {2 * half / post["depth"] / gun.mm * 1000:.2f} mrad '
            f'({2 * half:.2f} mm), {len(moved)} vertices')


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


def op_piece(gun: Gun, name: str, box, proud=None, under=None, nodes=None, islands=False, pivot=None, largest=None):
    """Triangles wholly inside `box` (root mm) split off to new node `name` beside their mesh node (same transform):
    welded part (lever fused into the receiver: Beryl). `box` list of boxes => every vertex in one of them (L-shaped
    PKM carry handle). `proud` mm: only triangles reaching |x| >= proud (part raised off a side face; its walls come
    along, the face under it stays). `under` role: node parented there, world pose kept (GB SCAR handle knob welded
    into the receiver => rides the `bolt`). `nodes`: only those meshes; `islands`: welded islands whose vertex centroid
    is inside, whole (MG3 cover shell + feed arm); `largest` [x, y] mm: only islands no wider / taller. `pivot` mm: `name` = empty root-frame node there, split meshes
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
                inside = island_mask(tri, p, lo, hi, largest)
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


def island_mask(tri: np.ndarray, p: np.ndarray, lo, hi, largest=None) -> np.ndarray:
    """Triangles of welded islands whose vertex centroid lies in [lo, hi]."""
    from malib.sketchfab_attachments import components
    mask = np.zeros(len(tri), bool)
    for faces in components(tri, p):
        points = p[np.unique(tri[faces])]
        c = points.mean(0)
        if np.all((c >= lo) & (c <= hi)) and (largest is None or np.all(np.ptp(points, axis=0)[:2] <= largest)):
            mask[faces] = True
    return mask


def op_muzzle_device(gun: Gun, back: float, radius: float = 20.0, cut: bool = True, name: str = 'ma_muzzle_device'):
    """Factory muzzle device: every triangle within `radius` mm of the bore, ahead of the plane `back` mm behind `muzzle`
    -> node `name` (triangles across the plane split, attributes interpolated); barrel socket -> bore at the plane; def
    `slots.barrel.hide` = the node(s). `cut: false`: nothing split, socket only (can swallows a lugged / threaded barrel)."""
    body, sc = gun.body, gun.body.scene
    muzzle = gun.slot('muzzle')
    frame = gun.to_root(muzzle)
    ahead = -frame[:3, 2] / np.linalg.norm(frame[:3, 2])
    origin = gun.at(muzzle) - ahead * back
    socket = gun.slot('mount_socket:barrel')
    slot_def = gun.definition['slots']['barrel']
    slot_def.pop('hide', None)
    made, moved, split = [], 0, 0
    for slot in list(sc.subtree(body.root)) if cut else ():
        node = body.doc['nodes'][slot]
        if 'mesh' not in node:
            continue
        mesh, front = body.doc['meshes'][node['mesh']], []
        for prim in mesh['primitives']:
            tri = sc.triangles(prim).reshape(-1, 3)
            p = sc.positions(slot, prim) * gun.mm - origin
            d = p @ ahead
            off = np.linalg.norm(p - d[:, None] * ahead, axis=1)
            near = (off[tri] <= radius).all(1) & (d[tri] <= back + 5).all(1)
            whole = near & (d[tri] >= -1e-3).all(1)
            across = near & ~whole & (d[tri] > 0.05).any(1)
            if not whole.any() and not across.any():
                continue
            if 'skin' in node or sum(1 for n in body.doc['nodes'] if n.get('mesh') == node['mesh']) > 1:
                raise ValueError(f'{gun.id}: mesh {node["mesh"]} skinned / shared')
            attrs = {k: sc.floats(v) for k, v in prim['attributes'].items()}
            attrs = {k: v.reshape(len(p), -1) for k, v in attrs.items()}
            extra, ahead_faces, back_faces = [], [], []
            for t in tri[across]:
                for side, out in ((1, ahead_faces), (-1, back_faces)):
                    ring = []
                    for a, b in zip(t, np.roll(t, -1)):
                        if d[a] * side >= 0:
                            ring.append(int(a))
                        if d[a] * d[b] < 0:
                            extra.append((int(a), int(b), d[a] / (d[a] - d[b])))
                            ring.append(len(p) + len(extra) - 1)
                    out += [(ring[0], ring[i], ring[i + 1]) for i in range(1, len(ring) - 1)]
            if extra:
                split += int(across.sum())
                a, b, f = (np.array(v) for v in zip(*extra))
                accessors = {}
                for k, v in attrs.items():
                    w = np.concatenate([v, v[a] + (v[b] - v[a]) * f[:, None]])
                    if k == 'NORMAL':
                        w /= np.linalg.norm(w, axis=1, keepdims=True).clip(1e-12)
                    accessors[k] = body.floats(w, {2: 'VEC2', 3: 'VEC3', 4: 'VEC4'}[w.shape[1]])
                    if k == 'POSITION':
                        body.doc['accessors'][-1].update(min=w.min(0).tolist(), max=w.max(0).tolist())
                prim['attributes'] = accessors
            rest = np.concatenate([tri[~whole & ~across], np.array(back_faces, int).reshape(-1, 3)])
            taken = np.concatenate([tri[whole], np.array(ahead_faces, int).reshape(-1, 3)])
            moved += len(taken)
            front.append({**prim, 'indices': body.indices(taken)})
            prim['indices'] = body.indices(rest) if len(rest) else None
        if not front:
            continue
        mesh['primitives'] = [q for q in mesh['primitives'] if q['indices'] is not None]  # emptied => gltfpack drops
        if not mesh['primitives']:
            del node['mesh']
        label = name if not made else f'{name} {len(made) + 1}'
        body.doc['meshes'].append({'name': label, 'primitives': front})
        body.doc['nodes'].append({'name': label, 'mesh': len(body.doc['meshes']) - 1,
                                  **{k: node[k] for k in ('matrix', 'translation', 'rotation', 'scale') if k in node}})
        body.doc['nodes'][sc.parents[slot]].setdefault('children', []).append(len(body.doc['nodes']) - 1)
        made.append(label)
    if cut and not made:
        raise ValueError(f'{gun.id}: no triangles ahead of {back} mm')
    body.rescan()
    gun.place(socket, origin)
    if made:
        slot_def['hide'] = made
    return f'{moved} triangles ({split} split) -> {made}; socket {back} mm behind the muzzle'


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


def stow_nodes(gun: Gun) -> list[int]:
    return [i for i, n in enumerate(gun.body.doc['nodes']) if 'mineassaultStow' in (n.get('extras') or {})]


def op_barrel(gun: Gun, picks: list[dict], back: float, grab, whole=(), turn=None):
    """Quick-change barrel: node `ma_barrel` (role `barrel`) on the bore at z `back` mm. `picks`: op_piece args per welded
    part (`nodes` = raw name prefixes); `whole`: raw names moved unsplit (def names them: jiggle, slot `hide`). `muzzle`
    + barrel sockets ride it. `grab` mm: hand contact, `turn` its root-axis euler xyz deg."""
    body = gun.body
    raw = lambda: [n.get('name') or '' for n in body.doc['nodes']]
    if 'ma_barrel' in raw():
        raise ValueError(f'{gun.id}: barrel exists')
    kept = {i for n in whole for i in body.scene.subtree(raw().index(n))}
    for pick in picks:
        prefixes = tuple(pick.get('nodes', ('',)))
        nodes = [f'raw:^{re.escape(n)}$' for i, n in enumerate(raw())
                 if i not in kept and n.startswith(prefixes) and n not in whole and 'barrel piece' not in n]
        op_piece(gun, 'barrel piece', **{**pick, 'nodes': nodes})
    names = raw()
    x, y, _ = gun.at(gun.slot('muzzle'))
    ride = [i for i, n in enumerate(names) if n.startswith('barrel piece') or n in whole]
    ride += [gun.slot(role) for role in ('muzzle', 'mount_socket:barrel')]
    slot = gun.wrap(ride, 'ma_barrel', 'barrel', [float(x), float(y), back])
    body.frame('ma_barrel_grab', 'barrel_grab', np.asarray(grab, float) / gun.mm)
    body.rescan()
    hold = len(body.doc['nodes']) - 1
    if turn:
        a = np.radians(np.asarray(turn, float)) / 2
        q = [quaternion_matrix(np.r_[np.eye(3)[k] * np.sin(a[k]), np.cos(a[k])]) for k in range(3)]
        m = np.eye(4)
        m[:3, :3] = q[2][:3, :3] @ q[1][:3, :3] @ q[0][:3, :3]
        body.doc['nodes'][hold]['rotation'] = decompose(m)[1].tolist()
        body.rescan()
    t, r, k = decompose(np.linalg.inv(gun.to_root(slot)) @ gun.to_root(hold))
    body.doc['nodes'][gun.parent(hold)]['children'].remove(hold)
    body.doc['nodes'][slot].setdefault('children', []).append(hold)
    body.doc['nodes'][hold].update(translation=t.tolist(), rotation=r.tolist(), scale=k.tolist())
    body.rescan()
    return f'{len(ride)} nodes on ma_barrel at {np.round([x, y, back], 1).tolist()}, grab {grab}'


def op_stow(gun: Gun, name: str, nodes, hinge, turn: float = 0, axis='x', move=None, on: str | None = None, span=None,
            grab=None):
    """Folding stock part `name` (PACK_FORMAT stow): `nodes` wrapped at `hinge` mm; folded = `turn` deg about root
    `axis` + `move` mm off the modelled pose, over `span` of the fold; `on`: child of that stow part. `grab` mm: hand contact."""
    from malib.gltf import decompose
    body = gun.body
    slots = body.find(nodes)
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched nothing')
    slot = gun.wrap(slots, name, 'stock_grab', hinge)
    node = body.doc['nodes'][slot]
    vector = {'x': [1, 0, 0], 'y': [0, 1, 0], 'z': [0, 0, 1]}[axis] if isinstance(axis, str) else list(axis)
    stow = {}
    if turn:
        stow.update(turn=turn, axis=vector)
    if move:
        stow['move'] = [round(float(v) / gun.mm, 6) for v in move]
    if span:
        stow['span'] = span
    node['extras'] = {'mineassaultStow': stow}
    adopted = []
    if grab is not None:
        body.frame('ma_stock_grab', 'stock_grab', np.asarray(grab, float) / gun.mm)
        body.rescan()
        adopted.append((len(body.doc['nodes']) - 1, slot))
    if on:
        adopted.append((slot, next(i for i in stow_nodes(gun) if body.doc['nodes'][i]['name'] == on)))
    for child, to in adopted:
        t, r, k = decompose(np.linalg.inv(gun.to_root(to)) @ gun.to_root(child))
        body.doc['nodes'][gun.parent(child)]['children'].remove(child)
        body.doc['nodes'][to].setdefault('children', []).append(child)
        body.doc['nodes'][child].update(translation=t.tolist(), rotation=r.tolist(), scale=k.tolist())
        body.rescan()
    return f'stow {name} over {[body.names[i] for i in slots]} at {hinge}: {json.dumps(stow)}'


def op_butt_plate(gun: Gun, name: str, at, width: float, up: float, down: float, rgb=(46, 48, 52), thick: float = 4.0):
    """Generated concave steel butt plate mesh `name` at `at` mm (its pin; faces root +Z), `up` / `down` mm of it."""
    at, faces = np.asarray(at, float), []
    ys = np.linspace(-down, up, 7)
    mid, half = (up - down) / 2, (up + down) / 2
    bow = lambda y: 7.0 * ((y - mid) / half) ** 2
    ring = [[at + [x, y, bow(y) + z] for x, z in ((-width / 2, 0), (width / 2, 0), (width / 2, thick),
                                                  (-width / 2, thick))] for y in ys]
    normals = ([0, 0, -1], [1, 0, 0], [0, 0, 1], [-1, 0, 0])
    for low, high in zip(ring, ring[1:]):
        for k, n in enumerate(normals):
            face(faces, [low[k], low[(k + 1) % 4], high[(k + 1) % 4], high[k]], np.asarray(n, float))
    face(faces, ring[0], np.array([0.0, -1, 0]))
    face(faces, ring[-1], np.array([0.0, 1, 0]))
    mesh_node(gun, name, gun.body.root, [(flat_material(gun, 'ma butt steel', rgb, 0.7, 0.5), faces)])
    return f'butt plate {name} at {at.tolist()}, {width} x {up + down} mm'


def stow_pose(gun: Gun, share: float):
    """Stow parts moved `share` of their fold off the current local pose (-1 undoes one)."""
    from malib.gltf import compose, decompose
    for slot in stow_nodes(gun):
        node = gun.body.doc['nodes'][slot]
        stow = node['extras']['mineassaultStow']
        a = np.radians(stow.get('turn', 0) * abs(share)) / 2
        by = compose(np.asarray(stow.get('move', [0, 0, 0]), float) * abs(share),
                     np.r_[np.asarray(stow.get('axis', [1, 0, 0]), float) * np.sin(a), np.cos(a)], np.ones(3))
        rest = compose(*(np.asarray(node.get(k, d), float) for k, d in
                         (('translation', [0, 0, 0]), ('rotation', [0, 0, 0, 1]), ('scale', [1, 1, 1]))))
        t, r, k = decompose(rest @ (by if share >= 0 else np.linalg.inv(by)))
        node.update(translation=t.tolist(), rotation=r.tolist(), scale=k.tolist())
    gun.body.rescan()


def op_stow_open(gun: Gun):
    """Model shipped folded: rest -> open."""
    stow_pose(gun, -1)
    return f'{len(stow_nodes(gun))} stow parts opened'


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
    if has_role(gun, 'held_round'):
        node = gun.body.doc['nodes'][gun.slot('held_round')]
        extras = node.get('extras', {})
        if 'mineassaultRoundBase' in extras and not np.allclose(node.get('scale', 1), 1, atol=1e-3):  # `round-frames` fit
            node['scale'] = [v / factor for v in node['scale']]
            for key in ('mineassaultRoundBase', 'mineassaultRoundNose'):
                extras[key] = [round(v * factor, 6) for v in extras[key]]
            gun.body.rescan()
    return f'x {factor}: metres / unit {gun.body.metres:.6g}'


def op_hip_bar(gun: Gun, node: str, y: float, z: float | None = None, out: float = 0.):
    """Upright side D-handle `node` -> bar straight out of its base plate (hip carry, fist palm down): arms dropped, grip
    turned across the bore at root mm `y`, plate + bar centred on `z` (None: plate stays, its baked shadow with it), `out` mm further from the bore; `grip_left` on it."""
    from malib.sketchfab_attachments import components
    body, sc = gun.body, gun.body.scene
    slot, = body.find([node])
    world, prims = gun.to_root(slot), body.doc['meshes'][body.doc['nodes'][slot]['mesh']]['primitives']
    parts = []
    for prim in prims:
        tri, p = sc.triangles(prim).reshape(-1, 3), sc.positions(slot, prim) * gun.mm
        group = np.full(len(p), -1)
        for k, faces in enumerate(components(tri, p)): group[np.unique(tri[faces])] = k
        parts.append((prim, tri, p, group))
    at = gun.at(gun.slot('grip_left'))
    plate = min((p[g == k] for _, _, p, g in parts for k in np.unique(g)
                 if np.ptp(p[g == k][:, 1]) > 100 and np.ptp(p[g == k][:, 0]) < 12), key=lambda q: q[:, 0].min())
    face, middle = plate[:, 0].min(), (plate[:, 2].min() + plate[:, 2].max()) / 2
    z = middle if z is None else z
    half = max(np.abs(p[g == k][:, 1] - at[1]).max() for _, _, p, g in parts for k in np.unique(g)
               if np.hypot(*(p[g == k].mean(0) - at)[[0, 2]]) < 3)
    turn = np.array([[0, 1., 0], [0, 0, -1], [-1, 0, 0]])  # baked arm sockets -> muzzle side
    inverse, linear = np.linalg.inv(world), np.linalg.inv(world[:3, :3] / np.linalg.norm(world[:3, 0]))
    centre = np.array([face - half - out, y, z])
    for prim, tri, p, g in parts:
        keep, moved, bar = np.ones(len(tri), bool), p + [0, 0, z - middle], np.zeros(len(p), bool)
        for k in np.unique(g):
            on = g == k
            q = p[on]
            if np.hypot(*(q.mean(0) - at)[[0, 2]]) < 3: bar |= on
            elif q[:, 0].min() < face - 40:
                keep &= ~on[tri[:, 0]]
        moved[bar] = (p[bar] - at) @ turn.T + centre
        value = (np.c_[moved / gun.mm, np.ones(len(p))] @ inverse.T)[:, :3].astype('<f4')
        attributes = prim['attributes']
        normal, start = _accessor(gun, attributes['NORMAL'])
        normal[bar] = normal[bar] @ (linear @ turn @ np.linalg.inv(linear)).T
        body.binary[start:start + normal.size * 4] = normal.astype('<f4').tobytes()
        _, start = _accessor(gun, attributes['POSITION'])
        body.binary[start:start + value.size * 4] = value.tobytes()
        body.doc['accessors'][attributes['POSITION']].update(min=value.min(0).tolist(), max=value.max(0).tolist())
        prim['indices'] = body.indices(tri[keep])
    body.rescan()
    hand = gun.to_root(gun.slot('grip_left'))[:3, :3]
    hand = hand / np.linalg.norm(hand, axis=0)
    return op_frame(gun, 'grip_left', at=centre.tolist(),
                    rotation=quaternion_from_rotation(np.stack([-hand[:, 2], hand[:, 1], hand[:, 0]], 1)).tolist())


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


def op_mag_turn(gun: Gun, mag: str, deg: float = 180.0):
    """Magazine `mag` turned `deg` about its `mount` +Y (feed axis): cut from a source gun facing the other way."""
    from malib.glbedit import Glb
    _, file = magazine_file(mag)
    glb = Glb(pending(gun, file))
    mount = next(n for n in glb.nodes if (n.get('extras') or {}).get('mineassaultRole') == 'mount')
    turn = [0.0, float(np.sin(np.radians(deg) / 2)), 0.0, float(np.cos(np.radians(deg) / 2))]
    x, y, z, w = mount.get('rotation', [0.0, 0.0, 0.0, 1.0])
    _, b, _, c = turn
    mount['rotation'] = [x * c - z * b, w * b + y * c, x * b + z * c, w * c - y * b]
    gun.extra[file] = glb.encode()
    return f'{mag} turned {deg} deg about its mount; {file.name}'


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


def op_release(gun: Gun, move=None, turn=None, axis=None, role='mag_release'):
    """`role` (mag_release, safety) `mineassaultPress` from root-frame `move` mm (button) and / or `turn` deg about root-frame `axis`
    (lever), written in the node's local units / axes."""
    slot = gun.slot(role)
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
    return f'{role} press {press}'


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


# chamber_seat / port / bolt-body / round-frames: the chambered round shows in a real action

def unit(v) -> np.ndarray:
    return np.asarray(v, float) / np.linalg.norm(v)


def has_role(gun: Gun, role: str) -> bool:
    return any(gun.body.role(n) == role and 'mineassaultInterface' not in n['extras'] for n in gun.body.doc['nodes'])


def cartridge_of(gun: Gun) -> dict | None:
    """`stroke.cartridge`; magazine defs: this pack tree, else the repo's."""
    from malib import stroke
    return stroke.cartridge(PACKS, gun.definition) or stroke.cartridge(ROOT / 'content/packs', gun.definition)


def bore(gun: Gun):
    """(muzzle, breech, unit muzzle -> breech) root mm."""
    muzzle, breech = (gun.at(gun.slot(r)) for r in ('muzzle', 'breech'))
    return muzzle, breech, unit(breech - muzzle)


def eject_side(gun: Gun) -> str:
    """`eject` +X (ejection direction) -> `right` / `left` / `top` / `bottom`."""
    if not has_role(gun, 'eject'):
        return 'right'
    x = gun.to_root(gun.slot('eject'))[:3, 0]
    axis = 0 if abs(x[0]) >= abs(x[1]) else 1
    return (('right', 'left'), ('top', 'bottom'))[axis][int(x[axis] < 0)]


SIDES = {'right': (0, 1.0), 'left': (0, -1.0), 'top': (1, 1.0), 'bottom': (1, -1.0)}  # face axis, sign


def mesh_triangles(gun: Gun, slots) -> np.ndarray:
    """(n, 3, 3) root mm triangles of the mesh nodes `slots` (not their children)."""
    s = gun.body.scene
    to_root = np.linalg.inv(s.world[gun.body.root])
    out = [(s.positions(n, p) @ to_root[:3, :3].T + to_root[:3, 3])[s.triangles(p)] for n in slots
           if 'mesh' in s.nodes[n] for p in s.doc['meshes'][s.nodes[n]['mesh']]['primitives']]
    return np.concatenate(out) * gun.mm if out else np.zeros((0, 3, 3))


def drawn_only(gun: Gun, roles) -> set:
    """Subtrees of the `roles` nodes + the def's hidden / round nodes."""
    body, d = gun.body, gun.definition
    names = set(d.get('hide', [])) | set(d.get('roundNodes', {})) | set(d.get('shellNodes', {}))
    return {k for i, n in enumerate(body.doc['nodes']) if body.role(n) in roles or n.get('name') in names
            for k in body.scene.subtree(i)}


def static_barrel(gun: Gun) -> set:
    """Mesh nodes of the nodes named `barrel` that the slide does not carry."""
    s = gun.body.scene
    slide = set(s.subtree(gun.slot('slide'))) if has_role(gun, 'slide') else set()
    return {k for top in gun.body.find('barrel') for k in s.subtree(top) if 'mesh' in s.nodes[k]} - slide


def seat_candidates(gun: Gun, dims: dict | None) -> tuple[dict, str]:
    """({how: root z mm of the chambered rim}, chosen how). Priority: `rim` (authored held_round
    mineassaultChamberRim), `barrel` (slide guns: rearmost point of the static `barrel` meshes within 15 mm of the
    bore = its breech face), `face` (first `bolt` surface along the bore from the muzzle, 0.3 .. 1.15 OAL ahead of
    mag_socket), `port` (front of the ejection-side opening - 8 mm, same window), `mag` (mag_socket - 0.74 OAL; the
    pistols' barrel faces agree within 7 mm), `eject` (- half a case), `breech`; the last two are guesses."""
    from malib import stroke
    muzzle, breech, back = bore(gun)
    part = 'bolt' if has_role(gun, 'bolt') else 'slide' if has_role(gun, 'slide') else None
    mag = gun.at(gun.slot('mag_socket'))[2] if has_role(gun, 'mag_socket') else None
    eject = gun.at(gun.slot('eject')) if has_role(gun, 'eject') else None
    out = {}
    if has_role(gun, 'held_round'):
        held = gun.slot('held_round')
        rim = (gun.body.doc['nodes'][held].get('extras') or {}).get('mineassaultChamberRim')
        if rim is not None:
            out['rim'] = (gun.to_root(held) @ np.r_[rim, 1])[2] * gun.mm
    if part == 'slide':
        pts = mesh_triangles(gun, static_barrel(gun)).reshape(-1, 3) - muzzle
        along = pts @ back
        near = np.linalg.norm(pts - along[:, None] * back, axis=1) <= 15
        if near.any():
            out['barrel'] = (muzzle + along[near].max() * back)[2]
    if part == 'bolt':
        tris = mesh_triangles(gun, gun.body.scene.subtree(gun.slot('bolt')))
        if len(tris):
            t = float(stroke.first_hit(tris, muzzle[None], back)[0])
            if not np.isfinite(t):
                p = tris.reshape(-1, 3) - muzzle
                along = p @ back
                near = np.linalg.norm(p - along[:, None] * back, axis=1) <= 15
                t = float(along[near].min()) if near.any() else np.inf
            if np.isfinite(t):
                out['face'] = (muzzle + t * back)[2]
    side = eject_side(gun)
    if eject is not None and side in ('right', 'left'):
        gone = drawn_only(gun, (*stroke.MOVING, 'held_round'))
        static = mesh_triangles(gun, set(gun.body.scene.subtree(gun.body.root)) - gone)
        found = []
        for z0, z1, y0, y1, area_ in stroke.openings(static, muzzle, (eject[2] - 160, eject[2] + 160),
                                                     (muzzle[1] - 28, muzzle[1] + 32), SIDES[side][1]):
            if area_ >= stroke.MIN_AREA and z1 - z0 >= 20:
                off = float(np.hypot(np.clip(eject[2], z0, z1) - eject[2], np.clip(eject[1], y0, y1) - eject[1]))
                if off <= 25:
                    found.append((off, -area_, z0))
        if found:
            out['port'] = min(found)[2] - 8
    if mag is not None and dims:
        out['mag'] = mag - 0.74 * dims['oal']
    if eject is not None:
        out['eject'] = eject[2] - 0.5 * (dims['case'] if dims else 20)
    out['breech'] = breech[2]
    fits = lambda z: mag is None or not dims or 0.3 < (mag - z) / dims['oal'] < 1.15
    if 'rim' in out:
        how = 'rim'
    elif 'barrel' in out and fits(out['barrel']):
        how = 'barrel'
    elif 'face' in out and fits(out['face']):
        how = 'face'
    elif 'port' in out and fits(out['port']):
        how = 'port'
    elif 'mag' in out:
        how = 'mag'
    else:
        how = 'eject' if 'eject' in out else 'breech'
    return {k: round(float(v), 1) for k, v in out.items()}, how


def case_seen(gun: Gun, rim, dims: dict) -> str:
    """`assetcheck.case_view` of the gun as edited so far."""
    from malib.gltf import Gltf
    model = Gltf(gun.glb, gun.body.doc, bytes(gun.body.binary))
    roles = {(n.get('extras') or {}).get('mineassaultRole'): i for i, n in enumerate(model.nodes)
             if 'mineassaultInterface' not in (n.get('extras') or {})}
    v = assetcheck.case_view(model, gun.definition, roles, model.world(), gun.mm, rim, dims)
    grade = 'ok' if v['best'] >= assetcheck.SEAT_PARTIAL else \
        'partial' if v['best'] >= assetcheck.SEAT_HIDDEN else 'HIDDEN'
    return (f'case seen {v["best"]:.0%} at ride {v["at"]:.0f} mm, from the side {v["side"]:.0%} ({grade}; '
            f'{dims["calibre"]} case {dims["case"]} x {dims["case_d"]})')


def op_chamber_seat(gun: Gun, at=None, source: str | None = None):
    """Static empty `ma_chamber_seat` (role chamber_seat) under the root, axes = root: origin = chambered cartridge rim
    centre on the muzzle -> breech line. `at` = root z mm (put on that line) or [x, y, z] mm (kept as given; > 1.5 mm
    off the line = check error); `source` = one `seat_candidates` key; neither => its priority. An existing seat is
    moved. Reports how much of the case can be seen. Guns with `roundNodes` (revolvers, launchers) draw their own
    rounds: refused without `at`."""
    if at is None and gun.definition.get('roundNodes'):
        raise ValueError(f'{gun.id}: roundNodes draw its rounds (no chamber_seat; at = force)')
    muzzle, _, back = bore(gun)
    on_bore = lambda z: muzzle + (z - muzzle[2]) / back[2] * back
    dims = cartridge_of(gun)
    note = ''
    if at is not None:
        rim, how = on_bore(float(at)) if np.ndim(at) == 0 else np.asarray(at, float), 'at'
    else:
        found, how = seat_candidates(gun, dims)
        if source is not None:
            if source not in found:
                raise ValueError(f'{gun.id}: no {source} candidate (have {found})')
            how = source
        rim = on_bore(found[how])
        note = (' REVIEW: guess;' if how in ('eject', 'breech') else ';') + f' candidates z {found}'
    if has_role(gun, 'chamber_seat'):
        if gun.parent(gun.slot('chamber_seat')) != gun.body.root:
            op_reparent(gun, f'raw:^{re.escape(gun.body.doc["nodes"][gun.body.root]["name"])}$', role='chamber_seat')
        node = gun.body.doc['nodes'][gun.slot('chamber_seat')]
        for key in ('matrix', 'rotation', 'scale'):
            node.pop(key, None)
        node['translation'] = (rim / gun.mm).tolist()
    else:
        gun.body.frame('ma_chamber_seat', 'chamber_seat', rim / gun.mm)
    gun.body.rescan()
    return (f'chamber_seat {np.round(rim, 1).tolist()} mm ({how}, {float((rim - muzzle) @ back):.1f} from the muzzle)'
            + note + (f'; {case_seen(gun, rim, dims)}' if dims else '; no WFLib calibre'))


# flat colours of generated geometry: material name, sRGB, metallic, roughness
DARK = ('ma recess', (28, 28, 30), 0.2, 0.9)
STEEL = ('ma bolt steel', (128, 132, 138), 0.7, 0.4)
CLAW = ('ma claw steel', (70, 73, 78), 0.7, 0.5)


def flat_material(gun: Gun, name: str, rgb, metallic: float, roughness: float) -> int:
    """Material `name` over a 4x4 `rgb` PNG in the pack's textures/sketchfab (GemRender: factor-only draws white);
    an existing one of that name reused."""
    import io
    from PIL import Image
    doc = gun.body.doc
    for i, m in enumerate(doc.setdefault('materials', [])):
        if m.get('name') == name:
            return i
    ns = gun.definition['model'].split(':', 1)[0]
    file = gun.pack / 'assets' / ns / 'textures/sketchfab' / f'{name.replace(" ", "_")}.png'
    if not file.exists():
        data = io.BytesIO()
        Image.new('RGBA', (4, 4), (*rgb, 255)).save(data, 'PNG')
        gun.extra[file] = data.getvalue()
    images, samplers = doc.setdefault('images', []), doc.setdefault('samplers', [])
    images.append({'uri': Path(os.path.relpath(file, gun.glb.parent)).as_posix(), 'mimeType': 'image/png',
                   'extras': {'resourceLocation': f'{ns}:textures/sketchfab/{file.name}'}})
    nearest = {'magFilter': 9728, 'minFilter': 9728}
    if nearest not in samplers:
        samplers.append(nearest)
    doc.setdefault('textures', []).append({'source': len(images) - 1, 'sampler': samplers.index(nearest)})
    doc['materials'].append({'doubleSided': True, 'name': name, 'pbrMetallicRoughness': {
        'metallicFactor': metallic, 'roughnessFactor': roughness,
        'baseColorTexture': {'index': len(doc['textures']) - 1}}})
    return len(doc['materials']) - 1


def face(faces: list, corners, normal):
    """Convex polygon (root mm) -> fan triangles wound counter-clockwise about `normal`."""
    p = np.asarray(corners, float)
    for k in range(1, len(p) - 1):
        tri = p[[0, k, k + 1]]
        c = np.cross(tri[1] - tri[0], tri[2] - tri[0])
        if np.linalg.norm(c) < 1e-6:
            continue
        flip = c @ normal < 0
        faces.append((tri[::-1] if flip else tri, unit(-c if flip else c)))


def mesh_node(gun: Gun, name: str, parent: int, groups) -> int:
    """New flat-shaded mesh node `name` under `parent`; `groups` = [(material index, `face` list in root mm)]."""
    body = gun.body
    frame = gun.to_root(parent)
    inverse = np.linalg.inv(frame)
    taken = {n.get('name') for n in body.doc['nodes']}
    label = next(c for c in (name if k == 1 else f'{name} {k}' for k in range(1, 1000)) if c not in taken)
    prims = []
    for material, faces in groups:
        if not faces:
            continue
        p = (np.concatenate([t for t, _ in faces]) / gun.mm @ inverse[:3, :3].T + inverse[:3, 3]).astype('<f4')
        n = np.repeat([n for _, n in faces], 3, axis=0) @ frame[:3, :3]  # inverse transpose of `inverse`
        n /= np.linalg.norm(n, axis=1, keepdims=True)
        index = np.arange(len(p)).reshape(-1, 3)
        if np.linalg.det(frame[:3, :3]) < 0:
            index = index[:, ::-1]
        position = body.floats(p, 'VEC3')
        body.doc['accessors'][position].update(min=p.min(0).tolist(), max=p.max(0).tolist())
        prims.append({'attributes': {'POSITION': position, 'NORMAL': body.floats(n, 'VEC3'),
                                     'TEXCOORD_0': body.floats(np.zeros((len(p), 2)), 'VEC2')},
                      'indices': body.indices(index), 'material': material})
    body.doc['meshes'].append({'name': label, 'primitives': prims})
    body.doc['nodes'].append({'name': label, 'mesh': len(body.doc['meshes']) - 1})
    new = len(body.doc['nodes']) - 1
    body.doc['nodes'][parent].setdefault('children', []).append(new)
    body.rescan()
    return new


def split_polygon(poly: np.ndarray, d: np.ndarray):
    """Barycentric polygon + signed distance per vertex -> (part with d >= 0, part with d <= 0)."""
    inside, outside = [], []
    for i in range(len(poly)):
        j = (i + 1) % len(poly)
        if d[i] >= 0:
            inside.append(poly[i])
        if d[i] <= 0:
            outside.append(poly[i])
        if d[i] * d[j] < 0:
            c = poly[i] + (poly[j] - poly[i]) * (d[i] / (d[i] - d[j]))
            inside.append(c)
            outside.append(c)
    return np.array(inside).reshape(-1, 3), np.array(outside).reshape(-1, 3)


def area(points: np.ndarray) -> float:
    if len(points) < 3:
        return 0.0
    return float(np.linalg.norm(np.cross(points[1:-1] - points[0], points[2:] - points[0]).sum(0))) / 2


def clip_outside(tri: np.ndarray, lo, hi):
    """Parts of triangle `tri` (3x3) outside the box, as barycentric polygons; None => it does not enter the box."""
    poly, kept = np.eye(3), []
    for axis in range(3):
        for value, sign in ((lo[axis], 1.0), (hi[axis], -1.0)):
            d = sign * (poly @ tri[:, axis] - value)
            d = np.where(np.abs(d) <= 1e-6, 0.0, d)
            if d.max() <= 0:
                return None
            if d.min() >= 0:
                continue
            poly, outside = split_polygon(poly, d)
            if area(outside @ tri) > 1e-4:
                kept.append(outside)
            if len(poly) < 3:
                return None
    return None if area(poly @ tri) <= 1e-3 else kept


def drop_unused_meshes(doc: dict):
    """Meshes no node uses deleted, node indices remapped (a mesh without primitives is invalid glTF)."""
    used = sorted({n['mesh'] for n in doc['nodes'] if 'mesh' in n})
    doc['meshes'] = [doc['meshes'][i] for i in used]
    for node in doc['nodes']:
        if 'mesh' in node:
            node['mesh'] = used.index(node['mesh'])


def clip_mesh(gun: Gun, slot: int, lo, hi) -> int:
    """Geometry of mesh node `slot` inside the box (root mm) removed, triangles crossing it re-cut (attributes
    interpolated) -> triangles removed or re-cut. Caller rescans."""
    import copy
    body, s = gun.body, gun.body.scene
    node = body.doc['nodes'][slot]
    index = node['mesh']
    to_root = np.linalg.inv(s.world[body.root])
    prims, touched = [], 0
    for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']:
        tri = s.triangles(prim)
        p = (s.positions(slot, prim) @ to_root[:3, :3].T + to_root[:3, 3]) * gun.mm
        q = p[tri]
        near = np.flatnonzero(((q.max(1) > lo) & (q.min(1) < hi)).all(1))
        cuts = {int(i): kept for i in near for kept in [clip_outside(q[i], lo, hi)] if kept is not None}
        if not cuts:
            prims.append(copy.deepcopy(prim))
            continue
        if 'skin' in node or 'targets' in prim:
            raise ValueError(f'{gun.id}: {body.names[slot]} is skinned / morphed: exclude it (keep)')
        touched += len(cuts)
        corners, weights = [], []  # new vertex = weights . values[corners]
        for i, kept in cuts.items():
            for poly in kept:
                for k in range(1, len(poly) - 1):
                    b = poly[[0, k, k + 1]]
                    if area(b @ q[i]) > 1e-4:
                        corners += [tri[i]] * 3
                        weights += list(b)
        whole = tri[~np.isin(np.arange(len(tri)), list(cuts))]
        used = np.unique(whole)
        if not len(used) and not weights:
            continue  # emptied primitive: dropped (gltfpack drops it, compress check fails)
        remap = np.zeros(len(p), np.int64)
        remap[used] = np.arange(len(used))
        faces = np.concatenate([remap[whole], len(used) + np.arange(len(weights)).reshape(-1, 3)])
        corners = np.array(corners, np.int64).reshape(-1, 3)
        weights = np.array(weights).reshape(-1, 3)
        attributes = {}
        for name, accessor in prim['attributes'].items():
            values = s.floats(accessor)
            new = np.einsum('vk,vkc->vc', weights, values[corners])
            if name in ('NORMAL', 'TANGENT'):
                new[:, :3] /= np.maximum(np.linalg.norm(new[:, :3], axis=1, keepdims=True), 1e-12)
            if name == 'TANGENT':
                new[:, 3] = values[corners[:, 0], 3]
            out = np.concatenate([values[used], new]).astype('<f4')
            attributes[name] = body.floats(out, {2: 'VEC2', 3: 'VEC3', 4: 'VEC4'}[out.shape[1]])
            if name == 'POSITION':
                body.doc['accessors'][attributes[name]].update(min=out.min(0).tolist(), max=out.max(0).tolist())
        prims.append({**prim, 'attributes': attributes, 'indices': body.indices(faces)})
    if not touched:
        return 0
    mesh = {**body.doc['meshes'][index], 'primitives': prims}
    if sum(n.get('mesh') == index for n in body.doc['nodes']) > 1:  # shared mesh: this node gets its own
        body.doc['meshes'].append(mesh)
        node['mesh'] = len(body.doc['meshes']) - 1
    else:
        body.doc['meshes'][index] = mesh
    if not prims:
        del node['mesh']
        drop_unused_meshes(body.doc)
    return touched


def plane_section(tris: np.ndarray, axis: int, value: float) -> np.ndarray:
    """(n, 2, 3) segments of `tris` on the plane coordinate `axis` = `value`."""
    d = tris[:, :, axis] - value
    cross = (d.min(1) < 0) & (d.max(1) >= 0)
    out = []
    for t, e in zip(tris[cross], d[cross]):
        hits = [t[a] + (t[b] - t[a]) * (e[a] / (e[a] - e[b])) for a, b in ((0, 1), (1, 2), (2, 0))
                if (e[a] < 0) != (e[b] < 0)]
        if len(hits) == 2:
            out.append(hits)
    return np.array(out).reshape(-1, 2, 3)


def envelope(segments: np.ndarray, lo: float, hi: float) -> list:
    """Upper envelope of 2D segments (u, d) over u in [lo, hi], above d = 0 -> [(ua, ub, da, db)]."""
    cuts = np.unique(np.round(np.clip(np.r_[lo, hi, segments[:, :, 0].ravel()], lo, hi), 4))
    u0, u1 = segments[:, 0, 0], segments[:, 1, 0]
    out = []
    for a, b in zip(cuts[:-1], cuts[1:]):
        m = (a + b) / 2
        cover = np.flatnonzero((np.minimum(u0, u1) <= m) & (np.maximum(u0, u1) >= m) & (np.abs(u1 - u0) > 1e-6))
        if b - a < 1e-3 or not len(cover):
            continue
        slope = (segments[cover, 1, 1] - segments[cover, 0, 1]) / (u1 - u0)[cover]
        height = segments[cover, 0, 1] + slope * (m - u0[cover])
        k = int(np.argmax(height))
        if height[k] > 0.05:
            da, db = height[k] + slope[k] * (a - m), height[k] + slope[k] * (b - m)
            out.append((float(a), float(b), float(max(da, 0)), float(max(db, 0))))
    return out


def port_box(gun: Gun, side: str):
    """Default window round the chambered case (needs `chamber_seat` + a WFLib calibre): static port from 0.45 case
    ahead of the rim to where it ejects (case .. 1.6 case behind) + 6 mm; slide port rides with the case: 0.9 case
    ahead .. 4 mm behind. Recess floor 1 mm past the case's far side."""
    dims = cartridge_of(gun)
    if dims is None or not has_role(gun, 'chamber_seat'):
        raise ValueError(f'{gun.id}: no default box without a chamber_seat and a WFLib calibre: pass box')
    rim = gun.at(gun.slot('chamber_seat'))
    axis, sign = SIDES[side]
    case, r = dims['case'], dims['case_d'] / 2
    behind = gun.at(gun.slot('eject'))[2] - rim[2] if has_role(gun, 'eject') else case
    lo, hi = np.zeros(3), np.zeros(3)
    lo[2], hi[2] = (rim[2] - 0.9 * case, rim[2] + 4) if has_role(gun, 'slide') else \
        (rim[2] - 0.45 * case, rim[2] + float(np.clip(behind, case, 1.6 * case)) + 6)
    other = 1 - axis
    lo[other], hi[other] = rim[other] - 1.1 * r, rim[other] + (1.5 if axis == 0 else 1.1) * r
    lo[axis], hi[axis] = sorted((rim[axis] - sign * (r + 1), rim[axis] + sign * 150))
    return [np.round(lo, 1).tolist(), np.round(hi, 1).tolist()]


def recess(shell: np.ndarray, gun_tris: np.ndarray, lo, hi, side: str, floor: bool,
           walls: bool) -> tuple[list, float]:
    """Faces closing a window `lo` .. `hi` cut out of `shell` (root mm, before the cut): walls from the box's inner face
    out to the shell on each window edge, floor on the inner face inside the shell's outline -> (faces, share of floor
    rays with nothing of `gun_tris` (whole gun) behind it = seen from the far side)."""
    from malib import stroke
    axis, sign = SIDES[side]
    deep = lo[axis] if sign > 0 else hi[axis]
    reach = float(hi[axis] - lo[axis])
    across = 1 - axis  # window tangents: z and `across`

    def point(z, v, d):
        out = np.zeros(3)
        out[axis], out[across], out[2] = deep + sign * d, v, z
        return out

    faces = []
    if walls:
        for plane, value, inward in ((2, lo[2], 1), (2, hi[2], -1), (across, lo[across], 1), (across, hi[across], -1)):
            other = across if plane == 2 else 2
            seg = plane_section(shell, plane, value)
            if not len(seg):
                continue
            flat = np.stack([seg[:, :, other], sign * (seg[:, :, axis] - deep)], axis=2)
            flat = flat[flat[:, :, 1].min(1) <= reach]
            for ua, ub, da, db in envelope(flat, lo[other], hi[other]):
                u = (lambda t, d: point(value, t, d)) if plane == 2 else (lambda t, d: point(t, value, d))
                face(faces, [u(ua, 0), u(ub, 0), u(ub, min(db, reach)), u(ua, min(da, reach))],
                     np.eye(3)[plane] * inward)
    poke = rays = 0
    if floor:
        count = max(1, int(np.ceil((hi[2] - lo[2]) / 1.5)))
        edges = np.linspace(lo[2], hi[2], count + 1)
        strips = []
        for z0, z1 in zip(edges[:-1], edges[1:]):
            seg = plane_section(shell, 2, (z0 + z1) / 2)
            if not len(seg):
                continue
            v0 = max(lo[across], float(seg[:, :, across].min()) + 0.3)
            v1 = min(hi[across], float(seg[:, :, across].max()) - 0.3)
            if v1 <= v0:
                continue
            last = strips[-1] if strips else None
            if last and abs(last[1] - z0) < 1e-6 and abs(last[2] - v0) < 0.2 and abs(last[3] - v1) < 0.2:
                last[1] = z1
            else:
                strips.append([z0, z1, v0, v1])
        normal = np.eye(3)[axis] * sign
        for z0, z1, v0, v1 in strips:
            face(faces, [point(z0, v0, 0), point(z1, v0, 0), point(z1, v1, 0), point(z0, v1, 0)], normal)
            for v in np.linspace(v0, v1, 5):  # from the far side: something must cover the floor
                t = float(stroke.first_hit(gun_tris, point((z0 + z1) / 2, v, -200)[None], normal)[0])
                rays += 1
                poke += not t <= 200.2
    return faces, poke / rays if rays else 0.0


def op_port(gun: Gun, box=None, side: str | None = None, nodes=None, keep=None, floor: bool = True,
            walls: bool = True, under: str | None = None):
    """Ejection-port window: static geometry inside `box` [[lo], [hi]] (root mm) cut away (crossing triangles clipped)
    and a dark recess built in its place (`recess`; the box's inner face on `side` = the recess floor, put it past the
    chambered case). `side` right / left / top / bottom (default `eject` +X): where the window opens; `box` default
    `port_box`. Cut: `nodes` (Body.find, subtrees), default every mesh but moving parts; a slide gun: the `slide` + the
    static `barrel` meshes (chamber hood opened => the chambered round shows; no node named `barrel` => + every static
    mesh). `keep` = subtrees left whole. Slide cuts
    get their own recess under `slide` (rides with it), the rest under the root (`under` role: all under it)."""
    from malib import stroke
    body = gun.body
    side = side or eject_side(gun)
    if side not in SIDES:
        raise ValueError(f'{gun.id}: side {side}: {" / ".join(SIDES)}')
    axis, _ = SIDES[side]
    lo, hi = (np.asarray(v, float) for v in (port_box(gun, side) if box is None else box))
    if (hi <= lo).any():
        raise ValueError(f'{gun.id}: box {box} is not [[lo], [hi]]')
    s = body.scene
    slide = set(s.subtree(gun.slot('slide'))) if has_role(gun, 'slide') else set()
    if nodes:
        found = body.find(nodes)
        if not found:
            raise ValueError(f'{gun.id}: {nodes} matched nothing')
        chosen = {k for f in found for k in s.subtree(f)}
    else:
        static = set(s.subtree(body.root)) - drawn_only(gun, (*stroke.MOVING, 'held_round', 'pump', 'chamber',
                                                              'cylinder', 'load_gate', 'extractor'))
        chosen = slide | (static_barrel(gun) or static) if slide else static
    if keep:
        chosen -= {k for f in body.find(keep) for k in s.subtree(f)}
    chosen = sorted(k for k in chosen if 'mesh' in s.nodes[k])
    removed, names, groups = 0, [], []
    gone = drawn_only(gun, ('held_round', 'mag_drop'))
    gun_tris = mesh_triangles(gun, set(s.subtree(body.root)) - gone)
    # the slide window 0.15 mm wider: its walls and floor never coincide with the static recess's
    for carrier, slots, grow in (('slide', [k for k in chosen if k in slide], 0.15),
                                 (None, [k for k in chosen if k not in slide], 0.0)):
        if not slots:
            continue
        shell = mesh_triangles(gun, slots)  # before the cut: outline of walls and floor
        count = 0
        for slot in slots:
            n = clip_mesh(gun, slot, lo - grow, hi + grow)
            if n:
                count += n
                names.append(body.doc['nodes'][slot].get('name'))
        if count:
            removed += count
            groups.append((carrier, shell, lo - grow, hi + grow))
    if not removed:
        raise ValueError(f'{gun.id}: nothing inside {np.round(lo, 1).tolist()} .. {np.round(hi, 1).tolist()}')
    body.rescan()
    out = f'{side} port {np.round(lo, 1).tolist()} .. {np.round(hi, 1).tolist()}: {removed} triangles cut from {names}'
    for carrier, shell, glo, ghi in groups:
        faces, poke = recess(shell, gun_tris, glo, ghi, side, floor, walls)
        parent = under or carrier
        if faces:
            mesh_node(gun, 'ma port', gun.slot(parent) if parent else body.root, [(flat_material(gun, *DARK), faces)])
            out += f'; recess {len(faces)} triangles under {parent or "root"}'
        if poke > 0.1:
            out += (f'; WARNING recess floor shows from the far side on {poke:.0%} ({parent or "root"}): check a '
                    f'render, or move the box inner face toward {side}')
    if has_role(gun, 'chamber_seat') and cartridge_of(gun):
        out += f'; {case_seen(gun, gun.at(gun.slot("chamber_seat")), cartridge_of(gun))}'
    return out


def box_faces(faces: list, origin, ax, ay, az, x, y, z):
    """Closed block: `x` / `y` / `z` ranges along unit axes `ax` / `ay` / `az` from `origin`."""
    c = lambda i, j, k: origin + ax * x[i] + ay * y[j] + az * z[k]
    for normal, corners in (
            (-az, [(0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0)]), (az, [(0, 0, 1), (1, 0, 1), (1, 1, 1), (0, 1, 1)]),
            (-ax, [(0, 0, 0), (0, 1, 0), (0, 1, 1), (0, 0, 1)]), (ax, [(1, 0, 0), (1, 1, 0), (1, 1, 1), (1, 0, 1)]),
            (-ay, [(0, 0, 0), (1, 0, 0), (1, 0, 1), (0, 0, 1)]), (ay, [(0, 1, 0), (1, 1, 0), (1, 1, 1), (0, 1, 1)])):
        face(faces, [c(*q) for q in corners], normal)


def bolt_faces(rim, back, out, rim_radius, length, radius, shape, width, height, head, lift):
    """(steel, claw) faces: bolt head with a recessed face (floor at `rim`), extractor notch 60 deg about `out`, body
    (`shape` cylinder: round to the end; carrier: round `head` then a width x height block `lift` above the bore)."""
    side = np.cross(back, out)
    radial = lambda a: np.cos(a) * out + np.sin(a) * side
    point = lambda r, a, t: rim + back * t + r * radial(a)
    recess, notch = 2.0, min(9.0, length / 3)
    inner = min(rim_radius + 0.3, radius - 1.2)
    end = length if shape == 'cylinder' else head
    steel, claw = [], []
    sides = 12
    step = 2 * np.pi / sides
    face(steel, [point(inner, k * step, 0) for k in range(sides)], -back)
    for k in range(sides):
        a, b = k * step, (k + 1) * step
        mid = radial((a + b) / 2)
        slot = k in (0, sides - 1)
        front = notch if slot else -recess
        face(steel, [point(radius, a, front), point(radius, b, front), point(radius, b, end), point(radius, a, end)], mid)
        face(steel, [point(inner, a, front), point(inner, b, front), point(radius, b, front), point(radius, a, front)],
             -back)
        face(steel, [point(0, 0, end), point(radius, a, end), point(radius, b, end)], back)
        if slot:
            face(steel, [point(inner, a, 0), point(inner, b, 0), point(inner, b, notch), point(inner, a, notch)], mid)
            edge, into = (a, 1) if k else (b, -1)
            face(steel, [point(inner, edge, -recess), point(radius, edge, -recess), point(radius, edge, notch),
                         point(inner, edge, notch)], np.cross(back, radial(edge)) * into)
        else:
            face(steel, [point(inner, a, -recess), point(inner, b, -recess), point(inner, b, 0), point(inner, a, 0)],
                 -mid)
    reach = min(radius - inner - 0.5, 2.0)  # corners within the body radius
    box_faces(claw, rim, out, side, back, (inner + 0.2, inner + 0.2 + reach), (-0.22 * radius, 0.22 * radius),
              (-recess - 0.2, notch))
    box_faces(claw, rim, out, side, back, (inner - 0.8, inner + 0.2), (-0.22 * radius, 0.22 * radius),
              (-recess - 0.2, -recess + 1.0))  # hook
    if shape == 'carrier':
        up = unit(np.array([0.0, 1, 0]) - back[1] * back)
        box_faces(steel, rim + up * lift, np.cross(up, back), up, back, (-width / 2, width / 2),
                  (-height / 2, height / 2), (head, length))
    return steel, claw


def op_backing(gun: Gun, box, under: str | None = None):
    """Dark block `ma backing` filling `box` [[lo], [hi]] (root mm), under the root (`under` role): a plate on the bore
    plane inside a receiver the moved-back bolt leaves see-through (open bolt at its cocked rest)."""
    lo, hi = (np.asarray(v, float) for v in box)
    if (hi <= lo).any():
        raise ValueError(f'{gun.id}: box {box} is not [[lo], [hi]]')
    faces = []
    box_faces(faces, lo, *np.eye(3), *((0.0, float(v)) for v in hi - lo))
    mesh_node(gun, 'ma backing', gun.slot(under) if under else gun.body.root, [(flat_material(gun, *DARK), faces)])
    return f'backing {np.round(lo, 1).tolist()} .. {np.round(hi, 1).tolist()} under {under or "root"}'


def op_bolt_body(gun: Gun, under: str | None = None, at=None, length: float | None = None, radius: float | None = None,
                 shape: str = 'cylinder', width: float | None = None, height: float | None = None,
                 head: float | None = None, lift: float = 0.0, side: str | None = None):
    """Generated steel bolt `ma bolt body` for a gun whose bolt is missing or only its knob: face recess floor on the
    chambered rim (`at` [x, y, z] mm, default `chamber_seat`; the recess lip reaches 2 mm ahead of it), extractor
    notch + claw toward `side` (default `eject` +X), running `length` mm rearward (default max(1.8 case, 60, back end
    of an existing `bolt` knob), within the gun), `radius` default rim / case radius + 1.5. `shape` carrier: round `head` mm then a `width` x `height`
    block, `lift` mm above the bore. Parented to role `under` (bolt / slide / charging_handle): default the first of
    those present. None present, or `under` bolt on a gun without one => new `ma_bolt` role + operation `bolt`
    (`bolt` and `charging_handle` stay siblings: nested = double stroke)."""
    if shape not in ('cylinder', 'carrier'):
        raise ValueError(f'{gun.id}: shape {shape}: cylinder or carrier')
    dims = cartridge_of(gun)
    if dims is None:
        raise ValueError(f'{gun.id}: no WFLib calibre for the bolt face')
    _, _, back = bore(gun)
    if at is None and not has_role(gun, 'chamber_seat'):
        raise ValueError(f'{gun.id}: no chamber_seat (gun-edit chamber-seat first, or pass at)')
    rim = gun.at(gun.slot('chamber_seat')) if at is None else np.asarray(at, float)
    if any((n.get('name') or '').startswith('ma bolt body') for n in gun.body.doc['nodes']):
        raise ValueError(f'{gun.id}: ma bolt body exists (unlink it to rebuild)')
    radius = radius or max(dims['rim'], dims['case_d']) / 2 + 1.5
    if under is None:
        under = next((r for r in ('bolt', 'slide', 'charging_handle') if has_role(gun, r)), None)
    if not length:
        length = max(1.8 * dims['case'], 60.0)
        knob = mesh_triangles(gun, gun.body.scene.subtree(gun.slot(under))) \
            if under == 'bolt' and has_role(gun, 'bolt') else []
        if len(knob):  # bolt role = the knob only: the body reaches it
            length = max(length, float(((knob.reshape(-1, 3) - rim) @ back).max()))
        rear = mesh_triangles(gun, gun.body.scene.subtree(gun.body.root)).reshape(-1, 3)
        length = min(length, float(((rear - rim) @ back).max()) - 2)
    if length < 20:
        raise ValueError(f'{gun.id}: bolt only {length:.0f} mm long: pass length')
    head = head or min(0.35 * length, 25.0)
    width, height = width or 2.5 * radius, height or 2.5 * radius
    axis, sign = SIDES[side or eject_side(gun)]
    out = np.eye(3)[axis] * sign
    out = unit(out - (out @ back) * back)
    note = ''
    if under is None or under == 'bolt' and not has_role(gun, 'bolt'):
        gun.body.frame('ma_bolt', 'bolt', rim / gun.mm)
        gun.body.rescan()
        under = 'bolt'
        if not {'bolt', 'bolt_manipulation'} & set(gun.definition.get('operations', [])):
            gun.definition.setdefault('operations', []).append('bolt')
        note = '; new role bolt + operation'
    steel, claw = bolt_faces(rim, back, out, dims['rim'] / 2, length, radius, shape, width, height, head, lift)
    mesh_node(gun, 'ma bolt body', gun.slot(under),
              [(flat_material(gun, *STEEL), steel), (flat_material(gun, *CLAW), claw)])
    return (f'bolt body {shape} r {radius:.1f} x {length:.1f} mm, face on {np.round(rim, 1).tolist()}, under {under} '
            f'({len(steel) + len(claw)} triangles){note}')


def delete_nodes(gun: Gun, slots):
    """Nodes `slots` (whole subtrees) deleted, indices remapped; meshes no node uses dropped."""
    doc = gun.body.doc
    gone = {k for slot in slots for k in gun.body.scene.subtree(slot)}
    if any(gone & set(skin['joints']) or skin.get('skeleton') in gone for skin in doc.get('skins', [])):
        raise ValueError(f'{gun.id}: skin joint among deleted nodes')
    new = {old: k for k, old in enumerate(i for i in range(len(doc['nodes'])) if i not in gone)}
    for node in doc['nodes']:
        if 'children' in node:
            node['children'] = [new[c] for c in node['children'] if c in new]
            if not node['children']:
                del node['children']
    for scene in doc['scenes']:
        scene['nodes'] = [new[c] for c in scene['nodes'] if c in new]
    for skin in doc.get('skins', []):
        skin['joints'] = [new[c] for c in skin['joints']]
        if 'skeleton' in skin:
            skin['skeleton'] = new[skin['skeleton']]
    for animation in doc.get('animations', []):
        animation['channels'] = [c for c in animation['channels'] if c['target'].get('node') not in gone]
        for c in animation['channels']:
            if 'node' in c['target']:
                c['target']['node'] = new[c['target']['node']]
    if 'animations' in doc:
        doc['animations'] = [a for a in doc['animations'] if a['channels']]
        if not doc['animations']:
            del doc['animations']
    doc['nodes'] = [n for i, n in enumerate(doc['nodes']) if i not in gone]
    drop_unused_meshes(doc)
    gun.body.root = new[gun.body.root]
    gun.body.rescan()


def round_frame(gun: Gun, slot: int, head=None, fit: float = 1.0):
    """Seat for the baked round meshes under `slot`: (root-units matrix: origin at the case head on the round's axis,
    +Z = nose (180 deg about root Y), scale `fit` / metres per unit; head mm; baked length mm; diameter mm)."""
    from malib.gltf import compose
    pts = mesh_triangles(gun, gun.body.scene.subtree(slot)).reshape(-1, 3)
    size = np.ptp(pts, axis=0)
    if head is None and abs(size[0] - size[1]) > 0.25 * max(size[:2]):
        raise ValueError(f'{gun.id}: {gun.body.doc["nodes"][slot].get("name")} is not round about root Z '
                         f'({np.round(size, 1).tolist()} mm): pass head')
    centre = (pts.min(0) + pts.max(0)) / 2
    head = np.array([centre[0], centre[1], pts[:, 2].max()]) if head is None else np.asarray(head, float)
    matrix = compose(head / gun.mm, [0.0, 1.0, 0.0, 0.0], [fit / gun.body.metres] * 3)
    return matrix, head, float(size[2]), float(max(size[:2]))


def op_round_frames(gun: Gun, nodes=None, head: dict | None = None, fit: float | None = None):
    """Baked rounds -> empty frames drawing WFLib cartridge models (metres, base z = 0, nose +Z). `roundNodes` /
    `shellNodes` (or `nodes`, Body.find): origin = case head on the round axis, turned 180 deg about root Y, scale
    1 / metres per unit (`ma_rocket` layout). `held_round`: frame kept (motions drive it), `mineassaultRoundBase` =
    the case head (authored one kept) / `mineassaultRoundNose` = head + calibre overall length (load gate follows the
    drawn round). Meshes deleted. `head` {node name: [x, y, z] mm} overrides the measured head. Run after
    `held-round` / `gate`: they read the meshes.
    `fit` = drawn size / true size (model bore off the calibre: M79 0.9, M320 1.035): round node scales x fit;
    `held_round` scale / fit (needs: seated on `load_socket`, no `load_gate`): the keyed `round` channel gives the node
    the socket's transform (MotionChannel.ROUND rest) while the rim / tip draw divides by its own rest scale
    (GunRig.alignRound) => drawn fit x true size, motions unchanged (unkeyed: hidden)."""
    body, d = gun.body, gun.definition
    head = head or {}
    listed = [*d.get('roundNodes', {}), *d.get('shellNodes', {})]
    held = next((n['name'] for n in body.doc['nodes'] if body.role(n) == 'held_round'), None)
    names = [body.doc['nodes'][i]['name'] for i in body.find(nodes)] if nodes else listed + ([held] if held else [])
    slot_of = lambda name: body.one(f'raw:^{re.escape(name)}$')
    names = [n for n in dict.fromkeys(names)
             if any('mesh' in body.doc['nodes'][k] for k in body.scene.subtree(slot_of(n)))]
    if not names:
        raise ValueError(f'{gun.id}: no round node with meshes')
    dims = cartridge_of(gun)
    done = []
    for name in names:
        slot = slot_of(name)
        if any(body.role(body.doc['nodes'][k]) for k in body.scene.subtree(slot) if k != slot):
            raise ValueError(f'{gun.id}: role node under {name}')
        matrix, at, length, diameter = round_frame(gun, slot, head.get(name), fit or 1.0)
        done.append(f'{name} head {np.round(at, 1).tolist()} (baked {length:.1f} x {diameter:.1f} mm)')
        if name != held:
            frame = gun.to_root(gun.parent(slot))
            if np.linalg.det(frame[:3, :3]) < 0:
                raise ValueError(f'{gun.id}: {name} under a mirrored parent')
            t, r, s = decompose(np.linalg.inv(frame) @ matrix)
            node = body.doc['nodes'][slot]
            node.pop('matrix', None)
            node.update(translation=t.tolist(), rotation=r.tolist(), scale=s.tolist())
        else:
            if dims is None:
                raise ValueError(f'{gun.id}: no WFLib calibre for the held round length')
            extras = body.doc['nodes'][slot].setdefault('extras', {})
            local = np.linalg.inv(gun.to_root(slot))
            point = lambda p: (local @ np.r_[np.asarray(p) / gun.mm, 1])[:3]
            base = extras.get('mineassaultRoundBase')
            if base is None or name in head:
                base = np.round(point(at), 6).tolist()
            tip = extras.get('mineassaultRoundNose')
            along = np.subtract(tip, base) if tip is not None else point(at + [0, 0, -1]) - point(at)
            unit_mm = float(np.linalg.norm(gun.to_root(slot)[:3, :3] @ unit(along))) * gun.mm
            oal = dims['oal'] * (fit or 1.0)
            extras.update(mineassaultRoundBase=base, mineassaultRoundNose=np.round(
                np.asarray(base) + unit(along) * oal / unit_mm, 6).tolist())
            done[-1] += f', rim / tip extras {oal:g} mm'
            if fit is not None:
                if has_role(gun, 'load_gate') or not np.allclose(gun.to_root(slot), gun.to_root(gun.slot('load_socket')),
                                                                 atol=1e-5):
                    raise ValueError(f'{gun.id}: fit needs held_round on load_socket and no load_gate')
                body.trs(slot)
                node = body.doc['nodes'][slot]
                node['scale'] = [v / fit for v in node.get('scale', [1.0, 1.0, 1.0])]
        body.doc['nodes'][slot].pop('mesh', None)
        delete_nodes(gun, body.doc['nodes'][slot].get('children', []))
    return (f'{len(done)} frames: ' + '; '.join(done) + (f'; drawn x {fit:g}' if fit is not None else '')
            + (f'; WFLib {dims["calibre"]} oal {dims["oal"]} d {dims["case_d"]} mm' if dims else ''))


def op_squeeze(gun: Gun, nodes, short: float, carry: list | None = None):
    """Mesh vertices under `nodes` squeezed along root z about their front (min z) end: the rear end moves `short` mm
    forward (forend flush on the receiver => room for `pump-stop`). `carry` roles = frames moved by the same map;
    default: those of `grip_left` / `pump_grab` lying within the part's z span."""
    body = gun.body
    found = body.find(nodes)
    slots = sorted({k for f in found for k in body.scene.subtree(f) if 'mesh' in body.scene.nodes[k]})
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched no mesh')
    z = mesh_triangles(gun, slots)[:, :, 2]
    lo, hi = float(z.min()), float(z.max())
    if not 0 < short < hi - lo:
        raise ValueError(f'{gun.id}: short {short} outside 0 .. {hi - lo:.1f} mm')
    k = (hi - lo - short) / (hi - lo)
    if carry is None:
        carry = [r for r in ('grip_left', 'pump_grab') if has_role(gun, r) and lo <= gun.at(gun.slot(r))[2] <= hi]
    carried = {r: gun.at(gun.slot(r)) for r in carry}  # before: a frame under the part moves with its node only once
    squeeze = np.eye(4)
    squeeze[2, 2], squeeze[2, 3] = k, lo / gun.mm * (1 - k)
    s, doc = body.scene, body.doc
    for slot in slots:
        node = doc['nodes'][slot]
        local = np.linalg.inv(gun.to_root(slot)) @ squeeze @ gun.to_root(slot)
        prims = []
        for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']:
            if 'skin' in node or 'targets' in prim:
                raise ValueError(f'{gun.id}: {body.names[slot]} is skinned / morphed')
            attributes = dict(prim['attributes'])
            for name in ('POSITION', 'NORMAL'):
                if name not in attributes:
                    continue
                values = s.floats(attributes[name])
                if name == 'POSITION':
                    values = values @ local[:3, :3].T + local[:3, 3]
                else:
                    values = values @ np.linalg.inv(local[:3, :3])
                    values /= np.maximum(np.linalg.norm(values, axis=1, keepdims=True), 1e-12)
                attributes[name] = body.floats(values, 'VEC3')  # new accessor: shared ones stay
                if name == 'POSITION':
                    doc['accessors'][attributes[name]].update(min=values.astype('<f4').min(0).tolist(),
                                                              max=values.astype('<f4').max(0).tolist())
            prims.append({**prim, 'attributes': attributes})
        mesh = {**doc['meshes'][node['mesh']], 'primitives': prims}
        if sum(n.get('mesh') == node['mesh'] for n in doc['nodes']) > 1:
            doc['meshes'].append(mesh)
            node['mesh'] = len(doc['meshes']) - 1
        else:
            doc['meshes'][node['mesh']] = mesh
    body.rescan()
    out = f'{len(slots)} meshes z {lo:.1f} .. {hi:.1f} x {k:.4f} (rear -> {hi - short:.1f})'
    for role, p in carried.items():
        gun.place(gun.slot(role), [p[0], p[1], lo + (p[2] - lo) * k])
        out += f'; {role} {np.round(gun.at(gun.slot(role)), 1).tolist()}'
    return out


def op_swell(gun: Gun, nodes, by: float, radius: list, z: list):
    """Barrel thickened: vertices under `nodes` whose distance from the bore (muzzle -> breech line) is in `radius`
    [lo, hi] mm and whose root z is in `z` [lo, hi] pushed away from it, the outermost by `by` mm, the rest in
    proportion (polygon keeps its shape). A barrel thinner than its shell is wrapped by the chambered case."""
    body = gun.body
    found = body.find(nodes)
    slots = sorted({k for f in found for k in body.scene.subtree(f) if 'mesh' in body.scene.nodes[k]})
    if not slots:
        raise ValueError(f'{gun.id}: {nodes} matched no mesh')
    muzzle, _, back = bore(gun)
    s, doc = body.scene, body.doc

    def selected(slot, prim):
        M = gun.to_root(slot)
        p = (s.floats(prim['attributes']['POSITION']) @ M[:3, :3].T + M[:3, 3]) * gun.mm
        out = p - muzzle - np.outer((p - muzzle) @ back, back)
        r = np.linalg.norm(out, axis=1)
        mask = (r >= radius[0]) & (r <= radius[1]) & (p[:, 2] >= z[0]) & (p[:, 2] <= z[1])
        return M, p, out, r, mask

    prims_of = {slot: s.doc['meshes'][s.nodes[slot]['mesh']]['primitives'] for slot in slots}
    outer = max((selected(slot, q)[3][selected(slot, q)[4]].max(initial=0) for slot in slots for q in prims_of[slot]))
    if not outer:
        raise ValueError(f'{gun.id}: no vertex {radius} mm off the bore in z {z}')
    moved = 0
    for slot in slots:
        node = doc['nodes'][slot]
        prims = []
        for prim in prims_of[slot]:
            M, p, out, _, mask = selected(slot, prim)
            if not mask.any():
                prims.append(prim)
                continue
            if 'skin' in node or 'targets' in prim:
                raise ValueError(f'{gun.id}: {body.names[slot]} is skinned / morphed')
            p[mask] += out[mask] * (by / outer)
            values = s.floats(prim['attributes']['POSITION']).copy()
            inverse = np.linalg.inv(M)
            values[mask] = (p[mask] / gun.mm) @ inverse[:3, :3].T + inverse[:3, 3]
            accessor = body.floats(values, 'VEC3')  # new accessor: shared ones stay
            doc['accessors'][accessor].update(min=values.astype('<f4').min(0).tolist(),
                                              max=values.astype('<f4').max(0).tolist())
            prims.append({**prim, 'attributes': {**prim['attributes'], 'POSITION': accessor}})
            moved += int(mask.sum())
        mesh = {**doc['meshes'][node['mesh']], 'primitives': prims}
        if sum(n.get('mesh') == node['mesh'] for n in doc['nodes']) > 1:
            doc['meshes'].append(mesh)
            node['mesh'] = len(doc['meshes']) - 1
        else:
            doc['meshes'][node['mesh']] = mesh
    body.rescan()
    return f'{moved} vertices pushed off the bore, radius {outer:.2f} -> {outer + by:.2f} mm (z {z})'


def op_flip(gun: Gun, node: str, at):
    """Winding of the triangle of `node` (Body.find pattern, one mesh) nearest `at` (mm) reversed."""
    body = gun.body
    slot, = (k for k in body.find(node) if 'mesh' in body.scene.nodes[k])
    prim, = body.doc['meshes'][body.doc['nodes'][slot]['mesh']]['primitives']
    M = gun.to_root(slot)
    points = (body.scene.floats(prim['attributes']['POSITION']) @ M[:3, :3].T + M[:3, 3]) * gun.mm
    tris = np.asarray(body.scene.triangles(prim)).reshape(-1, 3).copy()
    a, b, c = (points[tris[:, i]] for i in range(3))
    normal = np.cross(b - a, c - a)
    area = np.linalg.norm(normal, axis=1)
    normal /= np.maximum(area, 1e-12)[:, None]
    p = np.asarray(at, float)
    height = np.abs(((p - a) * normal).sum(1))
    edges = np.stack([(np.cross(v - u, p - u) * normal).sum(1) for u, v in ((a, b), (b, c), (c, a))])
    over = (edges.min(0) >= -0.02 * area) & (area > 1e-9)
    k = int(np.argmin(np.where(over, height, np.inf)))
    if not over[k] or height[k] > 0.5:
        raise ValueError(f'{gun.id}: no triangle of {node} within 0.5 mm of {at}')
    tris[k] = tris[k][[0, 2, 1]]
    prim['indices'] = body.indices(tris)
    body.rescan()
    return f'triangle {k} of {body.names[slot]} ({area[k] / 2:.1f} mm2) reversed'


def op_fix_mag(gun: Gun, mag: str, name: str = 'fixed magazine'):
    """Magazine `mag` model as drawn at mag_socket -> fixed part `name` under the root (clip-loaded box)."""
    from malib.gltf import Gltf
    definition, file = magazine_file(mag)
    model = Gltf(file)
    world = model.world()
    mount = next(i for i, n in enumerate(model.nodes) if (n.get('extras') or {}).get('mineassaultRole') == 'mount')
    scale = metres_per_unit(definition) / gun.body.metres
    at = gun.to_root(gun.slot('mag_socket')) @ np.diag([scale, scale, scale, 1]) @ np.linalg.inv(world[mount])
    doc = gun.body.doc
    grafted = gun.body.graft(file)
    for k, (mesh, matrix) in enumerate(grafted):
        t, r, s = decompose(at @ np.asarray(matrix, float).reshape(4, 4).T)
        doc['nodes'].append({'name': name if len(grafted) == 1 else f'{name} {k}', 'mesh': mesh, 'translation': t.tolist(),
                             'rotation': r.tolist(), 'scale': s.tolist()})
        doc['nodes'][gun.body.root].setdefault('children', []).append(len(doc['nodes']) - 1)
    gun.body.rescan()
    return f'{mag}: {len(grafted)} meshes fixed to the gun'


def op_mag_rounds(gun: Gun, mag: str, calibre: dict, colours: list, rounds: list, texture: str):
    """Live rounds `rounds` ([x, y, z of the rim, nose-up deg], mm / model axes, top first) in magazine `mag`: nodes
    `ma_round_<n>` + def `roundNodes`; `colours` = `cartridge.strip`, written to `texture` (rl)."""
    from malib.cartridge import cartridge, strip
    from malib.sketchfab import Body
    definition, file = magazine_file(mag)
    if definition.get('roundNodes'):
        raise ValueError(f'{mag}: roundNodes exist')
    ns, path = mag.split(':', 1)
    def_file = next(PACKS.glob(f'*/mineassault/{ns}/magazines/{path}.json'))
    body = Body(pending(gun, file), metres_per_unit(definition))
    mm, doc = body.metres * 1000, body.doc
    points, normals, uv, tris = cartridge(calibre)
    texture_ns, rel = texture.split(':', 1)
    doc['images'].append({'uri': f'../{rel}', 'mimeType': 'image/png', 'extras': {'resourceLocation': texture}})
    doc['textures'].append({'source': len(doc['images']) - 1, 'sampler': 0})
    doc['materials'].append({'name': 'round', 'pbrMetallicRoughness': {
        'baseColorTexture': {'index': len(doc['textures']) - 1}, 'metallicFactor': 0.5, 'roughnessFactor': 0.5}})
    position = body.floats(points / mm, 'VEC3')
    doc['accessors'][position].update(min=(points / mm).astype('<f4').min(0).tolist(),
                                      max=(points / mm).astype('<f4').max(0).tolist())
    doc['meshes'].append({'name': 'round', 'primitives': [{
        'attributes': {'POSITION': position, 'NORMAL': body.floats(normals, 'VEC3'), 'TEXCOORD_0': body.floats(uv, 'VEC2')},
        'indices': body.indices(tris), 'material': len(doc['materials']) - 1}]})
    inverse = np.linalg.inv(body.scene.world[body.root])
    for i, (x, y, z, up) in enumerate(rounds, 1):
        a = np.radians(up)
        world = np.eye(4)
        world[:3, :3] = np.array([[-1, 0, 0], [0, np.cos(a), np.sin(a)], [0, np.sin(a), -np.cos(a)]])
        world[:3, 3] = np.array([x, y, z]) / mm
        t, r, s = decompose(inverse @ world)
        doc['nodes'].append({'name': f'ma_round_{i}', 'mesh': len(doc['meshes']) - 1, 'translation': t.tolist(),
                             'rotation': r.tolist(), 'scale': s.tolist()})
        doc['nodes'][body.root].setdefault('children', []).append(len(doc['nodes']) - 1)
    definition['roundNodes'] = {f'ma_round_{i}': i - 1 for i in range(1, len(rounds) + 1)}
    gun.extra[file] = body.encode()
    gun.extra[def_file] = (json.dumps(definition, indent=2, ensure_ascii=False) + '\n').encode()
    gun.extra[next(p for p in file.parents if p.parent == PACKS) / 'assets' / texture_ns / rel] = strip(colours)
    return f'{mag}: {len(rounds)} rounds x {len(tris)} tris'


OPS = {'frame': op_frame, 'hip-bar': op_hip_bar, 'fix-mag': op_fix_mag, 'muzzle-device': op_muzzle_device, 'part': op_part, 'selector': op_selector, 'irons': op_irons, 'post': op_post,
       'grip-trigger': op_grip_trigger, 'def': op_def, 'leaf': op_leaf, 'drop': op_drop, 'extras': op_extras, 'move': op_move, 'scale': op_scale, 'cut': op_cut, 'selector-data': op_selector_data, 'mag-scale': op_mag_scale, 'turn': op_turn, 'well': op_well, 'mag-base': op_mag_base, 'release': op_release, 'stroke': op_stroke, 'piece': op_piece, 'belt-mouth': op_belt_mouth, 'box-lid': op_box_lid, 'reparent': op_reparent, 'prune': op_prune, 'unlink': op_unlink, 'dedupe': op_dedupe, 'trs': op_trs,
       'held-round': op_held_round, 'rescale': op_rescale, 'round-ring': op_round_ring, 'copy': op_copy, 'gate': op_gate, 'pump-stop': op_pump_stop, 'chamber': op_chamber,
       'chamber-seat': op_chamber_seat, 'port': op_port, 'bolt-body': op_bolt_body, 'round-frames': op_round_frames,
       'squeeze': op_squeeze, 'swell': op_swell, 'backing': op_backing, 'flip': op_flip,
       'mag-rounds': op_mag_rounds, 'mag-turn': op_mag_turn, 'stow': op_stow, 'stow-open': op_stow_open,
       'butt-plate': op_butt_plate, 'barrel': op_barrel}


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
            out.write(json.dumps({'gun': f'{short_name(gun.pack.name)}/{gun.id}', **o,
                                  'time': datetime.now(timezone.utc).isoformat(timespec='seconds')}) + '\n')
    return log + ['  written; arm gate: gradlew test --tests *ArmGateTest -ParmGateUpdate=' + gun.id]


def short_name(pack: str) -> str:
    return pack.removeprefix('ma_defaults_')


def restore_last(gun: Gun):
    for path, backup in gun.written:
        if backup is not None:
            shutil.copy2(backup, path)
        else:
            path.unlink()


def replay(pack: str, guns: list[str], write: bool) -> list[str]:
    """Journal ops of `pack` (every gun, or `guns`: `gun` or `<pack short name>/<gun>`) re-applied in order (after a
    rebuild of the pack). The journal's pack picks the gun (ids repeat across packs; old lines name the id only)."""
    out = []
    short = short_name(pack)
    entries = [json.loads(l) for l in (JOURNAL / f'{pack}.jsonl').read_text().splitlines() if l.strip()]
    ids = [e['gun'].rpartition('/')[2] for e in entries]
    for gun in dict.fromkeys(ids):
        if guns and gun not in guns and f'{short}/{gun}' not in guns:
            continue
        ops = [{k: v for k, v in e.items() if k not in ('gun', 'time')} for e, i in zip(entries, ids) if i == gun]
        out += apply(f'{short}/{gun}', ops, write, force=True, journal=False)
    return out


def check_gun(path: Path) -> tuple[list[str], list[str]] | None:
    """Errors, warnings; None: no model."""
    definition = json.loads(path.read_text())
    if 'model' not in definition:
        return None
    pack = next(p for p in path.parents if p.parent == PACKS)
    glb = pack / 'assets' / definition['model'].replace(':', '/', 1)
    errors, warnings = assetcheck.iron_sight(glb, definition)
    rig_errors, rig_warnings = assetcheck.gun_rig(glb, definition)
    return errors + rig_errors, warnings + rig_warnings


def check_command(guns: list[str], quiet: bool) -> bool:
    clean = True
    paths = sorted(PACKS.glob('ma_defaults_*/mineassault/*/guns/*.json'))
    unknown = set(guns) - {path.stem for path in paths}
    if unknown:
        raise SystemExit(f'no such gun: {", ".join(sorted(unknown))}')
    paths = [path for path in paths if not guns or path.stem in guns]
    with Pool(min(6, len(paths))) as pool:
        for path, found in zip(paths, pool.imap(check_gun, paths)):
            if found is None:
                continue
            errors, warnings = found
            clean &= not errors
            if errors or (warnings and not quiet):
                pack = next(p for p in path.parents if p.parent == PACKS).name
                print(f'{pack[len("ma_defaults_"):]}/{path.stem}: ' + '; '.join(
                    [f'ERROR {e}' for e in errors] + ([] if quiet else [f'warn {w}' for w in warnings])), flush=True)
    return clean
