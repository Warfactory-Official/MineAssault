"""Blender tests for mineassault_tools.py on scratch copies of the client packs (build/bltest/packs).

    blender -b --factory-startup --python "$PWD/tools/blender/test_mineassault_tools.py"            edits + CASES
    blender -b --factory-startup --python "$PWD/tools/blender/test_mineassault_tools.py" -- --sweep [pack prefix]
                                                                                    edits + every model

Flatpak Blender: absolute script path; build/ is used for scratch (its /tmp is private). Scratch BLENDER_USER_CONFIG +
BLENDER_USER_EXTENSIONS required: `-b` saves userprefs; --factory-startup wheel sync deletes the libs of the installed
add-on in the shared extensions dir (live session then fails to import). Clip fidelity of the copies:
`./gradlew test --tests '*ClipSplitCheckTest' -PcheckClips="$PWD/build/bltest/old|$PWD/build/bltest/new"`.
"""
import json
import math
import os
from pathlib import Path
import shutil
import sys
import traceback

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path[:0] = [str(HERE), str(HERE.parent)]

import bpy  # noqa: E402

import mineassault_tools as tools  # noqa: E402
from malib import assetcheck, preview  # noqa: E402

SCRATCH = ROOT / "build/bltest"
PACKS = SCRATCH / "packs"
OLD = SCRATCH / "old"
NEW = SCRATCH / "new"
CLIENT = ROOT / "content/client"
TESTING = ROOT / "content/testing"
DEFAULTS = ROOT / "content/packs"
LEVKA = "mwlevka.levkapack_0.3.0_beta_3/assets/mwlevka/models/levkapack_0.3.0_beta_3/"
NAKARA = "mwnakara.nakara_1.7/assets/mwnakara/models/nakara_1.7/guns_mwbasic/"
WARZONE = "mwwarzone.warzone0.1/assets/mwwarzone/models/"
TACZ = "tz_tacz.tacz_default_gun/assets/tz_tacz/models/"
RIFLES = "ma_defaults_rifles/assets/ma_rifles/models"
LAUNCHERS = "ma_defaults_launchers/assets/ma_launch/models"
ASSAULT = "ma_defaults_assault/assets/ma_assault/models"
# One model per distinct feature of the shipped + test packs.
CASES = {
    "mw gun": NAKARA + "nakara.tokarev.glb",
    "skinned, emissive, 2 images, flashlight, rail": WARZONE + "warzone0.1/guns/mwm4.glb",
    "motion target, roundNodes": TACZ + "gun/ak47.glb",
    "persistent layers": TACZ + "gun/minigun.glb",
    "bipod": TACZ + "gun/ai_awp.glb",
    "belt feed": NAKARA + "nakara.mg22.glb",
    "internal feed load_socket": LEVKA + "guns/lev.mosincar.glb",
    "sprint nodes": LEVKA + "guns/lev.ak.glb",
    "several skins, magazineRender": LEVKA + "guns/lev.glock18c.glb",
    "optic": LEVKA + "attachments/lev.4x34.glb",
    "integrated magnifier": WARZONE + "warzone0.1/attachments/mw19.holomag.glb",
    "laser": TACZ + "attachment/laser_compact.glb",
    "rail attachment mount_end": WARZONE + "offset_mount.glb",
    "magazine": LEVKA + "ammo/lev.127ashmag20.glb",
    "round heldModel": TACZ + "round/rpg_rocket_white.glb",
    "motion": "ma_motions/assets/ma_motions/models/motions/ak_rifle/charge.glb",
    "gltf + bin": "matest_base/assets/matest/models/mag_box.gltf",
    "gltf data uri": "matest_base/assets/matest/models/optic.gltf",
    "gltf no buffer": "matest_base/assets/matest/models/magnifier.gltf",
    "channel-less clips, camera, shellNodes": "matest_guns/assets/matestg/models/rifle.gltf",
}
failures = []


def fresh():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    if not hasattr(bpy.types.Object, "mineassault"):
        tools.register()


def stage():
    """Scratch copies of every client + test pack. Clip oracle pair (client packs; the oracle reads GLB / data URI
    only): `old` = originals, `new` = copies."""
    for folder in (PACKS, OLD, NEW):
        shutil.rmtree(folder, ignore_errors=True)
        folder.mkdir(parents=True)
    for view in (CLIENT, TESTING, DEFAULTS):
        for pack in sorted(p for p in view.iterdir() if view != DEFAULTS or p.name.startswith(("ma_defaults_", "ma_motions"))):
            if (pack / "pack.mcmeta").is_file() and not (PACKS / pack.name).exists():
                shutil.copytree(pack.resolve(), PACKS / pack.name, symlinks=False)
                if view == CLIENT:
                    (OLD / pack.name).symlink_to(pack.resolve())
                    (NEW / pack.name).symlink_to(PACKS / pack.name)


def case(name):
    def wrap(fn):
        def run(*args):
            try:
                fn(*args)
                print("PASS", name)
            except Exception:
                failures.append(name)
                print("FAIL", name)
                traceback.print_exc()
        return run
    return wrap


def roles_of(gltf):
    return {n.get("name"): n.get("extras") for n in gltf.get("nodes", []) if n.get("extras")}


def node_named(gltf, name):
    return next(n for n in gltf["nodes"] if n.get("name") == name)


def same_rest(a, b, eps=1e-5):
    """Equal rest TRS; rotation up to sign."""
    for key, default in (("translation", [0, 0, 0]), ("scale", [1, 1, 1])):
        if max(abs(x - y) for x, y in zip(a.get(key, default), b.get(key, default))) > eps:
            return False
    p, q = a.get("rotation", [0, 0, 0, 1]), b.get("rotation", [0, 0, 0, 1])
    return min(max(abs(x - y) for x, y in zip(p, q)), max(abs(x + y) for x, y in zip(p, q))) <= eps


def round_trip(label, rel):
    @case("round trip " + label)
    def run():
        path = PACKS / rel
        before, _ = assetcheck.load(path)
        known = set(assetcheck.check_model(path).errors)
        fresh()
        tools.import_pack_model(bpy.context, str(path))
        written, saved, kept, report = tools.export_model(bpy.context, str(path))
        after, _ = assetcheck.load(path)
        assert not set(report.errors) - known, sorted(set(report.errors) - known)
        assert not written, written
        assert roles_of(before) == roles_of(after), (roles_of(before), roles_of(after))
        assert before.get("images") is None or [i["extras"] for i in before["images"]] == \
            [i["extras"] for i in after["images"]], (before.get("images"), after.get("images"))
        assert [a["name"] for a in before.get("animations", [])] == [a["name"] for a in after.get("animations", [])]
        assert sorted(kept) == sorted(a["name"] for a in before.get("animations", [])), kept
        assert {k: v for k, v in after["extras"].items() if k != "mineassaultEditedBy"} == before.get("extras", {})
        assert [n.get("name") for n in before["nodes"]] == [n.get("name") for n in after["nodes"]][:len(before["nodes"])]
        assert len(before.get("skins", [])) == len(after.get("skins", []))
        moved = [n["name"] for n in before["nodes"] if n.get("name") and not same_rest(n, node_named(after, n["name"]))]
        assert not moved, moved
        assert saved and Path(saved).is_file()
    run()


@case("new texture outside the pack is copied in and linked")
def texture_setup():
    rel = CASES["magazine"]
    path = PACKS / rel
    fresh()
    objects, materials, _ = tools.import_pack_model(bpy.context, str(path))
    image = bpy.data.images.new("painted_mag", 32, 32, alpha=True)
    image.filepath_raw = str(SCRATCH / "painted_mag.png")
    image.file_format = "PNG"
    image.save()
    mesh = next(o for o in objects if o.type == "MESH")
    material = mesh.material_slots[0].material
    tools.setup_texture(material, bpy.data.images.load(str(SCRATCH / "painted_mag.png")), "MASK")
    written, _, _, report = tools.export_model(bpy.context, str(path))
    gltf, _ = assetcheck.load(path)
    expected = "mwlevka:textures/levkapack_0.3.0_beta_3/ammo/painted_mag.png"
    assert [Path(w).as_posix().endswith("textures/levkapack_0.3.0_beta_3/ammo/painted_mag.png") for w in written] \
        == [True], written
    assert expected in [i["extras"]["resourceLocation"] for i in gltf["images"]], gltf["images"]
    assert not report.errors, report.errors


@case("unlinked texture is an error before export")
def texture_unlinked():
    fresh()
    tools.import_pack_model(bpy.context, str(PACKS / CASES["round heldModel"]))
    material = next(m for m in bpy.data.materials if m.users)
    bsdf = tools.principled(material)
    for link in list(bsdf.inputs["Base Color"].links):
        material.node_tree.links.remove(link)
    errors, _ = tools.check_scene(bpy.context.scene)
    assert any("not connected to Base Color" in e for e in errors), errors


@case("new frame exports its role; renamed clip fails the definition")
def frame_and_clip():
    path = PACKS / CASES["mw gun"]
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    bpy.context.scene.cursor.location = (0, 0.3, 0.1)
    bpy.ops.mineassault.add_frame(role="laser", interface="beam")
    bpy.data.actions["fire"].name = "shoot"
    errors, _ = tools.check_scene(bpy.context.scene)
    assert not errors, errors
    _, _, kept, report = tools.export_model(bpy.context, str(path))
    gltf, _ = assetcheck.load(path)
    laser = next(n for n in gltf["nodes"] if n.get("name") == "laser_beam")
    assert laser["extras"] == {"mineassaultRole": "laser", "mineassaultInterface": "beam"}, laser
    assert "shoot" in kept
    assert any("clip 'fire' not in model" in e for e in report.errors), report.errors
    assert any("laser: interface frames require a laser definition" in e for e in report.errors), report.errors


@case("edited clip is Blender's; frame role on a mesh refused")
def edited_clip():
    path = PACKS / CASES["motion target, roundNodes"]
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    action = bpy.data.actions["idle"]
    slot, curve = tools.fcurves(action)[0]
    curve.keyframe_points[0].co.y += 0.01
    mesh = next(o for o in bpy.context.scene.objects if o.type == "MESH")
    mesh.mineassault.role = "muzzle"
    errors, _ = tools.check_scene(bpy.context.scene)
    assert any("frame role muzzle on a mesh" in e for e in errors), errors
    mesh.mineassault.role = "NONE"
    _, _, kept, report = tools.export_model(bpy.context, str(path))
    assert "idle" not in kept and "fire" in kept, kept
    assert not report.errors, report.errors


@case("edited clip with sub-frame keys warns")
def close_keys():
    fresh()
    tools.import_pack_model(bpy.context, str(PACKS / CASES["mw gun"]))
    assert "reloadTactical" in json.loads(bpy.context.scene.mineassault.close_key_clips)
    _, warnings = tools.check_scene(bpy.context.scene)
    assert not any("under 0.01 frame" in w for w in warnings), warnings
    _, curve = tools.fcurves(bpy.data.actions["reloadTactical"])[0]
    curve.keyframe_points[0].co.y += 0.01
    _, warnings = tools.check_scene(bpy.context.scene)
    assert any("clip reloadTactical is edited" in w for w in warnings), warnings


@case("player reference is never exported; fists on grips")
def player_reference():
    path = PACKS / CASES["mw gun"]
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    root, placed, mpu = tools.add_player_reference(bpy.context, tools.users(bpy.context))
    assert placed == 2, placed
    tallest = max((o.matrix_world @ v.co).z for o in root.children for v in o.data.vertices) - \
        min((o.matrix_world @ v.co).z for o in root.children for v in o.data.vertices)
    assert abs(tallest * mpu - 1.875) < 1e-3, tallest * mpu
    tools.export_model(bpy.context, str(path))
    gltf, _ = assetcheck.load(path)
    assert not [n for n in gltf["nodes"] if n.get("name", "").startswith(("player_", "fist_"))]


@case("place butt: golden AK kept on its plate; StG44 floating butt moved onto the plate, export clean; pistol refused")
def place_butt():
    from malib import butt
    fresh()
    tools.import_pack_model(bpy.context, str(PACKS / RIFLES / "ak_19.glb"))
    before = tools.role_objects(bpy.context.scene, "butt")[0].matrix_world.translation.copy()
    verb, probe = tools.place_butt(bpy.context)
    assert verb == "moved", verb
    moved = (tools.role_objects(bpy.context.scene, "butt")[0].matrix_world.translation - before).length
    assert moved * tools.metres_per_unit(tools.users(bpy.context))[0] < 0.017, moved
    path = PACKS / "ma_defaults_ww2/assets/ma_ww2/models/stg44.glb"
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    tools.place_butt(bpy.context)
    tools.export_model(bpy.context, str(path))
    model = butt.load(path)
    assert butt.problems(model, preview.gun_def(path)[1]) == [], butt.problems(model, preview.gun_def(path)[1])
    fresh()
    tools.import_pack_model(bpy.context, str(next((PACKS / "ma_defaults_pistols").glob("assets/*/models/g17.glb"))))
    try:
        tools.place_butt(bpy.context)
        raise AssertionError("pistol accepted")
    except ValueError as e:
        assert "stockless" in str(e), e


@case("sight picture: iron eye on the line at cheek depth, definition zoom, sight line check, align irons, export gate; never exported; reimport + export keep names, scene extras, orphans")
def sight_picture():
    path = PACKS / RIFLES / "ak_19.glb"
    before, _ = assetcheck.load(path)
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    tools.import_pack_model(bpy.context, str(path))
    scene = bpy.context.scene
    scene.mineassault.sight = tools.IRON
    camera = tools.add_sight_camera(bpy.context)
    frames = {o.mineassault.role: o for o in scene.objects}
    role = {r: o.matrix_world.translation.copy() for r, o in frames.items()}
    eye = camera.matrix_world.translation
    view = camera.matrix_world.to_3x3() @ tools.Vector((0, 0, -1))
    line = (role["sight_front"] - role["sight_rear"]).normalized()
    assert (view - line).length < 1e-5, (view, line)
    assert (eye - role["sight_rear"]).cross(line).length < 1e-5, eye
    assert abs((role["cheek"] - eye).dot(line)) < 1e-5, eye
    assert (camera.matrix_world.to_3x3() @ tools.Vector((0, 1, 0))).z > 0.99
    assert abs(scene.mineassault.sight_zoom - 1.33) < 1e-6, scene.mineassault.sight_zoom
    frames["sight_front"].location.z += 0.01
    bpy.context.view_layer.update()
    tools.follow_sight(scene)
    moved = (camera.matrix_world.to_3x3() @ tools.Vector((0, 0, -1)) - view).length
    assert moved > 1e-4, moved
    frames["sight_front"].location.z -= 0.01
    # Post put under the line: front frame raised 3 mm.
    raised = frames["sight_front"].matrix_world.copy()
    raised.translation.z += 0.003 / scene.mineassault.sight_mpu
    frames["sight_front"].matrix_world = raised
    bpy.context.view_layer.update()
    tools.update_lines(scene, create=True)
    lines, data = tools.sight_line_check(bpy.context)
    print("\n".join(lines))
    rear = data["rear"]
    assert rear["kind"] == "aperture" and max(abs(rear["x_mrad"]), abs(rear["z_mrad"])) < 1, rear
    assert data["post"]["z_mrad"] < -3, data["post"]
    errors, warnings = tools.iron_problems(bpy.context)
    assert not errors and "front post" in warnings[0], (errors, warnings)  # scratch copy: not shipped
    shipped, tools.assetcheck.shipped = tools.assetcheck.shipped, lambda pack: True
    try:
        errors, _ = tools.iron_problems(bpy.context)
        assert errors and "front post" in errors[0], errors
        try:
            bpy.ops.mineassault.export()
            raise AssertionError("export written with the post off the line")
        except RuntimeError as e:  # background: an operator's error report raises
            assert "nothing written" in str(e), e
    finally:
        tools.assetcheck.shipped = shipped
    before_rear = frames["sight_rear"].matrix_world.translation.copy()
    report, passes = tools.align_irons(bpy.context, False, True)
    assert (frames["sight_rear"].matrix_world.translation - before_rear).length < 1e-9
    report, passes = tools.align_irons(bpy.context, True, True)
    print("aligned in", passes, "\n".join(tools.irons.lines(report)))
    assert tools.iron_problems(bpy.context) == ([], []), tools.iron_problems(bpy.context)
    post = report["post"]
    assert max(abs(post["x_mrad"]), abs(post["z_mrad"])) < 0.25 and 0.5 < post["width_mm"] < 3, post
    # Each frame kept at its own depth: sight_rear stays at the aperture plate.
    assert abs((frames["sight_rear"].matrix_world.translation - before_rear).y) < 1e-6
    assert abs(report["yaw_mrad"]) < 0.5 and report["height_mm"] > 0, report
    assert bpy.ops.mineassault.export() == {"FINISHED"}
    gltf, _ = assetcheck.load(path)
    assert not [n for n in gltf["nodes"] if n.get("name") in (tools.SIGHT_CAMERA, tools.SIGHT_LINE, tools.BORE_LINE)]
    assert before["scenes"] == gltf["scenes"], gltf["scenes"]
    assert {n["name"] for n in before["nodes"]} == {n["name"] for n in gltf["nodes"]}
    assert sorted(m["name"] for m in before["meshes"]) == sorted(m["name"] for m in gltf["meshes"]), \
        [m["name"] for m in gltf["meshes"]]


@case("ladder irons: check, align, export gate judged at the level slide; align keeps sight_rear's slide")
def ladder_irons():
    path = PACKS / LAUNCHERS / "m79.glb"
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    scene = bpy.context.scene
    errors, _ = tools.iron_problems(bpy.context)
    assert not errors, errors
    rear = tools.role_objects(scene, "sight_rear")[0]
    travel = (rear.parent.matrix_world.to_3x3() @ tools.Vector((0, 0, 1))).normalized()
    before = rear.matrix_world.translation.copy()
    report, _ = tools.align_irons(bpy.context, True, True)
    print("\n".join(tools.irons.lines(report)))
    assert abs(report["pitch_mrad"]) < 1, report["pitch_mrad"]
    assert (rear.matrix_world.translation - before).cross(travel).length < 1e-3, rear.matrix_world.translation
    assert not tools.iron_problems(bpy.context)[0]
    assert bpy.ops.mineassault.export() == {"FINISHED"}


@case("second scene import: names held by the first scene's objects export unsuffixed, rest kept")
def second_scene():
    path = PACKS / CASES["motion target, roundNodes"]
    before, _ = assetcheck.load(path)
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    other = bpy.data.scenes.new("second")
    with bpy.context.temp_override(scene=other, view_layer=other.view_layers[0]):
        tools.import_pack_model(bpy.context, str(path))
        assert any(o.name.endswith(".001") for o in other.objects)
        _, _, _, report = tools.export_model(bpy.context, str(path))
    after, _ = assetcheck.load(path)
    assert not report.errors, report.errors
    for key in ("nodes", "meshes", "materials"):
        assert sorted(str(n.get("name")) for n in before.get(key, [])) == \
            sorted(str(n.get("name")) for n in after.get(key, [])), (key, [n.get("name") for n in after[key]])
    assert roles_of(before) == roles_of(after)
    moved = [n["name"] for n in before["nodes"] if n.get("name") and not same_rest(n, node_named(after, n["name"]))]
    assert not moved, moved


@case("motion preview: game trace keyed on scene frames, arm joints + gun parts at the trace, ADS FOV; clear restores")
def motion_preview():
    path = PACKS / ASSAULT / "aai_acr.glb"
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    scene = bpy.context.scene
    scene.mineassault.model_file = str(path)
    assert "charge" in [i[0] for i in tools.preview_items(None, bpy.context)]
    step = 5
    trace = json.loads(preview.run(ROOT, path, "charge", 1.0, 24 * step, SCRATCH / "preview/charge.json").read_text())
    hidden = {o.name for o in scene.objects if not o.visible_get()}
    tools.build_preview(bpy.context, trace, ROOT.parent / preview.ARMS, 1.0, step)
    frames = trace["frames"]
    assert (scene.frame_start, scene.frame_end) == (1, -(-(len(frames) - 1) // step) + 1), scene.frame_end
    zoom = tools.definition_zoom(tools.users(bpy.context), tools.IRON)
    assert zoom > 1 and abs(math.tan(scene.camera.data.angle_y / 2) * zoom - math.tan(math.radians(35))) < 1e-6
    collection = bpy.data.collections[tools.PREVIEW]
    arm = next(o for o in collection.objects if o.type == "ARMATURE")
    slot = next(i for i, n in enumerate(trace["nodeNames"]) if n.startswith("mineassault_hand_right_target"))
    target = bpy.data.objects[trace["nodeNames"][slot] + " (preview)"]
    convert = tools.GLTF_TO_BLENDER
    for index in sorted(set(range(0, len(frames), step)) | {len(frames) - 1}):
        scene.frame_set(int(index / step) + 1, subframe=index / step % 1)
        frame = frames[index]
        for side in ("right", "left"):
            for name, m in frame["arms"][side].items():
                got = arm.matrix_world @ arm.pose.bones[name].head
                assert (got - convert @ tools.trace_matrix(m).translation).length < 1e-5, (index, name)
        view = tools.trace_matrix(frame["view"])
        want = convert @ (view @ tools.trace_matrix(frame["nodes"][slot])).translation
        assert (want - convert @ (view @ tools.Vector(frame["hands"][0] + [1])).xyz).length < 1e-6
        assert (target.matrix_world.translation - want).length < 1e-5, (index, target.matrix_world.translation)
        fist = arm.matrix_world @ arm.pose.bones["arm_right_fist"].head
        assert (fist - want).length < 1e-4, (index, fist, want)
    lines = tools.preview_lines(SCRATCH / "preview/charge.json", trace, step)
    print("\n".join(lines))
    assert len([l for l in lines if "corkscrew" in l]) == 2, lines
    tools.clear_preview(bpy.context)
    assert bpy.data.collections.get(tools.PREVIEW) is None
    assert {o.name for o in scene.objects if not o.visible_get()} == hidden
    assert not [o for o in scene.objects if "mineassault_preview_hidden" in o]


@case("live arms: fist on grip_right, follows an unsaved grip move, elbow_right hint leads, never exported")
def live_arms():
    path = PACKS / "ma_defaults_smgs/assets/ma_smgs/models/mp5a3.glb"
    fresh()
    tools.import_pack_model(bpy.context, str(path))
    scene = bpy.context.scene
    tools.show_arms(bpy.context)
    arm = tools.live_armature()
    grip = tools.role_objects(scene, "grip_right")[0]

    def fist():
        bpy.context.view_layer.update()
        return arm.matrix_world @ arm.pose.bones["arm_right_fist"].head

    mpu = tools.reference.metres_per_unit(tools.preview.gun_def(str(path))[1])
    assert (fist() - grip.matrix_world.translation).length * mpu < 1e-4, (fist(), grip.matrix_world.translation)
    grip.location.z += 0.5
    tools.follow_arms(scene)
    assert (fist() - grip.matrix_world.translation).length * mpu < 1e-4
    assert "hand axis" in scene.mineassault.arms_report, scene.mineassault.arms_report
    hint = bpy.data.objects.new("elbow_hint", None)
    scene.collection.objects.link(hint)
    hint.parent = grip.parent
    hint.matrix_world = tools.Matrix.Translation(grip.matrix_world.translation + tools.Vector((3, 0, -3)))
    hint.mineassault.role = "elbow_right"
    tools.follow_arms(scene)
    assert "right elbow by hint" in scene.mineassault.arms_report, scene.mineassault.arms_report
    scene.mineassault.arms_ads = 1.0
    assert (fist() - grip.matrix_world.translation).length * mpu < 1e-4
    tools.export_model(bpy.context, str(path))
    names = [n.get("name", "") for n in assetcheck.load(path)[0]["nodes"]]
    assert not [n for n in names if n.startswith("arm_")], names
    assert "elbow_hint" in names
    tools.hide_arms()
    assert bpy.data.collections.get(tools.ARMS) is None


@case("linked model (defaultAssets): import / export through a symlink write the pack file, link kept")
def linked_model():
    path = PACKS / ASSAULT / "acr.glb"
    link = SCRATCH / "links/acr.glb"
    link.parent.mkdir(exist_ok=True)
    link.unlink(missing_ok=True)
    link.symlink_to(path)
    fresh()
    tools.import_pack_model(bpy.context, str(link))
    assert tools.model_path(bpy.context) == str(path.resolve()), tools.model_path(bpy.context)
    assert tools.users(bpy.context), "gun definition not found through the link"
    assert tools.repo_of(tools.model_path(bpy.context)) == ROOT
    tools.export_model(bpy.context, tools.model_path(bpy.context))
    assert link.is_symlink() and link.resolve() == path.resolve()


def sweep(prefix=""):
    """Every model of every scratch pack (name starting with prefix): import -> export in place -> check."""
    stats = {"models": 0, "errors": 0, "kept": 0, "clips": 0}
    bad = []
    models = sorted(p for p in PACKS.glob(prefix + "*/assets/*/models/**/*") if p.suffix in (".glb", ".gltf"))
    for path in models:
        before = assetcheck.check_model(path)
        try:
            fresh()
            tools.import_pack_model(bpy.context, str(path))
            _, _, kept, report = tools.export_model(bpy.context, str(path))
        except Exception as exc:
            bad.append("%s: %s" % (path, exc))
            continue
        clips = len(assetcheck.load(path)[0].get("animations", []))
        stats["models"] += 1
        stats["kept"] += len(kept)
        stats["clips"] += clips
        new = sorted(set(report.errors) - set(before.errors))
        if new:
            stats["errors"] += len(new)
            bad.append("%s: %s" % (path, new))
    print("SWEEP", json.dumps(stats))
    for line in bad[:40]:
        print("SWEEP BAD", line)
    if bad:
        failures.append("sweep (%d bad)" % len(bad))


def main():
    """Edits first; round trips last, so build/bltest/packs ends as the clip oracle / loader input."""
    stage()
    texture_setup()
    texture_unlinked()
    frame_and_clip()
    edited_clip()
    close_keys()
    player_reference()
    sight_picture()
    place_butt()
    ladder_irons()
    second_scene()
    motion_preview()
    live_arms()
    linked_model()
    stage()
    if "--sweep" in sys.argv:
        at = sys.argv.index("--sweep") + 1
        sweep(sys.argv[at] if at < len(sys.argv) else "")
    else:
        for label, rel in CASES.items():
            round_trip(label, rel)
    print("FAILURES", failures)


try:
    main()
finally:
    sys.stdout.flush()
    os._exit(1 if failures else 0)
