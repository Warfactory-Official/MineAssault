# Pack titles and gun inventory icons

The active dev run contains 49 converted packs. Their `pack.mcmeta` descriptions use `[MA] <Name> <Version if applicable>`. The same title appears on the creative tab, in the resource-pack list, and under pack items and cartridges in their tooltips. `tools/pack_name_overlay.py` updates both client and server copies without changing pack ids. `tools/stage_all_packs.py` reapplies those titles after a converter sync.

Modelled guns use a 256×256 transparent icon in GUI contexts: creative inventory, normal inventory, and hotbar. Their held, dropped, and framed renders remain 3D. A gun without a baked image falls back to the existing live 3D GUI preview. The offline composition follows the staged-model approach of the Limitless Vehicle fork's `tools/model_icon.py`: a three-quarter orthographic view, the glTF's own textures, soft lighting, and an exposure lift for dark guns. MineAssault runs Blender's headless Cycles renderer for the bake.

From the MineAssault root:

```bash
python3 tools/bake_gun_icons.py --only mwwarzone:warzone0.1/wz.akm
python3 tools/bake_gun_icons.py --resume --workers 3
python3 tools/bake_gun_icons.py --verify-only
python3 tools/stage_all_packs.py --verify-only
```

Set `MA_BLENDER=/path/to/blender` if the installed binary is elsewhere. The bake reads the staged client models, now GLBs. It writes recoverable PNGs under `generated/gun_icons/` and copies them into each client pack at `assets/<ns>/textures/gun_icons/<gun-path>.png`. `reports/Gun_icon_bake.json` records the model, texture, and PNG hashes. A mesh or texture change makes verification fail until the icons are rebaked. `python3 tools/bake_gun_icons.py --stage-only` restores verified icons to the run after a pack sync without starting Blender. The lossless glTF-to-GLB conversion can update the input hashes with `--reindex` because the rendered geometry stays identical.

`gradle runClient`, `gradle runServer`, and their preparation tasks use `tools/stage_all_packs.py`, so the old 11-pack Warzone sync no longer replaces the 49-pack run. The stager preserves verified RPG, Nakara, AK grip, title, and icon overlays. Restart the client after staging: creative tabs and item models are registered when it starts.
