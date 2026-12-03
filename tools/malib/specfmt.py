"""Spec JSON layout shared by every tool that rewrites `malib/specs`: indent 1; a container of scalars (or of
containers of scalars) inline while its line fits WIDTH."""
from __future__ import annotations

import json
from pathlib import Path

WIDTH = 120


def _flat(value, depth: int) -> bool:
    if isinstance(value, dict):
        value = list(value.values())
    if not isinstance(value, list):
        return True
    return depth > 0 and all(_flat(v, depth - 1) for v in value)


def dumps(value, indent: int = 0, prefix: int = 0) -> str:
    inline = json.dumps(value, ensure_ascii=False)
    if not isinstance(value, (dict, list)) or not value \
            or (_flat(value, 2) and indent + prefix + len(inline) + 1 <= WIDTH):
        return inline
    pad = ' ' * (indent + 1)
    if isinstance(value, dict):
        items = [f'{pad}{json.dumps(k, ensure_ascii=False)}: '
                 + dumps(v, indent + 1, len(json.dumps(k, ensure_ascii=False)) + 2) for k, v in value.items()]
        return '{\n' + ',\n'.join(items) + '\n' + ' ' * indent + '}'
    return '[\n' + ',\n'.join(pad + dumps(v, indent + 1) for v in value) + '\n' + ' ' * indent + ']'


def save(path: Path, value):
    Path(path).write_text(dumps(value) + '\n')


def load(path: Path):
    return json.loads(Path(path).read_text())
