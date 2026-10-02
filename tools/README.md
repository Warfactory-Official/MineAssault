# Pack conversion tools

The only supported pack-conversion entry points are:

- `mw_to_mapack.py`: Modular Warfare archive → MAPack candidate.
- `tacz_to_mapack.py`: TACZ pack/jar → MAPack candidate.

Both use `mapack_conversion.py` for isolation, provenance, GLB baking, and schema validation. `convert_packs_glb.py` is an internal helper and refuses write mode outside `content/incoming/`. Conversion output is never copied or promoted into `content/T1` or `content/T2` by a script.

Other Python tools are validators, asset authoring/review utilities, or packaging helpers. Gradle does not invoke any conversion or overlay script; `linkContentViews` only refreshes symlinks from the manually maintained `content/pack-policy.json`.

Run converter safety tests with:

```bash
python3 -m unittest tools/test_mapack_conversion.py
```
