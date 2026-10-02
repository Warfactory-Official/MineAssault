#!/usr/bin/env python3
"""Bake all active gun inventory icons from staged glTFs with headless Blender.

Only the client packs receive PNGs. Hand, ground and frame rendering still use
the glTF. The manifest records every glTF/buffer/texture dependency and PNG
hash so staging can refuse stale or locally edited icons.

  python3 tools/bake_gun_icons.py [--only ns:path] [--verify-only]
"""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

import numpy as np
from PIL import Image, PngImagePlugin

from verify_baked_assets import assets, frames
from glb_format import read_doc
from content_paths import pack_roots_with_client_overrides


ROOT = Path(__file__).resolve().parents[1]
PACKS = pack_roots_with_client_overrides()
ARTIFACTS = ROOT / 'generated/gun_icons'
REPORT = ROOT / 'reports/Gun_icon_bake.json'
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')
EXPOSURE_FLOOR = 0.34
BAKE_VERSION = 2
ROTATE_CLOCKWISE = {
    'mwarchive:qimdemolitionpack_1.0__qimdemolitionpack_1.0/dem.rpg',
    'mwarchive:qimdemolitionpack_1.0__qimdemolitionpack_1.0/dem.rpgnuke',
    'mwarchive:qimpacks_0.0.7__qimweaponspack_0.0.7/qap.kar98',
    'mwarchive:qimpacks_0.0.7__qimweaponspack_0.0.7/qap.m82',
    'mwarchive:qimpacks_0.0.7__qimweaponspack_0.0.7/qap.sa80',
    'mwlevka:levkapack_0.3.0_beta_3/lev.m82',
    'mwnakara:na0.9hotfix/na.cybershot',
    'mwnakara:na0.9hotfix/na.morgan',
    'mwshining:official/tcp.m24a2',
}
ROTATE_COUNTERCLOCKWISE = {
    'mwarchive:qimpacks_0.0.7__qimweaponspack_0.0.7/qap.m4a1',
}


def dependency_hash(path, gltf):
    digest = hashlib.sha256()
    files = [path]
    for entry in gltf.get('buffers', []) + gltf.get('images', []):
        uri = entry.get('uri')
        if uri and not uri.startswith('data:'):
            files.append((path.parent / uri).resolve())
    for file in sorted(set(files)):
        digest.update(str(file).encode())
        digest.update(b'\0')
        digest.update(file.read_bytes())
    return digest.hexdigest()


def inventory():
    rows = []
    for pack_root in PACKS:
        for kind, rid, pack, data in assets(pack_root):
            if kind != 'guns' or not data.get('model'):
                continue
            ns, rel = data['model'].split(':', 1)
            path = pack / 'assets' / ns / rel
            gltf = read_doc(path)
            names = [n.get('name') for n in gltf['nodes']]
            parents = {child: j for j, node in enumerate(gltf['nodes']) for child in node.get('children', [])}
            hidden = {name.lower() for name in data.get('hide', [])}
            auxiliary = False
            for j, node in enumerate(gltf['nodes']):
                if 'mesh' not in node:
                    continue
                while True:
                    name = (names[j] or '').lower()
                    if name in hidden or name.startswith(('flashmodel', 'ammomodel', 'leftarm', 'rightarm',
                                                           'arm:', 'socket_', 'grip_', 'sight_', 'bullet', 'shell')):
                        auxiliary = True
                        break
                    if j not in parents:
                        break
                    j = parents[j]
                if auxiliary:
                    break
            if names.count('sight_aim') != 1:
                raise ValueError(f'{rid}: source aim frame missing or duplicated')
            aim = frames(gltf['nodes'])[names.index('sight_aim')]
            forward = -aim[:3, 2]
            forward /= np.linalg.norm(forward)
            # Blender's glTF importer changes Y-up to Z-up: (x, y, z) -> (x, -z, y).
            blender_forward = [float(forward[0]), float(-forward[2]), float(forward[1])]
            id_ns, id_path = rid.split(':', 1)
            icon_rel = Path('assets') / id_ns / 'textures/gun_icons' / (id_path + '.png')
            rows.append({'id': rid, 'pack': pack.name, 'model': str(path.resolve()),
                         'icon': str(icon_rel), 'output': str((ARTIFACTS / pack.name / icon_rel).resolve()),
                         'target': str((pack / icon_rel).resolve()),
                         'forward': blender_forward, 'hide': data.get('hide', []),
                         'refreshAux': auxiliary,
                         'sourceSha256': dependency_hash(path, gltf)})
    if len(rows) != 1075:
        raise ValueError(f'expected 1075 active guns, found {len(rows)}')
    return sorted(rows, key=lambda r: (r['pack'], r['id']))


def inspect_icon(path):
    with Image.open(path) as image:
        if image.info.get('MineAssaultBakeVersion') != str(BAKE_VERSION):
            raise ValueError(f'{path}: icon uses an older bake composition')
        if image.size != (256, 256) or image.mode != 'RGBA':
            raise ValueError(f'{path}: icon must be transparent RGBA 256x256')
        a = np.asarray(image.getchannel('A'))
        coverage = float((a > 16).mean())
        if not 0.015 <= coverage <= 0.80:
            raise ValueError(f'{path}: suspicious coverage {coverage:.3f}')
    return {'iconSha256': hashlib.sha256(path.read_bytes()).hexdigest(),
            'coverage': round(coverage, 5)}


def lift_dark_icon(path):
    """Match the fork's dark-hull exposure floor without changing transparency."""
    image = Image.open(path).convert('RGBA')
    pixels = np.array(image)
    visible = pixels[:, :, 3] > 64
    if not visible.any():
        return
    rgb = pixels[:, :, :3].astype(np.float32) / 255
    median = float(np.median(rgb[visible] @ np.array([0.2126, 0.7152, 0.0722])))
    if median < EXPOSURE_FLOOR:
        rgb *= EXPOSURE_FLOOR / max(median, 1e-3)
        pixels[:, :, :3] = np.clip(rgb * 255, 0, 255).astype(np.uint8)
    metadata = PngImagePlugin.PngInfo()
    metadata.add_text('MineAssaultBakeVersion', str(BAKE_VERSION))
    Image.fromarray(pixels, 'RGBA').save(path, pnginfo=metadata)


def verify(rows, check_target=True):
    if not REPORT.is_file():
        raise ValueError('no gun icon bake manifest; run the bake first')
    report = json.loads(REPORT.read_text())
    if report.get('version') != BAKE_VERSION:
        raise ValueError('gun icon manifest uses an older bake composition')
    saved = {row['id']: row for row in report['guns']}
    if set(saved) != {row['id'] for row in rows}:
        raise ValueError('gun icon manifest does not cover active guns')
    for row in rows:
        old = saved[row['id']]
        if old['sourceSha256'] != row['sourceSha256']:
            raise ValueError(f"{row['id']}: model/texture changed; rebake icon")
        if inspect_icon(Path(row['output']))['iconSha256'] != old['iconSha256']:
            raise ValueError(f"{row['id']}: icon locally edited or stale")
        if check_target and (not Path(row['target']).is_file() or
                             hashlib.sha256(Path(row['target']).read_bytes()).hexdigest() != old['iconSha256']):
            raise ValueError(f"{row['id']}: staged icon differs from bake")
    print(f'{len(rows)} gun icons verified')


def stage(row):
    source = Path(row['output'])
    target = Path(row['target'])
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.is_file() or target.read_bytes() != source.read_bytes():
        shutil.copyfile(source, target)


def write_report(rows):
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    fields = ('id', 'pack', 'icon', 'sourceSha256', 'iconSha256', 'coverage')
    REPORT.write_text(json.dumps({'version': BAKE_VERSION, 'guns': [
        {key: row[key] for key in fields} for row in rows]}, indent=2) + '\n')


def blender():
    value = os.environ.get('MA_BLENDER')
    path = Path(value) if value else BLENDER
    if not path.is_file():
        raise ValueError(f'Blender binary missing: {path}; set MA_BLENDER')
    return path


def bake(batch, binary):
    with tempfile.TemporaryDirectory(prefix='ma-icon-') as temp:
        manifest = Path(temp) / 'batch.json'
        manifest.write_text(json.dumps({'guns': batch}))
        result = subprocess.run([str(binary), '-b', '-t', '2', '--python',
                                 str(ROOT / 'tools/blender_gun_icons.py'), '--', str(manifest)],
                                cwd=ROOT, text=True, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT)
        if result.returncode:
            raise RuntimeError(f'Blender exited {result.returncode}:\n{result.stdout[-4000:]}')
    for row in batch:
        path = Path(row['output'])
        if row['id'] in ROTATE_CLOCKWISE | ROTATE_COUNTERCLOCKWISE:
            image = Image.open(path).convert('RGBA')
            turn = Image.Transpose.ROTATE_270 if row['id'] in ROTATE_CLOCKWISE else Image.Transpose.ROTATE_90
            image.transpose(turn).save(path)
        lift_dark_icon(path)
        row.update(inspect_icon(path))
        stage(row)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--only', help='bake one gun id for composition review')
    ap.add_argument('--refresh-aux', action='store_true', help='rebake guns with auxiliary or hidden meshes')
    ap.add_argument('--refresh-orientation', action='store_true', help='rebake selected upright source models')
    ap.add_argument('--verify-only', action='store_true')
    ap.add_argument('--stage-only', action='store_true', help='restore verified icons from generated artifacts')
    ap.add_argument('--reindex', action='store_true', help='rehash unchanged icons after lossless GLB conversion')
    ap.add_argument('--resume', action='store_true', help='reuse already rendered icons after an interrupted bake')
    ap.add_argument('--workers', type=int, default=3, help='number of Blender pack batches at once (1-4)')
    args = ap.parse_args()
    if not 1 <= args.workers <= 4:
        raise ValueError('--workers must be between 1 and 4')
    rows = inventory()
    if args.verify_only:
        verify(rows)
        return
    if args.stage_only:
        verify(rows, check_target=False)
        for row in rows:
            stage(row)
        verify(rows)
        return
    if args.reindex:
        for row in rows:
            row.update(inspect_icon(Path(row['output'])))
            stage(row)
        write_report(rows)
        verify(rows)
        return
    if args.only:
        rows = [row for row in rows if row['id'] == args.only]
        if not rows:
            raise ValueError(f'gun not found: {args.only}')
    elif args.refresh_aux:
        rows = [row for row in rows if row['refreshAux']]
    elif args.refresh_orientation:
        rows = [row for row in rows if row['id'] in ROTATE_CLOCKWISE | ROTATE_COUNTERCLOCKWISE]
    binary = blender()
    packs = sorted({row['pack'] for row in rows})

    def run_pack(pack):
        batch = [row for row in rows if row['pack'] == pack]
        pending = []
        for row in batch:
            if args.resume and Path(row['output']).is_file():
                try:
                    row.update(inspect_icon(Path(row['output'])))
                    stage(row)
                    continue
                except (ValueError, OSError):
                    pass
            pending.append(row)
        if pending:
            bake(pending, binary)
        return pack, len(pending), len(batch) - len(pending)

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = [pool.submit(run_pack, pack) for pack in packs]
        for future in as_completed(futures):
            pack, baked, reused = future.result()
            print(f'{pack}: {baked} icons baked, {reused} reused', flush=True)
    if not args.only and not args.refresh_aux and not args.refresh_orientation:
        write_report(rows)
        verify(inventory())


if __name__ == '__main__':
    main()
