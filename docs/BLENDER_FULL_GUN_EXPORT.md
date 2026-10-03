# Editing and exporting a complete MineAssault gun in Blender

This guide covers mesh, UV, material, rig, animation, anchor, and gun-definition edits. For **anchor positions only**, use [ANCHOR_AUTHORING.md](ANCHOR_AUTHORING.md): its Empty-only export preserves the entire original model and is faster.

## What happened to the Tokarev

The edited export is saved in `anchor-work/recovery/2026-10-01-tokarev/`. Comparing it with the working staged Tokarev GLB showed:

| Part | Blender export | Working gun | Effect |
| --- | --- | --- | --- |
| Animation names | Seven names gained `.001`, including `idle.001`, `draw.001`, `fire.001`, `reload.001` | Pack JSON requests `idle`, `draw`, `fire`, `reload` | **Fatal at pack loading**: seven missing clips |
| Fire timing | `fire` ends at 0.5833 s; `fireLast` at 0.5417 s | Pack segments end at 0.6000 and 0.5500 s | Final pose would be held briefly; review the timing |
| Texture link | Local `nakara.tokarev.png`, no `extras.resourceLocation` | Shared pack PNG with `mwnakara:textures/...` metadata | GemRender may not resolve the intended pack texture |
| Nodes and mesh | 19 nodes, same visible body bounds and anchor points; node indices reordered | 19 nodes | Geometry was not the cause of the startup failure, though direct replacement still needed validation |

Blender uses Actions and NLA tracks to export glTF clips, and track/action names control exported animation names; its [glTF exporter guide](https://docs.blender.org/manual/en/5.2/addons/scene_gltf2.html) and [Actions guide](https://docs.blender.org/manual/en/5.2/animation/actions.html) explain the current 5.2 system. MineAssault's `animations.<action>.clip` values are exact names. A `.001` suffix makes a different clip. The [glTF specification](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) permits a GLB to keep images external; MineAssault deliberately does so to share PNG skins across models.

The run Tokarev model was restored. The latest client log shows it loading an integrated world without a pack exception. The narrator's missing `flite` library message did not stop that session.

## 1. Make an isolated full-edit workbench

Close the test client before installing any model. From the MineAssault root, run:

```bash
python3 tools/prepare_blender_gun.py mwnakara:nakara_1.7/nakara.tokarev --full
```

This creates `anchor-work/mwnakara/nakara_1.7/nakara.tokarev/full-workbench.blend`. That Tokarev workbench is already prepared in this workspace; the command refuses to overwrite it. Open the `.blend` in Blender. It contains the staged GLB, packed textures, and an editable `SOURCE` collection. The separate anchor-only workbench uses locked source meshes and is intended for Empty corrections.

Save your edited `.blend` under a new name before major rig or animation changes. Keep the exported GLB out of `run/`; the tools below use `anchor-work/` for scratch files and save the previous run bytes before installation.

## 2. Edit while preserving the pack contract

- **Mesh and UVs:** edit geometry in Edit Mode where possible. Keep the original object names and pivots used by animation and attachments. Preserve UV maps and the default skin's image dimensions. A new material or image slot needs a deliberate pack-resource mapping; the automatic preflight will stop if the counts change.
- **Rig and nodes:** keep every original named node, including `gunModel`, `ammoModel`, `sight_aim`, `socket_muzzle`, `socket_eject`, sight and rail nodes, and any nodes named in the gun JSON. Keep skin weights and joints if the gun has an armature. The preflight rejects missing/duplicate names and more than 256 palette slots. Blender is Z-up; exported glTF/GLB is Y-up. Check exported anchor axes with the [anchor guide](ANCHOR_AUTHORING.md).
- **Animation:** inspect `idle`, draw, fire, reload, inspect, and aim in the Action Editor/NLA Editor. Keep each required clip available to the glTF exporter as an active or stashed Action/NLA track. Rename duplicate `.001` Actions or tracks deliberately; the preflight can repair only a unique, unambiguous suffix. Check the last keyframe against the `end` value of each segment in the gun JSON. One Tokarev fire clip lost one 60 Hz frame on export.
- **Gun specification:** the JSON under `content/client/<pack-id>/mineassault/<ns>/guns/<path>.json` defines clip assignments, feed, compatible magazines, slots, sounds, recoil, and ADS behavior. Edit a **copy** in `anchor-work/`, and pass it with `--definition` below. Keep its `model` reference pointing at the linked MAPack GLB. The installer validates the complete pack schema before accepting it.

## 3. Save, export to scratch, and review

Save the `.blend`. This command exports the saved Blender project to `scratch-full.glb`, normalizes unambiguous clip suffixes, restores resource links for unchanged textures, and writes `audit.json` plus `normalized.glb` under `anchor-work/full-candidates/`:

```bash
python3 tools/export_blender_full_gun.py mwnakara:nakara_1.7/nakara.tokarev
```

If you changed the default texture pixels, keep the same image dimensions and add `--accept-texture-changes`. The audit then prepares an external authored PNG and updates the first skin reference. For an edited gun JSON, also add `--definition anchor-work/.../gun-edited.json`. New material or image slots require explicit authoring beyond this automatic path; the audit stops rather than installing an incomplete asset.

Read the audit's `errors`, `warnings`, `renamedClips`, `clipDurations`, node count, and texture mapping. Correct all errors in the `.blend` or edited JSON and rerun the preview. Warnings about a clip ending just before its pack segment mean the last pose will be held for that gap; adjust keyframes or your edited gun JSON if that is not intended.

You can also audit a GLB or separate glTF exported through Blender's UI:

```bash
python3 tools/audit_full_gun_export.py mwnakara:nakara_1.7/nakara.tokarev \
  anchor-work/recovery/2026-10-01-tokarev/nakara.tokarev.gltf
```

The saved old Tokarev export passes this normalization with two fire-timing warnings. Its geometry is effectively unchanged, so there is no reason to install that old export over the working model.

## 4. Install a passing candidate

After the preview has no errors, close the client and repeat the same command with `--write-run`:

```bash
python3 tools/export_blender_full_gun.py mwnakara:nakara_1.7/nakara.tokarev --write-run
```

Carry over any `--accept-texture-changes` and `--definition` flags used during preview. The installer backs up every touched file, updates the one content source reached through `content/client`, validates that view, and rebakes that gun's inventory icon. It never writes a separate server copy. A conversion run creates a new candidate and does not replay this edit over it.

Check the result before opening your world:

```bash
python3 tools/validate_glb_pack_schema.py content/client
```

Restart the client. In a test world, inspect the gun at hip and full ADS, fire single shots and a burst, reload from both full and empty, inspect it, and fit its declared sights, magazines, and muzzle devices. Compare shot impacts with the sight picture. A schema pass proves names and references; it cannot prove the visual alignment or animation feel. To refresh shareable ZIP packs after a successful edit, run `python3 tools/package_glb_packs.py`.

If an installed full export still misbehaves, close the client and preview `python3 tools/revert_full_gun_export.py <gun-id>`. Add `--write-run` to move the edited overlay into recovery, rebuild the converter GLB, and rebake the original icon. Your full `.blend`, scratch export, audit, and previous GLB backups remain under `anchor-work/`.

## Edits that need manual pack authoring

The automatic installer assumes the gun keeps its original named nodes, skin count, material count, and image-slot count. It accepts added geometry and extra clips, edited animations, same-size texture changes, and a complete edited gun JSON. It refuses a missing node or a newly added skin/material/image slot because those can invalidate arm weights, attachment frames, or GemRender texture bindings without an obvious startup error.

For a new skinned arm rig, optic material, or extra texture, author the corresponding glTF skin joints and material `extras.textureSlot`, assign each image an external PNG and `extras.resourceLocation`, update the gun's `skins` and any node references in its JSON, then verify the whole pack with `tools/validate_glb_pack_schema.py` and an in-game render. Keep that work in a separate pack version until its complete contract is checked; do not force it past the audit by replacing the live GLB directly.

For physical handling, add one meshless Empty named `mass_center` to the component when its center of mass differs from the mesh-bounds midpoint. Its exported origin is interpreted in the component's local axes. The deliberate MAPack conversion pipeline bakes this center and a geometry-box diagonal inertia estimate into the definition's `centerOfMass` (metres) and `inertia` (`[Ix, Iy, Iz]`, kg m^2) fields. Hand-authored values in the definition take precedence and are never replaced. `mass_center` is physical authoring data; do not add it to `extras.mineassaultRole` or `SemanticRig`.
