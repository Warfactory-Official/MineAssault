"""CombinedAssault kit glbs -> prepared bodies (`skech-models/prepared_ca/<kit>`) for the sketchfab builder.

CA kit frame: metres, +Z forward, +Y up, +X gun left => canonical (+X right, +Z back) = 180 deg about Y.
KITS role frames: CA frame, mm. `can` => attached magazine part (seated at its top centre).
"""
import copy
import json
from pathlib import Path

import numpy as np

from glb_format import chunks, encode
from malib.sketchfab import SKETCH

CA = Path(__file__).resolve().parents[3] / 'CombinedAssault/src/main/resources/combinedassault_packs/combinedassault' \
    '/assets/combinedassault/models/weapon'
OUT = SKETCH / 'prepared_ca'
FLIP = np.diag([-1.0, 1.0, -1.0, 1.0])
# kit -> roles (CA mm), dropped node name prefixes, empty nodes (CA mm), magazine node
KITS = {
    'm2': {'roles': {'muzzle': (0, 39, 1062), 'breech': (0, 39, 0), 'eject': (0, -45, -70),
                     'sight_rear': (0, 141, -430), 'sight_front': (0, 137, 158), 'cheek': (0, 141, -640),
                     'grip_right': (-64, 50, -556), 'grip_left': (64, 50, -556),
                     'mag_socket': (195, -34, -70)},
           'can': 'ammo_can'},
    'kord': {'roles': {'muzzle': (0, 39, 1255), 'breech': (0, 39, 380), 'eject': (0, -60, 300),
                       'sight_rear': (0, 134, 36), 'sight_front': (0, 134, 1046), 'cheek': (0, 134, -160),
                       'butt': (0, 10, -375), 'grip_right': (0, -110, -60), 'grip_left': (0, -40, 200),
                       'mag_socket': (130, -49, 300)},
             'nodes': {'charging_handle': (-25, 40, 150)}, 'can': 'ammo_can'},
    'mk19': {'roles': {'muzzle': (0, 80, 532), 'breech': (0, 80, 63), 'eject': (0, 31, 34),
                       'sight_rear': (0, 212, -400), 'sight_front': (0, 210, 48), 'cheek': (0, 212, -600),
                       'grip_right': (-70, 100, -530), 'grip_left': (70, 100, -530)},
             'strip': ('mk19',), 'can': 'ammo_can'},
    'm134': {'roles': {'muzzle': (0, 0, 688), 'breech': (0, 0, 132), 'eject': (0, -70, -50),
                       'sight_rear': (0, 90, -200), 'sight_front': (0, 90, 130), 'cheek': (0, 90, -420),
                       'grip_right': (-88, 25, -246), 'grip_left': (70, 25, -246), 'mag_socket': (110, -40, 0)},
             'nodes': {'charging_handle': (-100, 40, -100)}},
    'spg9': {'roles': {'muzzle': (0, 85, 1493), 'breech': (0, 85, -545), 'sight_rear': (0, 169, 300),
                       'sight_front': (0, 169, 1172), 'cheek': (0, 169, 100), 'butt': (0, 85, 0),
                       'grip_right': (-113, 0, 375), 'grip_left': (0, 10, 650)}},
}


def embed(doc, binary):
    """`extras.resourceLocation` (combinedassault:textures/..) images -> BIN bufferViews."""
    out = bytearray(binary)
    for image in doc.get('images', []):
        location = image.pop('extras', {}).get('resourceLocation')
        if location is None:
            continue
        ns, path = location.split(':', 1)
        data = (CA.parents[1] / path).read_bytes()
        out.extend(b'\0' * (-len(out) % 4))
        doc['bufferViews'].append({'buffer': 0, 'byteOffset': len(out), 'byteLength': len(data)})
        out.extend(data)
        image.update(bufferView=len(doc['bufferViews']) - 1, mimeType='image/png')
    doc['buffers'][0]['byteLength'] = len(out)
    return bytes(out)


def mat(n):
    if 'matrix' in n:
        return np.array(n['matrix'], float).reshape(4, 4).T
    x, y, z, w = n.get('rotation', (0, 0, 0, 1))
    r = np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                  [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                  [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])
    m = np.eye(4)
    m[:3, :3] = r * np.asarray(n.get('scale', (1, 1, 1)), float)
    m[:3, 3] = n.get('translation', (0, 0, 0))
    return m


def positions(doc, binary, index):
    a = doc['accessors'][index]
    view = doc['bufferViews'][a['bufferView']]
    stride = view.get('byteStride', 12)
    raw = np.frombuffer(binary, np.uint8, a['count'] * stride, view.get('byteOffset', 0) + a.get('byteOffset', 0))
    return raw.reshape(-1, stride)[:, :12].copy().view(np.float32).reshape(-1, 3).astype(float)


def world(doc, i, parent=np.eye(4), out=None):
    out = {} if out is None else out
    out[i] = parent @ mat(doc['nodes'][i])
    for c in doc['nodes'][i].get('children', []):
        world(doc, c, out[i], out)
    return out


def subtree(doc, i):
    return [i, *(k for c in doc['nodes'][i].get('children', []) for k in subtree(doc, c))]


def compact(doc, roots):
    """Nodes reachable from `roots` only, reindexed; scene = roots."""
    keep = [k for r in roots for k in subtree(doc, r)]
    index = {old: new for new, old in enumerate(keep)}
    nodes = []
    for old in keep:
        n = copy.deepcopy(doc['nodes'][old])
        if 'children' in n:
            n['children'] = [index[c] for c in n['children'] if c in index]
        nodes.append(n)
    doc['nodes'] = nodes
    doc['scenes'] = [{'nodes': [index[r] for r in roots]}]
    doc['scene'] = 0
    return index


def mm(v):
    return (FLIP[:3, :3] @ np.asarray(v, float) / 1000).tolist()


def prepare(kit):
    spec = KITS[kit]
    src = CA / kit / f'{kit}.glb'
    parts = chunks(src)
    doc, binary = json.loads(parts[0][1]), bytes(parts[1][1])
    doc.pop('animations', None)
    binary = embed(doc, binary)
    credit = doc.get('asset', {}).get('copyright') or f'CombinedAssault {kit} kit model'
    W = world(doc, doc['scenes'][doc.get('scene', 0)]['nodes'][0])
    drop = {i for i, n in enumerate(doc['nodes'])
            if '@' in n.get('name', '') and n['name'].split('@')[1] not in ('standard', *map(str, range(64)))
            or 'mesh' not in n and (n.get('extras') or {}).get('combinedassaultRole')
            or n.get('name') == 'sight_lens' or any(n.get('name', '').startswith(p) for p in spec.get('drop', ()))}
    can = next((i for i, n in enumerate(doc['nodes']) if n.get('name') == spec.get('can')), None)
    for i, n in enumerate(doc['nodes']):
        n.pop('extras', None)
        if n.get('name') in spec.get('strip', ()):
            n.pop('mesh')
        n['children'] = [c for c in n.get('children', []) if c not in drop and c != can]
        if not n['children']:
            n.pop('children')
        n['name'] = n.get('name', f'node_{i}').replace('@standard', '').replace('@', '_')
    out = OUT / kit
    (out / 'parts').mkdir(parents=True, exist_ok=True)
    row_parts = []
    roles = dict(spec['roles'])
    if can is not None:
        row_parts.append(magazine(doc, binary, can, W[can], credit, out))
        roles.setdefault('mag_socket', FLIP[:3, :3] @ np.asarray(row_parts[-1]['top']) * 1000)
    source = doc['scenes'][doc.get('scene', 0)]['nodes']
    frames = []
    for role, at in roles.items():
        doc['nodes'].append({'name': f'ma_{role}', 'translation': mm(at), 'extras': {'mineassaultRole': role}})
        frames.append(len(doc['nodes']) - 1)
    for name, at in spec.get('nodes', {}).items():
        doc['nodes'].append({'name': name, 'translation': mm(at)})
        frames.append(len(doc['nodes']) - 1)
    doc['nodes'].append({'name': 'ca_source', 'rotation': [0.0, 1.0, 0.0, 0.0], 'children': source})
    doc['nodes'].append({'name': f'ca_{kit}', 'children': [len(doc['nodes']) - 1, *frames],
                         'extras': {'mineassaultRole': 'root', 'credits': [{'title': kit, 'credit': credit}]}})
    compact(doc, [len(doc['nodes']) - 1])
    doc['asset'] = {'version': '2.0', 'generator': 'MineAssault ca_prepare', 'copyright': credit}
    (out / f'{kit}.glb').write_bytes(encode(doc, binary))
    length = extent(doc, binary)
    row = {'model': kit, 'status': 'ok', 'kind': 'gun', 'files': [f'{kit}.glb', *(p['file'] for p in row_parts)],
           'orientation': {'forward': '-Z', 'up': '+Y', 'method': 'ca'}, 'length': round(length, 4),
           'parts': row_parts, 'frames': {f'ma_{r}': 'ca_prepare' for r in roles}, 'notes': []}
    report = OUT / 'report.jsonl'
    rows = {r['model']: r for r in map(json.loads, report.read_text().splitlines())} if report.exists() else {}
    rows[kit] = row
    report.write_text(''.join(json.dumps(r) + '\n' for _, r in sorted(rows.items())))
    return out


def points(doc, binary, slots, W):
    pts = []
    for i in slots:
        n = doc['nodes'][i]
        if 'mesh' not in n:
            continue
        for prim in doc['meshes'][n['mesh']]['primitives']:
            v = positions(doc, binary, prim['attributes']['POSITION'])
            pts.append((W[i] @ np.c_[v, np.ones(len(v))].T).T[:, :3])
    return np.vstack(pts)


def extent(doc, binary):
    W = world(doc, doc['scenes'][0]['nodes'][0])
    p = points(doc, binary, W.keys(), W)
    return float(np.ptp(p[:, 2]))


def magazine(doc, binary, can, frame, credit, out):
    """Can subtree -> parts/magazine_1.glb: origin = bounds top centre (canonical), role mount there."""
    d = copy.deepcopy(doc)
    W = world(d, can, FLIP @ frame @ np.linalg.inv(mat(d['nodes'][can])))
    p = points(d, binary, subtree(d, can), W)
    lo, hi = p.min(0), p.max(0)
    top = np.array([(lo[0] + hi[0]) / 2, hi[1], (lo[2] + hi[2]) / 2])
    place = np.eye(4)
    place[:3, 3] = -top
    m = place @ FLIP @ frame
    node = d['nodes'][can]
    for k in ('translation', 'rotation', 'scale'):
        node.pop(k, None)
    node['matrix'] = m.T.reshape(-1).tolist()
    node['name'] = 'magazine_1'
    node['extras'] = {'sketchfabPart': 'magazine', 'placement': 'attached',
                      'bodyFrame': [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, *top.tolist(), 1]}
    d['nodes'].append({'name': 'ma_mount', 'translation': [0.0, 0.0, 0.0], 'extras': {'mineassaultRole': 'mount'}})
    d['nodes'].append({'name': 'magazine', 'children': [can, len(d['nodes']) - 1],
                       'extras': {'mineassaultRole': 'root', 'credits': [{'title': 'magazine', 'credit': credit}]}})
    d.pop('animations', None)
    compact(d, [len(d['nodes']) - 1])
    d['asset'] = {'version': '2.0', 'generator': 'MineAssault ca_prepare', 'copyright': credit}
    (out / 'parts' / 'magazine_1.glb').write_bytes(encode(d, binary))
    return {'category': 'magazine', 'method': 'ca', 'name': 'magazine_1', 'placement': 'attached',
            'bounds': [lo.round(5).tolist(), hi.round(5).tolist()], 'top': top.round(5).tolist(),
            'file': 'parts/magazine_1.glb'}


def command(kits):
    return [str(prepare(k)) for k in kits or KITS]
