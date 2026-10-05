# Multi-sight scopes in Blender: TACZ Vudu example

One attachment can supply several selectable sight channels. Canonical models use `sight_eye` and `sight_lens` semantic roles paired by `mineassaultInterface`; channel behavior lives in the attachment's `sight.channels` definition. The first definition channel is primary. The others appear after it when you cycle sights with **K** while ADS. A canted eye frame rotates the held weapon until that sight is upright. The picture and reticle use the selected channel's lens.

## What was wrong with the TACZ Vudu

The converted `scope_vudu` definition selected `socket_scope_view` and `ocular_sight` for its only PiP channel. Those are the small, angled side sight. The large scope is `socket_scope_view_2` and `ocular_scope_2`. All 20 TACZ guns that accept this attachment also carried a 45° legacy `aimRotate` aimed at the side channel.

The staged Vudu has semantic root and mount frames plus two paired optic interfaces in one GLB:

| Channel | Eye node | Lens mesh | View | Weapon roll |
| --- | --- | --- | --- | --- |
| `main` | `socket_scope_view_2` | `ocular_scope_2` | PiP, 6.5× / 1.35× | Upright |
| `side` | `socket_scope_view` | `ocular_sight` | 1× collimated red dot (non-PiP), lens never drawn | About 45° to make the side sight upright |

The side eye node already carries a -45° Z rotation in the source model. MineAssault reads its complete frame from the GLB, so you do not have to type 45° into every gun's placement. The meshless mount frame is at the bottom-center of the Vudu base's rail-contact plane (source coordinates `[0, -0.015625, -0.140625]` under `bb_main`). While this scope is fitted, semantic sight alignment ignores the old per-gun `aimOffset` and `aimRotate` values. Main: PiP picture over its lens. Side: opaque source lens never drawn (non-PiP lens = reticle window) => open window + collimated Deltapoint dot (`reticleSize` 52.76 MOA). `hostUnits` (all TACZ attachments): drawn at the gun's model unit; display scale 10 drew it 3.09x on the SPR-15, main lens behind the eye => no picture.

## Other TACZ multi-view optics (converter)

- TACZ display `views[i]` = view socket of `zoom[i]` (`scope_view` = 1, `scope_view_v`). 2+ distinct views => one channel per view, interface `view<v>`: eye `scope_view[_v]`, lens `ocular_scope[_v]` (PiP) | `ocular_sight[_v]` (collimated, generic red dot); identity `mineassault_root` / `mineassault_mount` at the model origin (seat unchanged). Same view repeated (ELCAN, LPVO, Scout) = one variable-zoom optic.
- Converted: HAMR (`view2` 3.25x PiP, `view1` 1.25x top dot), MK5HD (`view2` 5x / 25x, `view1` dot), Vudu (overlay renames `main` / `side`, reviewed frames replace the identity root / mount).
- Vudu frame patch base = converter source sha; rebased 2026-10-05 after a verified extras-only change (geometry, accessors, unpatched node transforms identical).

## Work on the supplied Vudu

1. Close the test client before writing staged assets. From the MineAssault root run:

   ```bash
   python3 tools/ma.py vudu-prepare
   ```

   Open the printed `anchor-work/tz_tacz/attachment/scope_vudu/workbench.blend`. The workbench packs the texture, locks meshes against accidental selection, and shows the sight Empties. It never replaces the active GLB.

2. In the Outliner find `socket_scope_view_2` and `socket_scope_view`. Select one and use **N → Item** to inspect its location and rotation. Enable **Viewport Overlays → Extras**. The Empty's local **-Z** points down its sight line, and **+Y** is its upright direction. For the side channel, rotate the Empty around its own forward axis until the side sight is upright when viewed through it. Place the Empty at the intended exit pupil, behind the lens. Keep the large scope Empty on the large optical axis.

3. Scrub any model animation if present and check that each Empty follows the rigid sight body. Preserve both exact names. Do not move `ocular_scope_2` or `ocular_sight` unless you are deliberately editing lens geometry through the full attachment workflow.

4. Save the `.blend`, then preview the sight patch:

   ```bash
   python3 tools/ma.py vudu-export
   ```

   The command reports the two exported sight-frame positions and parents. The stored patch also includes the authored meshless mount frame. It does not export Blender's meshes, textures, node indices, or animation clips into the run asset.

5. After reviewing the frames, replay the semantic overlay into the linked client view and validate the pack set:

   ```bash
   python3 tools/ma.py vudu-export --write-run
   python3 tools/ma.py vudu-overlay --verify-only
   python3 tools/validate_glb_pack_schema.py content/client
   ```

   The saved `anchor-work/vudu_sight_frames.json` remains a manual authoring record; client startup does not replay it. Any export changes the single content source reached through `content/client`. If you distribute ZIP packs, run `python3 tools/package_glb_packs.py` after approving the edit.

6. In the client, fit TACZ Vudu on a TACZ gun. Hold ADS: the large scope should be selected first, with a PiP picture inside `ocular_scope_2`. Press **K**: the weapon should roll to put the small side sight upright: open window, red dot. Press **K** again to return to the large scope. At the main channel, use the mouse wheel or **O** to change 6.5× / 1.35×. Shoot at a known range and inspect the zero separately from visual alignment.

## Author a canonical multi-sight attachment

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
4. For this Vudu, use the supplied overlay and exporter above. For a new attachment, extend the converter or add a staging overlay that retains the model's node extras and frame edits. Run the pack schema validator, Java tests, and an in-client ADS and impact check.

## Limits and checks

- Eye, cant and server zero come from the channel's `sight_eye` through the mount chain. Every pack glTF is in the handshake hash: same GLB on client and server. Confirm impacts in game before marking a gun proven aligned.
- Both channels share one attachment item and one stored zero index. Cycling selects a channel; it does not add a second physical attachment. The sight list remains deterministic on client and server.
- A full **File → Export** over the staged GLB can rename or alter nodes, textures, and animations. Use the sight patch exporter for Empty frames and their hints. For mesh/UV edits, make a scratch full export and audit it before replacing a pack model.
