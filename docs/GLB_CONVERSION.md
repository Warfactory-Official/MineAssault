# GLB conversion and editable run packs

The active client and server runs each contain 49 packs and 2,045 GLB models. `tools/convert_packs_glb.py` combines every model's JSON and geometry buffers into one GLB, updates all pack model references, checks buffer bounds and external textures, then removes the old glTF and bin files. PNG skins stay external so one skin can be shared across models. `reports/GLB_conversion.json` records each GLB hash.

The upstream `modular-archive-gltf` checkout is read only here. Use the writable MineAssault converter entry point for a new archive conversion:

```bash
python3 tools/convert_mineassault_glb.py <archive-dir> <work-dir> <out-dir> [upstream options]
```

It invokes the upstream converter, sets readable `[MA]` pack titles, and changes its output to GLB packs. For the existing dev run, use `python3 tools/stage_all_packs.py`; it stages all 49 source packs, reapplies the verified node and title overlays, converts them to GLB, and restores Blender baked gun icons. Check both copies with:

```bash
python3 tools/convert_packs_glb.py run/client/mineassault/packs run/server/mineassault/packs --verify-only
python3 tools/bake_gun_icons.py --verify-only
python3 tools/stage_all_packs.py --verify-only
```

GLBs reduce the model geometry file count from 4,520 glTF and bin files to 2,045 GLBs per run. They do **not** reduce raw disk bytes in this pack set: some generated models share external geometry buffers, and embedding those buffers in each GLB duplicates about 98 MB. The client pack directory is about 1.65 GB with icons, versus 1.52 GB before GLB conversion. For smaller distribution files, `python3 tools/package_glb_packs.py` writes 49 loadable ZIP packs into `generated/glb_pack_archives/`. Those archives total about 1.17 GB; `reports/GLB_pack_archives.json` records their hashes and byte counts. The editable run keeps unpacked directories for fast Blender authoring.

For manual node corrections, run `python3 tools/prepare_blender_gun.py <gun-id>`, open the generated `.blend`, move named Empties, save, then run `python3 tools/export_blender_anchors.py <gun-id> --names <comma-separated-nodes>`. Review its preview and repeat with `--write-run`. The workbench packs source textures, locks mesh editing, and marks unplaced anchors. Only Empty frames move back to the GLB; animation names, mesh buffers, materials and skinning remain intact. The replayable patch lives under `anchor-work/overlays/` and survives `tools/stage_all_packs.py` restaging. For complete mesh, rig, clip, texture, and gun-JSON changes, use [BLENDER_FULL_GUN_EXPORT.md](BLENDER_FULL_GUN_EXPORT.md).

After a manual patch, rerun `python3 tools/package_glb_packs.py` to refresh the compressed release archives. The editable run and its GLB/icon manifests update when the patch is applied; the ZIPs are separate artifacts.

The prior direct Blender export of Nakara Tokarev renamed animation clips, preventing client startup. Its edited glTF, bin and PNG were saved in `anchor-work/recovery/2026-10-01-tokarev/`; the staged Tokarev GLB has the original clip names. If you need to alter **mesh geometry or animation**, keep a separate authored Blender source and explicitly update the pack definition's clips after export. The frame-only workflow handles anchor corrections safely.
