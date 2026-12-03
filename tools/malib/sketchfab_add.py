"""Spec guns -> existing default pack, additively: built alone into a scratch pack, new files merged into
`content/packs/<pack>`. Shipped guns' files are never rewritten (a full `sketchfab-pack` regen drops the later in-place
passes: barrel models, sight hides, mounts)."""
from __future__ import annotations

import json
import shutil
import tempfile
from pathlib import Path

from malib import sketchfab
from malib.rig import ROOT

PACKS = ROOT / 'content/packs'


def subset(spec: dict, guns: list[str]) -> dict:
    mags = {k: m for k, m in spec.get('magazines', {}).items() if m.get('model', m.get('gun')) in guns}
    families = {spec['guns'][g]['family'] for g in guns}
    cals = {spec['guns'][g]['calibre'] for g in guns}
    attach = spec.get('attachments', [])
    for entry in (attach if isinstance(attach, list) else [attach]):
        entry['pack'] = entry['pack'].replace('content/client/', 'content/packs/')
    return {**spec, 'guns': {g: spec['guns'][g] for g in guns}, 'magazines': mags,
            'families': {k: v for k, v in spec['families'].items() if k in families},
            'calibres': {k: v for k, v in spec['calibres'].items() if k in cals}}


def merge_json(path: Path, new: dict):
    old = json.loads(path.read_text()) if path.is_file() else {}
    path.write_text(json.dumps({**old, **new}, indent=1) + '\n')


def merge(built: Path, pack: Path, ns: str, guns: list[str], spec: dict):
    """Files of the built subset -> pack. Gun / magazine / model / texture files overwrite (own ids only)."""
    magazines = [k for k, m in spec.get('magazines', {}).items() if m.get('model', m.get('gun')) in guns]
    for source in sorted(built.rglob('*')):
        if not source.is_file():
            continue
        rel = source.relative_to(built)
        target = pack / rel
        if rel.name == 'pack.mcmeta':
            meta, new = json.loads(target.read_text()), json.loads(source.read_text())
            meta['mineassault']['requires'] = list(dict.fromkeys(
                [*meta['mineassault']['requires'], *new['mineassault']['requires']]))
            target.write_text(json.dumps(meta, indent=2) + '\n')
        elif rel.name == 'en_us.json':
            merge_json(target, json.loads(source.read_text()))
        elif rel.name == 'CREDITS.md':
            lines = target.read_text().splitlines()
            lines += [l for l in source.read_text().splitlines() if l.startswith('- ') and l not in lines]
            target.write_text('\n'.join(lines) + '\n')
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, target)


def command(spec_path: Path, guns: list[str]) -> list[str]:
    spec = json.loads(spec_path.read_text())
    unknown = [g for g in guns if g not in spec['guns']]
    if unknown:
        raise SystemExit(f'not in {spec_path.name}: {unknown}')
    shipped = [g for g in guns if 'wfap' not in spec['guns'][g]]
    if shipped:
        raise SystemExit(f'shipped guns, regen via sketchfab-pack: {shipped}')
    sub = subset(spec, guns)
    with tempfile.TemporaryDirectory(prefix='ma-add-') as temp:
        built = sketchfab.build(sub, Path(temp))
        merge(built, PACKS / spec['pack'], spec['namespace'], guns, spec)
    return guns
