"""Run inside an anchor workbench .blend: export only named Empty world frames."""
import json
import sys
from pathlib import Path

import bpy
from mathutils import Matrix


TO_BLENDER = Matrix(((1, 0, 0, 0), (0, 0, -1, 0), (0, 1, 0, 0), (0, 0, 0, 1)))


def plain(value):
    if hasattr(value, 'items'):
        return {str(k): plain(v) for k, v in value.items()}
    if hasattr(value, 'to_list'):
        return [plain(v) for v in value.to_list()]
    if isinstance(value, (list, tuple)):
        return [plain(v) for v in value]
    return value


def parent_name(obj, original):
    explicit = obj.get('mineassaultParent')
    if explicit:
        if explicit not in original:
            raise ValueError(f'{obj.name}: mineassaultParent {explicit!r} absent in source model')
        return explicit
    p = obj.parent
    while p is not None:
        if p.name in original:
            return p.name
        p = p.parent
    return None


def main():
    args = sys.argv[sys.argv.index('--') + 1:]
    if len(args) != 2:
        raise ValueError('expected PATCH.json NAME,NAME')
    out = Path(args[0])
    wanted = [n.strip() for n in args[1].split(',') if n.strip()]
    if not wanted or len(set(wanted)) != len(wanted):
        raise ValueError('choose distinct anchor names')
    scene = bpy.context.scene
    original = set(json.loads(scene['mineassaultOriginalNames']))
    frames = {}
    for name in wanted:
        obj = bpy.data.objects.get(name)
        if obj is None or obj.type != 'EMPTY':
            raise ValueError(f'{name}: expected one Empty; no model mesh is exported')
        if obj.get('mineassaultNeedsPlacement', False):
            raise ValueError(f'{name}: TODO Empty has not been placed and approved')
        gltf = TO_BLENDER.inverted() @ obj.matrix_world @ TO_BLENDER
        if abs(gltf.determinant()) < 1e-8:
            raise ValueError(f'{name}: degenerate exported frame')
        frames[name] = {'matrix': [float(gltf[r][c]) for c in range(4) for r in range(4)],
                        'parent': parent_name(obj, original)}
        if 'mineassaultSight' in obj:
            frames[name]['mineassaultSight'] = plain(obj['mineassaultSight'])
    patch = {'version': 1, 'gunId': scene['mineassaultGunId'],
             'baseSourceSha256': scene['mineassaultBaseSourceSha256'], 'anchors': frames}
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(patch, indent=2) + '\n')
    print('MA_ANCHOR_PATCH', out, flush=True)


if __name__ == '__main__':
    main()
