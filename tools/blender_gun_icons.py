"""Run inside Blender: render staged gun glTFs to transparent GUI icons.

The three-quarter orthographic, textured and softly lit composition follows
the staged-model icon approach of CombinedAssault/tools/model_icon.py. Blender
imports the actual glTF and its textures, then Cycles bakes the pixels.

  blender -b --python tools/blender_gun_icons.py -- manifest.json
"""
import json
import sys
from pathlib import Path

import bpy
import bmesh
from mathutils import Vector


SIZE = 256
SAMPLES = 8


def bounds(obj):
    return [obj.matrix_world @ Vector(corner) for corner in obj.bound_box]


def excluded(obj, hidden):
    while obj is not None:
        name = obj.name.lower()
        if name in hidden or name.startswith(('flashmodel', 'ammomodel', 'leftarm', 'rightarm', 'arm:',
                                               'socket_', 'grip_', 'sight_', 'bullet', 'shell')):
            return True
        obj = obj.parent
    return False


def body_objects(hidden):
    entries = []
    for obj in bpy.data.objects:
        if obj.type != 'MESH':
            continue
        if excluded(obj, hidden):
            obj.hide_render = True
            continue
        pts = bounds(obj)
        low = Vector(tuple(min(p[k] for p in pts) for k in range(3)))
        high = Vector(tuple(max(p[k] for p in pts) for k in range(3)))
        entries.append((obj, pts, low, high, (high - low).length))
    if not entries:
        raise ValueError('no visible gun meshes')
    main = max(range(len(entries)), key=lambda i: entries[i][4])
    margin = entries[main][4] / 4
    low = entries[main][2].copy()
    high = entries[main][3].copy()
    chosen = {main}
    grew = True
    while grew:
        grew = False
        for i, (_, _, lo, hi, diag) in enumerate(entries):
            if i in chosen or diag < 1e-7:
                continue
            if all(lo[k] <= high[k] + margin and hi[k] >= low[k] - margin for k in range(3)):
                chosen.add(i)
                low = Vector(tuple(min(low[k], lo[k]) for k in range(3)))
                high = Vector(tuple(max(high[k], hi[k]) for k in range(3)))
                grew = True
    for i, (obj, _, _, _, _) in enumerate(entries):
        obj.hide_render = i not in chosen
    return [p for i in chosen for p in entries[i][1]]


def remove_tm800_laser():
    """Its visible laser beam is fused into gunModel and extends 4 units past a 0.8-unit pistol."""
    obj = bpy.data.objects.get('gunModel')
    if obj is None or obj.type != 'MESH':
        raise ValueError('TM800 gunModel mesh missing')
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    beam = [face for face in bm.faces if any((obj.matrix_world @ vert.co).x > 1.0 for vert in face.verts)]
    if not beam:
        bm.free()
        raise ValueError('TM800 laser geometry changed')
    bmesh.ops.delete(bm, geom=beam, context='FACES')
    unused = [vert for vert in bm.verts if not vert.link_faces]
    if unused:
        bmesh.ops.delete(bm, geom=unused, context='VERTS')
    bm.to_mesh(obj.data)
    bm.free()
    obj.data.update()
    bpy.context.view_layer.update()


def setup_scene(points, forward):
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.device = 'CPU'
    scene.cycles.samples = SAMPLES
    scene.render.resolution_x = SIZE
    scene.render.resolution_y = SIZE
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = True
    scene.render.image_settings.file_format = 'PNG'
    scene.render.image_settings.color_mode = 'RGBA'
    scene.view_settings.view_transform = 'Standard'
    scene.view_settings.look = 'Medium High Contrast'
    scene.view_settings.exposure = 0
    scene.view_settings.gamma = 1
    scene.render.threads_mode = 'FIXED'
    scene.render.threads = 2

    up = Vector((0, 0, 1))
    forward = Vector(forward).normalized()
    forward.z = 0 if abs(forward.z) < 0.25 else forward.z
    forward.normalize()
    side = forward.cross(up).normalized()
    if side.length < 1e-5:
        side = Vector((1, 0, 0))
    box_lo = Vector(tuple(min(p[k] for p in points) for k in range(3)))
    box_hi = Vector(tuple(max(p[k] for p in points) for k in range(3)))
    centre = (box_lo + box_hi) / 2
    size = max((box_hi - box_lo).length, 0.01)
    view = (side * 2.4 + forward * 0.55 + up * 0.75).normalized()

    camera_data = bpy.data.cameras.new('Icon camera')
    camera = bpy.data.objects.new('Icon camera', camera_data)
    scene.collection.objects.link(camera)
    scene.camera = camera
    camera.location = centre + view * size * 2
    camera.rotation_euler = (centre - camera.location).to_track_quat('-Z', 'Y').to_euler()
    camera_data.type = 'ORTHO'
    camera_data.lens = 50
    bpy.context.view_layer.update()
    right = camera.matrix_world.to_3x3() @ Vector((1, 0, 0))
    cam_up = camera.matrix_world.to_3x3() @ Vector((0, 1, 0))
    xs = [p.dot(right) for p in points]
    ys = [p.dot(cam_up) for p in points]
    camera_data.ortho_scale = max(max(xs) - min(xs), max(ys) - min(ys), 0.01) * 1.12

    world = bpy.data.worlds.new('Icon ambient')
    world.use_nodes = True
    bg = world.node_tree.nodes.get('Background')
    bg.inputs['Color'].default_value = (0.75, 0.80, 0.88, 1)
    bg.inputs['Strength'].default_value = 0.8
    scene.world = world
    light_data = bpy.data.lights.new('Icon softbox', 'AREA')
    light = bpy.data.objects.new('Icon softbox', light_data)
    scene.collection.objects.link(light)
    light.location = centre + (side * 0.7 - forward * 0.3 + up * 1.5).normalized() * size * 2
    light.rotation_euler = (centre - light.location).to_track_quat('-Z', 'Y').to_euler()
    light_data.energy = 180 * size * size
    light_data.shape = 'DISK'
    light_data.size = size * 1.4


def bake(entry):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=entry['model'])
    if entry['id'] == 'mwnakara:nakara_1.7/nakara.tm800':
        remove_tm800_laser()
    hidden = {name.lower() for name in entry.get('hide', [])}
    points = body_objects(hidden)
    setup_scene(points, entry['forward'])
    out = Path(entry['output'])
    out.parent.mkdir(parents=True, exist_ok=True)
    bpy.context.scene.render.filepath = str(out)
    bpy.ops.render.render(write_still=True)
    print('MA_ICON', entry['id'], out, flush=True)


def main():
    args = sys.argv[sys.argv.index('--') + 1:]
    if len(args) != 1:
        raise ValueError('expected one manifest path')
    for entry in json.loads(Path(args[0]).read_text())['guns']:
        bake(entry)


if __name__ == '__main__':
    main()
