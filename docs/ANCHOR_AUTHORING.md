# Authoring gun anchors in Blender

This guide uses the three RPG-7s as the first examples. Their iron sights sit to the side of the launcher tube. The camera must look **through the sight line**; `socket_muzzle` and `socket_breech` stay on the **tube's bore line**. Moving the sight to the centre of the tube would make the model look wrong and would give zeroing the wrong geometry.

## Current RPG-7 test state

`tools/rpg_anchor_overlay.py` stages these changes in both `run/client` and `run/server`:

| Gun id | Converter model | Source forward | What is staged |
| --- | --- | --- | --- |
| `tz_tacz:gun/rpg7` | `tacz/tacz_default_gun/assets/tz_tacz/models/gun/rpg7.gltf` | glTF `-Z` | Verified `sight_rear` / `sight_front`; `sight_aim` moved onto their line; rear tube `socket_breech`; muzzle `-Z` along the tube |
| `mwlevka:levkapack_0.3.0_beta_3/lev.rpg7` | `levka/levkapack_0.3.0_beta_3/assets/mwlevka/models/levkapack_0.3.0_beta_3/guns/lev.rpg7.gltf` | glTF `+X` | Same; the side-mounted sight stays off the bore |
| `mwarchive:s.t.a.l.k.e.r-pack__s.t.a.l.k.e.r._guns/rpg.7u` | `general/s.t.a.l.k.e.r-pack__s.t.a.l.k.e.r._guns/assets/mwarchive/models/s.t.a.l.k.e.r-pack__s.t.a.l.k.e.r._guns/guns_mwbasic/rpg.7u.gltf` | glTF `+X` | Same |

The paths in the table are relative to `../modular-archive-gltf/mineassault`. They are converter output. The overlay changes intermediate run glTF copies before GLB conversion; a converter rerun can replace its own output. `python3 tools/stage_all_packs.py` copies all 49 packs, reapplies the RPG overlay and converts the models to GLB. `python3 tools/stage_all_packs.py --verify-only` checks both active runs.

These RPG models still use the repaired legacy `sight_aim` for first-person ADS. Their full anchor sets are not authored yet. Levka's optional PGO-7 optic needs its own `mount_base`, `sight_eye`, and `sight_lens` frames before it can use full anchor placement.

For example, Levka's audited iron line runs from `(0.366, 1.441, -0.214)` to `(8.045, 1.357, -0.206)` in glTF model units. Its tube bore runs from `(-13.299, -1.177, 0.561)` to `(9.013, -1.138, 0.575)`. Their large vertical and sideways separation is intentional. These are exported glTF coordinates for checking, not values to type directly into Blender's Z-up Transform panel.

## Frame contract

Every anchor is a uniquely named, meshless glTF node. Positions are in the model's own coordinates, including parent transforms. **An anchor's local `-Z` points forward along the line it describes; local `+Y` points up.** The orientation is read, not just the position. The model as a whole may face `+X` or `-Z`; the anchor frame still uses local `-Z` for its forward direction.

| Gun node | Place its origin at | Direction or parenting |
| --- | --- | --- |
| `socket_breech` | Centre of the barrel or tube at its rear opening | Its `-Z` follows the bore toward `socket_muzzle`. For an RPG-7, use the **tube**, not the rocket mesh. |
| `socket_muzzle` | Centre of the tube's front opening | Its `-Z` points from breech to muzzle. The shot and muzzle effects originate here. |
| `sight_rear` | Centre of the rear aperture or notch at the intended aiming height | Its `-Z` points toward `sight_front`; parent it to the rigid sight part. |
| `sight_front` | Front post tip or centre of the front aperture | Must lie ahead of the rear point on the same sight line. |
| `socket_cheek` | Intended eye position at the cheek weld, behind the rear sight | Keep the eye outside the rear housing. The current renderer uses this node's depth along the sight line; fuller eye placement is still being developed. |
| `socket_butt` | Shoulder contact point, or the actual rear contact point on a launcher | Parent to the stock or tube. |
| `grip_r`, `grip_l` | Centres of the right and left hand holds | Parent to the rigid moving part each hand follows. |
| `socket_mag` | Centre of the magazine or belt well | Required for magazine and belt guns; orient along insertion travel. An internal-feed RPG-7 does not need it. |
| `socket_eject` | Spent-case exit | An internal-feed `wflib:rpg7` launcher has no spent case, so the full validator does not require this node. |
| Rail start/end nodes | Physical ends of the rail named by the gun's `rails` entry | Put both on the mounting surface, in notch order. |

For a sight attachment, put `mount_base` on the surface that seats on the gun, `sight_eye` at the exit pupil, and `sight_lens` ahead of it. `sight_eye` local `-Z` must point toward `sight_lens`. For the PGO-7, these are on the offset optic, not on the RPG tube. The model placement seats `mount_base` on the slot; the code uses the eye/lens line for ADS and the bore line for zeroing.

The current Levka PGO-7 export has only `attachmentModel`, `scopeModel`, and `overlaySolidModel`; the latter two do not by themselves identify both ends of the optical channel. Inspect the actual glass and housing in Blender and author all three sight frames there. The automatic RPG overlay intentionally leaves this optional optic's legacy placement unchanged until those frames can be checked in a full-ADS capture.

## Place the nodes in Blender

1. From the MineAssault root, run `python3 tools/prepare_blender_gun.py mwlevka:levkapack_0.3.0_beta_3/lev.rpg7` and open the printed `anchor-work/.../workbench.blend`. This imports the staged GLB, packs its textures into the `.blend`, locks source meshes against accidental edits, makes existing anchors easy to see, and adds orange TODO Empties for missing nodes. The original run model stays untouched.
2. In the Outliner, identify the tube mesh, the rear sight part, and the front sight part. Scrub the idle, aim, fire and reload animations before placing empties. The RPG round or warhead may move beyond the tube; it is not the muzzle.
3. Move the named Empty onto each physical feature with orthographic views and vertex snapping. For a new Empty, give it the exact node name in the table. Set its display size for readability; display size is not model scale. Blender's [Empty guide](https://docs.blender.org/manual/en/4.5/modeling/empties.html) explains these controls. The orange TODO Empties start at the body centre and carry `mineassaultNeedsPlacement=true`; after placing one, set that Boolean custom property to `false`. The export tool refuses an unplaced TODO.
4. Rotate the frame so its exported local `-Z` follows its line and `+Y` is up. Check this after export; Blender's viewport uses Z-up while glTF exports Y-up. Do not copy glTF coordinates into Blender's Transform panel without checking the conversion.
5. Parent each Empty to the rigid part that owns it. Select the Empty, then its parent, and use **Object → Parent → Object (Keep Transform)**. A frame on a skinned mesh will not follow vertex deformation unless it is parented to the appropriate rigid joint. Do not parent an anchor under a node whose rest scale is zero. Blender's [parenting guide](https://docs.blender.org/manual/en/4.5/scene_layout/object/editing/parent.html) covers the hierarchy and Keep Transform behavior.
6. For the RPG, first make two independent lines in the viewport: `socket_breech → socket_muzzle` through the tube and `sight_rear → sight_front` through the side sight. They should be nearly parallel and spatially separate. Put `sight_aim` on the sight line, with the same orientation as `sight_rear`, while the pack remains on the legacy ADS path.

When the imported hierarchy makes parenting ambiguous, give an Empty a Blender custom property named `mineassaultParent` whose string value is the exact original model node name. The frame export reads that property.

## Export without replacing animation data

Save the `.blend`, then export **only the selected Empty frames**. The first command previews their parent names and positions; the second writes the same patch to both run copies after saving a byte-for-byte backup:

```bash
python3 tools/export_blender_anchors.py mwlevka:levkapack_0.3.0_beta_3/lev.rpg7 \
  --names socket_breech,socket_muzzle,sight_rear,sight_front
python3 tools/export_blender_anchors.py mwlevka:levkapack_0.3.0_beta_3/lev.rpg7 \
  --names socket_breech,socket_muzzle,sight_rear,sight_front --write-run
```

The exporter stores a replayable JSON patch under `anchor-work/overlays/`. The merge changes only the named node frames and hierarchy, preserving mesh data, animation clips, and binary buffers in the GLB. It checks bore and sight axes and the 256-slot palette, then updates the GLB and icon manifests. A future `tools/stage_all_packs.py` restage reapplies your saved frame patch before rebuilding the GLB. If you share ZIP releases, rerun `python3 tools/package_glb_packs.py` after accepting a patch.

**Do not use Blender's File → Export over the run GLB.** A direct Tokarev export changed `idle` to `idle.001`, `reload` to `reload.001`, and other clip names; MineAssault refused to launch because the gun definition requested the original names. The edited Tokarev glTF, bin, and PNG are preserved under `anchor-work/recovery/2026-10-01-tokarev/`; the run copy was restored and validated. The new workbench path exports frames only.

For changes to the whole mesh, rig, animation clips, textures, or gun JSON, use [the full-gun Blender workflow](BLENDER_FULL_GUN_EXPORT.md). It exports a scratch GLB and audits it before installation.

## Verify one model, then the pack

Run the structural check on the active run copy:

```bash
python3 tools/verify_baked_assets.py run/client/mineassault/packs \
  --only mwlevka:levkapack_0.3.0_beta_3/lev.rpg7 \
  --out /tmp/lev-rpg7-anchors.json --gate
```

The report names each missing, degenerate, or contradictory frame. The gate will also name legacy `ads.aimNode` and `viewmodel.aim` fields. Remove those **after** the gun's complete frame set is authored, then enable `mineassault.anchors` for the pack. Models with partial frame sets continue using legacy sight placement. For the Levka PGO-7, check its attachment definition separately with `--only mwlevka:levkapack_0.3.0_beta_3/lev.pgo7v`.

Restart the client after staging or merging; packs are scanned on construction. At full ADS, wait for the transition to finish, then take a still screenshot at ordinary and wide FOVs. The rear opening and front post should share the screen centre while the RPG tube remains offset. Fit the PGO-7 and repeat through its exit pupil. Fire one round at a known zero distance and compare the impact to the sight picture. A model-space frame check proves node geometry; the screenshot and shot check prove the in-game camera and zeroing paths.

## Playable hand-grip prototype

The staged `mwshining:official/tcp.ak74` (creative name **SIZ AK74**) is the first feel test for `grip_r` and `grip_l`. `tools/grip_anchor_overlay.py` places them under `gunModel` at the source rig's right and left hand contacts. At idle those contacts agree with the animated hand joints within 0.0003 model units. The renderer now reads grip nodes on skinned-arm guns even while their pack still uses legacy sight data. It solves the shoulder and elbow to the grip each frame *after* the weapon pose, including its existing recoil kick. During reload and inspect the target fades back to the authored hand animation so those actions can let go of the weapon.

Run `python3 tools/stage_all_packs.py`, restart the client, then hold the AK-74 at hip and ADS, fire a single round and a burst, reload, and inspect. Watch whether the support hand remains on the handguard during the kick and leaves it cleanly during the reload. To tune the feel in Blender, run `tools/prepare_blender_gun.py mwshining:official/tcp.ak74`, move only `grip_r` or `grip_l` by a small, visible amount, save the `.blend`, then use `tools/export_blender_anchors.py mwshining:official/tcp.ak74 --names grip_r,grip_l --write-run`. Grip nodes set contact points; the separate recoil pose controls the kick. Extra spring lag or different grip stiffness per hand is not yet implemented.

The filterable workbook `reports/MineAssault_Gun_TODO.xlsx` lists every active gun, direct attachment and magazine compatibility, animation actions, sight evidence, node coverage, and one row per open task. Rebuild it after staging or Blender merges with `python3 tools/export_gun_todo.py`. Its old `fs55-c` sight rows are labelled historical; a current in-client screenshot is needed before a gun can be marked proven aligned.

## Nakara run state

Both Nakara packs are staged in `run/client/mineassault/packs` and `run/server/mineassault/packs`. `tools/nakara_bore_overlay.py` gives each of their 171 guns a `socket_breech` and an oriented `socket_muzzle`. It uses the model's existing `sight_aim` axis and either the eject-port station or a named barrel, bolt, or cylinder face. The muzzle point is unchanged. The 1.7 20 mm scope has `mount_base`, `sight_eye`, and `sight_lens` from its existing aim point and a measured planar window. `na.cybershot` had its muzzle under a zero-scale laser node; the overlay repairs that hierarchy while keeping the authored muzzle point. Its eject point still needs visual placement.

The [Nakara gate report](../reports/Nakara_anchor_gate.json) identifies the remaining nodes per definition. All 171 guns still need `socket_butt`, `socket_cheek`, `grip_r`, and `grip_l`; 153 need `socket_mag`; 43 lack a verified iron pair; eight have no eject socket. Three of four Nakara sights still need all optic frames. These require feature-level authoring in Blender, especially the hand contacts and the models with no captured iron features. Nakara's arm nodes are unskinned legacy arm placements, so the current hand IK cannot use grip empties on this pack. The pack also accepts sights from legacy external packs. `anchors` is still off for Nakara: the new breech and optic frames are inspectable in the run assets, but Nakara ADS still uses the legacy path. Enable the switch after checking the authored geometry and a current in-game sight picture.

Run `python3 tools/stage_all_packs.py --verify-only` to check both staged copies, or regenerate the focused report with `python3 tools/verify_baked_assets.py run/client/mineassault/packs --pack-prefix mwnakara. --out reports/Nakara_anchor_gate.json`. `python3 tools/stage_all_packs.py` reapplies the bore and 20 mm optic overlays after a converter restage. Use the Blender merge workflow above for the remaining frames, then re-run the focused gate and check full ADS and impacts in the client.
