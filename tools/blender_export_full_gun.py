"""Run in Blender on a saved full workbench; export a scratch GLB only."""
import sys
from pathlib import Path

import bpy


def main():
    args = sys.argv[sys.argv.index('--') + 1:]
    if len(args) != 1:
        raise ValueError('expected scratch GLB output path')
    if not bpy.context.scene.get('mineassaultFullEdit', False):
        raise ValueError('open a --full workbench, not an anchor-only workbench')
    path = Path(args[0])
    if path.suffix != '.glb' or path.is_relative_to(Path('run').resolve()):
        raise ValueError('export to a scratch .glb outside run/')
    path.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.export_scene.gltf(filepath=str(path), export_format='GLB', export_animations=True,
                              export_yup=True, export_extras=True)
    if not path.is_file():
        raise ValueError('Blender did not write the scratch GLB')
    print('MA_FULL_SCRATCH', path, flush=True)


if __name__ == '__main__':
    main()
