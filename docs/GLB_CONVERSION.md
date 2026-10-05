# MAPack conversion

All active MAPacks have one local source under `content/T1` or `content/T2`. `content/client` and `content/testing` are symlink views selected by `content/pack-policy.json`; the Gradle run directories point to those views. Run preparation refreshes links only. It does not convert, export, bake, overlay, or copy pack contents.

Conversion entry points:

```bash
python3 tools/mw_to_mapack.py --archive <MW-archive-dir-or-zip> --work <scratch-dir> [--tier T2]
python3 tools/ma.py tacz-convert <TACZ-pack-or-jar> [--tacz-jar <TACZ-jar>] [--tier T2]
python3 tools/ma.py canonicalize [--name t1-canonical]
```

Gap: `mw_to_mapack.py` / `tacz-convert` emit legacy packs (names, `viewmodel`, placements); the runtime rejects them until `canonicalize` bakes roles.

Each writes a unique candidate in `content/incoming/`, converts glTF/BIN models into GLBs, validates the result, and records conversion metadata/reports. The tier argument is a proposal. The commands do not update T1/T2, the pack-policy views, or either run directory. Existing tier sources are protected even if a converter is run repeatedly. Review a candidate and promote selected files manually only after approval.

- Candidate validation resolves `mineassault.requires` absent from the candidate from installed `content/T1|T2/<id>` (`installed_requires`).
- TACZ motion specs (`tools/malib/specs`) apply in `tacz-convert`; family bind drops the action's segments + sounds and adds the family pack to `requires`.

`tools/mapack_conversion.py` contains shared safety and validation helpers. `tools/convert_packs_glb.py` is an internal candidate helper; write mode refuses paths outside `content/incoming/`. The old restaging pipeline was removed.

`canonicalize` (`tools/malib/canonical.py`, legacy math `tools/malib/legacy.py` = runtime HEAD 0f29f01):
- Inputs: T1 Warzone, Levka, Nakara 1.7 sources + the TACZ `viewOverrides` candidate. Output `incoming/<ts>-t1-canonical/MAPack/{mw,tacz}/<pack>`; report `reports/canonical.json` (per-seat residual mm, synthesised frames, dropped refs).
- Foreign defs / assets / sound events (T2, `ma_rails`) vendored under the T1 pack's namespace; `requires` keeps `ma_synth`, `ma_motions` only.
- Gun roles from the reference pose: irons = `ads.aimNode` frame; `cheek` = legacy ADS camera (MW viewmodel + `SightAlign`); `breech` = `socket_breech`, else on the sight-parallel bore through `socket_muzzle`; `butt` = derived butt unless body < 0.4 m (pistol); grips = arm-model hand frames, baked follower tracks per clip; `mag_socket` = top-front of the magazine mesh under `ammoModel`, which keeps its transform (mesh + children -> hideable `<name>__body`).
- Frames relating to each other share the sight's rigid parent: validation reads the rest pose, runtime the reference pose.
- Sockets + child MOUNTs: weighted medoid fit of every legacy seating (pack-native x4); MOUNT clamped onto the child's bounds; rails fixed at the legacy rail start, length = declared.
- Optic `sight_eye` = mean legacy ADS camera in attachment space (undeclared aims: default eye-relief push); `sight_lens` = lens mesh re-homed on the eye line, else synthesised quad.
- Removed: arm stand-ins (`*Arm*Model`, `mwArmStatic`), `flashModel`, unprotected meshless leaves (GemRender 256-node palette).
- Clips (`tools/malib/clips.py`, last stage): every gun segment window -> per-action animation (PACK_FORMAT §animations); window keys kept, boundary keys sampled with GemRender's maths, source channel set kept (driven masks); source animations + unreferenced buffer data dropped. Oracle: `./gradlew cleanTest test --tests '*ClipSplitCheckTest' -PcheckClips='<old packs>|<new packs>'` (GemRender importer, 9 samples / window vs source +-4 ulp of time).
- Measured (2026-10-05): 264 guns, 0 failures; seat residual median 0-1 mm; p90 Warzone 108, Levka 25, Nakara 20, TACZ 0.6 mm (legacy per-gun placements disagree). Java loader clean; GameTests 84/84 with the candidate linked.

Client / testing views link the canonical candidate (`content/pack-policy.json` `viewOverrides`); T1 sources untouched.

For full-model edits, use the Blender guides. Their explicit write commands update one canonical content source and back it up first; they never mirror edits into a second server copy. ZIP packaging remains a deliberate separate command through `tools/package_glb_packs.py`.
