"""Shared safety and validation helpers for deliberate MAPack imports."""
from __future__ import annotations

from datetime import datetime, timezone
from malib import recoilfacts
import json
from pathlib import Path
import re
import subprocess
import sys
import uuid
from collections.abc import Callable

ROOT = Path(__file__).resolve().parents[1]
INCOMING = ROOT / 'content' / 'incoming'
UPSTREAM = ROOT.parent / 'modular-archive-gltf'
GLB_CONVERTER = ROOT / 'tools' / 'convert_packs_glb.py'
PACK_VALIDATOR = ROOT / 'tools' / 'validate_glb_pack_schema.py'
MASS_PROPERTY_BAKER = ROOT / 'tools' / 'bake_mass_properties.py'


def candidate_dir(family: str, name: str | None = None) -> Path:
    """Make a unique incoming directory. Existing pack sources are never targets."""
    slug = re.sub(r'[^a-z0-9_.-]+', '-', (name or family).lower()).strip('-.') or family
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S.%fZ')
    candidate = INCOMING / f'{stamp}-{slug}-{uuid.uuid4().hex[:8]}'
    candidate.mkdir(parents=True, exist_ok=False)
    return candidate


def run_candidate(family: str, tier: str, inputs: list[str], converter_command: Callable[[Path], list[str]],
                  candidate_name: str | None = None,
                  postprocess: Callable[[Path], list[dict]] | None = None) -> Path:
    """Run a converter into an empty candidate, bake GLBs, validate, and record provenance.

    This function intentionally has no promotion/copy mode. Existing content/T1 and content/T2 packs
    are never writable targets of a conversion command.
    """
    if tier not in {'T1', 'T2'}:
        raise ValueError(f'unknown tier proposal {tier!r}')
    candidate = candidate_dir(family, candidate_name)
    mapack = candidate / 'MAPack'
    reports = candidate / 'reports'
    mapack.mkdir()
    reports.mkdir()
    metadata = {
        'format': 'MAPack-candidate-v1',
        'family': family,
        'proposedTier': tier,
        'status': 'converting',
        'inputs': [str(Path(value).resolve()) for value in inputs],
        'approvedContentTouched': False,
    }
    record = candidate / 'conversion.json'
    record.write_text(json.dumps(metadata, indent=2) + '\n')
    try:
        subprocess.run(converter_command(mapack), check=True, cwd=UPSTREAM)
        subprocess.run([sys.executable, str(GLB_CONVERTER), str(mapack), '--write',
                        '--report', str(reports / 'glb-conversion.json')], check=True, cwd=ROOT)
        corrections = recoilfacts.convert(mapack) + (postprocess(mapack) if postprocess is not None else [])
        if corrections:
            metadata['manualCorrections'] = corrections
            record.write_text(json.dumps(metadata, indent=2) + '\n')
        subprocess.run([sys.executable, str(MASS_PROPERTY_BAKER), str(mapack), '--write'], check=True, cwd=ROOT)
        subprocess.run([sys.executable, str(PACK_VALIDATOR), str(mapack)], check=True, cwd=ROOT)
        metadata['status'] = 'converted-and-validated'
        metadata['note'] = 'Review and explicitly promote into content/T1 or content/T2; no automatic install occurs.'
        record.write_text(json.dumps(metadata, indent=2) + '\n')
        print(f'Candidate ready: {candidate}')
        print(f'Proposed tier: {tier}. Existing T1/T2 content was not modified or installed.')
        return candidate
    except Exception as error:
        metadata['status'] = 'conversion-failed'
        metadata['error'] = str(error)
        record.write_text(json.dumps(metadata, indent=2) + '\n')
        raise
