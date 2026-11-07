# Warforge showcase review entry point

All showcase work uses the branch **`warforge-showcase-harness`**. It spans five
Git repositories, so each repository has that branch; this page ties the review
together. Existing main/deployment branches are unchanged. Review the exact base
comparisons below: these preserve the tested sources rather than rebasing onto
newer, unrelated upstream changes.

| Repository | Review branch / pinned commit | Review base | Scope |
| --- | --- | --- | --- |
| [MineAssault](https://github.com/Warfactory-Official/MineAssault) | [warforge-showcase-harness](https://github.com/Warfactory-Official/MineAssault/tree/warforge-showcase-harness) | `71d8e2713144c5e2bcfb2edf7cfedea90b4e8980` | Original filming harness plus squad AI, perception, grenade avoidance, movement/peeking, medical support, larger city, filming scripts and handoff |
| [WFMedical](https://github.com/Warfactory-Official/WFMedical) | [f422aa777d90bd3faf3f64e9ec8b927a1bf21bb3](https://github.com/Warfactory-Official/WFMedical/commit/f422aa777d90bd3faf3f64e9ec8b927a1bf21bb3) | `579a7e791007ea9d47b51472bbaa083358503e3f` | Medical ragdolls, native Corpse loot delegation, rendering, persistence, native loading and tests |
| [Advanced-Hitbox-Framework](https://github.com/Warfactory-Official/Advanced-Hitbox-Framework) | [8d4946c031968d32f398bfe31ef1a4d4c16b75db](https://github.com/Warfactory-Official/Advanced-Hitbox-Framework/commit/8d4946c031968d32f398bfe31ef1a4d4c16b75db) | `cc58cceeef3bdc320e1e3004c7398d833c2eb087` | Slower lean and upright transitions, with reversal coverage |
| [Warfctory-Modern-Core](https://github.com/Warfactory-Official/Warfctory-Modern-Core) | [ee52c21b4520107544d4baac6c14ef1318a05cc6](https://github.com/Warfactory-Official/Warfctory-Modern-Core/commit/ee52c21b4520107544d4baac6c14ef1318a05cc6) | `6f2f78f919d4c6a87a3e3437e07aec67a6113cf3` | Flashback button and optional replay-browser access in the custom main menu |
| [WarForge-Remaintained](https://github.com/Warfactory-Official/WarForge-Remaintained) | [05bb49f257f47e4242d21d76c7175e9c36f44748](https://github.com/Warfactory-Official/WarForge-Remaintained/commit/05bb49f257f47e4242d21d76c7175e9c36f44748) | `522797b` | Replay-correct HUD clock, inert replay server, safe block-entity sync loading, siege presentation and medical kill credit |

Diffs: [MineAssault](https://github.com/Warfactory-Official/MineAssault/compare/71d8e2713144c5e2bcfb2edf7cfedea90b4e8980...warforge-showcase-harness),
[WFMedical](https://github.com/Warfactory-Official/WFMedical/compare/579a7e791007ea9d47b51472bbaa083358503e3f...warforge-showcase-harness),
[AHF](https://github.com/Warfactory-Official/Advanced-Hitbox-Framework/compare/cc58cceeef3bdc320e1e3004c7398d833c2eb087...warforge-showcase-harness),
[main menu](https://github.com/Warfactory-Official/Warfctory-Modern-Core/compare/6f2f78f919d4c6a87a3e3437e07aec67a6113cf3...warforge-showcase-harness),
[Warforge](https://github.com/Warfactory-Official/WarForge-Remaintained/compare/522797b...warforge-showcase-harness).

## Read first

1. [Implementation status, recordings and known limits](WARFORGE_SHOWCASE_HANDOFF.md).
2. [Harness operation](tools/HARNESS.md) and [AI design / native checks](tools/WARFORGE_AI_NOTES.md).
3. [Medical integration behavior and pinned dependencies](https://github.com/Warfactory-Official/WFMedical/blob/warforge-showcase-harness/docs/RAGDOLLS.md).

For AI review, start with WFLib `com.wf.wflib.soldier.SoldierAi`, `BotSenses`, `BotGrenades`, `BotSquad`,
`BotMedical`, `BotMovement` and `BotPeek` in `src/main/java/com/wf/mineassault/harness/`.
For medical review, start with `MedicalRagdollEntity`, `Ragdolls`, the native
physics save/restore helper, and the optional mixin guards. Check that live
patients retain medical authority and inventories, and that loot always uses the
original permission-checked Corpse menu. No third-party ragdoll implementation
or native library is bundled in WFMedical.

## Verification already completed

- MineAssault: **31 focused Java harness tests**, **19 Python checks**, and native
  squad, grenade, medical and city-siege rehearsals. The full suite has a documented
  pre-existing architecture failure; the focused run does not claim to resolve it.
- AHF: **6 stance-transition tests**, including readable peeks and smooth reversal.
- WFMedical: **415 unit tests**, **105 in-world GameTests**, native filming,
  backward seeking and a decoded 11-second 720p/60fps Flashback export.
- Main menu: compilation and native replay-button / Back navigation checks.
- Warforge: earlier four-node compilation and **40 tests** on 1.21.1 NeoForge.
  This branch is the upstream-compatible port of the native filming build
  (`7c92d9a`, based on `d60be4c`), not a new test of every Minecraft version.

Publishing these review branches does not repeat the native filming runs. The
Python checks and staged-diff checks were repeated during packaging. See each
repository's test documentation for reproduction commands.

## Environment and exclusions

Use the existing **Warforge Harness Dev** Prism instance, Minecraft **1.21.1**, MCP
**25583**. Saro **2.0.5** and Corpse **1.1.13** are separately installed dependencies.
Source JARs, Prism instances, credentials, recordings, exports and agent worktrees
are not committed. Footage remains in the user's external **Warforge Archive**;
latest ragdoll replay is **`2026-11-06T12_18_43.zip`** and its exported proof is
`warforge-ragdoll-medical-corpse-proof-20261106.mp4`.

Unrelated equipment-skin worktrees, Warforge API migration / dependency-JAR work
in the main-menu checkout, and WFLib UI / detector work are excluded. The main-menu
commit was assembled in an isolated worktree to preserve those local edits.
The branches have not been merged into their main/deployment branches. Review
integration with newer upstream work separately before merging or deploying.
