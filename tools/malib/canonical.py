"""T1 legacy MAPack -> canonical semantic-rig incoming candidate. Legacy geometry baked as the HEAD runtime resolved it;
animations split per action (`clips`)."""
from __future__ import annotations

from collections import defaultdict
import json
import math
import os
from pathlib import Path
import re
import shutil

import numpy as np

from malib import holomag, legacy
from malib.glbedit import Glb
from malib.gltf import Gltf
from malib.rig import ARM_BASIS, FIST_LOCAL, ROOT

CONTENT = ROOT / 'content'
MOD_NAMESPACES = {'minecraft', 'mineassault', 'wflib', 'neoforge'}
KEPT_REQUIRES = {'ma_synth', 'ma_motions'}
KINDS = ('guns', 'attachments', 'magazines', 'rounds', 'calibres', 'motions', 'tags')
REF = re.compile(r'^#?([a-z0-9_.-]+):([a-z0-9_./-]+)$')
ARM_MODEL = re.compile(r'^(left|right)Arm\w*Model$')
DROPPED_NODES = {'flashModel', 'mwArmStatic'}
MAG_NODES = ('ammoModel', 'mag_standard')
GRIP_ARMS = {'grip_right': 'rightArmModel', 'grip_left': 'leftArmModel'}


def write_bytes(path: Path, data: bytes):
    """Output trees hardlink their sources: unlink first, never write through a link."""
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists() or path.is_symlink():
        path.unlink()
    path.write_bytes(data)


def write_json(path: Path, value, indent=None):
    write_bytes(path, (json.dumps(value, indent=indent, ensure_ascii=False) + ('\n' if indent else '')).encode())


def link_tree(source: Path, target: Path):
    shutil.copytree(source, target, copy_function=os.link, symlinks=False)


class Pack:
    def __init__(self, directory: Path):
        self.dir = directory
        self.meta = json.loads((directory / 'pack.mcmeta').read_text())
        self.id = self.meta['mineassault']['id']
        self.defs = {}
        base = directory / 'mineassault'
        for ns_dir in sorted(p for p in base.iterdir() if p.is_dir()) if base.is_dir() else []:
            for kind in KINDS:
                root = ns_dir / kind
                if not root.is_dir():
                    continue
                for file in sorted(root.rglob('*.json')):
                    ident = f'{ns_dir.name}:{file.relative_to(root).with_suffix("").as_posix()}'
                    self.defs[ident] = (kind, file)
        self.namespaces = sorted({i.split(':')[0] for i in self.defs})

    def asset(self, ns, rel):
        path = self.dir / 'assets' / ns / rel
        return path if path.is_file() else None

    def sounds(self, ns):
        path = self.dir / 'assets' / ns / 'sounds.json'
        return json.loads(path.read_text()) if path.is_file() else {}


class Repo:
    """Every installed pack; T1 first so a T1 copy of an id wins."""

    def __init__(self, packs):
        self.packs = packs
        self.owner = {}
        for pack in packs:
            for ident in pack.defs:
                self.owner.setdefault(ident, pack)

    def asset_owner(self, ns, rel, prefer):
        for pack in [prefer] + [p for p in self.packs if p is not prefer]:
            if pack.asset(ns, rel):
                return pack
        return None

    def sound_owner(self, ns, key, prefer):
        for pack in [prefer] + [p for p in self.packs if p is not prefer]:
            if key in pack.sounds(ns):
                return pack
        return None


# ---------------------------------------------------------------------------------------------------- vendoring

class Vendor:
    """Foreign defs / assets / sound events a T1 pack uses -> copies under its own namespace."""

    def __init__(self, repo: Repo, pack: Pack, out: Path, namespace: str):
        self.repo, self.pack, self.out, self.ns = repo, pack, out, namespace
        self.renamed = {}
        self.copied_defs = []
        self.sound_events = {}
        self.lang = {}

    def foreign(self, owner):
        return owner is not None and owner is not self.pack and owner.id not in KEPT_REQUIRES

    def rename(self, ident):
        ns, path = ident.split(':', 1)
        return f'{self.ns}:{path}'

    def visit(self, value):
        """Walk a def; copy every foreign reference it names (recursively for defs)."""
        if isinstance(value, dict):
            for v in value.values():
                self.visit(v)
        elif isinstance(value, list):
            for v in value:
                self.visit(v)
        elif isinstance(value, str):
            self.reference(value)

    def reference(self, text):
        m = REF.match(text)
        if not m or m.group(1) in MOD_NAMESPACES:
            return
        ns, path = m.group(1), m.group(2)
        ident = f'{ns}:{path}'
        if ident in self.renamed:
            return
        owner = self.repo.owner.get(ident)
        if owner is not None:
            if self.foreign(owner):
                self.vendor_def(owner, ident)
            return
        for rel in (path, path + '.png'):
            asset_owner = self.repo.asset_owner(ns, rel, self.pack)
            if asset_owner is not None:
                if self.foreign(asset_owner):
                    self.vendor_asset(asset_owner, ns, rel, ident)
                return
        sound_owner = self.repo.sound_owner(ns, path, self.pack)
        if self.foreign(sound_owner):
            self.vendor_sound(sound_owner, ns, path)

    def vendor_def(self, owner, ident):
        new = self.rename(ident)
        if new in self.pack.defs:
            raise ValueError(f'{self.pack.id}: vendored {ident} collides with {new}')
        self.renamed[ident] = new
        kind, file = owner.defs[ident]
        value = json.loads(file.read_text())
        self.copied_defs.append((kind, new, value))
        ns, path = ident.split(':', 1)
        item = owner.asset(ns, f'models/item/{path}.json')
        if item:
            self.renamed[f'{ns}:item/{path}'] = f'{self.ns}:item/{path}'
            self.vendor_asset(owner, ns, f'models/item/{path}.json', None)
            self.vendor_asset(owner, ns, f'textures/item/{path}.png', None, optional=True)
        lang = owner.dir / 'assets' / ns / 'lang' / 'en_us.json'
        key = f'item.{ns}.{path.replace("/", ".")}'
        if lang.is_file():
            names = json.loads(lang.read_text())
            if key in names:
                self.lang[f'item.{self.ns}.{path.replace("/", ".")}'] = names[key]
        self.visit(value)
        if kind == 'calibres':
            for round_id, (round_kind, round_file) in owner.defs.items():
                if round_kind == 'rounds' and round_id not in self.renamed \
                        and json.loads(round_file.read_text()).get('calibre') == ident:
                    self.vendor_def(owner, round_id)

    def vendor_asset(self, owner, ns, rel, ident, optional=False):
        source = owner.asset(ns, rel)
        if source is None:
            if optional:
                return
            raise ValueError(f'{ns}:{rel} missing in {owner.id}')
        if ident is not None:
            self.renamed[ident] = self.rename(ident)
        target = self.out / 'assets' / self.ns / rel
        if target.exists():
            return
        if source.suffix == '.glb':
            glb = Glb(source)
            for image in glb.doc.get('images', []):
                location = (image.get('extras') or {}).get('resourceLocation')
                if location:
                    self.reference(location)
                    image['extras']['resourceLocation'] = self.renamed.get(location, location)
            write_bytes(target, glb.encode())
        elif source.suffix == '.json':
            value = json.loads(source.read_text())
            self.visit(value)
            write_json(target, rewrite(value, self.renamed))
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            os.link(source, target)

    def vendor_sound(self, owner, ns, key):
        ident = f'{ns}:{key}'
        self.renamed[ident] = self.rename(ident)
        entry = json.loads(json.dumps(owner.sounds(ns)[key]))
        for sound in entry.get('sounds', []):
            name = sound['name'] if isinstance(sound, dict) else sound
            sns, spath = name.split(':', 1) if ':' in name else ('minecraft', name)
            if sns in MOD_NAMESPACES:
                continue
            self.vendor_asset(owner, sns, f'sounds/{spath}.ogg', None)
            renamed = f'{self.ns}:{spath}'
            if isinstance(sound, dict):
                sound['name'] = renamed
            else:
                entry['sounds'][entry['sounds'].index(sound)] = renamed
        self.sound_events[key] = entry

    def finish(self):
        for kind, ident, value in self.copied_defs:
            ns, path = ident.split(':', 1)
            write_json(self.out / 'mineassault' / ns / kind / f'{path}.json', rewrite(value, self.renamed), 1)
        if self.sound_events:
            path = self.out / 'assets' / self.ns / 'sounds.json'
            sounds = json.loads(path.read_text()) if path.is_file() else {}
            for key, entry in self.sound_events.items():
                sounds.setdefault(key, entry)
            write_json(path, sounds, 1)
        if self.lang:
            path = self.out / 'assets' / self.ns / 'lang' / 'en_us.json'
            names = json.loads(path.read_text()) if path.is_file() else {}
            for key, name in self.lang.items():
                names.setdefault(key, name)
            write_json(path, names, 1)


def rewrite(value, renamed):
    if isinstance(value, dict):
        return {rewrite(k, renamed): rewrite(v, renamed) for k, v in value.items()}
    if isinstance(value, list):
        return [rewrite(v, renamed) for v in value]
    if isinstance(value, str):
        tag = value.startswith('#')
        body = value[1:] if tag else value
        if body in renamed:
            return ('#' if tag else '') + renamed[body]
    return value


# ---------------------------------------------------------------------------------------------------- frames

def orthonormal(m):
    """Rotation of an affine matrix (columns normalised, Gram-Schmidt); translation kept."""
    out = np.eye(4)
    x = m[:3, 0] / np.linalg.norm(m[:3, 0])
    y = m[:3, 1] - (m[:3, 1] @ x) * x
    y /= np.linalg.norm(y)
    z = np.cross(x, y)
    if z @ m[:3, 2] < 0:
        raise ValueError('mirrored frame')
    out[:3, :3] = np.column_stack((x, y, z))
    out[:3, 3] = m[:3, 3]
    return out


def frame(origin, forward, up):
    """-Z = forward, +Y = up (orthogonalised)."""
    z = -np.asarray(forward, dtype=np.float64)
    z /= np.linalg.norm(z)
    y = np.asarray(up, dtype=np.float64) - (np.asarray(up) @ z) * z
    y /= np.linalg.norm(y)
    out = np.eye(4)
    out[:3, :3] = np.column_stack((np.cross(y, z), y, z))
    out[:3, 3] = origin
    return out


def degenerate(m):
    columns = m[:3, :3] / np.maximum(np.linalg.norm(m[:3, :3], axis=0), 1e-12)
    return abs(np.linalg.det(columns)) < 1e-3


def hand_frame(arm_world):
    m = arm_world[:3, :3] / np.linalg.norm(arm_world[:3, :3], axis=0) @ ARM_BASIS
    y = m[:, 1] / np.linalg.norm(m[:, 1])
    x = m[:, 0] - (m[:, 0] @ y) * y
    x /= np.linalg.norm(x)
    out = np.eye(4)
    out[:3, :3] = np.column_stack((x, y, np.cross(x, y)))
    out[:3, 3] = (arm_world @ np.r_[FIST_LOCAL, 1])[:3]
    return out


def uniform(local, label):
    """Role frames need uniform scale: parent scale carried by the local is replaced by its mean."""
    t, scale = local[:3, 3], np.linalg.norm(local[:3, :3], axis=0)
    if scale.max() / scale.min() > 1 + 1e-3:
        r = local[:3, :3] / scale
        k = float(np.cbrt(np.prod(scale)))
        local = np.eye(4)
        local[:3, :3] = r * k
        local[:3, 3] = t
        legacy.note('nonuniform-parent', label)
    return local


# ---------------------------------------------------------------------------------------------------- model rigging

def is_similarity(m, tolerance=1e-4):
    scale = np.linalg.norm(m[:3, :3], axis=0)
    if scale.min() < 1e-9 or scale.max() / scale.min() > 1 + tolerance:
        return False
    r = m[:3, :3] / scale
    return np.abs(r.T @ r - np.eye(3)).max() < tolerance and np.linalg.det(r) > 0


def trs_tracks(locals_):
    """4x4 locals -> translation, rotation (sign-continuous), scale arrays."""
    from malib.gltf import decompose
    ts, rs, ss = [], [], []
    for m in locals_:
        tr, q, sc = decompose(m)
        if rs and np.dot(rs[-1], q) < 0:
            q = -q
        ts.append(tr)
        rs.append(q)
        ss.append(sc)
    return np.array(ts), np.array(rs), np.array(ss)


class Rigger:
    """One model: evaluator over the source GLB + editable copy. Original slots keep their indices until prune."""

    def __init__(self, path: Path):
        self.src = Gltf(path)
        self.glb = Glb(path)
        self.count = len(self.src.nodes)
        self.names = [a.get('name') for a in self.glb.doc.get('animations', [])]
        self.clips = list(range(len(self.names)))
        self.animated = {clip: {node for node, _ in self.src.animation(clip)} for clip in self.clips}
        for node in self.glb.nodes:
            extras = node.get('extras') or {}
            if extras.pop('mineassaultMotionContact', None) is not None and not extras:
                node.pop('extras')
        roots = [i for i, n in enumerate(self.glb.nodes) if (n.get('extras') or {}).get('mineassaultRole') == 'root']
        self.root = roots[0] if roots else self.glb.wrap_root('ma_root', {'mineassaultRole': 'root'})
        self._worlds = {}
        self.static_nodes = {}

    def world(self, clip=None, time=0.0):
        key = (clip, round(float(time), 6))
        if key not in self._worlds:
            if len(self._worlds) > 4096:
                self._worlds.clear()
            self._worlds[key] = self.src.world(clip, time)
        return self._worlds[key]

    def times(self, clip):
        keys = set()
        for times, _, _ in self.src.animation(clip).values():
            keys.update(float(x) for x in times)
        return np.array(sorted(keys))

    def ancestors(self, slot):
        return list(self.src.ancestors(slot))

    def static_parent(self, slot, reference, removed=frozenset(), hidden=frozenset()):
        """Nearest ancestor-or-self with a similarity world, outside removed / hidden subtrees; else the root."""
        chain = self.ancestors(slot)
        blocked = set()
        for i, a in enumerate(chain):
            if a in removed or a in hidden:
                blocked = set(chain[i:])
        for a in chain:
            if a not in blocked and is_similarity(reference[a]):
                return a
        return self.root

    def parent_world(self, parent, reference):
        return np.eye(4) if parent == self.root else reference[parent]

    def add_static(self, name, extras, parent, desired, reference):
        local = np.linalg.inv(self.parent_world(parent, reference)) @ desired
        slot = self.glb.add_node(name, parent, local, extras)
        self.static_nodes[slot] = (parent, desired)
        return slot

    def add_follower(self, name, extras, desired_at, sources):
        """Under the root; each clip animating any of {@code sources}' ancestors gets baked TRS tracks."""
        rest = desired_at(None, 0.0)
        slot = self.glb.add_node(name, self.root, rest, extras)
        chain = set()
        for source in sources:
            chain.update(self.ancestors(source))
        for clip in self.clips:
            if not chain & self.animated[clip]:
                continue
            times = self.times(clip)
            tracks = trs_tracks([desired_at(clip, x) for x in times])
            for path, values in zip(('translation', 'rotation', 'scale'), tracks):
                self.glb.add_channel(clip, slot, path, times, values)
        return slot

    def detach_mesh(self, slot):
        """Mesh of {@code slot} moved to a new identity child (hideable without hiding the node's subtree)."""
        node = self.glb.nodes[slot]
        mesh = node.pop('mesh')
        child = self.glb.add_node(f'{node.get("name")}__mesh', slot, np.eye(4))
        self.glb.nodes[child]['mesh'] = mesh
        return child

    def prune(self, protected_names):
        """Arm stand-ins + dropped nodes removed; then meshless unprotected leaves, repeatedly."""
        nodes = self.glb.nodes
        removed = set()
        for slot, node in enumerate(nodes):
            name = node.get('name') or ''
            if ARM_MODEL.match(name) or name in DROPPED_NODES:
                stack = [slot]
                while stack:
                    s = stack.pop()
                    removed.add(s)
                    stack.extend(nodes[s].get('children', []))
        joints = {j for skin in self.glb.doc.get('skins', []) for j in skin['joints']}
        changed = True
        while changed:
            changed = False
            for slot, node in enumerate(nodes):
                if slot in removed or slot == self.root or 'mesh' in node or slot in joints or node.get('extras'):
                    continue
                if node.get('name') in protected_names:
                    continue
                if all(c in removed for c in node.get('children', [])):
                    removed.add(slot)
                    changed = True
        self.glb.remove(removed)
        return removed


# ---------------------------------------------------------------------------------------------------- legacy reads

U = 0.09375


def metres_per_unit(definition):
    third = (definition.get('display') or {}).get('thirdPerson')
    return U * (third['scale'][0] if third else 1.0)


def segments(definition, action):
    value = (definition.get('animations') or {}).get(action)
    if value is None:
        return None
    return value if isinstance(value, list) else [value]


def reference_pose(definition, clips):
    """GunAnimator.reference: aim held at its end, else idle at its start."""
    aim = segments(definition, 'aim')
    if aim:
        seg = aim[-1]
        time = seg['start'] if seg.get('reverse') else seg['end']
    else:
        idle = segments(definition, 'idle')
        if not idle:
            return None, 0.0
        seg = idle[0]
        time = seg['end'] if seg.get('reverse') else seg['start']
    return (seg['clip'], float(time)) if seg['clip'] in clips else (None, 0.0)


def points_under(rigger, slot, world):
    points = []
    for s in rigger.src.descendants(slot):
        node = rigger.src.nodes[s]
        if 'mesh' in node:
            lo, hi = rigger.src.mesh_bounds(node['mesh'])
            corners = np.array([[lo[0] if k & 1 == 0 else hi[0], lo[1] if k & 2 == 0 else hi[1],
                                 lo[2] if k & 4 == 0 else hi[2], 1] for k in range(8)])
            points.append((corners @ world[s].T)[:, :3])
    return np.concatenate(points) if points else None


def top_front(points, axes):
    """Feature of a point cloud in a frame's axes: centre x, max y, min z (front = -Z)."""
    local = (np.c_[points, np.ones(len(points))] @ np.linalg.inv(axes).T)[:, :3]
    feature = np.array([(local[:, 0].min() + local[:, 0].max()) / 2, local[:, 1].max(), local[:, 2].min(), 1])
    return (axes @ feature)[:3]


class GunPlan:
    """Legacy-resolved frames of one gun def in its model (reference pose, model units)."""

    def __init__(self, ident, definition, rigger: Rigger, mags, attachments):
        self.id, self.d, self.rig = ident, definition, rigger
        src = rigger.src
        self.mpu = metres_per_unit(definition)
        self.clip, self.time = reference_pose(definition, set(rigger.names))
        world = rigger.world(self.clip, self.time)
        self.world = world
        aim_name = (definition.get('ads') or {}).get('aimNode')
        if aim_name is None or aim_name not in src.by_name:
            raise ValueError(f'{ident}: no ads.aimNode frame')
        self.aim_slot = src.slot(aim_name)
        aim = world[self.aim_slot]
        self.vm = legacy.viewmodel(definition.get('viewmodel'))
        view = legacy.aligned(self.vm, aim)
        self.view = view
        eye, forward, up = legacy.view_line(view)
        self.forward, self.up = forward, up
        self.axes = frame(aim[:3, 3], forward, up)
        rear = aim[:3, 3]
        muzzle = world[src.slot('socket_muzzle')][:3, 3]
        reach = max(float((muzzle - rear) @ forward), 0.1 / self.mpu)
        self.frames = {
            'sight_rear': frame(rear, forward, up),
            'sight_front': frame(rear + forward * reach, forward, up),
            'cheek': frame(eye, forward, up),
        }
        if 'socket_breech' in src.by_name:
            breech = world[src.slot('socket_breech')][:3, 3]
        else:
            breech = muzzle - forward * float((muzzle - eye) @ forward)
            legacy.note('synth-breech', ident)
        bore = muzzle - breech
        bore /= np.linalg.norm(bore)
        if math.degrees(math.acos(min(1.0, float(bore @ forward)))) > 3:
            legacy.note('bore-vs-sight>3deg', f'{ident}: {math.degrees(math.acos(min(1.0, float(bore @ forward)))):.1f}')
        self.breech, self.bore = breech, bore
        self.frames['breech'] = frame(breech, bore, up)
        self.frames['muzzle'] = frame(muzzle, bore, up)
        right = np.cross(forward, up)
        if 'socket_eject' in src.by_name:
            self.frames['eject'] = frame(world[src.slot('socket_eject')][:3, 3], forward, up)
        else:
            self.frames['eject'] = frame(breech + bore * 0.05 / self.mpu + right * 0.015 / self.mpu, forward, up)
            legacy.note('synth-eject', ident)
        hidden = list(definition.get('hide') or [])
        points = legacy.body_points(src, world, hidden)
        if len(points) == 0:
            raise ValueError(f'{ident}: no body meshes')
        butt, self.length = legacy.butt(points, view, self.mpu)
        hold = (definition.get('pose') or {}).get('hold')
        self.pistol = hold == 'pistol' or hold is None and self.length < legacy.STOCKED_M
        if not self.pistol:
            self.frames['butt'] = frame(butt, forward, up)
        self.body = points
        feed = next(iter(definition['feed']))
        self.feed = feed
        self.mag_slot = next((src.slot(n) for n in MAG_NODES if n in src.by_name), None)
        if feed in ('magazine', 'belt'):
            if self.mag_slot is not None:
                mag_points = points_under(rigger, self.mag_slot, world)
                anchor = world[self.mag_slot][:3, 3] if mag_points is None else top_front(mag_points, self.axes)
            else:
                anchor = self._below_breech(points)
                legacy.note('synth-mag-socket', ident)
            self.mag_frame = frame(anchor, forward, up)
            if feed == 'belt':
                self.frames['belt_feed'] = frame(breech + bore * 0.03 / self.mpu, forward, up)
        internal = definition['feed'].get('internal') or {}
        self.per_round = feed == 'internal' and internal.get('perRound', True)
        if self.per_round:
            self.frames['load_socket'] = self.frames['eject']
        if definition.get('bipod'):
            local = (np.c_[points, np.ones(len(points))] @ np.linalg.inv(self.axes).T)[:, :3]
            front = local[:, 2].min() + 0.25 * (local[:, 2].max() - local[:, 2].min())
            low = local[:, 1].min()
            span, drop = 0.12 / self.mpu, 0.25 / self.mpu
            for role, x, y in (('bipod', 0, low), ('bipod_left_contact', -span, low - drop),
                               ('bipod_right_contact', span, low - drop)):
                self.frames[role] = frame((self.axes @ [x, y, front, 1])[:3], forward, up)
            legacy.note('synth-bipod', ident)
        self.arms = {role: src.slot(arm) for role, arm in GRIP_ARMS.items()
                     if arm in src.by_name and not degenerate(world[src.slot(arm)])}
        self.span = float(np.ptp((np.c_[points, np.ones(len(points))] @ np.linalg.inv(self.axes).T)[:, 2]))

    def relative(self, desired):
        """Frame in gun axes, positions per unit body length (pack-average hand placement)."""
        out = np.linalg.inv(self.axes) @ desired
        out[:3, 3] /= self.span
        return out

    def absolute(self, relative):
        out = relative.copy()
        out[:3, 3] *= self.span
        return self.axes @ out

    def _below_breech(self, points):
        local = (np.c_[points, np.ones(len(points))] @ np.linalg.inv(self.axes).T)[:, :3]
        b = np.linalg.inv(self.axes) @ np.r_[self.breech, 1]
        return (self.axes @ [0, local[:, 1].min(), b[2], 1])[:3]

    def slot_frame(self, slot_def, placement, default_node='gunModel'):
        """Legacy MountRender frame (gun model space) of a non-rail slot before the attachment's mount frame."""
        src = self.rig.src
        node = (placement or {}).get('node') or slot_def.get('node') or default_node
        base = self.world[src.slot(node)] if node in src.by_name else np.eye(4)
        out = base @ legacy.mw(slot_def.get('transform'))
        if placement:
            out = out @ legacy.mw(placement.get('transform'))
        return out, (src.slot(node) if node in src.by_name else None)

    def rail_frames(self, rail_name, slot_def, placement=None):
        """Legacy rail start / end frames (node rotation at the rail points) x slot transform; declared length."""
        src = self.rig.src
        rail = self.d['rails'][rail_name]
        node = (placement or {}).get('node') or slot_def.get('node') or 'gunModel'
        rotation = self.world[src.slot(node)] if node in src.by_name else np.eye(4)
        start = self.world[src.slot(rail['start'])][:3, 3]
        end = self.world[src.slot(rail['end'])][:3, 3]
        length_units = rail['length'] / (self.mpu * 1000)
        direction = (end - start) / np.linalg.norm(end - start)
        legacy_start = rotation.copy()
        legacy_start[:3, 3] = start
        legacy_start = legacy_start @ legacy.mw(slot_def.get('transform'))
        origin = legacy_start[:3, 3]
        canonical_start = frame(origin, direction, self.up)
        canonical_end = frame(origin + direction * length_units, direction, self.up)
        return canonical_start, canonical_end, legacy_start


# ---------------------------------------------------------------------------------------------------- fitting

def similarity_parts(m):
    scale = float(np.cbrt(abs(np.linalg.det(m[:3, :3]))))
    return m[:3, 3], legacy.rotation_of(m), scale


def average(matrices):
    """Similarity mean: translation mean, chordal rotation mean, geometric scale mean."""
    ts, rs, ss = zip(*(similarity_parts(m) for m in matrices))
    u, _, vt = np.linalg.svd(sum(rs))
    r = u @ vt
    if np.linalg.det(r) < 0:
        u[:, -1] *= -1
        r = u @ vt
    out = np.eye(4)
    out[:3, :3] = r * float(np.exp(np.mean(np.log(ss))))
    out[:3, 3] = np.mean(ts, axis=0)
    return out


def scaling(k):
    return np.diag([k, k, k, 1.0])


class Seat:
    """Legacy seating of one child model in one parent socket: {@code L} child model -> parent model units."""

    def __init__(self, socket, child, legacy_frame, ratio, initial, fixed=False, gun=None, path=None,
                 weight=1.0, parent_mm=1.0):
        self.socket, self.child, self.L, self.r = socket, child, legacy_frame, ratio
        self.initial, self.fixed, self.gun, self.path = initial, fixed, gun, path
        self.weight, self.parent_mm = weight, parent_mm


def distance(a, b, unit_mm):
    """Seat-scale dissimilarity, mm: origin offset + 50 mm per radian + 50 mm per e-fold of scale."""
    ta, ra, sa = similarity_parts(a)
    tb, rb, sb = similarity_parts(b)
    angle = math.acos(max(-1.0, min(1.0, (np.trace(ra.T @ rb) - 1) / 2)))
    return float(np.linalg.norm(ta - tb)) * unit_mm + 50 * angle + 50 * abs(math.log(sa / sb))


def medoid(candidates, weights, unit_mm):
    if len(candidates) == 1:
        return candidates[0]
    costs = [sum(w * distance(c, o, unit_mm) for o, w in zip(candidates, weights)) for c in candidates]
    return candidates[int(np.argmin(costs))]


def clamp_mount(mount, points):
    """MOUNT origin kept on the attachment's own bounds (its axes): broken legacy offsets never float a part."""
    unit = mount.copy()
    unit[:3, :3] /= np.linalg.norm(unit[:3, :3], axis=0)
    local = (np.c_[points, np.ones(len(points))] @ np.linalg.inv(unit).T)[:, :3]
    lo, hi = local.min(0), local.max(0)
    clamped = np.clip(np.zeros(3), lo, hi)
    if np.allclose(clamped, 0):
        return mount, False
    out = mount.copy()
    out[:3, 3] = (unit @ np.r_[clamped, 1])[:3]
    return out, True


def fit(seats, children, fixed_mounts, rounds=4):
    """Sockets + child MOUNTs, {@code socket S(r) inverse(MOUNT)} ~ L: weighted medoids (native seats x4); rails fixed."""
    sockets = {}
    for seat in seats:
        sockets.setdefault(seat.socket, seat.initial)
    fixed = {seat.socket for seat in seats if seat.fixed}
    by_socket, by_child = defaultdict(list), defaultdict(list)
    for seat in seats:
        by_socket[seat.socket].append(seat)
        by_child[seat.child].append(seat)
    mounts = {}
    clamped = set()
    for _ in range(rounds):
        for child, group in by_child.items():
            if child in fixed_mounts:
                mounts[child] = fixed_mounts[child]
                continue
            unit = children[child].unit_mm
            mount = medoid([np.linalg.inv(s.L) @ sockets[s.socket] @ scaling(s.r) for s in group],
                           [s.weight for s in group], unit)
            mounts[child], moved = clamp_mount(mount, children[child].points)
            if moved:
                clamped.add(child)
            else:
                clamped.discard(child)
        for key, group in by_socket.items():
            if key not in fixed:
                sockets[key] = medoid([s.L @ mounts[s.child] @ scaling(1 / s.r) for s in group],
                                      [s.weight for s in group], group[0].parent_mm)
    for child in clamped:
        legacy.note('mount-clamped-to-bounds', child)
    return sockets, mounts


def residual_mm(seat, sockets, mounts, points, parent_mpu):
    """Max displacement (mm) of child points between the canonical seat and the legacy one."""
    canonical = sockets[seat.socket] @ scaling(seat.r) @ np.linalg.inv(mounts[seat.child])
    h = np.c_[points, np.ones(len(points))]
    delta = (h @ canonical.T - h @ seat.L.T)[:, :3]
    return float(np.linalg.norm(delta, axis=1).max() * parent_mpu * 1000)


# ---------------------------------------------------------------------------------------------------- pack job

def role_extras(role, interface=None):
    extras = {'mineassaultRole': role}
    if interface is not None:
        extras['mineassaultInterface'] = interface
    return extras


def subtree(src, names):
    out = set()
    for name in names:
        for slot in src.by_name.get(name, []):
            out.update(src.descendants(slot))
    return out


def mesh_points(gltf, world, slots=None):
    points = []
    for slot, node in enumerate(gltf.nodes):
        if 'mesh' not in node or slots is not None and slot not in slots:
            continue
        p = gltf.mesh_points(node['mesh'])
        points.append((np.c_[p, np.ones(len(p))] @ world[slot].T)[:, :3])
    return np.concatenate(points) if points else np.zeros((0, 3))


class Child:
    """Attachment / magazine model as the legacy runtime saw it (rest pose)."""

    def __init__(self, ident, definition, path):
        self.id, self.d, self.path = ident, definition, path
        self.src = Gltf(path)
        self.world = self.src.world()
        self.semantic = {(n.get('extras') or {}).get('mineassaultRole'): i for i, n in enumerate(self.src.nodes)
                         if (n.get('extras') or {}).get('mineassaultRole')}
        if 'mount' in self.semantic:
            self.mount_frame = self.world[self.semantic['mount']]
        elif 'mount_base' in self.src.by_name:
            self.mount_frame = self.world[self.src.slot('mount_base')]
        else:
            self.mount_frame = np.eye(4)
        self.points = mesh_points(self.src, self.world)
        if len(self.points) == 0:
            self.points = np.zeros((1, 3))
        self.unit_mm = self.mpu(U) * 1000

    def mpu(self, host):
        if self.d.get('hostUnits'):
            return host
        return metres_per_unit(self.d)


class PackJob:
    def __init__(self, repo: Repo, source: Path, out: Path):
        self.repo, self.source, self.out = repo, source, out
        self.report = {'guns': {}, 'seats': [], 'notes': {}}

    def run(self):
        link_tree(self.source, self.out)
        pack = next(p for p in self.repo.packs if p.dir == self.source)
        counts = defaultdict(int)
        for ident in pack.defs:
            counts[ident.split(':')[0]] += 1
        self.ns = max(counts, key=counts.get)
        vendor = Vendor(self.repo, pack, self.out, self.ns)
        for ident, (kind, file) in pack.defs.items():
            value = json.loads(file.read_text())
            vendor.visit(value)
        vendor.finish()
        for ident, (kind, file) in pack.defs.items():
            value = json.loads(file.read_text())
            renamed = rewrite(value, vendor.renamed)
            if renamed != value:
                write_json(self.out / file.relative_to(self.source), renamed, 1)
        self.vendored = set(vendor.renamed.values())
        self.pack = Pack(self.out)
        self.defs = {i: (k, f, json.loads(f.read_text())) for i, (k, f) in self.pack.defs.items()}
        meta = json.loads((self.out / 'pack.mcmeta').read_text())
        mine = meta['mineassault']
        mine['requires'] = [r for r in mine.get('requires', []) if r in KEPT_REQUIRES]
        mine.pop('anchors', None)
        write_json(self.out / 'pack.mcmeta', meta, 2)
        self.convert()
        shutil.rmtree(self.out.parent / '.pristine' / self.out.name)
        self.report['vendored'] = len(self.vendored)
        return self.report

    # -------------------------------------------------------------- helpers

    def original(self, path: Path):
        """Unbaked snapshot of an output model: shared models are rigged once per def from it."""
        copy = self.out.parent / '.pristine' / self.out.name / path.relative_to(self.out)
        if not copy.exists():
            copy.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(path, copy)
        return copy

    def target(self, path: Path):
        return self.out / path.relative_to(self.out.parent / '.pristine' / self.out.name)

    def model_file(self, ref):
        ns, path = ref.split(':', 1)
        return self.out / 'assets' / ns / path

    def of_kind(self, kind):
        return {i: d for i, (k, f, d) in self.defs.items() if k == kind}

    def accepted(self, accepts):
        out = []
        for ref in accepts if isinstance(accepts, list) else [accepts]:
            if ref.startswith('#'):
                tag = self.defs.get(ref[1:])
                values = (tag[2].get('values') if tag else None) or []
                out += values
            else:
                out.append(ref)
        return out

    # -------------------------------------------------------------- conversion

    def convert(self):
        guns, atts, mags = self.of_kind('guns'), self.of_kind('attachments'), self.of_kind('magazines')
        self.children = {}
        for ident, d in list(atts.items()) + list(mags.items()):
            model = d.get('model')
            if model and self.model_file(model).is_file():
                self.children[ident] = Child(ident, d, self.original(self.model_file(model)))
        plans = {}
        for gid in sorted(guns):
            d = guns[gid]
            try:
                rigger = Rigger(self.original(self.model_file(d['model'])))
                plans[gid] = GunPlan(gid, d, rigger, mags, atts)
            except Exception as error:
                self.report['guns'][gid] = {'error': str(error)}
                legacy.note('gun-failed', f'{gid}: {error}')
        relatives = defaultdict(list)
        for plan in plans.values():
            for role, arm in plan.arms.items():
                relatives[role].append(plan.relative(hand_frame(plan.world[arm])))
        self.hands = {role: average(frames) for role, frames in relatives.items()}
        seats = []
        for gid, plan in plans.items():
            seats += self.gun_seats(plan, atts, mags)
        for aid in sorted(atts):
            seats += self.nested_seats(aid, atts)
        fixed_mounts = {c.id: c.mount_frame for c in self.children.values() if 'mount' in c.semantic}
        sockets, mounts = fit(seats, self.children, fixed_mounts) if seats else ({}, dict(fixed_mounts))
        self.sockets, self.mounts, self.seats = sockets, mounts, seats
        for seat in seats:
            mm = residual_mm(seat, sockets, mounts, self.children[seat.child].points, seat.parent_mm / 1000)
            self.report['seats'].append({'socket': list(seat.socket), 'child': seat.child, 'residualMm': round(mm, 2)})
        for gid, plan in plans.items():
            self.emit_gun(plan, atts, mags)
        for aid in sorted(atts):
            self.emit_attachment(aid, atts[aid], plans)
        for mid in sorted(mags):
            self.emit_magazine(mid, mags[mid])

    def weight(self, child_id):
        return 1.0 if child_id in self.vendored else 4.0

    def child_ratio(self, child_id, parent_mpu):
        child = self.children[child_id]
        return child.mpu(parent_mpu) / parent_mpu

    def gun_seats(self, plan, atts, mags):
        seats = []
        d, gid = plan.d, plan.id
        for slot_key, sd in (d.get('slots') or {}).items():
            for aid in self.accepted(sd['accepts']):
                if aid not in self.children:
                    legacy.note('slot-accepts-unmodelled', f'{gid} {slot_key} {aid}')
                    continue
                child = self.children[aid]
                pl = (sd.get('placement') or {}).get(aid)
                inverse_mount = np.linalg.inv(child.mount_frame)
                if sd.get('rail'):
                    start, _, legacy_start = plan.rail_frames(sd['rail'], sd, pl)
                    legacy_frame = legacy_start @ legacy.mw((pl or {}).get('transform')) @ inverse_mount
                    seats.append(Seat(('rail', gid, sd['rail']), aid, legacy_frame,
                                      self.child_ratio(aid, plan.mpu), start, True, gid, (slot_key,),
                                      self.weight(aid), plan.mpu * 1000))
                else:
                    framed, _ = plan.slot_frame(sd, pl)
                    base, _ = plan.slot_frame(sd, None)
                    seats.append(Seat(('slot', gid, slot_key), aid, framed @ inverse_mount,
                                      self.child_ratio(aid, plan.mpu), frame(base[:3, 3], plan.forward, plan.up),
                                      False, gid, (slot_key,), self.weight(aid), plan.mpu * 1000))
        if plan.feed in ('magazine', 'belt') and plan.mag_slot is not None:
            ammo = plan.world[plan.mag_slot]
            feed = d['feed'][plan.feed]
            for mid in self.accepted(feed.get('accepts', [])):
                if mid not in self.children:
                    continue
                transforms = ((d.get('magazineRender') or {}).get(mid) or {}).get('transforms') or [None]
                seats.append(Seat(('mag', gid), mid, ammo @ legacy.mw(transforms[0]),
                                  self.child_ratio(mid, plan.mpu), plan.mag_frame, False, gid, ('mag',),
                                  self.weight(mid), plan.mpu * 1000))
        return seats

    def nested_seats(self, aid, atts):
        seats = []
        parent = self.children.get(aid)
        if parent is None:
            return seats
        for slot_key, sd in (atts[aid].get('slots') or {}).items():
            for cid in self.accepted(sd['accepts']):
                if cid not in self.children:
                    continue
                child = self.children[cid]
                pl = (sd.get('placement') or {}).get(cid)
                node = (pl or {}).get('node') or sd.get('node')
                base = parent.world[parent.src.slot(node)] if node in parent.src.by_name else np.eye(4)
                base = base @ legacy.mw(sd.get('transform'))
                legacy_frame = base @ legacy.mw((pl or {}).get('transform')) @ np.linalg.inv(child.mount_frame)
                parent_mpu = metres_per_unit(atts[aid])
                axes = parent.mount_frame if 'mount' in parent.semantic else np.eye(4)
                initial = frame(base[:3, 3], -axes[:3, 2], axes[:3, 1])
                seats.append(Seat(('slot', aid, slot_key), cid, legacy_frame, child.mpu(parent_mpu) / parent_mpu,
                                  initial, False, None, (slot_key,), self.weight(cid), parent_mpu * 1000))
        return seats

    # -------------------------------------------------------------- emission

    written = None

    def write_model(self, path: Path, data: bytes, owner: str):
        """Shared model with differing bakes -> per-def copy beside it. Returns the model file used."""
        if self.written is None:
            self.written = {}
        if '.pristine' in path.parts:
            path = self.target(path)
        if path not in self.written or self.written[path] == data:
            self.written[path] = data
            write_bytes(path, data)
            return path
        variant = path.with_name(f'{path.stem}.{owner.split("/")[-1].split(":")[-1]}{path.suffix}')
        self.written[variant] = data
        write_bytes(variant, data)
        legacy.note('model-variant', f'{owner}: {variant.name}')
        return variant

    def model_ref(self, path: Path):
        rel = path.relative_to(self.out / 'assets')
        return f'{rel.parts[0]}:{"/".join(rel.parts[1:])}'

    def emit_gun(self, plan, atts, mags):
        r, src, world, d = plan.rig, plan.rig.src, plan.world, json.loads(json.dumps(plan.d))
        removed = subtree(src, [n for n in src.by_name if ARM_MODEL.match(n or '') or n in DROPPED_NODES])
        hidden = subtree(src, d.get('hide') or [])
        body_parent = r.static_parent(plan.aim_slot, world, removed, hidden)
        for role, desired in plan.frames.items():
            r.add_static(f'ma_{role}', role_extras(role), body_parent, desired, world)
        for role, arm in plan.arms.items():
            reference = hand_frame(world[arm])

            def hand(clip, x, arm=arm, reference=reference):
                m = r.world(clip, x)[arm]
                return reference if degenerate(m) else hand_frame(m)
            r.add_follower(f'ma_{role}', role_extras(role), hand, [arm])
        if 'grip_right' not in plan.arms:
            r.add_static('ma_grip_right', role_extras('grip_right'), body_parent,
                         plan.absolute(self.hands['grip_right']), world)
            legacy.note('synth-grip-right', plan.id)
        if d.get('laser'):
            beam = world[src.slot('socket_laser_beam')][:3, 3] if 'socket_laser_beam' in src.by_name \
                else plan.frames['muzzle'][:3, 3]
            r.add_static('ma_laser', role_extras('laser', 'beam'), body_parent, frame(beam, plan.forward, plan.up), world)
        extra_hide, body = [], None
        if plan.feed in ('magazine', 'belt'):
            socket = self.sockets.get(('mag', plan.id), plan.mag_frame)
            slot = plan.mag_slot
            if slot is not None and slot not in hidden and is_similarity(world[slot]):
                body = self.wrap_body(r, slot)
                extra_hide.append(body)
                parent = slot
            else:
                parent = body_parent
            r.add_static('ma_mag_socket', role_extras('mag_socket'), parent, socket, world)
            if plan.feed == 'belt':
                r.add_static('ma_belt_box_socket', role_extras('belt_box_socket'), parent, socket, world)
        done_rails = set()
        for slot_key, sd in (d.get('slots') or {}).items():
            if sd.get('rail'):
                rail = sd['rail']
                if rail in done_rails:
                    continue
                done_rails.add(rail)
                start, end, _ = plan.rail_frames(rail, sd)
                r.add_static(f'ma_rail_{rail}_start', role_extras('rail_start', rail), body_parent, start, world)
                r.add_static(f'ma_rail_{rail}_end', role_extras('rail_end', rail), body_parent, end, world)
            else:
                base, _ = plan.slot_frame(sd, None)
                socket = self.sockets.get(('slot', plan.id, slot_key), frame(base[:3, 3], plan.forward, plan.up))
                r.add_static(f'ma_socket_{slot_key}', role_extras('mount_socket', slot_key), body_parent, socket,
                             world)
        protected = self.gun_names(d) | ({body} if body else set())
        r.prune(protected)
        names = {n.get('name') for n in r.glb.nodes}
        modelless = [m for m in self.accepted((d['feed'].get(plan.feed) or {}).get('accepts', []))
                     if plan.feed in ('magazine', 'belt') and m not in self.children]
        model = self.write_model(self.model_file(d['model']), r.glb.encode(), plan.id)
        d = canonical_gun(d, names, extra_hide, modelless if body else [], plan.per_round, self.model_ref(model))
        d = self.drop_unmodelled(d)
        write_json(self.defs[plan.id][1], d, 1)
        self.report['guns'][plan.id] = {'lengthM': round(float(plan.length), 3), 'pistol': bool(plan.pistol),
                                        'nodes': len(r.glb.nodes)}

    @staticmethod
    def wrap_body(rigger, slot):
        """{@code slot}'s mesh + children -> new child '<name>__body' (hideable); {@code slot} keeps its transform."""
        glb = rigger.glb
        node = glb.nodes[slot]
        name = f'{node.get("name")}__body'
        children = node.pop('children', [])
        body = glb.add_node(name, slot, np.eye(4))
        if 'mesh' in node:
            glb.nodes[body]['mesh'] = node.pop('mesh')
        if children:
            glb.nodes[body]['children'] = children
        return name

    @staticmethod
    def gun_names(d):
        names = set(d.get('hide') or [])
        for sd in (d.get('slots') or {}).values():
            for pl in (sd.get('placement') or {}).values():
                names.update(pl.get('hide') or [])
                names.update(pl.get('show') or [])
        for mr in (d.get('magazineRender') or {}).values():
            names.update(mr.get('hide') or [])
            names.update(mr.get('show') or [])
        names.update((d.get('roundNodes') or {}).keys())
        names.update((d.get('shellNodes') or {}).keys())
        if d.get('camera'):
            names.add(d['camera'].get('node'))
        sprint = (d.get('animations') or {}).get('sprint')
        if isinstance(sprint, dict):
            names.update(sprint.get('nodes') or [])
        return names

    def drop_unmodelled(self, d):
        """Slot accepts naming attachments without a model (canonical attachments need one) are dropped."""
        atts = self.of_kind('attachments')
        for sd in (d.get('slots') or {}).values():
            if isinstance(sd.get('accepts'), list):
                kept = [a for a in sd['accepts'] if a not in atts or a in self.children]
                if kept != sd['accepts']:
                    legacy.note('accepts-unmodelled-dropped', f'{sorted(set(sd["accepts"]) - set(kept))}')
                sd['accepts'] = kept
                for a in list((sd.get('placement') or {})):
                    if a not in kept:
                        del sd['placement'][a]
                if sd.get('default') and sd['default'] not in kept:
                    del sd['default']
        d['slots'] = {k: sd for k, sd in (d.get('slots') or {}).items() if sd.get('accepts')}
        if not d['slots']:
            d.pop('slots')
        return d


    def emit_attachment(self, aid, d, plans):
        d = json.loads(json.dumps(d))
        child = self.children.get(aid)
        path_def = self.defs[aid][1]
        if child is None:
            path_def.unlink()
            legacy.note('attachment-without-model-removed', aid)
            return
        r = Rigger(child.path)
        semantic = 'mount' in child.semantic
        mount = child.mount_frame if semantic else self.mounts.get(aid)
        if mount is None:
            mount = frame(child.points.mean(axis=0), [0, 0, -1], [0, 1, 0])
            legacy.note('attachment-never-seated', aid)
        if not semantic:
            r.add_static('ma_mount', role_extras('mount'), r.root, mount, r.world())
        scale = float(np.cbrt(abs(np.linalg.det(mount[:3, :3]))))
        unit = mount.copy()
        unit[:3, :3] /= scale
        rails = [s for s in self.seats if s.child == aid and s.socket[0] == 'rail']
        if rails and 'mount_end' not in child.semantic:
            host = plans[rails[0].gun].mpu
            length = (d.get('mount') or {}).get('length')
            if length is None:
                length = 20.0 if not d.get('hostUnits') else 0.02 / host
                legacy.note('rail-footprint-default-20mm', aid)
            units = length if d.get('hostUnits') else length / (child.mpu(host) * 1000)
            r.add_static('ma_mount_end', role_extras('mount_end'), r.root, unit @ legacy.t([0, 0, -units]),
                         r.world())
        forward = -unit[:3, 2]
        if not semantic:
            if d.get('suppressor') or d.get('slot') == 'barrel':
                depth = float(((child.points - unit[:3, 3]) @ forward).max())
                if depth > 1e-6:
                    r.add_static('ma_muzzle', role_extras('muzzle'), r.root,
                                 frame(unit[:3, 3] + forward * depth, forward, unit[:3, 1]), r.world())
                else:
                    legacy.note('suppressor-without-exit', aid)
            if d.get('laser'):
                beam = child.world[child.src.slot('socket_laser_beam')][:3, 3] \
                    if 'socket_laser_beam' in child.src.by_name else unit[:3, 3]
                r.add_static('ma_laser', role_extras('laser', 'beam'), r.root, frame(beam, forward, unit[:3, 1]), r.world())
            for slot_key in (d.get('slots') or {}):
                socket = self.sockets.get(('slot', aid, slot_key))
                if socket is None:
                    socket = unit
                r.add_static(f'ma_socket_{slot_key}', role_extras('mount_socket', slot_key), r.root, socket, r.world())
            if d.get('sight') is not None:
                self.sight_frames(aid, d, child, r, plans)
        sight = d.get('sight')
        if sight is not None:
            for key in ('aimNode', 'lensNode', 'height'):
                sight.pop(key, None)
            if 'channels' not in sight:
                sight['channels'] = [{'id': 'main', 'zoom': sight['zoom']}]
        if aid == holomag.ID:
            holomag.adapt(r.glb, r.root, d)
        mount = d.pop('mount', None)
        if mount and mount.get('rear'):
            d['rear'] = mount['rear']
        canonical_slots(d, {n.get('name') for n in r.glb.nodes})
        d = self.drop_unmodelled(d)
        model = self.write_model(child.path, r.glb.encode(), aid)
        d['model'] = self.model_ref(model)
        write_json(path_def, d, 1)

    def legacy_camera(self, seat, plans, child, sight):
        """Legacy ADS camera (eye, forward, up), attachment model space, for a top-level gun seating."""
        plan = plans[seat.gun]
        sd = plan.d['slots'][seat.path[0]]
        pl = (sd.get('placement') or {}).get(seat.child) or {}
        vm = legacy.viewmodel(plan.d.get('viewmodel'), pl.get('aimOffset'), pl.get('aimRotate'))
        cant = sd.get('cant', 0)
        node = pl.get('aimNode') or sight.get('aimNode')
        if node is not None and node in child.src.by_name:
            point = (seat.L @ child.world[child.src.slot(node)])[:3, 3]
        elif pl.get('aimOffset') is None:
            point = (seat.L @ np.r_[(child.points.min(0) + child.points.max(0)) / 2, 1])[:3]
        else:
            point = None
        if point is not None:
            view = legacy.aligned(vm, legacy.mounted(plan.world[plan.aim_slot], point, cant))
        else:
            view = legacy.rz(cant) @ vm
        eye, forward, up = legacy.view_line(view)
        if node is None:
            eye = eye - forward * push_units(seat, child, eye, forward, plan.mpu)
        inverse = np.linalg.inv(seat.L)
        eye_a = (inverse @ np.r_[eye, 1])[:3]
        forward_a = inverse[:3, :3] @ forward
        up_a = inverse[:3, :3] @ up
        return eye_a, forward_a / np.linalg.norm(forward_a), up_a / np.linalg.norm(up_a)

    def sight_frames(self, aid, d, child, r, plans):
        seats = [s for s in self.seats if s.child == aid and s.gun is not None]
        cameras = [self.legacy_camera(s, plans, child, d['sight']) for s in seats]
        if not cameras:
            legacy.note('sight-never-seated', aid)
            mount = self.mounts.get(aid, np.eye(4))
            center = child.points.mean(axis=0)
            cameras = [(center + mount[:3, 2] / np.linalg.norm(mount[:3, 2]) * 2, -mount[:3, 2] / np.linalg.norm(mount[:3, 2]),
                        mount[:3, 1] / np.linalg.norm(mount[:3, 1]))]
        eye = np.mean([c[0] for c in cameras], axis=0)
        forward = np.mean([c[1] for c in cameras], axis=0)
        up = np.mean([c[2] for c in cameras], axis=0)
        eye_frame = frame(eye, forward / np.linalg.norm(forward), up)
        spread = max(float(np.linalg.norm(c[0] - eye)) for c in cameras) * child.mpu(plans[seats[0].gun].mpu if seats else U) * 1000
        self.report.setdefault('sights', {})[aid] = {'seats': len(seats), 'eyeSpreadMm': round(spread, 1)}
        r.add_static('ma_eye_main', role_extras('sight_eye', 'main'), r.root, eye_frame, r.world())
        forward = eye_frame[:3, :3] @ [0, 0, -1]
        lens_name = d['sight'].get('lensNode')
        glb = r.glb
        if lens_name in child.src.by_name and 'mesh' in child.src.nodes[child.src.slot(lens_name)]:
            old = child.src.slot(lens_name)
            points = child.src.mesh_points(child.src.nodes[old]['mesh'])
            world_points = (np.c_[points, np.ones(len(points))] @ child.world[old].T)[:, :3]
            depth = max(float(((world_points.mean(axis=0) - eye) @ forward)), 1e-3 / U)
            lens = eye_frame @ legacy.t([0, 0, -depth])
            mesh = relocated_mesh(glb, glb.nodes[old].pop('mesh'), np.linalg.inv(lens) @ child.world[old])
        else:
            ahead = (child.points - eye) @ forward
            depth = float(ahead.max()) if len(ahead) and ahead.max() > 0 else 0.05 / U
            lens = eye_frame @ legacy.t([0, 0, -depth])
            mesh = quad_mesh(glb, 0.01 / child.mpu(U))
            legacy.note('lens-synthesised', aid)
        slot = glb.add_node('ma_lens_main', r.root, lens, role_extras('sight_lens', 'main'))
        glb.nodes[slot]['mesh'] = mesh

    def emit_magazine(self, mid, d):
        child = self.children.get(mid)
        if child is None:
            return
        r = Rigger(child.path)
        mount = self.mounts.get(mid)
        if mount is None:
            mount = frame(top_front(child.points, np.eye(4)), [0, 0, -1], [0, 1, 0])
            legacy.note('magazine-never-seated', mid)
        if 'mount' not in child.semantic:
            r.add_static('ma_mount', role_extras('mount'), r.root, mount, r.world())
        model = self.write_model(child.path, r.glb.encode(), mid)
        d = json.loads(json.dumps(d))
        d['model'] = self.model_ref(model)
        write_json(self.defs[mid][1], d, 1)


def canonical_slots(d, names):
    for sd in (d.get('slots') or {}).values():
        for key in ('node', 'transform', 'height', 'cant'):
            sd.pop(key, None)
        for pl in (sd.get('placement') or {}).values():
            for key in ('node', 'transform', 'aimNode', 'aimOffset', 'aimRotate'):
                pl.pop(key, None)
            for key in ('hide', 'show'):
                if key in pl:
                    pl[key] = [n for n in pl[key] if n in names]


def canonical_gun(d, names, extra_hide, modelless, per_round, model):
    d.pop('viewmodel', None)
    for key in ('aimNode', 'heightOverBore'):
        d['ads'].pop(key, None)
    pose = d.get('pose')
    if pose:
        pose.pop('ads', None)
        if 'hip' in pose:
            pose['hip'].pop('gripNode', None)
            if not pose['hip']:
                pose.pop('hip')
        if not pose:
            d.pop('pose')
    if 'rails' in d:
        d['rails'] = {k: {f: v[f] for f in ('eye', 'seat') if f in v} for k, v in d['rails'].items()}
    canonical_slots(d, names)
    renders = d.get('magazineRender') or {}
    for mr in renders.values():
        mr.pop('transforms', None)
        for key in ('hide', 'show'):
            if key in mr:
                mr[key] = [n for n in mr[key] if n in names]
    for mid in modelless:
        show = renders.setdefault(mid, {}).setdefault('show', [])
        show += [n for n in extra_hide if n not in show]
    if renders:
        d['magazineRender'] = {k: v for k, v in renders.items() if v}
        if not d['magazineRender']:
            d.pop('magazineRender')
    hide = [n for n in d.get('hide') or [] if n in names]
    hide += [n for n in extra_hide if n not in hide]
    if hide:
        d['hide'] = hide
    else:
        d.pop('hide', None)
    for key in ('roundNodes', 'shellNodes'):
        if key in d:
            d[key] = {n: c for n, c in d[key].items() if n in names}
            if not d[key]:
                d.pop(key)
    if d.get('camera') and d['camera'].get('node') not in names:
        d.pop('camera')
    sprint = (d.get('animations') or {}).get('sprint')
    if isinstance(sprint, dict) and 'nodes' in sprint:
        sprint['nodes'] = [n for n in sprint['nodes'] if n in names]
        if not sprint['nodes']:
            sprint.pop('nodes')
    if per_round:
        operations = d.setdefault('operations', [])
        if 'single_round_load' not in operations:
            operations.append('single_round_load')
    d['model'] = model
    return d


def push_units(seat, child, eye, forward, mpu):
    """WeaponPose.push default (undeclared aim): eye >= 0.07 m behind line-of-sight geometry; [-0.15, 0.3] m."""
    points = (np.c_[child.points, np.ones(len(child.points))] @ seat.L.T)[:, :3]
    rel = points - eye
    depth = rel @ forward
    radial = np.linalg.norm(rel - np.outer(depth, forward), axis=1) * mpu
    on_line = radial < 0.01
    ahead = depth[on_line & (depth > 0)] * mpu
    behind = -depth[on_line & (depth <= 0)] * mpu
    clearance = ahead.min() if len(ahead) else math.inf
    back = behind.min() if len(behind) else math.inf
    push = min(max(0.0, 0.07 - clearance), back)
    return min(max(push, -0.15), 0.3) / mpu


def relocated_mesh(glb, mesh_index, transform):
    """Copy of a mesh with POSITION (and NORMAL) re-expressed through {@code transform}."""
    doc = glb.doc
    mesh = json.loads(json.dumps(doc['meshes'][mesh_index]))
    reader = GltfReader(glb)
    rotation = transform[:3, :3]
    normal_matrix = np.linalg.inv(rotation).T
    for primitive in mesh['primitives']:
        attributes = primitive['attributes']
        positions = reader.accessor(attributes['POSITION'])
        moved = (np.c_[positions, np.ones(len(positions))] @ transform.T)[:, :3]
        attributes['POSITION'] = glb.accessor(moved, 'VEC3', moved.min(0), moved.max(0))
        if 'NORMAL' in attributes:
            normals = reader.accessor(attributes['NORMAL']) @ normal_matrix.T
            normals /= np.maximum(np.linalg.norm(normals, axis=1, keepdims=True), 1e-12)
            attributes['NORMAL'] = glb.accessor(normals, 'VEC3')
        attributes.pop('TANGENT', None)
    doc['meshes'].append(mesh)
    return len(doc['meshes']) - 1


def quad_mesh(glb, half):
    positions = np.array([[-half, -half, 0], [half, -half, 0], [half, half, 0], [-half, half, 0]], dtype=np.float64)
    normals = np.tile([0, 0, 1.0], (4, 1))
    uv = np.array([[0, 1], [1, 1], [1, 0], [0, 0]], dtype=np.float64)
    attributes = {'POSITION': glb.accessor(positions, 'VEC3', positions.min(0), positions.max(0)),
                  'NORMAL': glb.accessor(normals, 'VEC3'), 'TEXCOORD_0': glb.accessor(uv, 'VEC2')}
    indices = np.array([0, 1, 2, 0, 2, 3], dtype='<u2')
    while len(glb.binary) % 4:
        glb.binary.append(0)
    offset = len(glb.binary)
    glb.binary.extend(indices.tobytes())
    glb.doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': indices.nbytes})
    glb.doc['accessors'].append({'bufferView': len(glb.doc['bufferViews']) - 1, 'componentType': 5123,
                                 'count': 6, 'type': 'SCALAR'})
    glb.doc.setdefault('meshes', []).append({'name': 'ma_lens', 'primitives': [
        {'attributes': attributes, 'indices': len(glb.doc['accessors']) - 1}]})
    return len(glb.doc['meshes']) - 1


class GltfReader:
    """Accessor reads over an edited GLB's current binary."""

    def __init__(self, glb):
        self.doc, self.binary = glb.doc, bytes(glb.binary)

    accessor = Gltf.accessor


# ---------------------------------------------------------------------------------------------------- command

T1_MW = ('mwwarzone.warzone0.1', 'mwlevka.levkapack_0.3.0_beta_3', 'mwnakara.nakara_1.7')
TACZ_ID = 'tz_tacz.tacz_default_gun'


def sources():
    """TACZ: testing view, past own candidates (view -> own output => re-bake of baked defs)."""
    policy = json.loads((CONTENT / 'pack-policy.json').read_text())
    tacz = policy['packs'][TACZ_ID]['source']
    override = (policy.get('viewOverrides') or {}).get('testing', {}).get(TACZ_ID)
    path = (CONTENT / (override or tacz)).resolve()
    while (record := path.parents[2] / 'conversion.json').is_file() \
            and json.loads(record.read_text()).get('family') == 't1-canonical':
        path = Path(json.loads(record.read_text())['inputs'][-1])
    return [('mw', CONTENT / 'T1' / name) for name in T1_MW] + [('tacz', path)]


def run(name):
    from mapack_conversion import candidate_dir
    from malib import barrels, clips
    picked = sources()
    roots = [d for _, d in picked]
    others = sorted(p for tier in ('T1', 'T2') for p in (CONTENT / tier).iterdir()
                    if (p / 'pack.mcmeta').is_file() and p.resolve() not in {r.resolve() for r in roots})
    repo = Repo([Pack(d) for d in roots + others])
    candidate = candidate_dir('t1', name)
    record = {'format': 'MAPack-candidate-v1', 'family': 't1-canonical', 'proposedTier': 'T1',
              'status': 'converting', 'inputs': [str(d.resolve()) for d in roots], 'approvedContentTouched': False}
    write_json(candidate / 'conversion.json', record, 2)
    reports = {}
    for family, source in picked:
        out = candidate / 'MAPack' / family / source.name
        out.parent.mkdir(parents=True, exist_ok=True)
        reports[source.name] = PackJob(repo, source, out).run()
        reports[source.name]['clips'] = clips.split_pack(out)
        reports[source.name]['barrels'] = barrels.apply(out)
    reports['notes'] = {k: v for k, v in legacy.NOTES.items()}
    write_json(candidate / 'reports' / 'canonical.json', reports, 1)
    if legacy.NOTES.get('gun-failed'):
        raise SystemExit(f'{candidate}: guns not baked (copied through): {legacy.NOTES["gun-failed"]}')
    record['status'] = 'converted'
    write_json(candidate / 'conversion.json', record, 2)
    print(candidate)
    return candidate
