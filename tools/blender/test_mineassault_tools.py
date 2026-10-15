"""Blender tests for mineassault_tools.py on scratch copies of the client packs (build/bltest/packs).

    blender -b --factory-startup --python "$PWD/tools/blender/test_mineassault_tools.py"            edits + CASES
    blender -b --factory-startup --python "$PWD/tools/blender/test_mineassault_tools.py" -- --sweep [pack prefix]
                                                                                    edits + every model

Flatpak Blender: absolute script path; build/ is used for scratch (its /tmp is private). Clip fidelity of the copies:
`./gradlew test --tests '*ClipSplitCheckTest' -PcheckClips="$PWD/build/bltest/old|$PWD/build/bltest/new"`.
"""
import json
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
from malib import assetcheck  # noqa: E402

SCRATCH = ROOT / "build/bltest"
PACKS = SCRATCH / "packs"
OLD = SCRATCH / "old"
NEW = SCRATCH / "new"
CLIENT = ROOT / "content/client"
TESTING = ROOT / "content/testing"
LEVKA = "mwlevka.levkapack_0.3.0_beta_3/assets/mwlevka/models/levkapack_0.3.0_beta_3/"
NAKARA = "mwnakara.nakara_1.7/assets/mwnakara/models/nakara_1.7/guns_mwbasic/"
WARZONE = "mwwarzone.warzone0.1/assets/mwwarzone/models/"
TACZ = "tz_tacz.tacz_default_gun/assets/tz_tacz/models/"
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
    for view in (CLIENT, TESTING):
        for pack in sorted(view.iterdir()):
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
        fresh()
        tools.import_pack_model(bpy.context, str(path))
        written, saved, kept, report = tools.export_model(bpy.context, str(path))
        after, _ = assetcheck.load(path)
        assert not report.errors, report.errors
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
