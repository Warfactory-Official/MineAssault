#!/usr/bin/env python3
"""Internal helper: replace candidate MAPack glTF+BIN assets with single-buffer GLBs.

Images remain external PNG resources so skins shared by guns are not copied
into every GLB. All definition model references are updated together. The
source glTF/BIN files are deleted only after both pack trees validate.

Only `content/incoming/<candidate>/MAPack` roots may be written. Use
`tools/mw_to_mapack.py` or `tools/tacz_to_mapack.py` for supported conversions.
"""
import argparse
import collections
import hashlib
import json
from pathlib import Path

from glb_format import bake, chunks, read_doc


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_REPORT = ROOT / 'reports/GLB_conversion.json'
WRITABLE_CANDIDATES = ROOT / 'content' / 'incoming'


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def pack_dirs(root):
    metas = [*root.glob('*/pack.mcmeta'), *root.glob('*/*/pack.mcmeta')]
    return sorted({meta.parent for meta in metas})


def source_models(root):
    return sorted(path for pack in pack_dirs(root) for path in (pack / 'assets').rglob('*.gltf'))


def pack_defs(root):
    return sorted(path for pack in pack_dirs(root) for path in (pack / 'mineassault').rglob('*.json'))


def convert_strings(value):
    if isinstance(value, str):
        return value[:-5] + '.glb' if ':' in value and value.endswith('.gltf') else value
    if isinstance(value, list):
        return [convert_strings(x) for x in value]
    if isinstance(value, dict):
        return {k: convert_strings(v) for k, v in value.items()}
    return value


def check_tree(root, rows, allow_old=False):
    if not allow_old:
        if source_models(root):
            raise ValueError(f'{root}: old glTF files remain')
        if any(True for pack in pack_dirs(root) for _ in (pack / 'assets').rglob('*.bin')):
            raise ValueError(f'{root}: external geometry buffers remain')
    actual = {p.relative_to(root).as_posix(): p for pack in pack_dirs(root)
              for p in (pack / 'assets').rglob('*.glb')}
    if set(actual) != set(rows):
        raise ValueError(f'{root}: GLB inventory differs (missing {len(set(rows)-set(actual))}, '
                         f'extra {len(set(actual)-set(rows))})')
    for rel, info in rows.items():
        path = actual[rel]
        raw = path.read_bytes()
        if sha(raw) != info['sha256']:
            raise ValueError(f'{path}: GLB bytes differ')
        parts = chunks(path)
        doc = json.loads(parts[0][1].decode('utf-8'))
        if len(doc.get('buffers', [])) != 1 or 'uri' in doc['buffers'][0] or len(parts) != 2:
            raise ValueError(f'{path}: GLB has external or multiple geometry buffers')
        capacity = doc['buffers'][0]['byteLength']
        for view in doc.get('bufferViews', []):
            if view.get('buffer', 0) != 0 or view.get('byteOffset', 0) + view['byteLength'] > capacity:
                raise ValueError(f'{path}: buffer view outside embedded BIN')
        for image in doc.get('images', []):
            uri = image.get('uri')
            if uri and not uri.startswith('data:') and not (path.parent / uri).is_file():
                raise ValueError(f'{path}: external texture missing: {uri}')
    for definition in pack_defs(root):
        data = json.loads(definition.read_text())
        refs = []
        def collect(value):
            if isinstance(value, str) and ':' in value and value.endswith(('.gltf', '.glb')):
                refs.append(value)
            elif isinstance(value, list):
                for x in value:collect(x)
            elif isinstance(value, dict):
                for x in value.values():collect(x)
        collect(data)
        if any(ref.endswith('.gltf') for ref in refs):
            raise ValueError(f'{definition}: old model reference remains')
        for ref in refs:
            ns, path = ref.split(':', 1)
            if not any((pack / 'assets' / ns / path).is_file() for pack in pack_dirs(root)):
                raise ValueError(f'{definition}: model {ref} missing')


def make_rows(root):
    rows = {}
    old = []
    sizes = collections.Counter()
    for path in source_models(root):
        relative = path.with_suffix('.glb').relative_to(root).as_posix()
        raw = bake(path)
        rows[relative] = {'sha256': sha(raw), 'sourceSha256': sha(path.read_bytes()),
                          'bytes': len(raw)}
        old.append((path, path.with_suffix('.glb'), raw))
        sizes['sourceGltfBytes'] += path.stat().st_size
        sizes['glbBytes'] += len(raw)
    if not rows:
        raise ValueError(f'{root}: no glTF models to convert')
    return rows, old, sizes


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('packs', nargs='+', type=Path)
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument('--write', action='store_true')
    mode.add_argument('--verify-only', action='store_true')
    ap.add_argument('--report', type=Path, default=DEFAULT_REPORT)
    args = ap.parse_args()
    roots = [path.resolve() for path in args.packs]
    if args.verify_only:
        report = json.loads(args.report.read_text())
        rows = report['models']
        for root in roots:
            check_tree(root, rows)
            print(f'{root}: {len(rows)} GLBs verified')
        return
    for root in roots:
        if not root.is_relative_to(WRITABLE_CANDIDATES.resolve()):
            raise ValueError(f'refusing to rewrite MAPack outside content/incoming: {root}')
    if not args.report.resolve().is_relative_to(WRITABLE_CANDIDATES.resolve()):
        raise ValueError(f'refusing to write a conversion report outside content/incoming: {args.report}')
    if args.report.exists():
        raise ValueError(f'refusing to replace existing candidate report: {args.report}')
    prepared = [make_rows(root) for root in roots]
    rows = prepared[0][0]
    if any(set(other[0]) != set(rows) or
           any(other[0][key]['sha256'] != rows[key]['sha256'] for key in rows)
           for other in prepared[1:]):
        raise ValueError('client/server source models differ before GLB conversion')
    written = []
    defs_backup = []
    old_buffers = set()
    pruned = False
    try:
        for root, (items, models, sizes) in zip(roots, prepared):
            for source, output, raw in models:
                if output.is_file() and output.read_bytes() != raw:
                    raise ValueError(f'{output}: unrelated GLB already exists')
                if not output.is_file():
                    output.write_bytes(raw)
                    written.append(output)
                doc = read_doc(source)
                for buffer in doc.get('buffers', []):
                    uri = buffer.get('uri')
                    if uri and not uri.startswith('data:'):
                        old_buffer = (source.parent / uri).resolve()
                        if not old_buffer.is_relative_to(root.resolve()):
                            raise ValueError(f'{source}: buffer points outside staged packs: {old_buffer}')
                        old_buffers.add(old_buffer)
            for definition in pack_defs(root):
                original = definition.read_bytes()
                data = json.loads(original)
                converted = convert_strings(data)
                if converted != data:
                    defs_backup.append((definition, original))
                    definition.write_text(json.dumps(converted, separators=(',', ':')) + '\n')
        # Validate while old geometry is still present; it remains the rollback source.
        for root in roots:
            check_tree(root, rows, allow_old=True)
        remaining_buffers = {p.resolve() for root in roots for pack in pack_dirs(root)
                             for p in (pack / 'assets').rglob('*.bin')}
        if remaining_buffers != old_buffers:
            raise ValueError(f'unreferenced or missing external buffers: '
                             f'{len(remaining_buffers - old_buffers)} extra, '
                             f'{len(old_buffers - remaining_buffers)} absent')
        pruned = True
        for root in roots:
            for source in source_models(root):
                source.unlink()
        for buffer in old_buffers:
            buffer.unlink()
        for root in roots:
            check_tree(root, rows)
    except Exception:
        if not pruned:
            for definition, original in defs_backup:
                definition.write_bytes(original)
            for output in written:
                if output.is_file():
                    output.unlink()
        raise
    report = {'version': 1, 'models': rows,
              'sourceGltfBytes': prepared[0][2]['sourceGltfBytes'],
              'glbBytes': prepared[0][2]['glbBytes'],
              'modelCount': len(rows)}
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + '\n')
    print(f'{len(rows)} models: {report["sourceGltfBytes"]} glTF JSON bytes -> '
          f'{report["glbBytes"]} GLB bytes per run; {len(old_buffers)} external buffers removed '
          f'across {len(roots)} run(s)')


if __name__ == '__main__':
    main()
