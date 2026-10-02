"""Canonical local MAPack paths; runtime directories are only symlink views."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
CONTENT = ROOT / 'content'
CLIENT_VIEW = CONTENT / 'client'
TESTING_VIEW = CONTENT / 'testing'
TIER_ROOTS = (CONTENT / 'T1', CONTENT / 'T2')


def tier_pack_dirs():
    """Return only canonical T1/T2 pack roots, excluding incoming candidates and link views."""
    return sorted(pack for tier in TIER_ROOTS if tier.is_dir()
                  for pack in tier.iterdir() if pack.is_dir() and (pack / 'pack.mcmeta').is_file())


def pack_roots_with_client_overrides():
    """Tier inventory with the explicit client preview selected for duplicate pack IDs."""
    roots = {}
    for pack in tier_pack_dirs():
        ident = json.loads((pack / 'pack.mcmeta').read_text())['mineassault']['id']
        roots[ident] = pack
    if CLIENT_VIEW.is_dir():
        for pack in CLIENT_VIEW.iterdir():
            if pack.is_dir() and (pack / 'pack.mcmeta').is_file():
                ident = json.loads((pack / 'pack.mcmeta').read_text())['mineassault']['id']
                roots[ident] = pack
    return [roots[ident] for ident in sorted(roots)]
