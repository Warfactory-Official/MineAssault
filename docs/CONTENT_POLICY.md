# MAPack content policy

MineAssault currently ships **no content packs inside the mod jar**. Local pack data has one canonical source under `content/`:

- `content/T1/<pack-id>/`: Warzone 0.1, TACZ Default, Nakara 1.7, and Levka 0.3.0.
- `content/T2/<pack-id>/`: all other current packs until explicitly promoted.
- T3 and T4 are not assigned yet. New/unknown packs default to T2.

The physical T1/T2 folders are gitignored local assets. `content/pack-policy.json` records pack IDs, tiers, client/testing selections, and any deliberate preview override. `content/client/` and `content/testing/` are symlink views; `run/client`, `run/server`, and `run/gametest` link to those views. A missing local pack is skipped from a view rather than copied or regenerated. Do not edit duplicated run copies; edit the tier source or a deliberate candidate.

## Conversion is deliberate

There are two supported MAPack conversion entry points:

```bash
python3 tools/mw_to_mapack.py --archive <MW-archive-dir-or-zip> --work <scratch-dir> [--tier T2]
python3 tools/tacz_to_mapack.py <TACZ-pack-or-jar> [--tacz-jar <TACZ-jar>] [--tier T2]
```

Each command writes a unique `content/incoming/<timestamp>-<name>-<id>/MAPack/` candidate, converts model buffers to GLB, runs the pack schema validator, and records `conversion.json` plus reports. The proposed tier is metadata only. Neither command promotes, merges, installs, nor rewrites T1/T2. Re-running creates a new candidate; it never reuses an existing candidate directory. Promote reviewed files manually after human approval, preserving any approved definition/model changes.

Gradle client/server preparation only refreshes symlink views. It never calls a converter, copies pack trees, reapplies overlays, or exports assets.

## TACZ first adaptation

The existing T1 TACZ MAPack seeded from the previous active client state is retained at `content/T1/tz_tacz.tacz_default_gun`. The latest converter output is kept separately under `content/incoming/20261002T045040.223163Z-tacz-default-grip-depth-eb102b47/` and is linked into the client/testing views as an unapproved preview. Earlier candidates remain available. The preview link does not change the protected T1 source. Remove that `viewOverrides` entry to switch back to the T1 source.

The first conversion report records several review targets: the TACZ pack is labeled **CC BY-NC-ND 4.0**; it contains 425 estimated gameplay fields, 339 missing/dropped sound references, 17 dropped sight-division meshes, and 11 reticle regions below the converter's 8-pixel threshold. Resolve licensing and review each flagged feature before release.

In-client testing exposed a sideways SPAS-12, a restarting minigun barrel animation, invisible recoil across TACZ weapons, and floating support arms. Trace data isolated a −37.5° renderer roll; model inspection found that roll on both meshless SPAS ADS markers, `sight_aim` and `socket_iron_view`, while the source mesh and base pose are upright. The candidate preserves the `[0, -90, 0]` base rotation and removes only those marker rolls, preserving their positions and sight direction. The definition ADS roll remains zero. Hip, ADS sight alignment, and impacts need in-client retest. The candidate also applies the requested 2.5× pitch/yaw recoil boost, sets the Taurus 500 base Z to 2.0625, uses an explicit Taurus-only `socket_righthand_pos` hip grip override, and tests a +0.10 m hip-only Z offset to bring its apparent depth closer to the Golden Deagle. The trace showed the Taurus marker anchoring differs from the Deagle's rear-body fallback; this offset shifts the Taurus and arms toward the camera only in hip. The earlier namespace-wide grip exception regressed the Deagle and was removed. The Taurus muzzle remains about 0.396 blocks farther forward relative to the grip. The candidate adds a trigger-activated layered minigun loop and recognizes seven built-in TACZ bipods, including the statically extended RPK bipod. The Vudu preview uses paired semantic sight channels and a mount frame authored at the bottom-center of its base. Arms currently use TACZ's static hand-position markers.

Before the approved preview boost, generated recoil curves were nonzero (M4A1 peaked near 1.44°; SPAS-12 near 4.43°) but did not produce visible in-game recoil. The 2.5× boost is recorded in the candidate's `conversion.json` for calibration and can be replaced after testing.

Suggested in-client coverage for the preview:

- **M4A1**: standard rifle, magazine, optic, and muzzle attachment path.
- **M870**: pump and tube-fed reload behavior.
- **DB short**: compact, break-action/double-barrel view and reload.
- **Taurus 943**: revolver cylinder and per-round loading.
- **RPG-7**: launcher feed and sight/zero path.
- **Minigun**: spin-up and sustained-fire animation.

The pack report also flags per-gun clip cut times, missing sound assets, and legacy single-spread mappings. Record any visible alignment, hand, reload, reticle, or sound oddities before approving the preview.
