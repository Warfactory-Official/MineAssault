"""content/pack-policy.json writes from generators."""
from __future__ import annotations

import json
import shutil
from pathlib import Path

from malib.rig import ROOT

CONTENT = ROOT / 'content'


def register(pack: Path, tier: str, seeded_from: str) -> None:
    """Generated pack dir (incoming staging) -> copied over tracked `content/packs/<id>` = policy source (+ tier list,
    client view); next `linkContentViews` links it. Hand links in content/client are reset to the policy by every run
    task."""
    path = CONTENT / 'pack-policy.json'
    policy = json.loads(path.read_text())
    pack_id = json.loads((pack / 'pack.mcmeta').read_text())['mineassault']['id']
    tracked = CONTENT / 'packs' / pack_id
    shutil.rmtree(tracked, ignore_errors=True)
    shutil.copytree(pack, tracked)
    entry = policy['packs'].setdefault(pack_id, {'tier': tier})
    entry.update(source=tracked.relative_to(CONTENT).as_posix(), seededFrom=seeded_from)
    entry.setdefault('protected', False)
    if pack_id not in policy['tiers'][entry['tier']]:
        policy['tiers'][entry['tier']].append(pack_id)
    if pack_id not in policy['views']['client']:
        policy['views']['client'].append(pack_id)
    path.write_text(json.dumps(policy, indent=2) + '\n')
