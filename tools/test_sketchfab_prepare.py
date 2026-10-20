import json
from pathlib import Path

import numpy as np

import sketchfab_prepare as sp
from glb_format import chunks

UID = '0123456789abcdef0123456789abcdef'
BOX_TRIS = [(0, 1, 3), (0, 3, 2), (4, 6, 7), (4, 7, 5), (0, 4, 5), (0, 5, 1),
            (2, 3, 7), (2, 7, 6), (0, 2, 6), (0, 6, 4), (1, 5, 7), (1, 7, 3)]


def box(lo, hi):
    return np.array([[(lo, hi)[i >> 2 & 1][0], (lo, hi)[i >> 1 & 1][1], (lo, hi)[i & 1][2]] for i in range(8)],
                    dtype=np.float32)


def write_model(root: Path, parts):
    """parts: [(node name, [boxes])]; one mesh node per entry, all under a Sketchfab-style wrapper."""
    binary, doc = bytearray(), {'asset': {'version': '2.0'}, 'scene': 0, 'scenes': [{'nodes': [0]}],
                                'nodes': [{'name': 'Sketchfab_model', 'children': []}], 'meshes': [],
                                'accessors': [], 'bufferViews': []}
    for name, boxes in parts:
        verts = np.concatenate([box(*b) for b in boxes])
        tris = np.concatenate([np.array(BOX_TRIS) + 8 * i for i in range(len(boxes))]).astype(np.uint16)
        for data, kind, comp, target in ((verts, 'VEC3', 5126, 34962), (tris.reshape(-1), 'SCALAR', 5123, 34963)):
            binary.extend(b'\0' * (-len(binary) % 4))
            doc['bufferViews'].append({'buffer': 0, 'byteOffset': len(binary), 'byteLength': data.nbytes,
                                       'target': target})
            binary.extend(data.tobytes())
            acc = {'bufferView': len(doc['bufferViews']) - 1, 'componentType': comp, 'type': kind,
                   'count': len(data)}
            if kind == 'VEC3':
                acc.update(min=verts.min(0).tolist(), max=verts.max(0).tolist())
            doc['accessors'].append(acc)
        doc['meshes'].append({'primitives': [{'attributes': {'POSITION': len(doc['accessors']) - 2},
                                              'indices': len(doc['accessors']) - 1}]})
        doc['nodes'].append({'name': name, 'mesh': len(doc['meshes']) - 1})
        doc['nodes'][0]['children'].append(len(doc['nodes']) - 1)
    doc['buffers'] = [{'uri': 'scene.bin', 'byteLength': len(binary)}]
    (root / 'gltf').mkdir(parents=True)
    (root / 'gltf' / 'scene.bin').write_bytes(binary)
    (root / 'gltf' / 'scene.gltf').write_text(json.dumps(doc))
    src = f'https://sketchfab.com/3d-models/test-rifle-{UID}'
    (root / 'gltf' / 'license.txt').write_text(
        f'Model Information:\n* title:\tTest Rifle\n* source:\t{src}\n* author:\tT.A. (https://sketchfab.com/T.A.)\n\n'
        'Model License:\n* license type:\tCC-BY-4.0 (http://creativecommons.org/licenses/by/4.0/)\n\n'
        f'This work is based on "Test Rifle" ({src}) by T.A. (https://sketchfab.com/T.A.) licensed under CC-BY-4.0 '
        '(http://creativecommons.org/licenses/by/4.0/)\n')
    (root / 'ATTRIBUTION.txt').write_text(f'Test Rifle\nby TestUser (https://sketchfab.com/TestUser)\n'
                                          f'License: CC Attribution\nSource: {src}\n')


def rifle(tmp_path):
    """Muzzle at -X: thin barrel ahead, stock + grip behind; one inserted named magazine, one loose twin."""
    model = tmp_path / 'sketchfab_testuser' / 'test-rifle'
    write_model(model, [
        ('receiver', [((-2, -0.5, -0.3), (6, 0.5, 0.3)), ((-6, -0.08, -0.08), (-2, 0.08, 0.08)),
                      ((6, -1.5, -0.3), (9, 0.5, 0.3)), ((3, -2.5, -0.25), (4, -0.5, 0.25))]),
        ('ar 30rnd mag_3', [((0, -3, -0.2), (1.2, -0.5, 0.2))]),
        ('Cube.004_7', [((0, -9, -0.2), (1.2, -6.5, 0.2))]),
        ('bullets', [b for z in (0, 0.21, 0.42) for b in (((4, -12, z), (4.6, -11.8, z + 0.2)),
                                                          ((4.6, -11.95, z + 0.05), (4.8, -11.85, z + 0.15)))]),
    ])
    return model


def body_and_parts(out):
    body = json.loads(chunks(next(out.glob('*.glb')))[0][1])
    return body, {p.stem: chunks(p) for p in sorted((out / 'parts').glob('*.glb'))}


def test_split_orient_credit(tmp_path):
    model = rifle(tmp_path)
    out = tmp_path / 'out'
    result = sp.Model(model, out, None, {}).run()
    assert result['status'] == 'ok' and result['kind'] == 'gun'
    assert result['orientation']['forward'] == '-X' and result['orientation']['up'] == '+Y'
    parts = sorted((p['name'], p['placement'], p['method'], p.get('sameAs')) for p in result['parts'])
    assert parts == [('magazine_1', 'attached', 'name', None), ('magazine_2', 'loose', 'loose', 'magazine_1'),
                     ('round_1', 'loose', 'name', None), ('round_2', 'loose', 'name', 'round_1'),
                     ('round_3', 'loose', 'name', 'round_1')]
    body, files = body_and_parts(out)
    assert sorted(files) == [p[0] for p in parts]
    assert not any(n.get('name') in ('ar 30rnd mag_3', 'Cube.004_7', 'bullets') for n in body['nodes'])
    mag = json.loads(files['magazine_1'][0][1])
    assert {(n['extras'] or {}).get('mineassaultRole') for n in mag['nodes']} == {'root', 'mount', None}
    doc, binary = json.loads(files['round_2'][0][1]), files['round_2'][1][1]
    acc = doc['accessors'][doc['meshes'][0]['primitives'][0]['attributes']['POSITION']]
    assert len(doc['meshes'][0]['primitives']) == 1 and acc['count'] == 16
    assert np.allclose([acc['min'][2], acc['max'][2]], [-0.8, 0], atol=1e-5)
    frames = {n['extras']['mineassaultRole']: n['translation'] for n in body['nodes']
              if (n.get('extras') or {}).get('mineassaultRole') not in (None, 'root')}
    assert set(frames) == {'muzzle', 'mag_socket'}
    assert frames['muzzle'][2] < frames['mag_socket'][2]
    for doc in [body, *(json.loads(f[0][1]) for f in files.values())]:
        assert sp.credit_problems(doc) == ([], {UID})
        assert doc['asset']['copyright'].startswith('This work is based on "Test Rifle"')
        assert doc['nodes'][doc['scenes'][0]['nodes'][0]]['name'] == f'cc-by_TestUser_{UID}'


def test_override_wins(tmp_path):
    model = rifle(tmp_path)
    result = sp.Model(model, tmp_path / 'out', {'forward': '+X', 'categories': {'ar 30rnd mag_3': 'body'}}, {}).run()
    assert result['orientation'] == {**result['orientation'], 'forward': '+X', 'method': 'override'}
    assert {(p['category'], p['method']) for p in result['parts']} == {('magazine', 'loose'), ('round', 'name')}


def test_restore_after_stripping(tmp_path, monkeypatch):
    monkeypatch.setattr(sp, 'SKETCH', tmp_path)
    model = rifle(tmp_path)
    sp.Model(model, tmp_path / 'out', None, {}).run()
    glb = next((tmp_path / 'out').glob('*.glb'))
    doc = json.loads(chunks(glb)[0][1])
    del doc['asset']['copyright'], doc['asset']['extras']
    for node in doc['nodes']:
        node.pop('extras', None)
    glb.write_bytes(sp.replace_doc(glb, doc))

    class Args:
        files, restore = [glb], True
    try:
        sp.run_verify(Args)
    except SystemExit as stop:
        assert stop.code == 0
    assert sp.credit_problems(json.loads(chunks(glb)[0][1]))[0] == []


def test_classify():
    assert sp.classify('mag_02') == sp.MAGAZINE
    assert sp.classify('magrelease_05') == sp.BODY
    assert sp.classify('55645_0') == sp.ROUND
    assert sp.classify('55645 ar15 30rnd mag (steel)') == sp.MAGAZINE
    assert sp.classify('Cube.001') == sp.BODY
    assert sp.classify('m79 grenade launcher 1') == sp.BODY
    assert sp.classify('trijicon acog 3.5x35 riflescope 1') == sp.OPTIC
    assert sp.classify('zb-26 1 rearsight adjust drum 1') == sp.BODY
    assert sp.caliber('7.62×51mm round 1') == '7.62x51' and sp.caliber('919') == '9x19'
