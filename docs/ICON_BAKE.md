# Pack titles and gun inventory icons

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
