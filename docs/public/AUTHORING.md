# Authoring

Pack schema: [PACK_FORMAT](PACK_FORMAT.md). Rig contract: [ANIMATION_RIG_STANDARD](ANIMATION_RIG_STANDARD.md).

## Check

| command | checks |
|---|---|
| `python3 tools/ma.py check <model / pose set / pack>...` | GemRender (image `extras.resourceLocation` + PNG, UV 0, cutoff), semantic rig, every definition naming the model (nodes, clips, skin sizes); pose set required clips; exit 1 on error; ~2 s for all client packs |
| `... --game` | + real Java loader (`PackCheckTest`) over each pack + its `requires` (hand constraints, pose clip contents, sounds, links); ~15 s; release gate |

- Plain glTF export (`uri` only) => untextured in game.
- Clip window past clip end => warning (last frame held).
- `MA_GAME_CHECK=1 python3 -m pytest tools/test_assetcheck.py`: each validator rule vs the loader.
- `butt` = the only shoulder-contact node (rear end of the buttstock, on the stock's centre line): first-person pocket and third-person seat (the stock end is steered onto the shoulder pocket). Stockless guns omit it (pistol pocket, `pistol_default` set). Check: `malib/butt.py` probe (buttplate = rear profile run round the rearmost point, butt = plate centre) => warning on a stocked gun (>= 0.12 m behind `grip_right`) without `butt` or with one off the plate; launchers skipped. Fix `ma.py butt --write` (adds missing) / `--move` (also re-places), Blender Place butt. Notes per gun: third person set (`PoseSets.of`), barrel item model (`<stem>_barrel.glb`).
- Gun with `sight_rear` + `sight_front`: iron sight picture (`malib/irons.py`, reference pose, def `hide` applied; `ads.ladder`: `sight_rear` subtree slid along its parent +Y, `sight_leaf` subtree turned about its X, onto the bore-parallel line through `sight_front`) = Blender Check sight line; `sight_front` extras `frontSight: ring` => front ring centre on the line instead of the post top (Strela-2M); `sight_rear` extras `rearSight: notch` => notch even inside a closed leaf frame (profile under the frame's lower edge over the line; M60 slider); ~0.4 s / gun. Error in packs linked from `content/client`, warning elsewhere (converted test content; bead / optic-only guns misread).
- Gun with `animationFamily`: `grip_right` / `grip_left` roll about +Y = bound motion contacts' (> 1 deg => forearm corkscrew at rest, past `pose.arms.twist` => whole-arm roll); fix `ma.py grip-roll` (+Y, origin kept). Error / warning as above.

## Blender add-on (`tools/blender/mineassault_tools.py`)

Install: `python3 tools/ma.py blender-addon` -> `build/mineassault_tools.zip` (extension: `tools/blender/blender_manifest.toml`;
`ADDON_LIB` modules -> bundled wheel); Edit > Preferences > Get Extensions > Install from Disk. Blender 4.2+ (tested 5.2).
Legacy add-on install (bare `.py`, pre-extension zip) FORBIDDEN: `No module named 'glb_format'`.

| task | where |
|---|---|
| all in one | 3D view > Sidebar (N) > MineAssault: import, active object's role + material, frames, reference, sight picture, check, export |
| open | File > Import > MineAssault pack model (replaces the scene). Pick `<pack>/assets/<ns>/models/**.glb`/`.gltf`, or a symlink to one (`../defaultAssets/`: resolved, Export writes the pack file); Export writes back there |
| role, interface | Object tab > MineAssault (hint per role) |
| new frame | Scene tab > Add frame: empty at the 3D cursor under the active object; forward = local +Y, up = local +Z |
| butt | Scene tab > Place butt: `butt` onto the stock's plate centre (visible meshes, current pose; new one under `root`); launchers / stockless refused |
| texture | Material tab > Set up texture: Image Texture -> Base Color, pixel-sharp; Transparency Solid / Cut-out / See-through |
| clips | Scene tab lists each definition's segments, red = clip missing |
| player size | Scene tab > Add player reference: player beside the model + fists on `grip_right` / `grip_left`, in the model's units (definition `display.thirdPerson.scale`); never exported |
| sight picture | Sidebar / Scene tab > Sight picture (toggle): 3D view through the full-ADS eye (iron: `sight_rear` -> `sight_front` line at `cheek` depth, never a `cheek_end` notch; optic: `sight_eye`), vertical FOV / definition zoom, centre cross = line of sight; current pose; follows frame edits. Not applied: `ads.ladder` turn, cant. Camera = reference, never exported |
| sight line check | Sight box > Check sight line (iron): `tools/malib/irons.py` on the current pose (`ads.ladder`: level slide as `ma.py check`). Picture from the eye (game near cut: centre-ray hits < 50 mm). Rear sight = nearest layer around the line: aperture centre / notch centre (shoulder height reported only); post = front sight rising into the open region round the line, prominent peak nearest it. Errors: line hits the rear sight, rear centre > 1 mrad, post top / centre > 0.5 mrad off. Also pitch / yaw vs bore. Draws `sight_line` + `bore_line` (500 m: far end = bore point in the sight picture); reference, follow edits |
| align irons | Sight box > Align irons (Rear / Front: that frame only): line moved through rear centre + post top, each frame kept at its own depth (TACZ `sight_rear` at the post, Sketchfab at the aperture: both kept); blocked line => openings (enclosed holes, then nearest free point; each nearest first), rear centred on it, first showing a post; ladder: `sight_rear` stays on its slide. Export refuses on iron errors (client packs; else warns) |
| motion preview | Sidebar / Scene tab > Motion preview: action of the gun's `animationFamily` + ADS -> `ma.py motion-preview` (game binding, `WeaponPose`, `ArmViewPose`; MineAssault checkout above the pack; ~30 s) -> linked copies + `player_arms.glb` keyed in view space (m) per scene frame (traced at >= 120 Hz: twist unwrap needs < 180 deg hand roll per sample), camera `preview_eye` at the eye (game FOV at the ADS value; also a 3D view's local camera); model hidden. Arm check under the buttons (`motion-audit` rules, scene frames): elbow flips, elbow across the chest, hand speed past the source, corkscrew, whole-arm roll. Clear preview / Export removes it. Not applied: sight tilt, sway, recoil, pull, inertia |
| live arms | Sidebar / Scene tab > Live arms > Show arms: `player_arms.glb` on `grip_right` / `grip_left` in the model's units, game's settled hold (`tools/malib/armsolve.py`, parity-gated against `MotionTraceTest`) at the ADS slider; re-solves as `grip_*` / `cheek` / `butt` / `elbow_*` move, unsaved. Lines: elbow source (hint / hand axis), twist, swing, whole-arm roll, straight arm. Hands = grip frames (idle motion not applied). Not applied: sight tilt, sway, recoil, pull, inertia. Reference, never exported |
| check | Scene tab > Check (scene) / Game check (`ma.py check --game` through Blender's Python; needs the MineAssault checkout above the pack; Flatpak: host JDK via `/run/host`, ~20 s) |
| export | Scene tab > Export to pack: check, write, `ma.py check` on the written file |

- Texture in a pack => referenced in place; elsewhere => copied to `textures/<model dir>/`. Same pixel size as the definition's `skins` (checked).
- Unedited clip (incl. channel-less) => copied from the original file bit-exact. Edited clip => Blender's keys: keys under 0.01 frame apart merge (an instant change ramps; warned).
- Node, clip, image order kept; every node / material / root / scene extra kept; orphan meshless nodes (hidden by the importer) kept from the replaced file.
- Import (replace) purges zero-user datablocks: leftovers would export as `<name>.001`.
- Previous file => `<packs dir>/.mineassault_backups/<pack>/...<UTC>`.
- `content/incoming/` candidates (= client views) are converter output: in-place edits lost on reconversion. `content/packs/` (tracked) likewise regenerated by its generator: port Blender fixes to the spec (`frames`), git diff shows clobbers. Converted guns: full-gun workflow below (overlay replayed by `tools/apply_full_gun_overlays.py`).
- Test: `blender -b --factory-startup --python "$PWD/tools/blender/test_mineassault_tools.py" -- --sweep [pack prefix]` (Flatpak: absolute path). Scratch copies under `build/bltest/`; clip oracle there: `-PcheckClips="$PWD/build/bltest/old|$PWD/build/bltest/new"`.

## Blockbench plugin (`tools/blockbench/mineassault.js`)

Install: Blockbench 5.1 desktop > File > Plugins > Load Plugin from File. Menu + side panel MineAssault.

| task | where |
|---|---|
| open | MineAssault > Import pack model: `<pack>/assets/<ns>/models/**.glb` / `.gltf`; Export to pack writes back there |
| role, interface | select group / mesh / locator > MineAssault panel (hint per role). Frames = locators (Add role frame); `sight_lens` + moving parts = meshes |
| player size | MineAssault > Add player reference: model units from the definition, fists on `grip_right` / `grip_left`; never exported |
| check | Validate model (in plugin: roles = `RigRole`, required roles = `verify_baked_assets`, stocked gun without `butt` warned) / Check exported file (`ma.py check`: butt probe) / Game check (`--game`); run in the background |

- Frame: 1 model unit = 16 px (lossless); forward -Z (north), up +Y, right +X.
- Untouched meshes, clip channels, transforms, skins, extras => written byte for byte; edited => through Blockbench.
- Exact 180 deg key step (minigun `firing.loop` spin): direction kept only while the channel is unedited.
- Groups have no scale: uniform node scale pushed into children while editing, restored on export; uneven / zero scale stays on the node, shown unscaled.
- Node with mesh + children, or animated => group + `<name>_mesh`; folded back on export.
- Skinned mesh: kept verbatim; editing it => export refused (use Blender).
- Animations: one per glTF clip, same names.
- Flatpak: checks run host Python via `flatpak-spawn` => once `flatpak override --user --talk-name=org.freedesktop.Flatpak net.blockbench.Blockbench`; pack outside Documents / Desktop / Downloads => `--filesystem=<pack>`.
- Test: `node tools/blockbench/test_mineassault.mjs`. Live: `live_roundtrip.mjs <port> --list <paths>` on a pack copy, then `compare_roundtrip.mjs <original packs> <copy>`, `ma.py check`, `PackCheckTest`, `ClipSplitCheckTest`.

## In game

`mc-harness/scenarios/ma_pack_rt.mjs <packs dir> <tag>` on the original and the edited packs, then
`ma_pack_rt_diff.py`: same player, per gun idle / inspect / ADS screenshots + load errors.

## Player reference

`python3 tools/ma.py player-reference` -> `tools/reference/player_reference.glb` / `.obj` / `.json`: metres, +Y up, faces
-Z; vanilla player at 15/16 (1.875 m, hitbox 0.6 x 1.8, eyes 1.62); fist = first-person arm end (origin = fist end, +Y
forearm -> fist). Model units: metres / (0.09375 x `display.thirdPerson.scale`).

## Full gun in Blender

### 1. Make an isolated full-edit workbench

Close the test client before installing any model. From the MineAssault root, run:

```bash
python3 tools/prepare_blender_gun.py mwnakara:nakara_1.7/nakara.tokarev --full
```

This creates `anchor-work/mwnakara/nakara_1.7/nakara.tokarev/full-workbench.blend`; an existing workbench is never overwritten. Open the `.blend` in Blender. It contains the staged GLB, packed textures, and an editable `SOURCE` collection. The separate anchor-only workbench uses locked source meshes and is intended for Empty corrections.

Save your edited `.blend` under a new name before major rig or animation changes. Keep the exported GLB out of `run/`; the tools below use `anchor-work/` for scratch files and save the previous run bytes before installation.

### 2. Edit while preserving the pack contract

- **Mesh and UVs:** edit geometry in Edit Mode where possible. Keep the original object names and pivots used by animation and attachments. Preserve UV maps and the default skin's image dimensions. A new material or image slot needs a deliberate pack-resource mapping; the automatic preflight will stop if the counts change.
- **Rig and nodes:** keep every original named node, including `gunModel`, `ammoModel`, `sight_aim`, `socket_muzzle`, `socket_eject`, sight and rail nodes, and any nodes named in the gun JSON. Keep skin weights and joints if the gun has an armature. The preflight rejects missing/duplicate names and more than 256 palette slots. Blender is Z-up; exported glTF/GLB is Y-up.
- **Animation:** inspect `idle`, draw, fire, reload, inspect, and aim in the Action Editor/NLA Editor. Keep each required clip available to the glTF exporter as an active or stashed Action/NLA track. Rename duplicate `.001` Actions or tracks deliberately; the preflight can repair only a unique, unambiguous suffix. Check the last keyframe against the `end` value of each segment in the gun JSON. One Tokarev fire clip lost one 60 Hz frame on export.
- **Gun specification:** the JSON under `content/client/<pack-id>/mineassault/<ns>/guns/<path>.json` defines clip assignments, feed, compatible magazines, slots, sounds, recoil, and ADS behavior. Edit a **copy** in `anchor-work/`, and pass it with `--definition` below. Keep its `model` reference pointing at the linked MAPack GLB. The installer validates the complete pack schema before accepting it.

### 3. Save, export to scratch, and review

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

### 4. Install a passing candidate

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

### Edits that need manual pack authoring

The automatic installer assumes the gun keeps its original named nodes, skin count, material count, and image-slot count. It accepts added geometry and extra clips, edited animations, same-size texture changes, and a complete edited gun JSON. It refuses a missing node or a newly added skin/material/image slot because those can invalidate arm weights, attachment frames, or GemRender texture bindings without an obvious startup error.

For a new skinned arm rig, optic material, or extra texture, author the corresponding glTF skin joints and material `extras.textureSlot`, assign each image an external PNG and `extras.resourceLocation`, update the gun's `skins` and any node references in its JSON, then verify the whole pack with `tools/validate_glb_pack_schema.py` and an in-game render. Keep that work in a separate pack version until its complete contract is checked; do not force it past the audit by replacing the live GLB directly.

For physical handling, add one meshless Empty named `mass_center` to the component when its center of mass differs from the mesh-bounds midpoint. Its exported origin is interpreted in the component's local axes. The deliberate MAPack conversion pipeline bakes this center and a geometry-box diagonal inertia estimate into the definition's `centerOfMass` (metres) and `inertia` (`[Ix, Iy, Iz]`, kg m^2) fields. Hand-authored values in the definition take precedence and are never replaced. `mass_center` is physical authoring data; do not add it to `extras.mineassaultRole` or `SemanticRig`.

## Multi-sight attachments

One attachment can supply several selectable sight channels. Canonical models use `sight_eye` and `sight_lens` semantic roles paired by `mineassaultInterface`; channel behavior lives in the attachment's `sight.channels` definition. The first definition channel is primary. The others appear after it when you cycle sights with **K** while ADS. A canted eye frame rotates the held weapon until that sight is upright. The picture and reticle use the selected channel's lens. Worked example: [internal/CONTENT](../internal/CONTENT.md) TACZ Vudu.

### Author a canonical multi-sight attachment

1. Create one meshless Empty per eye channel in Blender. Put each at the exit pupil. Local **-Z** is forward through that channel; local **+Y** is the top of its reticle. The gun will rotate so the selected frame is upright. Each node name must be unique.
2. Set `mineassaultRole` and `mineassaultInterface` on each eye Empty. Give the existing lens surface mesh the matching interface ID and the `sight_lens` role. These are separate nodes; the lens role identifies the surface mesh used by the renderer.

   ```python
   bpy.data.objects['socket_scope_view_2']['mineassaultRole'] = 'sight_eye'
   bpy.data.objects['socket_scope_view_2']['mineassaultInterface'] = 'main'
   bpy.data.objects['ocular_scope_2']['mineassaultRole'] = 'sight_lens'
   bpy.data.objects['ocular_scope_2']['mineassaultInterface'] = 'main'
   bpy.data.objects['socket_scope_view']['mineassaultRole'] = 'sight_eye'
   bpy.data.objects['socket_scope_view']['mineassaultInterface'] = 'side'
   bpy.data.objects['ocular_sight']['mineassaultRole'] = 'sight_lens'
   bpy.data.objects['ocular_sight']['mineassaultInterface'] = 'side'
   ```

   Enable **Include → Custom Properties** in Blender's glTF exporter so they become node `extras`. The exported eye node has `{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}` and its paired lens mesh has `{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}`.

3. Keep channel settings in the attachment definition:

   ```json
   "sight": {
     "zoom": [6.5, 1.35],
     "pip": true,
     "channels": [
       {"id": "main", "zoom": [6.5, 1.35], "pip": true},
       {"id": "side", "zoom": [1.0], "pip": false, "reticleSize": 52.76,
        "reticle": "tz_tacz:textures/reticle/sight_deltapoint_pistol.png"}
     ]
   }
   ```

   For a non-PiP collimated reticle, add `reticle` and `reticleSize` (image width in MOA). For a PiP reticle, `reticle` fills the picture; without one the built-in duplex is used. `misalignment: [0.1, -0.05]` can model persistent angular error (each axis limited to ±0.25°). Recoil adds temporary sight flex. The model needs one matching eye/lens interface per channel.
4. Extend the converter or add a staging overlay that retains the model's node extras and frame edits. Run the pack schema validator, Java tests, and an in-client ADS and impact check.

### Limits and checks

- Eye, cant and server zero come from the channel's `sight_eye` through the mount chain. Every pack glTF is in the handshake hash: same GLB on client and server. Confirm impacts in game before marking a gun proven aligned.
- Both channels share one attachment item and one stored zero index. Cycling selects a channel; it does not add a second physical attachment. The sight list remains deterministic on client and server.
- A full **File → Export** over the staged GLB can rename or alter nodes, textures, and animations. Use the sight patch exporter for Empty frames and their hints. For mesh/UV edits, make a scratch full export and audit it before replacing a pack model.

## Inventory icons

Gun inventory icons are stored in the canonical pack source under `content/T1` or `content/T2`. The client/testing directories link to those files; there is no second server copy and pack conversion does not run during client startup.

Modelled guns use a 256×256 transparent icon in GUI contexts: creative inventory, normal inventory, and hotbar. Held, dropped, and framed renders remain 3D. A gun without a baked image falls back to the existing live 3D GUI preview. The offline composition follows the staged-model approach of the Limitless Vehicle fork's `tools/model_icon.py`: a three-quarter orthographic view, the glTF's own textures, soft lighting, and an exposure lift for dark guns. MineAssault runs Blender's headless Cycles renderer for the bake.

From the MineAssault root:

```bash
python3 tools/bake_gun_icons.py --only mwwarzone:warzone0.1/wz.akm
python3 tools/bake_gun_icons.py --resume --workers 3
python3 tools/bake_gun_icons.py --verify-only
```

Set `MA_BLENDER=/path/to/blender` if Blender is installed elsewhere. The bake reads the canonical T1/T2 models, writes recoverable PNGs under `generated/gun_icons/`, and stages the result into each source pack. `reports/Gun_icon_bake.json` records model, texture, and PNG hashes. A mesh or texture change makes verification fail until the icon is rebaked. `--stage-only` restores verified icons into canonical pack sources; it never copies packs into run directories.

`gradle runClient` and `gradle runServer` refresh symbolic links only. To make a converted candidate visible, review it first and add it to `content/pack-policy.json`; conversion never activates a candidate automatically.

## Viewmodel trace

The client trace records the exact gun definition and pack fingerprints used by the renderer, along with hip/ADS/sprint
state, action and animation layers, selected sight and attachments, authored viewmodel transforms, grip-marker selection,
ADS placement, final render matrices and model axes, and support-hand/arm/handguard/magwell node positions. It reports
whether the model has a skinned arm chain for runtime IK. It samples at 4 Hz while a MineAssault gun is rendered and also
captures meaningful state changes. Files use JSON Lines so partial traces remain readable after an abnormal exit.

1. Launch the current MineAssault client build.
2. Run `/ma trace start` in game. The command prints the trace file path.
3. Reproduce the issue, plus a known-good gun as control. `/ma trace mark <label>` (e.g. `/ma trace mark AKM hip`)
   marks state changes.
4. Exit Minecraft normally. The trace closes on game shutdown. `/ma trace stop` also closes it immediately;
   `/ma trace status` prints its current path and sampled-frame count.

The default output directory for the development client is `run/client/mineassault/diagnostics/`. Each session creates
a new `viewmodel-<UTC timestamp>.jsonl` file and never replaces an earlier trace.
