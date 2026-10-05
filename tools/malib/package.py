"""Pack directory -> archive (`<gamedir>/mineassault/packs/<id>.zip`) or addon jar (`mods/`, lowcodefml)."""
from __future__ import annotations

import json
import re
import zipfile
from pathlib import Path

from malib.rig import ROOT

MOD_ID = re.compile(r'[a-z][a-z0-9_]{1,63}')
STORED = {'.png', '.ogg', '.glb'}


def pack_id(pack: Path) -> str:
    return json.loads((pack / 'pack.mcmeta').read_text(encoding='utf-8'))['mineassault']['id']


def files(pack: Path):
    return sorted(p for p in pack.rglob('*') if p.is_file() and not any(
        part.startswith('.') for part in p.relative_to(pack).parts))


def write(out: zipfile.ZipFile, file: Path, name: str):
    stored = file.suffix in STORED
    out.write(file, name, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)


def gradle_property(key: str) -> str:
    for line in (ROOT / 'gradle.properties').read_text(encoding='utf-8').splitlines():
        if line.startswith(key + '='):
            return line.split('=', 1)[1].strip()
    raise KeyError(key)


def mods_toml(mod_id: str, version: str, name: str, license_: str, description: str) -> str:
    return f'''modLoader = "lowcodefml"
loaderVersion = "[1,)"
license = {json.dumps(license_)}

[[mods]]
modId = "{mod_id}"
version = {json.dumps(version)}
displayName = {json.dumps(name)}
description = {json.dumps(description)}

[[dependencies.{mod_id}]]
modId = "mineassault"
type = "required"
versionRange = "[{gradle_property('mod_version')},)"
ordering = "NONE"
side = "BOTH"

[[dependencies.{mod_id}]]
modId = "minecraft"
type = "required"
versionRange = "{gradle_property('minecraft_version_range')}"
ordering = "NONE"
side = "BOTH"
'''


def archive(pack: Path, out_dir: Path) -> Path:
    target = out_dir / f'{pack_id(pack)}.zip'
    tmp = target.with_suffix('.zip.tmp')
    with zipfile.ZipFile(tmp, 'w', compresslevel=6) as out:
        for f in files(pack):
            write(out, f, f.relative_to(pack).as_posix())
    tmp.replace(target)
    return target


def jar(packs: list[Path], out_dir: Path, mod_id: str, version: str, name: str, license_: str) -> Path:
    if not MOD_ID.fullmatch(mod_id):
        raise ValueError(f'mod id {mod_id!r} not {MOD_ID.pattern}')
    ids = [pack_id(p) for p in packs]
    if len(set(ids)) != len(ids):
        raise ValueError(f'duplicate pack ids {ids}')
    descriptions = [json.loads((p / 'pack.mcmeta').read_text(encoding='utf-8'))['pack']['description'] for p in packs]
    target = out_dir / f'{mod_id}-{version}.jar'
    tmp = target.with_suffix('.jar.tmp')
    with zipfile.ZipFile(tmp, 'w', compresslevel=6) as out:
        out.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\n')
        out.writestr('META-INF/neoforge.mods.toml',
                     mods_toml(mod_id, version, name, license_, '; '.join(map(str, descriptions))))
        for pack, pid in zip(packs, ids):
            for f in files(pack):
                write(out, f, f'mineassault_packs/{pid}/{f.relative_to(pack).as_posix()}')
    tmp.replace(target)
    return target


def command(args):
    packs = [p.resolve() for p in args.packs]
    for p in packs:
        if not (p / 'pack.mcmeta').is_file():
            raise ValueError(f'{p}: no pack.mcmeta')
    args.out.mkdir(parents=True, exist_ok=True)
    if args.mod_id is None:
        return [archive(p, args.out) for p in packs]
    if args.license is None:
        raise ValueError('--license required for a jar')
    return [jar(packs, args.out, args.mod_id, args.version, args.name or args.mod_id, args.license)]
