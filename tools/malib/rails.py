"""TACZ dynamic rails: host-unit attachments, gun rail frames + rail feet of the optics the rail slot accepts."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path

import numpy as np

from glb_format import read_doc, replace_doc
from malib.gltf import Gltf

ROOT = Path(__file__).resolve().parents[2]
PACK = 'tz_tacz.tacz_default_gun'
NS = 'tz_tacz'
MW_UNIT = 0.09375
# gun -> rail: slot, id, parent node of the new frames, rail top socket, folded irons bounding the usable top rail
# (rear, front), ADS eye socket, bore socket.
RAILS = {
    'spr15hb': {'slot': 'sight', 'id': 'top', 'parent': 'socket_positioning2', 'top': 'socket_scope_pos',
                'rear': 'rear_folded', 'front': 'fore_folded', 'eye': 'socket_iron_view', 'bore': 'socket_muzzle'},
}
# Base = geometry within this height above the mount plane, model units.
BASE_BAND = 0.03
# TACZ stencil reticle subtrees (quads far outside the body).
NOT_BODY = ('division', 'illuminated')


def write_json(path: Path, data: dict, verify: bool, indent=None):
    raw = (json.dumps(data, indent=indent, separators=None if indent else (',', ':')) + '\n').encode()
    if verify:
        if path.read_bytes() != raw:
            raise ValueError(f'{path}: rail overlay missing or modified')
    else:
        path.write_bytes(raw)


def host_units(pack: Path, verify: bool) -> int:
    """Every attachment authored in its gun's model space (TACZ renders it there)."""
    n = 0
    for path in sorted((pack / 'mineassault' / NS / 'attachments').rglob('*.json')):
        data = json.loads(path.read_text())
        data['hostUnits'] = True
        write_json(path, data, verify)
        n += 1
    return n


def world_points(g: Gltf, world, slot) -> np.ndarray:
    mesh = g.doc['nodes'][slot]['mesh']
    p = g.mesh_points(mesh)
    return (np.c_[p, np.ones(len(p))] @ world[slot].T)[:, :3]


def rail_frames(glb: Path, spec: dict, metres: float) -> tuple[dict, dict]:
    """(node additions {name: local translation}, rail def mm) from the gun's idle rest pose."""
    g = Gltf(glb)
    world = g.world()
    top = world[g.slot(spec['top'])][:3, 3]
    rear = world_points(g, world, g.slot(spec['rear']))[:, 2].min()
    front = world_points(g, world, g.slot(spec['front']))[:, 2].max()
    start = np.array([0.0, top[1], rear])
    end = np.array([0.0, top[1], front])
    inverse = np.linalg.inv(world[g.slot(spec['parent'])])
    local = {name: (inverse @ np.r_[p, 1.0])[:3] for name, p in
             ((f'rail_{spec["id"]}_start', start), (f'rail_{spec["id"]}_end', end))}
    forward = (end - start) / np.linalg.norm(end - start)
    mm = metres * 1000

    def along(node):
        return float(np.dot(world[g.slot(node)][:3, 3] - start, forward) * mm)

    rail = {'start': f'rail_{spec["id"]}_start', 'end': f'rail_{spec["id"]}_end',
            'length': float(np.linalg.norm(end - start) * mm),
            'height': float((top[1] - world[g.slot(spec['bore'])][1, 3]) * mm),
            'eye': along(spec['eye']), 'seat': along(spec['top'])}
    return local, rail


def rail_foot(glb: Path) -> dict:
    """Model units, forward = -Z, about the seated origin (MOUNT role, else the model origin)."""
    g = Gltf(glb)
    world = g.world()
    origin = np.zeros(3)
    body = []
    for slot, node in enumerate(g.doc['nodes']):
        if node.get('extras', {}).get('mineassaultRole') == 'mount':
            origin = world[slot][:3, 3]
        names = [g.doc['nodes'][a].get('name', '') for a in (slot, *g.ancestors(slot))]
        if 'mesh' in node and not any(k in name for name in names for k in NOT_BODY):
            body.append(world_points(g, world, slot))
    points = np.concatenate(body) - origin
    base = points[points[:, 1] <= points[:, 1].min() + BASE_BAND]
    back = max(0.0, float(base[:, 2].max()))
    front = float(-base[:, 2].min())
    return {'length': back + front, 'back': back, 'rear': float(points[:, 2].max())}


def add_nodes(glb: Path, parent: str, local: dict, verify: bool):
    doc = read_doc(glb)
    names = [n.get('name') for n in doc['nodes']]
    parent_index = names.index(parent)
    for name, t in local.items():
        node = {'name': name, 'translation': [float(v) for v in t]}
        if name in names:
            doc['nodes'][names.index(name)] = node
        else:
            doc['nodes'].append(node)
            doc['nodes'][parent_index].setdefault('children', []).append(len(doc['nodes']) - 1)
    raw = replace_doc(glb, doc)
    if verify:
        if glb.read_bytes() != raw:
            raise ValueError(f'{glb}: rail frames missing or modified')
    else:
        glb.write_bytes(raw)


def overlay(pack: Path, verify: bool) -> list[dict]:
    changes = [{'pack': PACK, 'definitions': 'attachments/**/*.json', 'field': 'hostUnits', 'to': True,
                'count': host_units(pack, verify),
                'reason': 'TACZ draws attachments in the gun model space; display scale is not a model unit'}]
    for gun, spec in RAILS.items():
        definition = pack / 'mineassault' / NS / 'guns/gun' / f'{gun}.json'
        data = json.loads(definition.read_text())
        glb = pack / 'assets' / NS / 'models/gun' / f'{gun}.glb'
        metres = MW_UNIT * data['display']['thirdPerson']['scale'][0]
        local, rail = rail_frames(glb, spec, metres)
        add_nodes(glb, spec['parent'], local, verify)
        data.setdefault('rails', {})[spec['id']] = rail
        slot = data['slots'][spec['slot']]
        slot['rail'] = spec['id']
        for attachment in slot['accepts']:
            ns, path = attachment.split(':')
            if ns != NS:
                raise ValueError(f'{gun}: {attachment} outside {NS}')
            att_def = pack / 'mineassault' / NS / 'attachments' / f'{path}.json'
            att = json.loads(att_def.read_text())
            att['mount'] = rail_foot(pack / 'assets' / NS / 'models' / f'{path}.glb')
            write_json(att_def, att, verify)
        write_json(definition, data, verify)
        changes.append({'pack': PACK, 'definition': f'guns/gun/{gun}.json', 'field': f'rails.{spec["id"]} + '
                        f'slots.{spec["slot"]}.rail + accepted mount feet', 'rail': rail,
                        'reason': 'user-requested dynamic rail between the folded irons; optics slide on it'})
    return changes


def record_models(report_path: Path, root_rel: Path, pack: Path, verify: bool):
    """Conversion report rows (sha256, bytes) of the rewritten gun models."""
    if not report_path.is_file():
        return
    data = json.loads(report_path.read_text())
    for gun in RAILS:
        rel = (root_rel / 'assets' / NS / 'models/gun' / f'{gun}.glb').as_posix()
        raw = (pack / 'assets' / NS / 'models/gun' / f'{gun}.glb').read_bytes()
        row = data['models'][rel]
        digest = hashlib.sha256(raw).hexdigest()
        if verify:
            if row['sha256'] != digest or row['bytes'] != len(raw):
                raise ValueError(f'{report_path}: {rel} differs from the staged rail overlay')
            continue
        data['glbBytes'] += len(raw) - row['bytes']
        row['sha256'] = digest
        row['bytes'] = len(raw)
    if not verify:
        report_path.write_text(json.dumps(data, indent=2) + '\n')


def overlay_command(root: Path, verify: bool, pack_name: str = PACK):
    """Stage into a content view (its pack symlinks into an incoming candidate): pack, report rows, corrections."""
    pack = (root / pack_name).resolve()
    changes = overlay(pack, verify)
    candidate = next(p for p in pack.parents if (p / 'conversion.json').is_file())
    record_models(candidate / 'reports/glb-conversion.json', pack.relative_to(candidate / 'MAPack'), pack, verify)
    record_models(ROOT / 'reports/GLB_conversion.json', Path(pack_name), pack, verify)
    conversion = candidate / 'conversion.json'
    data = json.loads(conversion.read_text())
    kept = [c for c in data['manualCorrections'] if c.get('field') not in {x['field'] for x in changes}]
    data['manualCorrections'] = kept + changes
    if not verify:
        conversion.write_text(json.dumps(data, indent=2) + '\n')
    print(f'{pack_name}: host units + {len(RAILS)} dynamic rail(s) {"verified" if verify else "staged"}')
