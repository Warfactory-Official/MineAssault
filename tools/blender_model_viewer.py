"""Run in Blender: cycle GLB/glTF/BLEND files under given folders, one loaded at a time (PageUp/PageDown
or the Viewer N-panel tab). Scene is purged and orphan data blocks freed before each load, so VRAM/RAM
holds only the current model regardless of dataset size. Args after --: <folder>...
"""
import sys
from pathlib import Path

import bpy

EXTS = {'.glb', '.gltf', '.blend'}

FILES = []
INDEX = 0


def scan(folders):
    found = set()
    for folder in folders:
        for p in Path(folder).rglob('*'):
            if p.suffix.lower() in EXTS and p.is_file():
                found.add(p.resolve())
    return sorted(found)


def purge_scene():
    for obj in list(bpy.data.objects):
        bpy.data.objects.remove(obj, do_unlink=True)
    for _ in range(2):
        bpy.data.orphans_purge(do_local_ids=True, do_linked_ids=True, do_recursive=True)


def view_fit():
    window = bpy.context.window
    if not window:
        return
    for area in window.screen.areas:
        if area.type == 'VIEW_3D':
            region = next(r for r in area.regions if r.type == 'WINDOW')
            with bpy.context.temp_override(window=window, area=area, region=region):
                bpy.ops.view3d.view_all()
            return


def load_current():
    path = FILES[INDEX]
    purge_scene()
    if path.suffix.lower() == '.blend':
        with bpy.data.libraries.load(str(path), link=False) as (data_from, data_to):
            data_to.objects = data_from.objects
        for obj in data_to.objects:
            if obj is not None:
                bpy.context.scene.collection.objects.link(obj)
        lib = bpy.data.libraries.get(path.name)
        if lib:
            bpy.data.libraries.remove(lib)
    else:
        bpy.ops.import_scene.gltf(filepath=str(path))
    view_fit()
    print(f'MA_VIEWER [{INDEX + 1}/{len(FILES)}] {path}', flush=True)


def step(delta):
    global INDEX
    if not FILES:
        return
    INDEX = (INDEX + delta) % len(FILES)
    load_current()


class MA_OT_viewer_next(bpy.types.Operator):
    bl_idname = 'ma.viewer_next'
    bl_label = 'Next model'

    def execute(self, context):
        step(1)
        return {'FINISHED'}


class MA_OT_viewer_prev(bpy.types.Operator):
    bl_idname = 'ma.viewer_prev'
    bl_label = 'Previous model'

    def execute(self, context):
        step(-1)
        return {'FINISHED'}


class MA_PT_viewer(bpy.types.Panel):
    bl_idname = 'MA_PT_viewer'
    bl_label = 'Viewer'
    bl_space_type = 'VIEW_3D'
    bl_region_type = 'UI'
    bl_category = 'Viewer'

    def draw(self, context):
        layout = self.layout
        if not FILES:
            layout.label(text='no files found')
            return
        layout.label(text=f'{INDEX + 1} / {len(FILES)}')
        layout.label(text=FILES[INDEX].name)
        row = layout.row()
        row.operator('ma.viewer_prev', text='Prev')
        row.operator('ma.viewer_next', text='Next')


CLASSES = (MA_OT_viewer_next, MA_OT_viewer_prev, MA_PT_viewer)
ADDON_KEYMAPS = []


def register():
    for cls in CLASSES:
        bpy.utils.register_class(cls)
    wm = bpy.context.window_manager
    km = wm.keyconfigs.addon.keymaps.new(name='3D View', space_type='VIEW_3D')
    ADDON_KEYMAPS.append((km, km.keymap_items.new('ma.viewer_next', 'PAGE_UP', 'PRESS')))
    ADDON_KEYMAPS.append((km, km.keymap_items.new('ma.viewer_prev', 'PAGE_DOWN', 'PRESS')))


def main():
    folders = sys.argv[sys.argv.index('--') + 1:]
    if not folders:
        raise ValueError('expected one or more folders to scan')
    global FILES
    FILES = scan(folders)
    print(f'MA_VIEWER found {len(FILES)} model file(s)', flush=True)
    register()
    if FILES:
        load_current()


if __name__ == '__main__':
    main()
