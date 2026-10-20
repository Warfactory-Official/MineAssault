# Tools

- `ma.py`: TACZ conversion, T1 canonicalisation, reusable motion, asset check + editor tooling; one executable, modules in `malib/`, specs in `malib/specs/`.
  | command | does |
  |---|---|
  | `tacz-convert <pack/jar>` | TACZ -> incoming MAPack candidate + reviewed preview corrections (incl. `motion-targets` for every spec targeting the pack) |
  | `vudu-overlay` / `vudu-prepare` / `vudu-export` | Vudu semantic sight overlay; Blender sight-frame workbench; frame export (`docs/internal/CONTENT.md`) |
  | `motion-targets <spec>` | TACZ gun: hand goals under the weapon frame; contacts at arm fist ends / mesh features at idle; `animationFamily`; `bind: family` => spec actions removed from the def, `own` => spec windows written (+ `sounds` copies, `drop`) |
  | `motion-extract <spec>` | every `actions` entry (segments: one clip, contiguous) -> `mineassault-v2` motion GLB + def (`load_start.glb` stems), at source keys; contacts + weapon delta at `source.reference` |
  | `canonicalize` | T1 legacy packs -> canonical semantic-rig candidate, per-action clips (`docs/internal/CONTENT.md`) |
  | `package <pack>...` | `<id>.zip` per pack; `--mod-id --license` => one addon jar (`docs/public/PACK_FORMAT.md` §Sources) |
  | `pda-placeholder` | placeholder WFLib PDA GLB into sibling WF-Ballistics `assets/wflib/models/pda/pda.glb` (until the authored model) |
  | `player-arms` | first-person arm GLB, written into sibling WF-Ballistics `assets/wflib/models/arms/player_arms.glb` (vanilla skin box UVs; rerun after editing `malib/arms.py`) |
  | `check <model / pack>... [--game]` | model vs GemRender, semantic rig, every definition naming it; `--game` + Java loader (`docs/public/AUTHORING.md` §Check) |
  | `blender-addon` | `build/mineassault_tools.zip` (Blender extension, `tools/blender/`) |
  | `player-reference` | `tools/reference/player_reference.{glb,obj,json}` (metres) |
  | `motion-check <spec>` | per action: source asset, extraction round trip, binding (JUnit), target asset + proportion gate, end-to-end vs control (headless Java trace `MotionTraceTest`); `<out>/<action>/report.md` |
- `sketchfab_import.py <username>`: CC Attribution models from a Sketchfab profile -> `content/imports/sketchfab_<username>/` (gltf/source archives, `manifest.jsonl`, per-model `ATTRIBUTION.txt`), for review before any MA import. Needs `SKETCHFAB_API_TOKEN` env var; `--dry-run` to preview, `--limit N` to cap.
- `mw_to_mapack.py`: Modular Warfare archive -> MAPack candidate. Both converters use `mapack_conversion.py` (isolation, provenance, GLB bake, schema validation); output never promoted by a script.
- Tests: `python3 -m pytest tools`.
- `tools/internal/`: maintainer-only reporting, not part of the authoring path (currently `export_gun_todo.py`, a per-gun readiness spreadsheet).
