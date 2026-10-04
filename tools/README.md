# Pack conversion tools

The only supported pack-conversion entry points are:

- `mw_to_mapack.py`: Modular Warfare archive → MAPack candidate.
- `tacz_to_mapack.py`: TACZ pack/jar → MAPack candidate.

Both use `mapack_conversion.py` for isolation, provenance, GLB baking, and schema validation. `convert_packs_glb.py` is an internal helper and refuses write mode outside `content/incoming/`. Conversion output is never copied or promoted into `content/T1` or `content/T2` by a script.

Other Python tools are validators, asset authoring/review utilities, or packaging helpers. Gradle does not invoke any conversion or overlay script; `linkContentViews` only refreshes symlinks from the manually maintained `content/pack-policy.json`.

`extract_motion_asset.py` is a deliberate offline authoring tool: it crops a named time range from a source GLB animation,
derives weapon-relative hand paths, converts every channel from explicitly supplied source forward/up axes into
MineAssault's canonical `+X` right, `+Y` up, `-Z` forward frame, writes metric `weapon` / `hand_left` / `hand_right`
channels to a separate GLB, and records the basis conversion in `extras.mineassaultMotionNormalization`. Source axes
are required, so extraction cannot silently label unnormalized data as canonical. It does not edit the source GLB. Run
its extraction test with `python3 tools/test_extract_motion_asset.py`.

For the Warzone AK motion, the source model faces +X and uses +Y as up:

```bash
python3 tools/extract_motion_asset.py \
  --source <warzone-akm.glb> --out <ak-inspect-motion.glb> \
  --source-forward-axis +X --source-up-axis +Y
```

These axes describe the source GLB's model space, before the MineAssault viewmodel transform.

Run converter safety tests with:

```bash
python3 -m unittest tools/test_mapack_conversion.py
```
