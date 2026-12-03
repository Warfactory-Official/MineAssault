"""Edit a MineAssault pack model in Blender: import (textures found, roles on panels), semantic frames, texture set-up,
clip and definition overview, player reference, check, export back to the pack with GemRender texture links.

Frame: Blender local +Y = glTF -Z (MineAssault forward), local +Z = glTF +Y (up). Units = the model's own
(definition `display.thirdPerson.scale` x 0.09375 m).

Motion preview: the game's motion binding, viewmodel pose and arm solve for the model's gun (headless Gradle via
`tools/ma.py motion-preview`), keyed onto linked copies + player_arms.glb in view space (m), camera at the eye.

Install: `python3 tools/ma.py blender-addon` -> build/mineassault_tools.zip (extension; shared tools/ modules as
bundled wheel); Edit > Preferences > Get Extensions > Install from Disk. Panels: 3D view Sidebar (N) > MineAssault;
Object, Material and Scene properties; File > Import > MineAssault pack model.
"""

import datetime
import functools
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import traceback

import bpy
from bpy.props import BoolProperty, EnumProperty, FloatProperty, PointerProperty, StringProperty
from bpy.app.handlers import persistent
from bpy.types import Operator, Panel, PropertyGroup
from bpy_extras.io_utils import ImportHelper
from mathutils import Matrix, Vector
import numpy as np

import glb_format
from malib import armsolve, assetcheck, butt, irons, motion_audit, preview, reference
from malib.gltf import Gltf

ROLE = assetcheck.ROLE
INTERFACE = assetcheck.INTERFACE
RESOURCE = assetcheck.RESOURCE
ROLES = sorted(assetcheck.ROLE_KEYS)
REPEATABLE = assetcheck.REPEATABLE_ROLES
FRAME_ROLES = assetcheck.FRAME_ROLES
ROLE_ITEMS = [("NONE", "None", "No semantic role")] + [(r, r, assetcheck.ROLE_HINTS[r]) for r in ROLES]
COLLECTION = "MineAssault reference"
REST = ("translation", "rotation", "scale", "matrix")
HAND_NEAR = 5e-4  # WeaponPose.HAND_NEAR, m


def settings_of(obj):
    return obj.mineassault


def is_reference(obj):
    return obj.mineassault.reference


# ---------------------------------------------------------------- checks


def check_object(obj):
    """(errors, warnings) for one object as the export writes it."""
    errors, warnings = [], []
    settings = settings_of(obj)
    role = settings.role
    if role != "NONE":
        if role in FRAME_ROLES and obj.type == "MESH":
            errors.append("frame role %s on a mesh: use Add frame (an empty)" % role)
        if role == "sight_lens" and obj.type != "MESH":
            errors.append("sight_lens must be the lens mesh")
        if role in REPEATABLE and not settings.interface:
            errors.append("%s needs an interface id (slot key, rail name, channel id)" % role)
        if role not in REPEATABLE and settings.interface:
            warnings.append("%s takes no interface; it is dropped on export" % role)
        if obj.matrix_world.to_3x3().determinant() < 0:
            errors.append("is mirrored: frames must not be (negative scale)")
        scale = obj.matrix_world.to_scale()
        if role != "sight_lens" and max(scale) - min(scale) > 1e-4 * max(scale):
            errors.append("non-uniform scale: frames need uniform scale (apply scale on its parents)")
    if obj.type == "MESH":
        if obj.matrix_world.to_3x3().determinant() < 0 and role == "NONE":
            warnings.append("is mirrored: exports inside out")
        if obj.material_slots and not obj.data.uv_layers:
            warnings.append("has no UV map: its texture cannot be placed")
        if len(obj.data.uv_layers) > 1:
            warnings.append("has %d UV maps; GemRender draws the first only" % len(obj.data.uv_layers))
    return errors, warnings


def scene_objects(scene):
    return [obj for obj in scene.objects if not is_reference(obj)]


def check_scene(scene):
    errors, warnings = [], []
    if abs(scene.unit_settings.scale_length - 1.0) > 1e-6:
        warnings.append("scene unit scale %.3f is ignored by the exporter" % scene.unit_settings.scale_length)
    seen = {}
    for obj in scene_objects(scene):
        e, w = check_object(obj)
        errors += ["%s %s" % (obj.name, m) for m in e]
        warnings += ["%s %s" % (obj.name, m) for m in w]
        role = settings_of(obj).role
        if role != "NONE":
            key = (role, settings_of(obj).interface if role in REPEATABLE else "")
            if key in seen:
                errors.append("%s%s on %s and %s" % (role, " " + key[1] if key[1] else "", seen[key], obj.name))
            seen[key] = obj.name
    for material in used_materials(scene):
        e, w = material_problems(material)
        errors += ["material %s %s" % (material.name, m) for m in e]
        warnings += ["material %s %s" % (material.name, m) for m in w]
    close = set(json.loads(scene.mineassault.close_key_clips or "[]"))
    for action in bpy.data.actions:
        if action.name in close and action.get("mineassault_signature") != signature(action):
            warnings.append("clip %s is edited and had keys under 0.01 frame apart: Blender merged them, so an "
                            "instant change now ramps over one key gap; key the change on separate frames, or set "
                            "those keys to Constant" % action.name)
    names = {}
    for action in bpy.data.actions:
        match = assetcheck.SUFFIX.match(action.name)
        if match and match[1] in names:
            warnings.append("clips %s and %s: export keeps both; definitions play %s"
                            % (match[1], action.name, match[1]))
        names[action.name] = action
    return errors, warnings


def used_materials(scene):
    seen = []
    for obj in scene_objects(scene):
        if obj.type == "MESH":
            for slot in obj.material_slots:
                if slot.material is not None and slot.material not in seen:
                    seen.append(slot.material)
    return seen


# ---------------------------------------------------------------- materials


def principled(material):
    if not material.use_nodes:
        return None
    return next((n for n in material.node_tree.nodes if n.type == "BSDF_PRINCIPLED"), None)


def upstream(socket, depth=0):
    if not socket.is_linked or depth > 6:
        return []
    node = socket.links[0].from_node
    found = [node]
    for entry in node.inputs:
        found += upstream(entry, depth + 1)
    return found


def base_image_node(material):
    bsdf = principled(material)
    if bsdf is None:
        return None
    return next((n for n in upstream(bsdf.inputs["Base Color"]) if n.type == "TEX_IMAGE"), None)


def material_problems(material):
    """(errors, warnings) for how the exporter writes this material."""
    errors, warnings = [], []
    if not material.use_nodes:
        return errors, ["has no node tree: exported flat white, untextured"]
    images = [n for n in material.node_tree.nodes if n.type == "TEX_IMAGE"]
    bsdf = principled(material)
    if bsdf is None:
        if images:
            errors.append("has no Principled BSDF: the texture is not exported (use Set up texture)")
        return errors, warnings
    node = base_image_node(material)
    if node is None:
        if images:
            errors.append("texture %s is not connected to Base Color: drawn untextured (use Set up texture)"
                          % (images[0].image.name if images[0].image else "(empty)"))
        return errors, warnings
    chain = [n for n in upstream(bsdf.inputs["Base Color"]) if n != node]
    between = [n for n in chain if n not in upstream(node.inputs["Vector"])]
    if between:
        warnings.append("Base Color goes through %s before the texture: the exporter keeps only the image"
                        % ", ".join(sorted({n.bl_label for n in between})))
    if node.image is None:
        errors.append("image texture node has no image")
        return errors, warnings
    image = node.image
    for feeder in upstream(node.inputs["Vector"]):
        if feeder.type == "UVMAP" and feeder.uv_map:
            warnings.append("texture reads UV map '%s'; GemRender reads the first UV map" % feeder.uv_map)
        if feeder.type == "MAPPING":
            warnings.append("texture goes through a Mapping node: the game ignores the offset/scale")
    if image.source == "GENERATED" or not image.filepath and image.packed_file is None:
        warnings.append("image %s was never saved: exported as %s.png" % (image.name, os.path.splitext(image.name)[0]))
    elif image.is_dirty:
        warnings.append("image %s has unsaved painting: exported from memory into the pack" % image.name)
    if image.file_format != "PNG" and os.path.splitext(image.filepath or image.name)[1].lower() != ".png":
        warnings.append("image %s is %s; the game reads PNG" % (image.name, image.file_format))
    if material.mineassault.alpha == "AUTO" and bsdf.inputs["Alpha"].is_linked:
        warnings.append("Alpha is connected but Transparency is Auto: pick Cut-out or See-through")
    return errors, warnings


def setup_texture(material, image, alpha):
    """Principled BSDF <- Image Texture (Closest) on Base Color; Alpha linked unless OPAQUE."""
    material.use_nodes = True
    tree = material.node_tree
    tree.nodes.clear()
    out = tree.nodes.new("ShaderNodeOutputMaterial")
    out.location = (300, 0)
    bsdf = tree.nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.inputs["Metallic"].default_value = 0.0
    bsdf.inputs["Roughness"].default_value = 1.0
    texture = tree.nodes.new("ShaderNodeTexImage")
    texture.location = (-400, 0)
    texture.image = image
    texture.interpolation = "Closest"
    tree.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    tree.links.new(texture.outputs["Color"], bsdf.inputs["Base Color"])
    if alpha != "OPAQUE":
        tree.links.new(texture.outputs["Alpha"], bsdf.inputs["Alpha"])
    material.mineassault.alpha = alpha


def target_material(context):
    """Material tab's material, else the active object's (3D view sidebar)."""
    material = getattr(context, "material", None)
    if material is None and context.object is not None:
        material = context.object.active_material
    return material


def image_file(image):
    """The image's own file on disk, or None (generated, packed, unsaved paint)."""
    if image is None or image.packed_file is not None or image.is_dirty or not image.filepath:
        return None
    path = bpy.path.abspath(image.filepath, library=image.library)
    return path if os.path.isfile(path) else None


# ---------------------------------------------------------------- extras


def plain(value):
    if hasattr(value, "to_dict"):
        return value.to_dict()
    if hasattr(value, "to_list"):
        return value.to_list()
    if isinstance(value, (list, tuple)):  # IDP array of groups: Python list of IDPropertyGroup
        return [plain(v) for v in value]
    return value


def take_extras(idblock):
    """The glTF importer's custom properties (= extras), removed from the block."""
    extras = {key: plain(idblock[key]) for key in list(idblock.keys()) if not key.startswith("_")}
    for key in extras:
        del idblock[key]
    return extras


def apply_extras(obj, extras):
    settings = settings_of(obj)
    settings.raw_extras = json.dumps(extras) if extras else ""
    role = extras.get(ROLE)
    if role is not None and role not in assetcheck.ROLE_KEYS:
        # silently dropped => lost on export (stale build dropped feed_cover)
        raise ValueError(f"{obj.name}: role {role!r} unknown to this add-on build: reinstall `ma.py blender-addon`")
    settings.role = role if role is not None else "NONE"
    settings.interface = extras.get(INTERFACE, "") if isinstance(extras.get(INTERFACE), str) else ""


def merged_extras(obj):
    """Panel role / interface over the imported extras; every other key kept."""
    settings = settings_of(obj)
    out = json.loads(settings.raw_extras or "{}")
    out.pop(ROLE, None)
    out.pop(INTERFACE, None)
    if settings.role != "NONE":
        out[ROLE] = settings.role
        if settings.role in REPEATABLE and settings.interface:
            out[INTERFACE] = settings.interface
    return out


def material_out(source, material):
    """Panel transparency (AUTO = exporter's) and imported extras onto one exported material."""
    settings = source.mineassault
    if settings.alpha != "AUTO":
        material["alphaMode"] = settings.alpha
        material.pop("alphaCutoff", None)
        if settings.alpha == "MASK":
            material["alphaCutoff"] = float(settings.cutoff)
    elif material.get("alphaMode") == "MASK":
        cutoff = material.get("alphaCutoff", 0.5)
        material["alphaCutoff"] = min(assetcheck.CUTOUTS, key=lambda c: abs(c - cutoff))
    raw = json.loads(settings.raw_extras or "{}")
    if raw:
        material["extras"] = {**raw, **material.get("extras", {})}


# ---------------------------------------------------------------- clips


def fcurves(action):
    """(slot identifier, fcurve) of an action; layered (4.4+) or legacy."""
    if hasattr(action, "layers") and action.layers:
        return [(bag.slot.identifier, curve) for layer in action.layers for strip in layer.strips
                for bag in strip.channelbags for curve in bag.fcurves]
    return [("", curve) for curve in getattr(action, "fcurves", [])]


def signature(action):
    """Hash of every key; equal before and after => the clip was not edited."""
    parts = []
    for slot, curve in sorted(fcurves(action), key=lambda e: (e[0], e[1].data_path, e[1].array_index)):
        parts.append((slot, curve.data_path, curve.array_index, curve.mute,
                      [(tuple(k.co), tuple(k.handle_left), tuple(k.handle_right), k.interpolation, k.easing)
                       for k in curve.keyframe_points]))
    return hashlib.sha256(repr(parts).encode()).hexdigest()


def close_keys(gltf, binary, fps):
    """Clips with keys under 0.01 frame apart: Blender merges them (a step becomes a ramp) when the clip is edited."""
    out = set()
    for clip in gltf.get("animations", []):
        for sampler in clip.get("samplers", []):
            accessor = gltf["accessors"][sampler["input"]]
            view = gltf["bufferViews"][accessor["bufferView"]]
            start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
            times = struct.unpack_from("<%df" % accessor["count"], binary, start)
            if any(b - a < 0.01 / fps for a, b in zip(times, times[1:])):
                out.add(clip.get("name"))
                break
    return sorted(out)


def keep_clips(gltf, binary, original, original_binary, unedited):
    """Unedited clips ({export name: original name}) copied from the original file (bit-exact keys); Blender's
    export of them dropped. Channels retargeted by node name; a clip whose nodes are gone keeps Blender's version.
    Returns (binary, kept names)."""
    nodes = {n.get("name"): i for i, n in enumerate(gltf.get("nodes", []))}
    sources = {a.get("name"): a for a in original.get("animations", [])}
    blob = bytearray(binary)
    kept = []
    for index, clip in enumerate(gltf.get("animations", [])):
        source = sources.get(unedited.get(clip.get("name")))
        if source is None:
            continue
        names = [original["nodes"][c["target"]["node"]].get("name") for c in source["channels"]]
        if any(name not in nodes for name in names):
            continue
        copied = {}

        def accessor(i):
            if i not in copied:
                entry = dict(original["accessors"][i])
                view = original["bufferViews"][entry["bufferView"]]
                start = view.get("byteOffset", 0)
                payload = original_binary[start:start + view["byteLength"]]
                while len(blob) % 4:
                    blob.append(0)
                gltf["bufferViews"].append({k: v for k, v in view.items() if k not in ("buffer", "byteOffset")}
                                           | {"buffer": 0, "byteOffset": len(blob)})
                blob.extend(payload)
                entry["bufferView"] = len(gltf["bufferViews"]) - 1
                gltf["accessors"].append(entry)
                copied[i] = len(gltf["accessors"]) - 1
            return copied[i]

        samplers = [dict(s, input=accessor(s["input"]), output=accessor(s["output"])) for s in source["samplers"]]
        channels = [{"sampler": c["sampler"], "target": dict(c["target"], node=nodes[name])}
                    for c, name in zip(source["channels"], names)]
        gltf["animations"][index] = {**source, "name": clip["name"], "samplers": samplers, "channels": channels}
        kept.append(clip.get("name"))
    names = {a.get("name") for a in gltf.get("animations", [])}
    for source in original.get("animations", []):
        # Blender has no empty action: a channel-less clip (named timeline, held pose) comes back from the original.
        if not source.get("channels") and source.get("name") not in names:
            gltf.setdefault("animations", []).append(dict(source))
            kept.append(source.get("name"))
    return repack(gltf, bytes(blob)), kept


def repack(gltf, data):
    """Drop accessors and buffer views nothing uses; one buffer. Returns its bytes."""
    used = set()
    for mesh in gltf.get("meshes", []):
        for primitive in mesh["primitives"]:
            used.update(primitive["attributes"].values())
            used.update(v for target in primitive.get("targets", []) for v in target.values())
            if "indices" in primitive:
                used.add(primitive["indices"])
    for animation in gltf.get("animations", []):
        for sampler in animation.get("samplers", []):
            used.update((sampler["input"], sampler["output"]))
    for skin in gltf.get("skins", []):
        if "inverseBindMatrices" in skin:
            used.add(skin["inverseBindMatrices"])
    accessors = sorted(used)
    acc_map = {old: new for new, old in enumerate(accessors)}
    gltf["accessors"] = [gltf["accessors"][i] for i in accessors]
    views = sorted({a["bufferView"] for a in gltf["accessors"] if "bufferView" in a}
                   | {i["bufferView"] for i in gltf.get("images", []) if "bufferView" in i})
    view_map, out = {}, bytearray()
    for old in views:
        entry = gltf["bufferViews"][old]
        while len(out) % 4:
            out.append(0)
        start = entry.get("byteOffset", 0)
        payload = data[start:start + entry["byteLength"]]
        entry["byteOffset"] = len(out)
        out.extend(payload)
        view_map[old] = len(view_map)
    gltf["bufferViews"] = [gltf["bufferViews"][i] for i in views]
    for accessor in gltf["accessors"]:
        if "bufferView" in accessor:
            accessor["bufferView"] = view_map[accessor["bufferView"]]
    for image in gltf.get("images", []):
        if "bufferView" in image:
            image["bufferView"] = view_map[image["bufferView"]]
    for mesh in gltf.get("meshes", []):
        for primitive in mesh["primitives"]:
            primitive["attributes"] = {k: acc_map[v] for k, v in primitive["attributes"].items()}
            if "targets" in primitive:
                primitive["targets"] = [{k: acc_map[v] for k, v in t.items()} for t in primitive["targets"]]
            if "indices" in primitive:
                primitive["indices"] = acc_map[primitive["indices"]]
    for animation in gltf.get("animations", []):
        for sampler in animation.get("samplers", []):
            sampler["input"], sampler["output"] = acc_map[sampler["input"]], acc_map[sampler["output"]]
    for skin in gltf.get("skins", []):
        if "inverseBindMatrices" in skin:
            skin["inverseBindMatrices"] = acc_map[skin["inverseBindMatrices"]]
    gltf["buffers"][0]["byteLength"] = len(out)
    return bytes(out)


def unedited_clips(scene):
    """{action name: imported clip name} for actions whose keys are as imported."""
    return {a.name: a["mineassault_clip"] for a in bpy.data.actions
            if a.get("mineassault_signature") == signature(a) and "mineassault_clip" in a}


# ---------------------------------------------------------------- import


def resolved_copy(path, folder):
    """Copy of a pack model whose image / buffer URIs point at the resolved pack files (absolute)."""
    pack, _ = assetcheck.pack_of(path)
    gltf, binary = assetcheck.load(path)
    for entry in gltf.get("images", []) + gltf.get("buffers", []):
        location = (entry.get("extras") or {}).get(RESOURCE)
        file = assetcheck.resolve(pack, location) if location else None
        if file is not None:
            entry["uri"] = Path(file).as_posix()
            entry.pop("bufferView", None)
        elif "uri" in entry and not entry["uri"].startswith("data:"):
            entry["uri"] = (Path(path).parent / entry["uri"]).resolve().as_posix()
    target = os.path.join(folder, "mineassault_import" + Path(path).suffix)
    if binary is not None:
        with open(target, "wb") as out:
            out.write(glb_format.encode(gltf, binary))
    else:
        with open(target, "w", encoding="utf-8") as out:
            json.dump(gltf, out)
    return target, gltf


def import_pack_model(context, path, replace=True):
    """Pack model -> scene (replace: every object removed first; the default cube would export with the model).
    Roles onto the panels, every extra kept; Export writes back to the same file. Returns (objects, materials,
    actions) imported."""
    path = os.path.realpath(path)
    if assetcheck.pack_of(path)[0] is None:
        raise ValueError("not inside <pack>/assets/<namespace>/: " + path)
    if replace:
        for obj in list(context.scene.objects):
            bpy.data.objects.remove(obj, do_unlink=True)
        # Leftover meshes / materials would push the new ones to `<name>.001`, exported under that name.
        bpy.data.orphans_purge(do_recursive=True)
    folder = tempfile.mkdtemp(prefix="mineassault-", dir=bpy.app.tempdir or None)
    objects, materials, actions = set(bpy.data.objects), set(bpy.data.materials), set(bpy.data.actions)
    try:
        temp, gltf = resolved_copy(path, folder)
        # Unpacked: a packed image has no pack file to reference in place on export.
        bpy.ops.import_scene.gltf(filepath=temp, import_pack_images=False)
    finally:
        shutil.rmtree(folder, ignore_errors=True)
    new_objects = [o for o in bpy.data.objects if o not in objects]
    new_materials = [m for m in bpy.data.materials if m not in materials]
    new_actions = [a for a in bpy.data.actions if a not in actions]
    for obj in new_objects:
        apply_extras(obj, take_extras(obj))
        obj["mineassault_basis"] = [v for row in obj.matrix_basis for v in row]
    by_name = {m.get("name"): m for m in gltf.get("materials", [])}
    for material in new_materials:
        take_extras(material)
        match = assetcheck.SUFFIX.match(material.name)
        source = by_name.get(material.name) or (by_name.get(match[1]) if match else None) or {}
        settings = material.mineassault
        settings.alpha = source.get("alphaMode", "OPAQUE")
        cutoff = source.get("alphaCutoff", 0.5)
        settings.cutoff = "%.1f" % min(assetcheck.CUTOUTS, key=lambda c: abs(c - cutoff))
        settings.raw_extras = json.dumps(source["extras"]) if source.get("extras") else ""
    clips = {a.get("name") for a in gltf.get("animations", [])}
    for action in new_actions:
        match = assetcheck.SUFFIX.match(action.name)
        if action.name not in clips and match and match[1] in clips and bpy.data.actions.get(match[1]) is None:
            action.name = match[1]
        action.use_fake_user = True
        action["mineassault_signature"] = signature(action)
        action["mineassault_clip"] = action.name
    scene = context.scene.mineassault
    scene.model_file = path
    scene.model_roots = json.dumps([o.name for o in new_objects if o.parent is None])
    scene.root_extras = json.dumps(gltf.get("extras", {}))
    scene.node_order = json.dumps([n.get("name") for n in gltf.get("nodes", [])])
    scene.node_rest = json.dumps({n["name"]: {k: n[k] for k in REST if k in n} for n in gltf.get("nodes", [])
                                  if n.get("name")})
    scene.clip_order = json.dumps([a.get("name") for a in gltf.get("animations", [])])
    scene.data_names = json.dumps({key: [m.get("name") for m in gltf.get(key, [])] for key in ("meshes", "materials")})
    scene.image_order = json.dumps([(i.get("extras") or {}).get(RESOURCE) for i in gltf.get("images", [])])
    _, binary = assetcheck.buffer_bytes(path)
    scene.close_key_clips = json.dumps(close_keys(gltf, binary, context.scene.render.fps
                                                  / context.scene.render.fps_base))
    return new_objects, new_materials, new_actions


# ---------------------------------------------------------------- export


def export_gltf(context, folder):
    """Visible objects of the imported model's hierarchies (leftover scene objects exported as extra roots), no
    references, to <folder>/model.gltf (+ .bin, textures/). Clips at their own key times (no slide to zero:
    definitions name absolute clip windows)."""
    gltf_path = os.path.join(folder, "model.gltf")
    selection = list(context.selected_objects)
    active = context.view_layer.objects.active
    roots = set(json.loads(context.scene.mineassault.model_roots or "[]"))
    if not roots:
        raise ValueError("no imported model roots recorded (scene imported by an older add-on): re-import the model")

    def top(obj):
        while obj.parent is not None:
            obj = obj.parent
        return obj.name

    try:
        for obj in context.scene.objects:
            obj.select_set(obj.visible_get() and not is_reference(obj) and top(obj) in roots)
        bpy.ops.export_scene.gltf(
            filepath=gltf_path,
            export_format="GLTF_SEPARATE",
            export_texture_dir="textures",
            use_selection=True,
            export_yup=True,
            export_extras=False,
            export_animations=True,
            export_animation_mode="ACTIONS",
            export_force_sampling=False,
            export_anim_slide_to_zero=False,
            export_frame_range=False,
            export_optimize_animation_size=False,
        )
    finally:
        for obj in context.scene.objects:
            obj.select_set(obj in selection)
        context.view_layer.objects.active = active
    return gltf_path


def reorder(gltf, nodes, clips):
    """Nodes and clips back into the imported order (diffable; node indices compared by the clip oracle); new ones
    after, in exporter order."""
    rank = {name: i for i, name in enumerate(nodes)}
    old = gltf.get("nodes", [])
    order = sorted(range(len(old)), key=lambda i: (rank.get(old[i].get("name"), len(rank)), i))
    new_index = {o: n for n, o in enumerate(order)}
    gltf["nodes"] = [old[i] for i in order]
    for node in gltf["nodes"]:
        if "children" in node:
            node["children"] = [new_index[c] for c in node["children"]]
    for scene in gltf.get("scenes", []):
        scene["nodes"] = [new_index[n] for n in scene.get("nodes", [])]
    for skin in gltf.get("skins", []):
        skin["joints"] = [new_index[j] for j in skin["joints"]]
        if "skeleton" in skin:
            skin["skeleton"] = new_index[skin["skeleton"]]
    for clip in gltf.get("animations", []):
        for channel in clip.get("channels", []):
            if "node" in channel.get("target", {}):
                channel["target"]["node"] = new_index[channel["target"]["node"]]
    rank = {name: i for i, name in enumerate(clips)}
    gltf["animations"] = sorted(gltf.get("animations", []), key=lambda a: rank.get(a.get("name"), len(rank)))
    if not gltf["animations"]:
        del gltf["animations"]


def unmoved(obj):
    """Local transform as imported."""
    stored = obj.get("mineassault_basis")
    return stored is not None and all(abs(a - b) < 1e-6 for a, b in
                                      zip(stored, [v for row in obj.matrix_basis for v in row]))


def restore_rest(gltf, rest, objects):
    """Imported rest transform back on animated nodes (Blender writes the pose at the current frame: motion `weapon`
    must stay identity, undriven clips show the rest) and on unmoved objects (importer garbage under a parent scaled
    to 0, float drift)."""
    animated = {c["target"]["node"] for a in gltf.get("animations", []) for c in a.get("channels", [])
                if "node" in c.get("target", {})}
    for index, node in enumerate(gltf.get("nodes", [])):
        obj = objects.get(node.get("name"))
        if node.get("name") in rest and (index in animated or obj is not None and unmoved(obj)):
            for key in REST:
                node.pop(key, None)
            node.update(rest[node["name"]])


def keep_unrepresented(gltf, original):
    """Scene name + extras and orphan meshless nodes (importer hides them; not exported) back from the replaced file."""
    for scene, before in zip(gltf.get("scenes", []), original.get("scenes", [])):
        for key in ("name", "extras"):
            scene.pop(key, None)
            if key in before:
                scene[key] = before[key]
    nodes = original.get("nodes", [])
    reached = set()
    stack = [n for scene in original.get("scenes", []) for n in scene.get("nodes", [])]
    while stack:
        i = stack.pop()
        reached.add(i)
        stack += nodes[i].get("children", [])
    present = {n.get("name") for n in gltf.get("nodes", [])}
    gltf.setdefault("nodes", []).extend(
        {k: v for k, v in n.items() if k in REST + ("name", "extras")} for i, n in enumerate(nodes)
        if i not in reached and n.get("name") not in present and not n.get("children")
        and not any(k in n for k in ("mesh", "skin", "camera")))


def unsuffix(entries, imported):
    """Blender `<name>.NNN` (name held by another scene's datablock at import) -> imported `<name>` when no other
    entry has it. Returns {imported name: Blender name} of the renamed."""
    imported, taken = set(imported), {e.get("name") for e in entries}
    renamed = {}
    for entry in entries:
        name = entry.get("name") or ""
        match = assetcheck.SUFFIX.match(name)
        if name not in imported and match and match[1] in imported and match[1] not in taken:
            entry["name"] = renamed_to = match[1]
            taken.add(renamed_to)
            renamed[renamed_to] = name
    return renamed


def finish(context, gltf_path, target):
    """Exported glTF -> pack model at target: extras, materials, clip names, image links (in-pack image referenced in
    place, else copied to textures/<model dir>/), GLB when target is .glb. Returns (texture files written)."""
    scene = context.scene
    with open(gltf_path, encoding="utf-8") as source:
        gltf = json.load(source)
    here = os.path.dirname(gltf_path)
    data_names = json.loads(scene.mineassault.data_names or "{}")
    renamed = unsuffix(gltf.get("nodes", []), json.loads(scene.mineassault.node_order or "[]"))
    objects = {n.get("name"): scene.objects.get(renamed.get(n.get("name"), n.get("name", ""))) for n in
               gltf.get("nodes", [])}
    unsuffix(gltf.get("meshes", []), data_names.get("meshes", []))
    materials = unsuffix(gltf.get("materials", []), data_names.get("materials", []))
    for node in gltf.get("nodes", []):
        obj = objects[node.get("name")]
        extras = merged_extras(obj) if obj is not None else {}
        node.pop("extras", None)
        if extras:
            node["extras"] = extras
    for material in gltf.get("materials", []):
        source = bpy.data.materials.get(materials.get(material.get("name"), material.get("name", "")))
        if source is not None:
            material_out(source, material)
    names = {a.get("name") for a in gltf.get("animations", [])}
    for clip in gltf.get("animations", []):
        match = assetcheck.SUFFIX.match(clip.get("name", ""))
        if match and match[1] not in names:
            names.add(match[1])
            clip["name"] = match[1]
    if os.path.isfile(target):
        keep_unrepresented(gltf, assetcheck.load(target)[0])
    reorder(gltf, json.loads(scene.mineassault.node_order or "[]"), json.loads(scene.mineassault.clip_order or "[]"))
    pack, ns = assetcheck.pack_of(target)
    textures = os.path.join(str(pack), "assets", ns, "textures",
                            os.path.dirname(os.path.relpath(target, os.path.join(str(pack), "assets", ns, "models"))))
    images = {}
    for image in bpy.data.images:
        images.setdefault(image.name, image)
        images.setdefault(os.path.splitext(image.name)[0], image)
    written = []
    for entry in gltf.get("images", []):
        uri = entry.pop("uri", None)
        if uri is None:
            continue
        exported = os.path.normpath(os.path.join(here, uri.replace("/", os.sep)))
        source = image_file(images.get(entry.get("name", "")))
        location = assetcheck.location_of(source) if source else None
        if location is None:
            os.makedirs(textures, exist_ok=True)
            final = os.path.join(textures, os.path.basename(exported))
            shutil.copyfile(exported, final)
            written.append(final)
            location = assetcheck.location_of(final)
            source = final
        entry["uri"] = os.path.relpath(source, os.path.dirname(target)).replace(os.sep, "/")
        entry["mimeType"] = "image/png"
        entry.setdefault("extras", {})[RESOURCE] = location
    if not gltf.get("meshes") and os.path.isfile(target):
        # No geometry: Blender drops every material; the definition's skins still size against the base image.
        original = assetcheck.load(target)[0]
        if not any("bufferView" in i for i in original.get("images", [])):
            for key in ("materials", "textures", "samplers", "images"):
                if original.get(key):
                    gltf[key] = original[key]
    rank = {location: i for i, location in enumerate(json.loads(scene.mineassault.image_order or "[]"))}
    images = gltf.get("images", [])
    order = sorted(range(len(images)), key=lambda i: (rank.get(images[i]["extras"][RESOURCE], len(rank)), i))
    gltf["images"] = [images[i] for i in order]
    for texture in gltf.get("textures", []):
        texture["source"] = order.index(texture["source"])
    root = json.loads(scene.mineassault.root_extras or "{}")
    root["mineassaultEditedBy"] = "tools/blender/mineassault_tools.py"
    gltf["extras"] = root
    if not gltf.get("buffers"):
        gltf["buffers"] = [{"byteLength": 0}]
        binary = b""
    else:
        with open(os.path.join(here, gltf["buffers"][0]["uri"].replace("/", os.sep)), "rb") as source:
            binary = source.read()
    kept = []
    if os.path.isfile(target):
        original, original_binary = assetcheck.buffer_bytes(target)
        binary, kept = keep_clips(gltf, binary, original, original_binary, unedited_clips(scene))
    restore_rest(gltf, json.loads(scene.mineassault.node_rest or "{}"), objects)
    buffer = gltf["buffers"][0]
    buffer.pop("uri", None)
    if not binary:
        del gltf["buffers"]
    os.makedirs(os.path.dirname(target), exist_ok=True)
    temp = target + ".writing"
    if target.endswith(".glb"):
        with open(temp, "wb") as out:
            out.write(glb_format.encode(gltf, binary) if binary else json_glb(gltf))
    elif not binary:
        with open(temp, "w", encoding="utf-8") as out:
            json.dump(gltf, out, separators=(",", ":"), ensure_ascii=False)
    else:
        bin_path = os.path.splitext(target)[0] + ".bin"
        with open(bin_path, "wb") as out:
            out.write(binary)
        buffer["uri"] = os.path.basename(bin_path)
        buffer.setdefault("extras", {})[RESOURCE] = assetcheck.location_of(bin_path)
        with open(temp, "w", encoding="utf-8") as out:
            json.dump(gltf, out, separators=(",", ":"), ensure_ascii=False)
    os.replace(temp, target)
    return written, kept


def json_glb(gltf):
    """GLB with a JSON chunk only (no geometry, no buffers)."""
    chunk = json.dumps(gltf, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    chunk += b" " * (-len(chunk) % 4)
    return struct.pack("<4sII", b"glTF", 2, 20 + len(chunk)) + struct.pack("<I4s", len(chunk), b"JSON") + chunk


def backup(target):
    """Previous model -> <packs dir>/.mineassault_backups/<pack>/<path>.<UTC>; outside every pack."""
    if not os.path.isfile(target):
        return None
    pack, _ = assetcheck.pack_of(target)
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    copy = os.path.join(str(pack.parent), ".mineassault_backups", pack.name,
                        os.path.relpath(target, str(pack)) + "." + stamp)
    os.makedirs(os.path.dirname(copy), exist_ok=True)
    shutil.copy2(target, copy)
    return copy


def export_model(context, target):
    """check -> export -> pack model; returns (written textures, backup, report)."""
    clear_preview(context)  # its hidden model objects would not export
    folder = tempfile.mkdtemp(prefix="mineassault-", dir=bpy.app.tempdir or None)
    try:
        gltf_path = export_gltf(context, folder)
        saved = backup(target)
        written, kept = finish(context, gltf_path, target)
    finally:
        shutil.rmtree(folder, ignore_errors=True)
    return written, saved, kept, assetcheck.check_model(target)


def model_path(context):
    """Scene model file, links resolved (`defaultAssets/*.glb` -> pack file); "" unset."""
    path = context.scene.mineassault.model_file
    return os.path.realpath(bpy.path.abspath(path)) if path else ""


def repo_of(path):
    """MineAssault checkout above path (tools/ma.py + gradlew); None elsewhere."""
    for parent in Path(os.path.abspath(path)).parents:
        if (parent / "tools" / "ma.py").is_file() and (parent / "gradlew").is_file():
            return parent
    return None


# ---------------------------------------------------------------- definitions


def users(context, stamp=None):
    path = model_path(context)
    if not path or not os.path.isfile(path) or assetcheck.pack_of(path)[0] is None:
        return []
    return assetcheck.users(path, stamp)


def redraw_stamp():
    """`assetcheck.users` stamp for draw / enum callbacks: definitions re-read at most every 2 s (~60 ms a read)."""
    return int(time.monotonic() / 2)


def metres_per_unit(found):
    for kind, ident, pack, data, field in found:
        if field == "model" and kind in ("guns", "attachments", "magazines"):
            return reference.metres_per_unit(data), "%s %s" % (kind[:-1], ident)
    return reference.THIRD_PERSON_UNIT, "default"


def add_player_reference(context, found):
    """Player boxes (model units) beside the model + fists on grip_right / grip_left; never exported."""
    mpu, _ = metres_per_unit(found)
    k = 1.0 / mpu
    collection = bpy.data.collections.get(COLLECTION)
    if collection is None:
        collection = bpy.data.collections.new(COLLECTION)
        context.scene.collection.children.link(collection)

    def solid(name, kind, lo, hi, parent=None, matrix=None):
        points = [p for p in reference.box(lo, hi)]
        mesh = bpy.data.meshes.new(name)
        # glTF (x, y up, z) -> Blender (x, -z, y); then model units.
        mesh.from_pydata([(x * k, -z * k, y * k) for x, y, z in points], [], reference.FACES)
        mesh.update()
        obj = bpy.data.objects.new(name, mesh)
        obj.color = tuple(reference.COLOURS[kind]) + (1.0,)
        obj.mineassault.reference = True
        obj.hide_select = True
        if kind == "hitbox":
            obj.display_type = "WIRE"
        collection.objects.link(obj)
        if parent is not None:
            obj.parent = parent
        if matrix is not None:
            obj.matrix_world = matrix
        return obj

    root = bpy.data.objects.new("player_reference", None)
    root.mineassault.reference = True
    root.empty_display_type = "PLAIN_AXES"
    collection.objects.link(root)
    for name, kind, lo, hi in reference.player():
        solid("player_" + name, kind, lo, hi, root)
    # Facing the model's forward; feet 1.4 m below the model origin, 1.2 m to its right.
    root.matrix_world = Matrix.Translation((1.2 * k, 0.0, -1.4 * k))
    lo, hi = reference.fist()
    placed = 0
    for obj in scene_objects(context.scene):
        role = settings_of(obj).role
        if role in ("grip_right", "grip_left"):
            box = solid("fist_" + role[5:], "fist", lo, hi)
            box.matrix_world = obj.matrix_world.normalized()
            placed += 1
    return root, placed, mpu


# ---------------------------------------------------------------- sight picture

SIGHT_CAMERA = "sight_picture"
IRON = "IRON"
_sight_items = []


def role_objects(scene, role):
    return [obj for obj in scene_objects(scene) if settings_of(obj).role == role]


def sight_items(self, context):
    """IRON (sight_rear + sight_front) + every sight_eye interface; module-held (Blender keeps no copy)."""
    scene = context.scene
    _sight_items[:] = ([(IRON, "Iron sight", "sight_rear -> sight_front, eye at cheek depth")]
                       if role_objects(scene, "sight_rear") and role_objects(scene, "sight_front") else [])
    _sight_items.extend(("EYE:" + i, "Optic " + i, "sight_eye " + i)
                        for i in sorted(settings_of(o).interface for o in role_objects(scene, "sight_eye")))
    return _sight_items or [("NONE", "No sight frames", "")]


def frame_axes(obj):
    """(position, forward, up) world; frame forward = local +Y, up = local +Z."""
    m = obj.matrix_world
    return m.translation.copy(), (m.to_3x3() @ Vector((0, 1, 0))).normalized(), \
        (m.to_3x3() @ Vector((0, 0, 1))).normalized()


def sight_eye(scene, which):
    """Camera world matrix of the game's ADS eye (current pose): ModelFrames.lineFrame + cheek projection, or the
    channel's sight_eye. Camera: view -Z, up +Y."""
    if which == IRON:
        rear, _, up = frame_axes(role_objects(scene, "sight_rear")[0])
        forward = role_objects(scene, "sight_front")[0].matrix_world.translation - rear
        if forward.length_squared < 1e-8:
            raise ValueError("sight frames coincide")
        forward.normalize()
        cheek = role_objects(scene, "cheek")
        if cheek:
            rear = rear + forward * (cheek[0].matrix_world.translation - rear).dot(forward)
    else:
        eye = [o for o in role_objects(scene, "sight_eye") if settings_of(o).interface == which[4:]]
        if not eye:
            raise ValueError("no sight_eye " + which[4:])
        rear, forward, up = frame_axes(eye[0])
    z = -forward
    y = up - z * up.dot(z)
    if y.length_squared < 1e-8:
        raise ValueError("sight up is parallel to its line")
    y.normalize()
    x = y.cross(z)
    m = Matrix((x, y, z)).transposed().to_4x4()
    m.translation = rear
    return m


def definition_zoom(found, which):
    """Full-ADS FOV divisor from the definitions using this model: gun `ads.zoom`, attachment channel's first zoom."""
    for kind, ident, pack, data, field in found:
        if field != "model":
            continue
        if kind == "guns" and which == IRON:
            return (data.get("ads") or {}).get("zoom", 1.0)
        if kind == "attachments" and which != IRON:
            sight = data.get("sight") or {}
            channel = next((c for c in sight.get("channels", []) if c.get("id") == which[4:]), {})
            zoom = channel.get("zoom", sight.get("zoom", 1.0))
            return zoom[0] if isinstance(zoom, list) else zoom
    return 1.0


def sight_camera(scene):
    obj = scene.objects.get(SIGHT_CAMERA)
    return obj if obj is not None and obj.type == "CAMERA" and is_reference(obj) else None


def update_sight_camera(scene):
    """Camera onto the selected eye; projection = the game's (vertical FOV / zoom, hand near plane)."""
    camera = sight_camera(scene)
    settings = scene.mineassault
    if camera is None or settings.sight == "NONE":
        return
    m = sight_eye(scene, settings.sight)
    if any(abs(a - b) > 1e-7 for ra, rb in zip(camera.matrix_world, m) for a, b in zip(ra, rb)):
        camera.matrix_world = m
    angle = 2 * math.atan(math.tan(math.radians(settings.sight_fov) / 2) / settings.sight_zoom)
    if abs(camera.data.angle_y - angle) > 1e-7:
        camera.data.angle_y = angle
    near = HAND_NEAR / settings.sight_mpu
    if abs(camera.data.clip_start - near) > 1e-9:
        camera.data.clip_start = near


def add_sight_camera(context):
    """Reference camera SIGHT_CAMERA (made once) on the selected sight; zoom + units from the definitions."""
    settings = context.scene.mineassault
    found = users(context)
    settings.sight_mpu = metres_per_unit(found)[0]
    settings.sight_zoom = definition_zoom(found, settings.sight)
    camera = sight_camera(context.scene)
    if camera is None:
        camera = bpy.data.objects.new(SIGHT_CAMERA, bpy.data.cameras.new(SIGHT_CAMERA))
        camera.mineassault.reference = True
        camera.hide_select = True
        camera.data.sensor_fit = "VERTICAL"
        camera.data.show_composition_center = True
        camera.data.passepartout_alpha = 0.8
        camera.data.clip_end = 1e4
        reference_collection(context.scene).objects.link(camera)
    update_sight_camera(context.scene)
    return camera


def reference_collection(scene):
    collection = bpy.data.collections.get(COLLECTION)
    if collection is None:
        collection = bpy.data.collections.new(COLLECTION)
        scene.collection.children.link(collection)
    return collection


# ---------------------------------------------------------------- sight line check

SIGHT_LINE, BORE_LINE = "sight_line", "bore_line"
BORE_REACH = 500.0  # m drawn past the muzzle: its far end = bore's point in the sight picture


def line_frames(scene):
    """(rear, front, up, breech, muzzle) world positions + rear up; breech/muzzle None when unroled."""
    rear, _, up = frame_axes(role_objects(scene, "sight_rear")[0])
    front = role_objects(scene, "sight_front")[0].matrix_world.translation.copy()
    ends = [role_objects(scene, r) for r in ("breech", "muzzle")]
    breech, muzzle = (o[0].matrix_world.translation.copy() if o else None for o in ends)
    return rear, front, up, breech, muzzle


def scene_mesh(context):
    """Visible non-reference meshes, evaluated (current pose, modifiers), world space -> irons.Mesh."""
    depsgraph = context.evaluated_depsgraph_get()
    tris, owners = [], []
    for obj in scene_objects(context.scene):
        if obj.type != "MESH" or not obj.visible_get():
            continue
        evaluated = obj.evaluated_get(depsgraph)
        mesh = evaluated.to_mesh()
        try:
            mesh.calc_loop_triangles()
            co = np.empty(len(mesh.vertices) * 3)
            mesh.vertices.foreach_get("co", co)
            index = np.empty(len(mesh.loop_triangles) * 3, dtype=np.int64)
            mesh.loop_triangles.foreach_get("vertices", index)
        finally:
            evaluated.to_mesh_clear()
        world = np.array(obj.matrix_world)
        co = co.reshape(-1, 3) @ world[:3, :3].T + world[:3, 3]
        tris.append(co[index.reshape(-1, 3)])
        owners += [obj.name] * (len(index) // 3)
    return irons.Mesh(np.concatenate(tris) if tris else np.zeros((0, 3, 3)), owners)


def iron_inputs(scene):
    """irons.check / align arguments after the mesh: rear, rear up, front, cheek, breech, muzzle, metres per unit."""
    rear, front, up, breech, muzzle = line_frames(scene)
    cheek = role_objects(scene, "cheek")
    vec = lambda v: None if v is None else np.array(v)  # noqa: E731
    return (vec(rear), vec(up), vec(front), vec(cheek[0].matrix_world.translation) if cheek else None, vec(breech),
            vec(muzzle), scene.mineassault.sight_mpu)


def front_kind(scene):
    """sight_front's irons.FRONT_KEY extra (panel-less: imported extras), default post."""
    return merged_extras(role_objects(scene, "sight_front")[0]).get(irons.FRONT_KEY, "post")


def has_irons(scene):
    return bool(role_objects(scene, "sight_rear") and role_objects(scene, "sight_front"))


def iron_scene(context):
    """(mesh, iron_inputs, rear shift): `ads.ladder` gun => sight_rear's subtree slid along its parent's +Y onto the
    bore-parallel line through sight_front (irons.ladder_level), else shift 0."""
    scene = context.scene
    mesh, inputs = scene_mesh(context), list(iron_inputs(scene))
    shift = np.zeros(3)
    if any(kind == "guns" and field == "model" and (data.get("ads") or {}).get("ladder")
           for kind, _, _, data, field in users(context)):
        rear, up, front, _, breech, muzzle, _ = inputs
        if breech is None or muzzle is None:
            raise ValueError("ads.ladder needs breech + muzzle")
        obj = role_objects(scene, "sight_rear")[0]
        travel = irons.unit(np.array(obj.parent.matrix_world.to_3x3() @ Vector((0, 0, 1))))
        _, bore_up, _ = irons.basis(muzzle - breech, up)
        shift = travel * np.dot(front - rear, bore_up) / np.dot(travel, bore_up)
        moved = {o.name for o in (obj, *obj.children_recursive)}
        tris = mesh.tris + np.array([o in moved for o in mesh.owners])[:, None, None] * shift
        mesh, inputs[0] = irons.Mesh(tris, mesh.owners), rear + shift
    return mesh, inputs, shift


def sight_line_check(context):
    """(report lines, irons report) on the iron line, current pose (ladder: level slide)."""
    mesh, inputs, _ = iron_scene(context)
    report = irons.check(mesh, *inputs, front_kind=front_kind(context.scene))
    return irons.lines(report), report


def iron_problems(context):
    """(errors, warnings) of irons.problems on the current pose, prefixed; none without an iron line."""
    if not has_irons(context.scene):
        return [], []
    context.scene.mineassault.sight_mpu = metres_per_unit(users(context))[0]
    try:
        _, report = sight_line_check(context)
    except ValueError as e:
        return ["iron sight: %s" % e], []
    errors, warnings = irons.problems(report)
    pack = assetcheck.pack_of(model_path(context))[0]
    if pack is None or not assetcheck.shipped(pack):
        errors, warnings = [], errors + warnings
    return ["iron sight: " + m for m in errors], ["iron sight: " + m for m in warnings]


def align_irons(context, move_rear, move_front):
    """sight_rear / sight_front moved onto aperture centre / post top (world; ladder: judged at the level slide,
    sight_rear kept on its authored slide); returns (report, passes)."""
    scene = context.scene
    mesh, inputs, shift = iron_scene(context)
    rear, front, report, passes = irons.align(mesh, *inputs, move_rear=move_rear, move_front=move_front,
                                              front_kind=front_kind(scene))
    for role, position in (("sight_rear", rear - shift), ("sight_front", front)):
        obj = role_objects(scene, role)[0]
        matrix = obj.matrix_world.copy()
        matrix.translation = Vector(position)
        obj.matrix_world = matrix
    context.view_layer.update()
    return report, passes


def place_butt(context):
    """butt frame (new under root, else the existing one) onto malib/butt.plate of the visible meshes, current pose;
    -> (verb, plate dict). ValueError: no breech / muzzle, launcher, stockless."""
    scene = context.scene
    ends = [role_objects(scene, r) for r in ("breech", "muzzle")]
    if not all(ends):
        raise ValueError("needs breech + muzzle frames")
    found = users(context)
    gun = next((d for kind, _, _, d, field in found if kind == "guns" and field == "model"), {})
    if butt.launcher(gun):
        raise ValueError("launcher: the tube runs past the shoulder; place butt by hand")
    grip = role_objects(scene, "grip_right")
    vec = lambda o: np.array(o.matrix_world.translation)  # noqa: E731
    probe = butt.plate(scene_mesh(context).tris, vec(ends[0][0]), vec(ends[1][0]), vec(grip[0]) if grip else None,
                       metres_per_unit(found)[0], np.array([0.0, 0.0, 1.0]))
    if probe is None:
        raise ValueError("no visible mesh")
    if "stockless" in probe:
        raise ValueError("stockless: %.3f m behind grip_right < %s m => no butt (pistol pocket)"
                         % (probe["stockless"], butt.STOCK))
    side, up, back = probe["rotation"].T
    matrix = Matrix(np.column_stack([side, -back, up]).tolist()).to_4x4()
    matrix.translation = Vector(probe["at"])
    existing = role_objects(scene, "butt")
    obj = existing[0] if existing else bpy.data.objects.new("butt", None)
    if not existing:
        obj.empty_display_type = "ARROWS"
        obj.empty_display_size = 0.5
        root = role_objects(scene, "root")
        (root[0].users_collection[0] if root else context.collection).objects.link(obj)
        if root:
            obj.parent = root[0]
        obj.mineassault.role = "butt"
    obj.matrix_world = matrix
    context.view_layer.update()
    return ("moved" if existing else "added"), probe


def set_line(scene, name, points):
    """Reference edge object through points (world); made once, coordinates rewritten only on change."""
    obj = scene.objects.get(name)
    if obj is None:
        mesh = bpy.data.meshes.new(name)
        mesh.from_pydata([tuple(p) for p in points], [(i, i + 1) for i in range(len(points) - 1)], [])
        obj = bpy.data.objects.new(name, mesh)
        obj.mineassault.reference = True
        obj.hide_select = True
        obj.show_in_front = True
        reference_collection(scene).objects.link(obj)
        return obj
    if any((v.co - p).length > 1e-7 for v, p in zip(obj.data.vertices, points)):
        for v, p in zip(obj.data.vertices, points):
            v.co = p
        obj.data.update()
    return obj


def update_lines(scene, create=False):
    """SIGHT_LINE rear -> 2x front; BORE_LINE breech -> BORE_REACH past the muzzle. Existing only unless create."""
    if not create and scene.objects.get(SIGHT_LINE) is None and scene.objects.get(BORE_LINE) is None:
        return
    rear, front, _, breech, muzzle = line_frames(scene)
    set_line(scene, SIGHT_LINE, [rear, rear + (front - rear) * 2])
    if breech is not None and muzzle is not None:
        set_line(scene, BORE_LINE, [breech, muzzle + (muzzle - breech).normalized()
                                      * (BORE_REACH / scene.mineassault.sight_mpu)])


@persistent
def follow_sight(scene, depsgraph=None):
    try:
        update_sight_camera(scene)
        update_lines(scene)
    except (ValueError, IndexError):
        pass


def sight_settings_changed(self, context):
    follow_sight(context.scene)


# ---------------------------------------------------------------- properties


ROLE_NUMBER = {item[0]: i for i, item in enumerate(ROLE_ITEMS)}


def role_get(settings):
    return ROLE_NUMBER.get(settings.get("role_key", "NONE"), 0)


def role_set(settings, value):
    settings["role_key"] = ROLE_ITEMS[value][0]


class MineAssaultObjectSettings(PropertyGroup):
    # Stored by name: a default enum stores the item index, which the role vocabulary shifts.
    role: EnumProperty(name="Role", items=ROLE_ITEMS, get=role_get, set=role_set)
    interface: StringProperty(name="Interface", default="",
                              description="Repeatable roles: slot key (mount_socket), rail name (rail_start/end), "
                                          "channel id (sight_eye/lens), beam id (laser, flashlight)")
    reference: BoolProperty(name="Reference", description="Size reference: never exported or checked", default=False)
    raw_extras: StringProperty(name="Imported extras", default="", options={"HIDDEN"})


class MineAssaultMaterialSettings(PropertyGroup):
    alpha: EnumProperty(
        name="Transparency", description="glTF alphaMode written on export",
        items=[("AUTO", "Auto", "Whatever the exporter derives from the nodes"),
               ("OPAQUE", "Solid", "Texture alpha ignored"),
               ("MASK", "Cut-out", "Pixels below the cutoff are holes; cheap"),
               ("BLEND", "See-through", "Partly transparent (glass); sorted, costlier")],
        default="AUTO")
    cutoff: EnumProperty(name="Cutoff", description="Alpha below this is a hole (the game has these three)",
                         items=[("0.5", "0.5", ""), ("0.1", "0.1", ""), ("0.0", "0.0", "")], default="0.5")
    raw_extras: StringProperty(name="Imported extras", default="", options={"HIDDEN"})


class MineAssaultSceneSettings(PropertyGroup):
    model_file: StringProperty(name="Model file", subtype="FILE_PATH", default="",
                               description="Pack model Export writes: <pack>/assets/<ns>/models/**.glb or .gltf")
    root_extras: StringProperty(name="Root extras", default="", options={"HIDDEN"})
    close_key_clips: StringProperty(name="Clips with sub-frame keys", default="", options={"HIDDEN"})
    node_order: StringProperty(name="Imported node order", default="", options={"HIDDEN"})
    data_names: StringProperty(name="Imported mesh / material names", default="", options={"HIDDEN"})
    model_roots: StringProperty(name="Imported root objects", default="", options={"HIDDEN"})
    node_rest: StringProperty(name="Imported rest transforms", default="", options={"HIDDEN"})
    image_order: StringProperty(name="Imported image order", default="", options={"HIDDEN"})
    clip_order: StringProperty(name="Imported clip order", default="", options={"HIDDEN"})
    note: StringProperty(name="Last check", default="", options={"SKIP_SAVE"})
    sight: EnumProperty(name="Sight", items=sight_items, update=sight_settings_changed)
    sight_fov: FloatProperty(name="FOV", default=70.0, min=30.0, max=110.0, update=sight_settings_changed,
                             description="Game FOV setting (vertical, degrees)")
    sight_zoom: FloatProperty(name="Zoom", default=1.0, min=1.0, update=sight_settings_changed,
                              description="FOV divisor at full ADS; Sight picture reads it from the definition")
    sight_mpu: FloatProperty(name="Metres per unit", default=reference.THIRD_PERSON_UNIT, options={"HIDDEN"})
    sight_report: StringProperty(name="Sight line check", default="", options={"SKIP_SAVE"})
    preview_action: EnumProperty(name="Action", items=lambda self, context: preview_items(self, context),
                                 description="Motion of the gun's animationFamily")
    preview_ads: FloatProperty(name="ADS", default=0.0, min=0.0, max=1.0,
                               description="0 hip, 1 aimed (eye at the cheek frame)")
    preview_report: StringProperty(name="Motion preview check", default="", options={"SKIP_SAVE"})
    arms_ads: FloatProperty(name="ADS", default=0.0, min=0.0, max=1.0, update=lambda self, context: arms_ads_changed(self, context),
                            description="Live arms: hip (0) -> ADS (1)")
    arms_report: StringProperty(name="Live arms check", default="", options={"SKIP_SAVE"})


# ---------------------------------------------------------------- motion preview

PREVIEW = "MineAssault preview"
# Hz, minimum trace rate (game: render frames)
PREVIEW_RATE = 120
# glTF / view space (x, y up, z) -> Blender (x, -z, y)
GLTF_TO_BLENDER = Matrix(((1, 0, 0, 0), (0, 0, -1, 0), (0, 1, 0, 0), (0, 0, 0, 1)))
_preview_items = []


def preview_items(self, context):
    """Actions of the model's gun `animationFamily`; module-held (Blender keeps no copy)."""
    path = model_path(context)
    try:
        _, definition = preview.gun_def(path, redraw_stamp())
        actions = sorted(preview.motions(path, definition)) if "animationFamily" in definition else []
    except (ValueError, OSError):
        actions = []
    _preview_items[:] = [(a, a, "") for a in actions] or [
        ("NONE", "none", "no gun definition with an animationFamily uses this model")]
    return _preview_items


def trace_matrix(values):
    """JOML column-major 16 floats -> Matrix."""
    return Matrix([[values[c * 4 + r] for c in range(4)] for r in range(4)])


def clear_preview(context):
    """Preview collection, its objects, keys and imported arm data removed; models it hid shown again."""
    collection = bpy.data.collections.get(PREVIEW)
    if collection is None:
        return
    for obj in list(collection.all_objects):
        if obj.animation_data and obj.animation_data.action:
            bpy.data.actions.remove(obj.animation_data.action)
        bpy.data.objects.remove(obj, do_unlink=True)
    bpy.data.collections.remove(collection)
    for obj in context.scene.objects:
        hidden = obj.get("mineassault_preview_hidden", 0)
        if hidden & 1:
            obj.hide_set(False)
        if hidden & 2:
            obj.hide_render = False
        if hidden:
            del obj["mineassault_preview_hidden"]
    bpy.data.orphans_purge(do_recursive=True)


def key_transform(target, frame):
    for path in ("location", "rotation_quaternion", "scale"):
        target.keyframe_insert(path, frame=frame)


def import_arms(collection, arms_path):
    """player_arms.glb into {@code collection} as reference objects; returns its armature (quaternion bones)."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=str(arms_path))
    arms = [obj for obj in bpy.data.objects if obj not in before]
    armature = next(obj for obj in arms if obj.type == "ARMATURE")
    for obj in arms:
        if obj is not armature and obj.parent is not armature:  # importer bone shape (icosphere at the eye)
            bpy.data.objects.remove(obj, do_unlink=True)
            continue
        for owner in list(obj.users_collection):
            owner.objects.unlink(obj)
        collection.objects.link(obj)
        obj.mineassault.reference = True
    for bone in armature.pose.bones:
        bone.rotation_mode = "QUATERNION"
    return armature


def arm_bone_fix(armature, arms_path):
    """Bone name -> rest (armature space) relative to its glTF joint global: importer bone axes. Armature at its
    import frame."""
    convert, inverse = GLTF_TO_BLENDER, GLTF_TO_BLENDER.inverted()
    rest = Gltf(arms_path)
    rest_world = rest.world()
    frame_world = armature.matrix_world
    return {b.name: (convert @ Matrix(rest_world[rest.slot(b.name)].tolist()) @ inverse).inverted()
            @ frame_world @ b.matrix_local for b in armature.data.bones}


def pose_bones(armature, goal):
    """Bones named in {@code goal} (armature space) there, the rest at rest under their parents; pose bones out."""
    posed = {}
    for bone in sorted(armature.data.bones, key=lambda b: len(b.parent_recursive)):
        rest_local = bone.matrix_local if bone.parent is None else \
            bone.parent.matrix_local.inverted() @ bone.matrix_local
        parent = posed[bone.parent.name] if bone.parent else Matrix.Identity(4)
        posed[bone.name] = goal.get(bone.name, parent @ rest_local)
        pb = armature.pose.bones[bone.name]
        pb.matrix_basis = (parent @ rest_local).inverted() @ posed[bone.name]
        yield pb


def build_preview(context, trace, arms_path, ads=0.0, step=1):
    """Trace (`malib.preview`) -> linked copies of the model's meshes / empties + player_arms.glb, keyed in view space
    (m, glTF -> Blender axes) on every {@code step}-th trace frame (+ the last) = one scene frame; `preview_eye` camera
    at the eye, game FOV at {@code ads} (eased). Model objects hidden."""
    clear_preview(context)
    scene = context.scene
    collection = bpy.data.collections.new(PREVIEW)
    scene.collection.children.link(collection)
    convert, inverse = GLTF_TO_BLENDER, GLTF_TO_BLENDER.inverted()
    base = [trace_matrix(m) for m in trace["base"]]
    models = {obj.name: obj for obj in scene_objects(scene)}
    copies = []
    for slot, name in enumerate(trace["nodeNames"]):
        source = models.get(name)
        if source is None or source.type not in ("MESH", "EMPTY"):
            continue
        # importer object frame vs its glTF node global (axis conversion of empties / meshes)
        correction = (convert @ base[slot] @ inverse).inverted() @ source.matrix_world
        copy = bpy.data.objects.new(name + " (preview)", source.data)
        if source.type == "EMPTY":
            copy.empty_display_type, copy.empty_display_size = source.empty_display_type, source.empty_display_size
        copy.rotation_mode = "QUATERNION"
        copy.mineassault.reference = True
        collection.objects.link(copy)
        copies.append((copy, slot, correction))
    for obj in models.values():  # bits: 1 viewport, 2 render hidden by the preview
        hidden = (1 if obj.visible_get() else 0) | (0 if obj.hide_render else 2)
        if hidden & 1:
            obj.hide_set(True)
        if hidden:
            obj.hide_render = True
            obj["mineassault_preview_hidden"] = hidden

    armature = import_arms(collection, arms_path)
    frame_world = armature.matrix_world.copy()
    to_armature = frame_world.inverted()
    bone_fix = arm_bone_fix(armature, arms_path)

    frames = trace["frames"]
    for i in sorted(set(range(0, len(frames), step)) | {len(frames) - 1}):
        frame, index = frames[i], i / step + 1
        view = trace_matrix(frame["view"])
        for copy, slot, correction in copies:
            copy.matrix_world = convert @ view @ trace_matrix(frame["nodes"][slot]) @ inverse @ correction
            key_transform(copy, index)
        goal = {name: to_armature @ convert @ trace_matrix(m) @ inverse @ bone_fix[name]
                for side in ("right", "left") for name, m in frame["arms"][side].items()}
        for pb in pose_bones(armature, goal):
            key_transform(pb, index)

    camera = bpy.data.objects.new("preview_eye", bpy.data.cameras.new("preview_eye"))
    camera.matrix_world = convert
    camera.data.sensor_fit = "VERTICAL"
    # LocalGun.zoom: ScopeMath.worldDivisor with the gun's ads.zoom (eye = cheek), no refZoom / hold
    divisor = 1 + (definition_zoom(users(context), IRON) - 1) * ads
    camera.data.angle_y = 2 * math.atan(math.tan(math.radians(scene.mineassault.sight_fov) / 2) / divisor)
    camera.data.clip_start = HAND_NEAR
    camera.mineassault.reference = True
    collection.objects.link(camera)
    scene.camera = camera
    for space in (s for w in context.window_manager.windows for a in w.screen.areas for s in a.spaces
                  if s.type == "VIEW_3D" and s.use_local_camera):  # Numpad 0 there = the local camera
        space.camera = camera
    scene.frame_start, scene.frame_end = 1, math.ceil((len(frames) - 1) / step) + 1
    scene.frame_set(1)


def preview_lines(trace_path, trace, step):
    """`motion_audit.analyse` of one preview trace -> panel lines ("!" = elbow flip), times as scene frames."""
    request = json.loads(Path(trace_path).with_suffix(".request.json").read_text())
    row = motion_audit.analyse({"gun": "", "action": "", "out": str(trace_path), "motion": request["motion"],
                                "mpu": request["target"]["metresPerUnit"], "model": request["target"]["glb"],
                                "mag": None})  # mag-well check: not on the panel
    times = np.array([f["clipTime"] for f in trace["frames"]])

    def frame(t):
        return int(round(int(np.argmin(np.abs(times - t))) / step)) + 1

    lines = []
    for side in ("right", "left"):
        jumps = row[side + "_jumps"]
        if jumps:
            lines.append("! %s elbow flips %d, max %.0f mm: frame %s" % (
                side, len(jumps), 1000 * max(d for _, d in jumps),
                ", ".join(str(frame(t)) for t, _ in jumps[:6]) + (" ..." if len(jumps) > 6 else "")))
        share, at = row[side + "_tuck"]
        if share:
            lines.append("! %s elbow across the chest %.0f%% of frames, from frame %d" % (side, 100 * share, frame(at)))
        speed, at = row[side + "_retarget"]
        lines.append("%s hand %.2f m/s past the source @ frame %d" % (side, speed, frame(at)))
        lines.append("%s corkscrew %.0f deg @ frame %d" % (side, row[side + "_cork"], frame(row[side + "_cork_t"])))
        roll, at = row[side + "_roll"]
        if roll > 0.5:
            lines.append("! %s whole-arm roll %.0f deg @ frame %d" % (side, roll, frame(at)))
    return lines


def preview_box(layout, settings):
    box = layout.box()
    box.label(text="Motion preview", icon="ARMATURE_DATA")
    box.prop(settings, "preview_action")
    box.prop(settings, "preview_ads", slider=True)
    row = box.row()
    row.operator("mineassault.motion_preview", icon="PLAY")
    row.operator("mineassault.clear_preview", icon="X")
    if bpy.data.collections.get(PREVIEW) is not None:
        for line in settings.preview_report.splitlines():
            for i, part in enumerate(wrap(line, 40)):
                box.label(text=part, icon=("ERROR" if line.startswith("!") else "DOT") if i == 0 else "BLANK1")


# ---------------------------------------------------------------- live arms

ARMS = "MineAssault arms"
ARM_ROLES = ("cheek", "butt", "grip_right", "grip_left", "elbow_right", "elbow_left")
# armature name -> (import frame, bone_fix, upper, forearm m); last solved inputs
_arm_rig = {}
_arm_inputs = [None]


def gltf_frame(obj):
    """Object world -> glTF model frame (model units): importer / exporter axis conversion."""
    convert = np.array(GLTF_TO_BLENDER)
    return np.linalg.inv(convert) @ np.array(obj.matrix_world) @ convert


def rotation_of(m):
    """Nearest rotation of the 3x3 part (scale removed)."""
    u, _, vt = np.linalg.svd(m[:3, :3])
    return u @ vt


def live_armature():
    collection = bpy.data.collections.get(ARMS)
    return None if collection is None else next((o for o in collection.objects if o.type == "ARMATURE"), None)


@functools.lru_cache(maxsize=8)
def pistol_of(path, mtime, definition_json):
    return preview.pistol_hold(path, json.loads(definition_json))


def solve_live(context):
    """(model -> view, {side: armsolve.Arm}) of the scene's roles as they stand (unsaved), settled hold at
    `arms_ads`. Grip frames = hands (idle motion not applied)."""
    scene = context.scene
    path = model_path(context)
    _, definition = preview.gun_def(path, redraw_stamp())
    frames = {role: gltf_frame(objs[0]) for role in ARM_ROLES for objs in [role_objects(scene, role)] if objs}
    for role in ("cheek", "grip_right"):
        if role not in frames:
            raise ValueError("no %s frame" % role)
    mpu = reference.metres_per_unit(definition)
    pistol = pistol_of(path, os.path.getmtime(path), json.dumps(definition, sort_keys=True))
    at = {role: m[:3, 3] for role, m in frames.items()}
    view = armsolve.view(at["cheek"], at.get("butt", at["grip_right"]), mpu,
                         armsolve.pocket(pistol, ((definition.get("pose") or {}).get("hip") or {}).get("offset", [0, 0, 0])),
                         scene.mineassault.arms_ads, at["grip_right"] if pistol else None)
    armature = live_armature()
    _, _, upper, forearm = _arm_rig[armature.name]
    limits = armsolve.Limits.of(definition)
    arms = {}
    for side, left in (("right", False), ("left", True)):
        grip = frames.get("grip_" + side)
        if grip is None:
            continue
        hint = frames.get("elbow_" + side)
        arms[side] = armsolve.settle(
            view[:3, :3] @ grip[:3, 3] + view[:3, 3], rotation_of(grip), left,
            None if hint is None else view[:3, :3] @ hint[:3, 3] + view[:3, 3],
            armsolve.rest_shoulder(left, scene.mineassault.arms_ads, pistol), upper, forearm,
            armsolve.PISTOL_REACH if pistol else 0.0, limits)
    return view, arms


def arm_lines(arms):
    """Panel lines per solved side ("!" = whole-arm roll or arm locked straight)."""
    lines = []
    for side, arm in arms.items():
        reach = np.linalg.norm(arm.wrist - arm.shoulder)
        lines.append("%s elbow by %s; twist %.0f, swing %.0f deg" % (
            side, "hint" if arm.hinted else "hand axis", math.degrees(arm.roll - arm.base), math.degrees(arm.swing)))
        if abs(arm.base) > math.radians(0.5):
            lines.append("! %s whole-arm roll %.0f deg" % (side, math.degrees(arm.base)))
        if np.linalg.norm(arm.elbow - arm.shoulder - np.dot(arm.elbow - arm.shoulder, (arm.wrist - arm.shoulder)
                                                              / reach) * (arm.wrist - arm.shoulder) / reach) < 0.04:
            lines.append("! %s arm straight: elbow direction weakly defined" % side)
    return lines


def pose_live(context):
    """Arms to the solved hold, placed in the model frame (Blender: model units)."""
    armature = live_armature()
    frame, bone_fix, _, _ = _arm_rig[armature.name]
    view, arms = solve_live(context)
    convert = GLTF_TO_BLENDER
    inverse = convert.inverted()
    armature.matrix_world = convert @ Matrix(np.linalg.inv(view).tolist()) @ inverse @ frame
    to_armature = frame.inverted()
    goal = {name: to_armature @ convert @ Matrix(m.tolist()) @ inverse @ bone_fix[name]
            for arm in arms.values() for name, m in arm.joints.items()}
    for _ in pose_bones(armature, goal):
        pass
    context.scene.mineassault.arms_report = "\n".join(arm_lines(arms))


def arm_inputs(scene):
    return (scene.mineassault.arms_ads, scene.mineassault.model_file,
            tuple((role, tuple(v for row in o.matrix_world for v in row))
                  for role in ARM_ROLES for o in role_objects(scene, role)))


@persistent
def follow_arms(scene, depsgraph=None):
    """Re-solve when a role frame, the ADS slider or the model changed (own pose writes re-enter: same inputs)."""
    armature = live_armature()
    if armature is None or armature.name not in _arm_rig:
        return
    inputs = arm_inputs(scene)
    if inputs == _arm_inputs[0]:
        return
    _arm_inputs[0] = inputs
    try:
        pose_live(bpy.context)
    except (ValueError, OSError, KeyError) as exc:
        scene.mineassault.arms_report = "! %s" % exc


def arms_ads_changed(self, context):
    follow_arms(context.scene)


def show_arms(context):
    hide_arms()
    collection = bpy.data.collections.new(ARMS)
    context.scene.collection.children.link(collection)
    arms_path = repo_of(model_path(context)).parent / preview.ARMS
    armature = import_arms(collection, arms_path)
    rest = Gltf(arms_path)
    _arm_rig[armature.name] = (armature.matrix_world.copy(), arm_bone_fix(armature, arms_path),
                               float(rest.rest[rest.slot("arm_right_lower")][0][1]),
                               float(rest.rest[rest.slot("arm_right_fist")][0][1]))
    _arm_inputs[0] = None
    follow_arms(context.scene)


def hide_arms():
    collection = bpy.data.collections.get(ARMS)
    if collection is None:
        return
    for obj in list(collection.all_objects):
        _arm_rig.pop(obj.name, None)
        bpy.data.objects.remove(obj, do_unlink=True)
    bpy.data.collections.remove(collection)
    bpy.data.orphans_purge(do_recursive=True)


def arms_box(layout, settings):
    box = layout.box()
    box.label(text="Live arms", icon="ARMATURE_DATA")
    box.prop(settings, "arms_ads", slider=True)
    row = box.row()
    row.operator("mineassault.show_arms", icon="HIDE_OFF")
    row.operator("mineassault.hide_arms", icon="X")
    if live_armature() is not None:
        for line in settings.arms_report.splitlines():
            for i, part in enumerate(wrap(line, 40)):
                box.label(text=part, icon=("ERROR" if line.startswith("!") else "DOT") if i == 0 else "BLANK1")


# ---------------------------------------------------------------- operators


def report_all(op, report, prefix=""):
    for message in report.errors:
        op.report({"ERROR"}, prefix + message)
    for message in report.warnings:
        op.report({"WARNING"}, prefix + message)


class MINEASSAULT_OT_import(Operator, ImportHelper):
    """Open a model from a pack (assets/<namespace>/models/...): textures found, roles on the panels, Export
    writes back to the same file"""

    bl_idname = "mineassault.import_model"
    bl_label = "Import pack model"
    bl_options = {"REGISTER", "UNDO"}

    filename_ext = ".glb"
    filter_glob: StringProperty(default="*.glb;*.gltf", options={"HIDDEN"})
    replace: BoolProperty(name="Replace scene", default=True,
                          description="Remove every object first (else the default cube exports with the model)")

    def execute(self, context):
        try:
            objects, materials, actions = import_pack_model(context, self.filepath, self.replace)
        except ValueError as e:
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
        report = assetcheck.check_model(model_path(context))
        for message in report.errors:
            self.report({"WARNING"}, "file already had: " + message)
        self.report({"INFO"}, "imported %d objects, %d materials, %d clips; Export writes back to %s"
                    % (len(objects), len(materials), len(actions), model_path(context)))
        return {"FINISHED"}


class MINEASSAULT_OT_add_frame(Operator):
    """Semantic frame (empty) at the 3D cursor, under the active object; forward = local +Y, up = local +Z"""

    bl_idname = "mineassault.add_frame"
    bl_label = "Add frame"
    bl_options = {"REGISTER", "UNDO"}

    role: EnumProperty(name="Role", items=[(r, r, assetcheck.ROLE_HINTS[r]) for r in ROLES
                                           if r in FRAME_ROLES | {"root", "laser", "flashlight"}], default="muzzle")
    interface: StringProperty(name="Interface", default="")

    def execute(self, context):
        name = self.role + ("_" + self.interface if self.interface else "")
        obj = bpy.data.objects.new(name, None)
        obj.empty_display_type = "ARROWS"
        obj.empty_display_size = 0.5
        context.collection.objects.link(obj)
        parent = context.active_object
        if parent is not None and not is_reference(parent):
            obj.parent = parent
        obj.matrix_world = context.scene.cursor.matrix
        obj.mineassault.role = self.role
        obj.mineassault.interface = self.interface if self.role in REPEATABLE else ""
        for other in context.selected_objects:
            other.select_set(False)
        obj.select_set(True)
        context.view_layer.objects.active = obj
        return {"FINISHED"}

    def invoke(self, context, event):
        return context.window_manager.invoke_props_dialog(self)


class MINEASSAULT_OT_setup_texture(Operator, ImportHelper):
    """Wire a PNG into the active material the way the game reads it: Image Texture -> Base Color (pixel-sharp)"""

    bl_idname = "mineassault.setup_texture"
    bl_label = "Set up texture"
    bl_options = {"REGISTER", "UNDO"}

    filename_ext = ".png"
    filter_glob: StringProperty(default="*.png", options={"HIDDEN"})
    alpha: EnumProperty(name="Transparency", items=[("OPAQUE", "Solid", ""), ("MASK", "Cut-out", ""),
                                                    ("BLEND", "See-through", "")], default="MASK")

    @classmethod
    def poll(cls, context):
        return target_material(context) is not None

    def execute(self, context):
        image = bpy.data.images.load(self.filepath, check_existing=True)
        setup_texture(target_material(context), image, self.alpha)
        if assetcheck.location_of(self.filepath) is None:
            self.report({"WARNING"}, "%s is outside a pack: Export copies it into the pack's textures folder"
                        % os.path.basename(self.filepath))
        return {"FINISHED"}


class MINEASSAULT_OT_player_reference(Operator):
    """Player boxes beside the model and fists on the grip frames, in the model's units; never exported"""

    bl_idname = "mineassault.player_reference"
    bl_label = "Add player reference"
    bl_options = {"REGISTER", "UNDO"}

    def execute(self, context):
        _, placed, mpu = add_player_reference(context, users(context))
        self.report({"INFO"}, "1 unit = %.4f m; %d fist(s) on grip frames" % (mpu, placed))
        return {"FINISHED"}


class MINEASSAULT_OT_sight_picture(Operator):
    """Look through the selected sight as the game's full ADS does (current pose; zoom from the definition); follows
    frame edits live. Not applied: ads.ladder turn, canted sights. Again: back to the free view"""

    bl_idname = "mineassault.sight_picture"
    bl_label = "Sight picture"

    @classmethod
    def poll(cls, context):
        return context.space_data is not None and context.space_data.type == "VIEW_3D" \
            and context.scene.mineassault.sight != "NONE"

    def execute(self, context):
        space = context.space_data
        camera = sight_camera(context.scene)
        if camera is not None and space.use_local_camera and space.camera == camera \
                and space.region_3d.view_perspective == "CAMERA":
            space.region_3d.view_perspective = "PERSP"
            space.use_local_camera = False
            return {"FINISHED"}
        try:
            camera = add_sight_camera(context)
        except ValueError as e:
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
        settings = context.scene.mineassault
        space.use_local_camera = True
        space.camera = camera
        space.region_3d.view_perspective = "CAMERA"
        self.report({"INFO"}, "zoom %.2f, FOV %.0f -> %.1f deg vertical"
                    % (settings.sight_zoom, settings.sight_fov, math.degrees(camera.data.angle_y)))
        return {"FINISHED"}


def publish_iron_report(op, settings, report, head=()):
    """Panel + Info log: problems first (error icon), then the measurements."""
    errors, warnings = irons.problems(report)
    settings.sight_report = "\n".join(["! " + m for m in errors + warnings] + list(head) + irons.lines(report))
    for message in errors:
        op.report({"ERROR"}, message)
    for message in warnings:
        op.report({"WARNING"}, message)
    for line in list(head) + irons.lines(report):
        op.report({"INFO"}, line)


class MINEASSAULT_OT_sight_line_check(Operator):
    """Iron line sight_rear -> sight_front (current pose): direction vs bore, ray for obstructions, radial probes for
    aperture centring, front post as seen from the eye; draws sight_line + bore_line (far end = bore point in the
    sight picture). Never exported"""

    bl_idname = "mineassault.sight_line_check"
    bl_label = "Check sight line"

    @classmethod
    def poll(cls, context):
        return has_irons(context.scene)

    def execute(self, context):
        settings = context.scene.mineassault
        settings.sight_mpu = metres_per_unit(users(context))[0]
        try:
            update_lines(context.scene, create=True)
            _, report = sight_line_check(context)
        except ValueError as e:
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
        publish_iron_report(self, settings, report)
        return {"FINISHED"}


class MINEASSAULT_OT_align_irons(Operator):
    """Snap sight_rear to the aperture centre (open notch: across the opening only) and sight_front to the post top
    (front ring: its centre) seen from the eye; repeated until the frames stop moving. Undo restores"""

    bl_idname = "mineassault.align_irons"
    bl_label = "Align irons"
    bl_options = {"REGISTER", "UNDO"}

    which: EnumProperty(name="Frames", items=[("BOTH", "Both", "sight_rear and sight_front"),
                                              ("REAR", "Rear", "sight_rear only"),
                                              ("FRONT", "Front", "sight_front only")], default="BOTH")

    @classmethod
    def poll(cls, context):
        return has_irons(context.scene)

    def execute(self, context):
        settings = context.scene.mineassault
        settings.sight_mpu = metres_per_unit(users(context))[0]
        try:
            report, passes = align_irons(context, self.which != "FRONT", self.which != "REAR")
            update_lines(context.scene, create=True)
        except ValueError as e:
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
        publish_iron_report(self, settings, report, ["aligned %s in %d pass(es)" % (self.which.lower(), passes)])
        return {"FINISHED"}


class MINEASSAULT_OT_place_butt(Operator):
    """butt (shoulder contact) onto the stock end: rear profile of the visible meshes along the bore, plate centre
    (malib/butt.py, = `ma.py butt`). Undo restores"""

    bl_idname = "mineassault.place_butt"
    bl_label = "Place butt"
    bl_options = {"REGISTER", "UNDO"}

    def execute(self, context):
        try:
            verb, probe = place_butt(context)
        except ValueError as e:
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
        self.report({"INFO"}, "butt %s: plate %.3f m tall, %.3f m behind grip_right" % (verb, 2 * probe["half"],
                                                                                         probe["rear"]))
        return {"FINISHED"}


class MINEASSAULT_OT_check(Operator):
    """Check the scene as the export writes it"""

    bl_idname = "mineassault.check"
    bl_label = "Check"

    def execute(self, context):
        errors, warnings = check_scene(context.scene)
        more = iron_problems(context)
        errors, warnings = errors + more[0], warnings + more[1]
        for message in errors:
            self.report({"ERROR"}, message)
        for message in warnings:
            self.report({"WARNING"}, message)
        context.scene.mineassault.note = "%d error(s), %d warning(s)" % (len(errors), len(warnings))
        return {"CANCELLED"} if errors else {"FINISHED"}


class MINEASSAULT_OT_export(Operator):
    """Check, write the model back into its pack (textures linked by resourceLocation), then check the written file
    against every definition that uses it"""

    bl_idname = "mineassault.export"
    bl_label = "Export to pack"

    def execute(self, context):
        settings = context.scene.mineassault
        target = model_path(context)
        if not target or assetcheck.pack_of(target)[0] is None or not target.endswith((".glb", ".gltf")):
            self.report({"ERROR"}, "Model file must be <pack>/assets/<ns>/models/**.glb or .gltf")
            return {"CANCELLED"}
        errors, warnings = check_scene(context.scene)
        more = iron_problems(context)
        errors, warnings = errors + more[0], warnings + more[1]
        for message in warnings:
            self.report({"WARNING"}, message)
        if errors:
            for message in errors:
                self.report({"ERROR"}, message)
            self.report({"ERROR"}, "nothing written: %d error(s)" % len(errors))
            return {"CANCELLED"}
        written, saved, kept, report = export_model(context, target)
        report_all(self, report, "written file: ")
        settings.note = "wrote %s: %d error(s), %d warning(s); %d clip(s) unedited, kept exact%s" % (
            os.path.basename(target), len(report.errors), len(report.warnings), len(kept),
            "; previous in " + os.path.dirname(saved) if saved else "")
        self.report({"INFO"}, settings.note)
        return {"FINISHED"}


class MINEASSAULT_OT_motion_preview(Operator):
    """The game's motion binding, viewmodel pose and arm solve for this model's gun (`tools/ma.py motion-preview`,
    headless Gradle, ~30 s): gun parts + player arms keyed in view space, camera at the eye. Never exported"""

    bl_idname = "mineassault.motion_preview"
    bl_label = "Motion preview"

    _process = None
    _timer = None
    _out = None
    _repo = None
    _step = 1
    _ads = 0.0

    @classmethod
    def poll(cls, context):
        settings = context.scene.mineassault
        return bool(settings.model_file) and repo_of(model_path(context)) is not None \
            and settings.preview_action != "NONE"

    def execute(self, context):
        settings = context.scene.mineassault
        path = model_path(context)
        self._repo = repo_of(path)
        # repo build/: Flatpak Blender's /tmp is private
        self._out = self._repo / "build" / "motion-preview" / (settings.preview_action + ".json")
        fps = context.scene.render.fps / context.scene.render.fps_base
        # ForearmTwist unwrap: < 180 deg hand roll per sample
        self._step = max(1, math.ceil(PREVIEW_RATE / fps))
        self._ads = settings.preview_ads
        self._process = subprocess.Popen(
            [sys.executable, str(self._repo / "tools" / "ma.py"), "motion-preview", path, settings.preview_action,
             "--ads", str(self._ads), "--fps", str(fps * self._step), "--out", str(self._out)],
            cwd=str(self._repo), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        settings.note = "motion preview running..."
        self._timer = context.window_manager.event_timer_add(0.5, window=context.window)
        context.window_manager.modal_handler_add(self)
        return {"RUNNING_MODAL"}

    def modal(self, context, event):
        if event.type != "TIMER" or self._process.poll() is None:
            return {"PASS_THROUGH"}
        context.window_manager.event_timer_remove(self._timer)
        output = self._process.stdout.read().splitlines()
        settings = context.scene.mineassault
        if self._process.returncode != 0:
            for line in output[-12:]:
                self.report({"ERROR"}, line)
            settings.note = "motion preview failed (see Info log)"
            return {"CANCELLED"}
        with open(self._out, encoding="utf-8") as f:
            trace = json.load(f)
        try:
            build_preview(context, trace, self._repo.parent / preview.ARMS, self._ads, self._step)
            settings.preview_report = "\n".join(preview_lines(self._out, trace, self._step))
        except Exception as exc:  # modal exceptions reach only stderr (invisible from the Flatpak GUI)
            traceback.print_exc()
            clear_preview(context)
            settings.note = "motion preview failed: %s" % exc
            self.report({"ERROR"}, settings.note)
            return {"CANCELLED"}
        settings.note = "preview %s: %d frames; Numpad 0 = eye" % (settings.preview_action,
                                                                    context.scene.frame_end)
        self.report({"INFO"}, settings.note)
        return {"FINISHED"}


class MINEASSAULT_OT_show_arms(Operator):
    """Player arms on this model's grips, the game's settled hold (hip / ADS slider), re-solved as role frames move
    (grip_*, cheek, butt, elbow_*). Never exported"""

    bl_idname = "mineassault.show_arms"
    bl_label = "Show arms"

    @classmethod
    def poll(cls, context):
        path = model_path(context)
        return bool(path) and repo_of(path) is not None

    def execute(self, context):
        show_arms(context)
        return {"FINISHED"}


class MINEASSAULT_OT_hide_arms(Operator):
    """Remove the live arms"""

    bl_idname = "mineassault.hide_arms"
    bl_label = "Hide arms"

    @classmethod
    def poll(cls, context):
        return bpy.data.collections.get(ARMS) is not None

    def execute(self, context):
        hide_arms()
        return {"FINISHED"}


class MINEASSAULT_OT_clear_preview(Operator):
    """Remove the motion preview; the model shows again"""

    bl_idname = "mineassault.clear_preview"
    bl_label = "Clear preview"

    @classmethod
    def poll(cls, context):
        return bpy.data.collections.get(PREVIEW) is not None

    def execute(self, context):
        clear_preview(context)
        return {"FINISHED"}


class MINEASSAULT_OT_game_check(Operator):
    """The game's own pack loader over this pack (+ requires): `tools/ma.py check --game` in the MineAssault
    checkout above the pack; ~15 s"""

    bl_idname = "mineassault.game_check"
    bl_label = "Game check"

    _process = None
    _timer = None

    @classmethod
    def poll(cls, context):
        path = model_path(context)
        return bool(path) and repo_of(path) is not None

    def execute(self, context):
        path = model_path(context)
        repo = repo_of(path)
        pack, _ = assetcheck.pack_of(path)
        self._process = subprocess.Popen([sys.executable, str(repo / "tools" / "ma.py"), "check", "--quiet", "--game",
                                          str(pack)], cwd=str(repo), stdout=subprocess.PIPE,
                                         stderr=subprocess.STDOUT, text=True)
        context.scene.mineassault.note = "game check running..."
        self._timer = context.window_manager.event_timer_add(0.5, window=context.window)
        context.window_manager.modal_handler_add(self)
        return {"RUNNING_MODAL"}

    def modal(self, context, event):
        if event.type != "TIMER" or self._process.poll() is None:
            return {"PASS_THROUGH"}
        context.window_manager.event_timer_remove(self._timer)
        output = self._process.stdout.read().splitlines()
        for line in output:
            if "error:" in line:
                self.report({"ERROR"}, line.strip())
            elif "warning:" in line:
                self.report({"WARNING"}, line.strip())
        loader = [line for line in output if "game loader" in line]
        context.scene.mineassault.note = (loader[-1].split(": ", 1)[-1] if loader else "game check failed") + \
            ("" if self._process.returncode == 0 else " (see Info log)")
        self.report({"INFO"}, context.scene.mineassault.note)
        return {"FINISHED"}


def menu_import(self, context):
    self.layout.operator(MINEASSAULT_OT_import.bl_idname, text="MineAssault pack model (.glb/.gltf)")


# ---------------------------------------------------------------- panels


def wrap(text, width=44):
    lines, line = [], ""
    for word in text.split():
        if line and len(line) + 1 + len(word) > width:
            lines.append(line)
            line = word
        else:
            line = word if not line else line + " " + word
    return lines + ([line] if line else [])


def problems_box(layout, errors, warnings):
    if errors or warnings:
        box = layout.box()
        for message, icon in [(m, "ERROR") for m in errors] + [(m, "INFO") for m in warnings]:
            for i, line in enumerate(wrap(message)):
                box.label(text=line, icon=icon if i == 0 else "NONE")
        return True
    return False


def sight_box(layout, settings):
    box = layout.box()
    box.prop(settings, "sight")
    row = box.row()
    row.prop(settings, "sight_fov")
    row.prop(settings, "sight_zoom")
    box.operator("mineassault.sight_picture", icon="VIEW_CAMERA")
    box.operator("mineassault.sight_line_check", icon="LIGHT_SUN")
    row = box.row(align=True)
    for which, text in (("BOTH", "Align irons"), ("REAR", "Rear"), ("FRONT", "Front")):
        row.operator("mineassault.align_irons", text=text, icon="SNAP_ON" if which == "BOTH" else "NONE").which = which
    for line in settings.sight_report.splitlines():
        for i, part in enumerate(wrap(line, 40)):
            box.label(text=part, icon=("ERROR" if line.startswith("!") else "DOT") if i == 0 else "BLANK1")


class MINEASSAULT_PT_object(Panel):
    bl_label = "MineAssault"
    bl_space_type = "PROPERTIES"
    bl_region_type = "WINDOW"
    bl_context = "object"

    @classmethod
    def poll(cls, context):
        return context.object is not None

    def draw(self, context):
        layout = self.layout
        obj = context.object
        settings = settings_of(obj)
        if settings.reference:
            layout.label(text="Size reference: not exported", icon="INFO")
            return
        layout.prop(settings, "role")
        role = settings.role
        if role != "NONE":
            for line in wrap(assetcheck.ROLE_HINTS[role]):
                layout.label(text=line)
            if role in FRAME_ROLES:
                layout.label(text="forward = local +Y, up = local +Z", icon="ORIENTATION_LOCAL")
        if role in REPEATABLE:
            layout.prop(settings, "interface")
        other = {k: v for k, v in json.loads(settings.raw_extras or "{}").items() if k not in (ROLE, INTERFACE)}
        if other:
            box = layout.box()
            box.label(text="kept on export:")
            for key, value in other.items():
                box.label(text="%s: %s" % (key, json.dumps(value)[:40]))
        errors, warnings = check_object(obj)
        if not problems_box(layout, errors, warnings) and role != "NONE":
            layout.label(text="ok", icon="CHECKMARK")


class MINEASSAULT_PT_material(Panel):
    bl_label = "MineAssault"
    bl_space_type = "PROPERTIES"
    bl_region_type = "WINDOW"
    bl_context = "material"

    @classmethod
    def poll(cls, context):
        return context.material is not None

    def draw(self, context):
        layout = self.layout
        material = context.material
        layout.operator("mineassault.setup_texture", icon="TEXTURE")
        row = layout.row()
        row.prop(material.mineassault, "alpha")
        if material.mineassault.alpha == "MASK":
            row.prop(material.mineassault, "cutoff")
        node = base_image_node(material)
        if node is not None and node.image is not None:
            source = image_file(node.image)
            layout.label(text="texture: " + (assetcheck.location_of(source) or source if source
                                             else node.image.name + " (memory)"), icon="IMAGE_DATA")
        problems_box(layout, *material_problems(material))


class MINEASSAULT_PT_scene(Panel):
    bl_label = "MineAssault"
    bl_space_type = "PROPERTIES"
    bl_region_type = "WINDOW"
    bl_context = "scene"

    def draw(self, context):
        layout = self.layout
        settings = context.scene.mineassault
        layout.operator("mineassault.import_model", icon="IMPORT")
        layout.prop(settings, "model_file")
        found = users(context, redraw_stamp())
        mpu, source = metres_per_unit(found)
        layout.label(text="1 unit = %.4f m (%s)" % (mpu, source))
        clips = {a.name for a in bpy.data.actions}
        box = layout.box()
        if not found:
            box.label(text="no definition uses this model yet", icon="INFO")
        for kind, ident, pack, data, field in found:
            box.label(text="%s %s%s" % (kind[:-1], ident, "" if field == "model" else " (" + field + ")"),
                      icon="FILE_TEXT")
            if kind == "guns":
                for where, segment in assetcheck.clip_refs(data):
                    clip = segment.get("clip")
                    if clip != "*":
                        row = box.split(factor=0.62)
                        row.label(text="%s: %s" % (where.replace("animations.", "").replace("[0]", ""), clip),
                                  icon="CHECKMARK" if clip in clips else "ERROR")
                        row.label(text="%.2f-%.2f s" % (segment.get("start", 0), segment.get("end", 0)))
        counts = {}
        for obj in scene_objects(context.scene):
            if settings_of(obj).role != "NONE":
                counts[settings_of(obj).role] = counts.get(settings_of(obj).role, 0) + 1
        layout.label(text="frames: " + (", ".join("%s%s" % (r, " x%d" % n if n > 1 else "")
                                                  for r, n in sorted(counts.items())) or "none"))
        if settings.note:
            for line in wrap(settings.note, 60):
                layout.label(text=line)
        layout.operator("mineassault.add_frame", icon="EMPTY_ARROWS")
        layout.operator("mineassault.place_butt", icon="SNAP_FACE")
        layout.operator("mineassault.player_reference", icon="ARMATURE_DATA")
        sight_box(layout, settings)
        preview_box(layout, settings)
        arms_box(layout, settings)
        row = layout.row()
        row.operator("mineassault.check", icon="CHECKMARK")
        row.operator("mineassault.game_check", icon="CONSOLE")
        layout.operator("mineassault.export", icon="EXPORT")


class MINEASSAULT_PT_sidebar(Panel):
    """Everything in one place: 3D view > Sidebar (N) > MineAssault."""

    bl_label = "MineAssault"
    bl_space_type = "VIEW_3D"
    bl_region_type = "UI"
    bl_category = "MineAssault"

    def draw(self, context):
        layout = self.layout
        settings = context.scene.mineassault
        layout.operator("mineassault.import_model", icon="IMPORT")
        if settings.model_file:
            layout.label(text=os.path.basename(settings.model_file), icon="FILE_3D")
        obj = context.object
        if obj is not None and not is_reference(obj):
            box = layout.box()
            box.label(text=obj.name, icon="OBJECT_DATA")
            box.prop(obj.mineassault, "role")
            if obj.mineassault.role in REPEATABLE:
                box.prop(obj.mineassault, "interface")
            if obj.mineassault.role != "NONE":
                for line in wrap(assetcheck.ROLE_HINTS[obj.mineassault.role], 34):
                    box.label(text=line)
            problems_box(box, *check_object(obj))
            material = obj.active_material
            if material is not None:
                box.label(text=material.name, icon="MATERIAL")
                box.operator("mineassault.setup_texture", icon="TEXTURE")
                box.prop(material.mineassault, "alpha")
                problems_box(box, *material_problems(material))
        layout.operator("mineassault.add_frame", icon="EMPTY_ARROWS")
        layout.operator("mineassault.place_butt", icon="SNAP_FACE")
        layout.operator("mineassault.player_reference", icon="ARMATURE_DATA")
        sight_box(layout, settings)
        preview_box(layout, settings)
        arms_box(layout, settings)
        row = layout.row()
        row.operator("mineassault.check", icon="CHECKMARK")
        row.operator("mineassault.game_check", icon="CONSOLE")
        layout.operator("mineassault.export", icon="EXPORT")
        if settings.note:
            for line in wrap(settings.note, 34):
                layout.label(text=line)


CLASSES = (
    MineAssaultObjectSettings,
    MineAssaultMaterialSettings,
    MineAssaultSceneSettings,
    MINEASSAULT_OT_import,
    MINEASSAULT_OT_add_frame,
    MINEASSAULT_OT_setup_texture,
    MINEASSAULT_OT_player_reference,
    MINEASSAULT_OT_sight_picture,
    MINEASSAULT_OT_sight_line_check,
    MINEASSAULT_OT_align_irons,
    MINEASSAULT_OT_place_butt,
    MINEASSAULT_OT_check,
    MINEASSAULT_OT_export,
    MINEASSAULT_OT_game_check,
    MINEASSAULT_OT_motion_preview,
    MINEASSAULT_OT_clear_preview,
    MINEASSAULT_OT_show_arms,
    MINEASSAULT_OT_hide_arms,
    MINEASSAULT_PT_object,
    MINEASSAULT_PT_material,
    MINEASSAULT_PT_scene,
    MINEASSAULT_PT_sidebar,
)


def register():
    for cls in CLASSES:
        bpy.utils.register_class(cls)
    bpy.types.Object.mineassault = PointerProperty(type=MineAssaultObjectSettings)
    bpy.types.Material.mineassault = PointerProperty(type=MineAssaultMaterialSettings)
    bpy.types.Scene.mineassault = PointerProperty(type=MineAssaultSceneSettings)
    bpy.types.TOPBAR_MT_file_import.append(menu_import)
    bpy.app.handlers.depsgraph_update_post.append(follow_sight)
    bpy.app.handlers.frame_change_post.append(follow_sight)
    bpy.app.handlers.depsgraph_update_post.append(follow_arms)


def unregister():
    bpy.app.handlers.depsgraph_update_post.remove(follow_arms)
    bpy.app.handlers.frame_change_post.remove(follow_sight)
    bpy.app.handlers.depsgraph_update_post.remove(follow_sight)
    bpy.types.TOPBAR_MT_file_import.remove(menu_import)
    del bpy.types.Scene.mineassault
    del bpy.types.Material.mineassault
    del bpy.types.Object.mineassault
    for cls in reversed(CLASSES):
        bpy.utils.unregister_class(cls)


if __name__ == "__main__":
    register()
