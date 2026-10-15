"""Prunes TACZ-conversion helper nodes (preview-pose bones etc.) that nothing in MA references by name."""
from __future__ import annotations

from pathlib import Path
import re
import subprocess

from malib.glbedit import Glb
from malib.rig import ROOT

SEARCH_GLOBS = ('*.java', '*.py', '*.json', '*.md')
EXCLUDE_GLOBS = ('**/assets/**', '**/build/**', '**/content/incoming/**', '**/__pycache__/**')

REFIT_PREVIEW = re.compile(r'socket_refit(_\w+)?|socket_idle_view|socket_positioning|socket_fixed|socket_ground'
                            r'|socket_thirdperson_hand|refit')


def referenced_names(names: set[str]) -> set[str]:
    """{@code names} appearing as a literal token in MA's own Java/Python/JSON/docs, not model binaries."""
    if not names:
        return set()
    pattern = '(' + '|'.join(re.escape(n) for n in sorted(names)) + ')'
    cmd = ['rg', '-o', '-w', '--no-ignore', '--no-messages', '--no-filename']
    for g in SEARCH_GLOBS:
        cmd += ['-g', g]
    for g in EXCLUDE_GLOBS:
        cmd += ['-g', f'!{g}']
    cmd += [pattern, str(ROOT)]
    found = subprocess.run(cmd, capture_output=True, text=True).stdout
    return set(found.split())


def prune(path: Path, apply: bool, only: re.Pattern | None = None) -> list[str]:
    """Node names an unapplied run would drop, or drops when {@code apply}.

    {@code only} names are a pre-vetted set: the reference search is skipped for them, since this tool's own
    source necessarily spells those names out (as the thing it targets) and would self-match."""
    glb = Glb(path)
    protected = set()
    if only is None:
        names = {n.get('name') for n in glb.nodes if n.get('name')}
        protected = referenced_names(names)
    dropped = glb.prune(protected, only)
    if apply and dropped:
        path.write_bytes(glb.encode())
    return dropped
