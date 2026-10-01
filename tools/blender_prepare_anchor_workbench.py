"""Run inside Blender to create a safe, packed anchor-authoring .blend file."""
import json
import sys
from pathlib import Path

import bpy
from mathutils import Vector


def main():
    args = sys.argv[sys.argv.index('--') + 1:]
    if len(args) != 1:
        raise ValueError('expected workbench manifest path')
    info = json.loads(Path(args[0]).read_text())
    full = info.get('fullEdit', False)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=info['model'])
    scene = bpy.context.scene
    scene.frame_set(0)
    source = bpy.data.collections.new('SOURCE — editable full gun' if full else
                                      'SOURCE — mesh and animation are read only')
    anchors = bpy.data.collections.new('ANCHORS — place and export these Empties')
    scene.collection.children.link(source)
    scene.collection.children.link(anchors)
    points = []
    for obj in list(scene.objects):
        if obj.type == 'MESH':
            obj.hide_select = not full
            points.extend(obj.matrix_world @ Vector(v) for v in obj.bound_box)
        if obj.name.startswith(('socket_', 'sight_', 'grip_')) or obj.name == 'mount_base':
            anchors.objects.link(obj)
            obj.show_name = True
            obj.show_in_front = True
            obj.empty_display_type = 'ARROWS' if obj.type == 'EMPTY' else obj.empty_display_type
        else:
            source.objects.link(obj)
    span = max((Vector(tuple(max(p[k] for p in points) - min(p[k] for p in points)
                              for k in range(3)))).length, 0.1) if points else 1
    centre = Vector(tuple((max(p[k] for p in points) + min(p[k] for p in points)) / 2
                          for k in range(3))) if points else Vector((0, 0, 0))
    for obj in anchors.objects:
        if obj.type == 'EMPTY':
            obj.empty_display_size = span * 0.025
    for name in info['missingAnchors']:
        empty = bpy.data.objects.new(name, None)
        anchors.objects.link(empty)
        empty.empty_display_type = 'ARROWS'
        empty.empty_display_size = span * 0.035
        empty.location = centre
        empty.show_name = True
        empty.show_in_front = True
        empty.color = (1, 0.18, 0.08, 1)
        empty['mineassaultNeedsPlacement'] = True
        empty['mineassaultParent'] = info.get('defaultParent', 'gunModel')
    scene['mineassaultGunId'] = info['id']
    scene['mineassaultModel'] = info['model']
    scene['mineassaultBaseSourceSha256'] = info['baseSourceSha256']
    scene['mineassaultOriginalNames'] = json.dumps(info['nodeNames'])
    scene['mineassaultFullEdit'] = full
    note = bpy.data.texts.new('MINEASSAULT — READ ME')
    if full:
        note.write('Full gun edit: meshes, rig and Actions are editable. Preserve all original\n'
                   'named nodes used by the pack. Scrub each idle, draw, fire and reload clip.\n'
                   'Save this .blend, then use tools/export_blender_full_gun.py. It writes a\n'
                   'scratch GLB and audits clip names, timing, texture links and node frames.\n'
                   'Never use File > Export over the live run GLB.\n')
    else:
        note.write('Move only the named anchor Empties. Orange TODO Empties start at the body centre;\n'
                   'place each one on the actual feature, then set its custom property\n'
                   'mineassaultNeedsPlacement to false. Use mineassaultParent to name an original\n'
                   'rig node if its Blender parent is ambiguous. Save this .blend.\n\n'
                   'Do not export the whole glTF over the run model. That renames animation clips.\n'
                   'Use the MineAssault anchor export command from docs/ANCHOR_AUTHORING.md.\n')
    scene.unit_settings.system = 'METRIC'
    for screen in bpy.data.screens:
        for area in screen.areas:
            if area.type == 'VIEW_3D':
                space = area.spaces.active
                space.clip_end = max(1000, span * 100)
                space.region_3d.view_location = centre
                space.region_3d.view_distance = span * 1.8
                space.overlay.show_extras = True
    bpy.ops.file.pack_all()
    out = Path(info['blend'])
    out.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(out))
    print('MA_WORKBENCH', out, flush=True)


if __name__ == '__main__':
    main()
