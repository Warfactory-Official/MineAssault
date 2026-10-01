# Multi-sight scopes in Blender: TACZ Vudu example

One attachment can now supply several selectable sight channels. A meshless glTF node defines each channel's eye position and orientation; its `extras.mineassaultSight` custom property describes the lens and reticle behavior. The first channel is the primary optic. The others appear after it when you cycle sights with **K** while ADS. A canted eye frame rotates the held weapon until that sight is upright. The picture and reticle are drawn through the active channel's own lens.

## What was wrong with the TACZ Vudu

The converted `scope_vudu` definition selected `socket_scope_view` and `ocular_sight` for its only PiP channel. Those are the small, angled side sight. The large scope is `socket_scope_view_2` and `ocular_scope_2`. All 20 TACZ guns that accept this attachment also carried a 45° legacy `aimRotate` aimed at the side channel.

The staged Vudu now has two channels in the same GLB:

| Channel | Eye node | Lens mesh | View | Weapon roll |
| --- | --- | --- | --- | --- |
| `main` | `socket_scope_view_2` | `ocular_scope_2` | PiP, 6.5× / 1.35× | Upright |
| `side` | `socket_scope_view` | `ocular_sight` | 1× PiP with a red dot | About 45° to make the side sight upright |

The side eye node already carries a -45° Z rotation in the source model. MineAssault reads its complete frame from the GLB, so you do not have to type 45° into every gun's placement. While this scope is fitted, node-authored sight alignment ignores the old per-gun `aimOffset` and `aimRotate` values. Both channels draw a picture over their opaque lens meshes. The side channel uses the included red dot texture as its reticle.

## Work on the supplied Vudu

1. Close the test client before writing staged assets. From the MineAssault root run:

   ```bash
   python3 tools/prepare_vudu_sights.py
   ```

   Open the printed `anchor-work/tz_tacz/attachment/scope_vudu/workbench.blend`. The workbench packs the texture, locks meshes against accidental selection, and shows the sight Empties. It never replaces the active GLB.

2. In the Outliner find `socket_scope_view_2` and `socket_scope_view`. Select one and use **N → Item** to inspect its location and rotation. Enable **Viewport Overlays → Extras**. The Empty's local **-Z** points down its sight line, and **+Y** is its upright direction. For the side channel, rotate the Empty around its own forward axis until the side sight is upright when viewed through it. Place the Empty at the intended exit pupil, behind the lens. Keep the large scope Empty on the large optical axis.

3. Scrub any model animation if present and check that each Empty follows the rigid sight body. Preserve both exact names. Do not move `ocular_scope_2` or `ocular_sight` unless you are deliberately editing lens geometry through the full attachment workflow.

4. Save the `.blend`, then preview the sight patch:

   ```bash
   python3 tools/export_vudu_sights.py
   ```

   The command reports the two exported positions and parents. The patch also carries each Empty's `mineassaultSight` property, so you can edit zoom, lens name, or reticle settings in Blender. It does not export Blender's meshes, textures, node indices, or animation clips into the run asset.

5. When those points look right, stage the frames in both runs and check all packs:

   ```bash
   python3 tools/export_vudu_sights.py --write-run
   python3 tools/stage_all_packs.py --verify-only
   ```

   The saved `anchor-work/vudu_sight_frames.json` patch is replayed by a later `tools/stage_all_packs.py` restage. If you distribute the packs, run `python3 tools/package_glb_packs.py` after staging.

6. In the client, fit TACZ Vudu on a TACZ gun. Hold ADS: the large scope should be selected first, with a PiP picture inside `ocular_scope_2`. Press **K**: the weapon should roll to put the small side sight upright, with a 1× picture and red dot inside `ocular_sight`. Press **K** again to return to the large scope. At the main channel, use the mouse wheel or **O** to change 6.5× / 1.35×. Shoot at a known range and inspect the zero separately from visual alignment.

## Author another multi-sight attachment

1. Create one meshless Empty per eye channel in Blender. Put each at the exit pupil. Local **-Z** is forward through that channel; local **+Y** is the top of its reticle. The gun will rotate so the selected frame is upright. Each node name must be unique.
2. Give each Empty a Blender custom property named `mineassaultSight`. In Blender's **Python Console**, set the properties as dictionaries (the standard text-property editor would export a string instead of an object):

   ```python
   bpy.data.objects['socket_scope_view_2']['mineassaultSight'] = {'id': 'main', 'role': 'primary', 'zoom': [6.5, 1.35], 'pip': True, 'lensNode': 'ocular_scope_2'}
   bpy.data.objects['socket_scope_view']['mineassaultSight'] = {'id': 'side', 'role': 'alternate', 'zoom': [1.0], 'pip': True, 'lensNode': 'ocular_sight', 'reticle': 'tz_tacz:textures/reticle/sight_deltapoint_pistol.png'}
   ```

   Enable **Include → Custom Properties** in Blender's glTF exporter so they become node `extras`. The first value should export as:

   ```json
   {"id":"main","role":"primary","zoom":[6.5,1.35],"pip":true,"lensNode":"ocular_scope_2"}
   ```

   The second eye uses `role: "alternate"`; for example:

   ```json
   {"id":"side","role":"alternate","zoom":[1.0],"pip":true,"lensNode":"ocular_sight","reticle":"tz_tacz:textures/reticle/sight_deltapoint_pistol.png"}
   ```

   For a non-PiP collimated reticle, optionally add `"reticle":"yourpack:textures/reticle/side.png"` and `"reticleSize":8` (image width in MOA). For a PiP reticle, `reticle` fills the picture; without one the built-in duplex is used. `"misalignment":[0.1,-0.05]` can model a persistent 0.1° right and 0.05° down zero error (each axis limited to ±0.25°). Recoil adds a temporary sight shift in the same frame. The `lensNode` names an existing lens mesh node. The model needs one primary and one to fifteen alternate channels.

3. Set `mineassault.anchors: true` in the owning pack's `pack.mcmeta`. This includes model bytes in the client/server pack hash because sight frames affect aiming and zeroing. Define the attachment's ordinary `sight` and `model` fields; the GLB node metadata replaces the primary `aimNode`, lens, zoom, and PiP setting at load time and adds the alternate channels. Do not put different copies of the same GLB on client and server.
4. For this Vudu, use the supplied overlay and exporter above. For a new attachment, extend the converter or add a staging overlay that retains the model's node extras and frame edits. Run the pack schema validator, Java tests, and an in-client ADS and impact check.

## Limits and checks

- TACZ enables `anchors` for its node-authored Vudu channels. Its guns still use legacy geometry until their full frame sets are authored. The Vudu's **visual** eye and cant come from its glTF nodes; its server zero still starts from the legacy gun rail height and adds the model's side-eye offset. Confirm impacts in game before marking a gun proven aligned.
- Both channels share one attachment item and one stored zero index. Cycling selects a channel; it does not add a second physical attachment. The sight list remains deterministic on client and server.
- The side lens mesh is opaque in the source model. PiP supplies its picture, and the red dot PNG supplies its reticle. Confirm the picture and dot in game; a model name alone does not prove that the window is clear.
- A full **File → Export** over the staged GLB can rename or alter nodes, textures, and animations. Use the sight patch exporter for Empty frames and their hints. For mesh/UV edits, make a scratch full export and audit it before replacing a pack model.
