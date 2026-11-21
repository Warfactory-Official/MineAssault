# Soldiers (spawn eggs)

Package `soldier`, system id `soldier` (on by default; requires `pack`, `gun`, `fire`, `grenade`). This is only MineAssault's side of
it: the eggs, what each side is issued, and the adapters that plug MineAssault's guns, grenades and WFMedical into WFLib's `soldier`
system (`MaWeapon`, `MaThrowables`, `MaMedical`). The soldier player, the squad AI, the `/soldiers` commands and how they work are
documented in WFLib's `docs/soldiers.md`.

WFLib's `soldier` system is optional and off by default (WFLib's `wflib-features.toml`, Private Military group). MineAssault does not
require it: with it off, this system stands down (no eggs, no soldier tests, nothing handed to the squad AI) and every gun still works.
Turn it on in WFLib's config to get the eggs and soldiers.

| egg | side (`/soldiers spawn <side>`) | behaviour |
|---|---|---|
| Friendly Soldier | `friendly` | stays within ~5 blocks of whoever placed it, fights enemy soldiers, never fires at a person |
| Enemy Soldier | `enemy` | holds its post, shoots every real player and friendly soldier, hunts the last contact, returns to its post |

Issue: the side's first installed preferred gun (friendly `ma_rifles:m4a1`, enemy `ma_rifles:akm`, then alternatives), else the first
installed gun with a detachable magazine; four spare magazines, one frag (`ma_grenades:m67`) and one smoke (`ma_grenades:m18_white`)
grenade, a WFMedical kit, and the modern-military pack armour when installed.

Tests: `SoldierGameTest` runs the engine with MineAssault's guns on a GameTest server (it needs real guns, so it lives here);
the engine's own unit tests are in WFLib.
