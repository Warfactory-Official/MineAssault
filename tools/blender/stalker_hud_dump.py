"""STALKER (X-Ray) HUD hands + weapon -> per-frame bone frames JSON; Blender with the io_scene_xray add-on.

blender -b --factory-startup --python stalker_hud_dump.py -- <config.json>
config: {hands: ogf, gun: ogf or [ogf] (first accepting every gunMotions omf), handMotions: [omf] (later file wins per clip name), gun: ogf, gunMotions: [omf], out: json,
onlyHands / onlyGun: [clip]? (dump only these clips)}.
Frame of bone b = X-Ray bone frame in armature space (pose matrix x MATRIX_BONE^-1); keys per motion frame (30 fps).
"""
import json
import os
import re
import sys

import addon_utils
import bpy

config = json.load(open(sys.argv[sys.argv.index('--') + 1]))
bpy.ops.wm.read_factory_settings(use_empty=True)
addon_utils.enable('io_scene_xray', default_set=True, persistent=False)
from io_scene_xray.formats.motions.const import MATRIX_BONE_INVERTED  # noqa: E402


def load(ogfs, omfs):
    """First of `ogfs` (str or list) whose armature takes every omf."""
    last = None
    for ogf in [ogfs] if isinstance(ogfs, str) else ogfs:
        before = set(bpy.data.objects)
        try:
            return load_one(ogf, omfs, before)
        except RuntimeError as e:
            last = e
            for o in set(bpy.data.objects) - before:
                bpy.data.objects.remove(o)
    raise last


def import_omf(folder, name):
    bpy.ops.xray_import.omf(directory=folder, files=[{'name': name}], import_motions=True, import_bone_parts=False,
                            add_to_motion_list=False)


def pad_bones(arm, omf):
    with open(omf, 'rb') as fh:
        names = {t.decode() for t in re.findall(rb'[A-Za-z0-9_.\-]{3,64}(?=\x00)', fh.read())}
    bpy.context.view_layer.objects.active = arm
    bpy.ops.object.mode_set(mode='EDIT')
    for n in sorted(names - {b.name for b in arm.data.edit_bones}):
        bone = arm.data.edit_bones.new(n)
        bone.head, bone.tail = (0, 0, 0), (0, 0.01, 0)
    bpy.ops.object.mode_set(mode='OBJECT')


def load_one(ogf, omfs, before):
    folder, name = os.path.split(os.path.expanduser(ogf))
    bpy.ops.xray_import.ogf(directory=folder, files=[{'name': name}], import_motions=False)
    arm = next(o for o in bpy.data.objects if o not in before and o.type == 'ARMATURE')
    actions = {}
    for omf in omfs:
        known = set(bpy.data.actions)
        bpy.context.view_layer.objects.active = arm
        for o in bpy.data.objects:
            o.select_set(o == arm)
        folder, name = os.path.split(os.path.expanduser(omf))
        try:
            import_omf(folder, name)
        except RuntimeError:  # omf of another mesh variant: every name in it becomes a (harmless) bone
            for act in set(bpy.data.actions) - known:
                bpy.data.actions.remove(act)
            pad_bones(arm, os.path.join(folder, name))
            import_omf(folder, name)
        for act in bpy.data.actions:
            if act not in known:
                actions[act.name.rsplit('.', 1)[0] if act.name[-4:-3] == '.' else act.name] = act
    return arm, actions


def frames(arm, act):
    arm.animation_data_create()
    arm.animation_data.action = act
    if act.slots:
        arm.animation_data.action_slot = act.slots[0]
    a, b = (int(round(x)) for x in act.frame_range)
    out = []
    for f in range(a, b + 1):
        bpy.context.scene.frame_set(f)
        out.append({p.name: [list(r) for r in (p.matrix @ MATRIX_BONE_INVERTED)] for p in arm.pose.bones})
    return {'frames': out, 'fps': act.xray.fps, 'speed': act.xray.speed}


def skeleton(arm, actions, only=None):
    meshes = {}
    for o in bpy.data.objects:
        if o.type == 'MESH' and o.parent == arm:
            groups = {g.index: g.name for g in o.vertex_groups}
            for v in o.data.vertices:
                if v.groups:
                    meshes.setdefault(groups[v.groups[0].group], []).append(list(o.matrix_world @ v.co))
    return {'rest': {b.name: {'parent': b.parent.name if b.parent else None,
                              'matrix': [list(r) for r in (b.matrix_local @ MATRIX_BONE_INVERTED)]}
                     for b in arm.data.bones},
            'clips': {name: frames(arm, act) for name, act in sorted(actions.items()) if only is None or name in only}, 'vertices': meshes}


hands = skeleton(*load(config['hands'], config['handMotions']), config.get('onlyHands'))
gun = skeleton(*load(config['gun'], config['gunMotions']), config.get('onlyGun'))
with open(os.path.expanduser(config['out']), 'w') as fh:
    json.dump({'hands': hands, 'gun': gun}, fh)
print('DUMPED', len(hands['clips']), len(gun['clips']), flush=True)
