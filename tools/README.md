# Tools

- `ma.py`: TACZ conversion, T1 canonicalisation, reusable motion; one executable, modules in `malib/`, specs in `malib/specs/`.
  | command | does |
  |---|---|
  | `tacz-convert <pack/jar>` | TACZ -> incoming MAPack candidate + reviewed preview corrections (incl. `motion-targets` for every spec targeting the pack) |
  | `vudu-overlay` / `vudu-prepare` / `vudu-export` | Vudu semantic sight overlay; Blender sight-frame workbench; frame export (`docs/MULTI_SIGHT_SCOPE.md`) |
  | `motion-targets <spec>` | TACZ gun: hand goals under the weapon frame; contacts at arm fist ends / mesh features at idle; `animationFamily`; `bind: family` => spec actions removed from the def, `own` => spec windows written (+ `sounds` copies, `drop`) |
  | `motion-extract <spec>` | every `actions` entry (segments: one clip, contiguous) -> `mineassault-v2` motion GLB + def (`load_start.glb` stems), at source keys; contacts + weapon delta at `source.reference` |
  | `canonicalize` | T1 legacy packs -> canonical semantic-rig candidate, per-action clips (`docs/GLB_CONVERSION.md`) |
  | `package <pack>...` | `<id>.zip` per pack; `--mod-id --license` => one addon jar (`docs/PACK_FORMAT.md` §Sources) |
  | `player-arms` | first-person arm GLB `assets/mineassault/models/arms/player_arms.glb` (vanilla skin box UVs; rerun after editing `malib/arms.py`) |
  | `motion-check <spec>` | per action: source asset, extraction round trip, binding (JUnit), target asset + proportion gate, end-to-end vs control (headless Java trace `MotionTraceTest`); `<out>/<action>/report.md` |
- `mw_to_mapack.py`: Modular Warfare archive -> MAPack candidate. Both converters use `mapack_conversion.py` (isolation, provenance, GLB bake, schema validation); output never promoted by a script.
- Tests: `python3 -m pytest tools`.
