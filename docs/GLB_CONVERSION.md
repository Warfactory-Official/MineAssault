# MAPack conversion

All active MAPacks have one local source under `content/T1` or `content/T2`. `content/client` and `content/testing` are symlink views selected by `content/pack-policy.json`; the Gradle run directories point to those views. Run preparation refreshes links only. It does not convert, export, bake, overlay, or copy pack contents.

There are two deliberate conversion entry points:

```bash
python3 tools/mw_to_mapack.py --archive <MW-archive-dir-or-zip> --work <scratch-dir> [--tier T2]
python3 tools/tacz_to_mapack.py <TACZ-pack-or-jar> [--tacz-jar <TACZ-jar>] [--tier T2]
```

Each writes a unique candidate in `content/incoming/`, converts glTF/BIN models into GLBs, validates the result, and records conversion metadata/reports. The tier argument is a proposal. The commands do not update T1/T2, the pack-policy views, or either run directory. Existing tier sources are protected even if a converter is run repeatedly. Review a candidate and promote selected files manually only after approval.

`tools/mapack_conversion.py` contains shared safety and validation helpers. `tools/convert_packs_glb.py` is an internal candidate helper; write mode refuses paths outside `content/incoming/`. The old restaging pipeline was removed.

The current client/testing TACZ link points to the initial, unapproved conversion candidate for review. Its prior T1 pack remains intact. Remove the TACZ `viewOverrides` entries from `content/pack-policy.json` to switch back to the T1 source.

For anchor or full-model edits, use the Blender guides. Their explicit write commands update one canonical content source and back it up first; they never mirror edits into a second server copy. ZIP packaging remains a deliberate separate command through `tools/package_glb_packs.py`.
