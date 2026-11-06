# Soldiers (spawn eggs)

Package `soldier`, system id `soldier` (on by default; requires `pack`, `gun`, `fire`, `grenade`).

Two creative-tab spawn eggs put a gun-armed soldier into the world. A soldier is a **real server player with no client**
(`SoldierPlayer`, in the player list, survival mode), so guns, medical, stance and factions treat it like any player. It is
driven by the squad AI, `SoldierAi`: line-of-sight vision with reaction time, gunshot hearing, cover and peeking, bounding
overwatch, suppression, grenades and grenade avoidance, first aid and revival (WFMedical). The filming harness uses the
same engine for its Carpet bots (`harness`, tools in `tools/HARNESS.md`).

| egg | side | behaviour |
|---|---|---|
| Friendly Soldier | `friendly` | stays within ~5 blocks of whoever placed it (while they are within 64 blocks and on the ground), fights enemy soldiers, never fires at a person, holds fire when a person is in the line |
| Enemy Soldier | `enemy` | holds its post (8 block radius), shoots every real player (survival/adventure, not downed) and friendly soldiers, goes to where it last saw someone and returns to its post after 15 s without a contact (56 block leash) |

Loadout: the side's first installed preferred gun (friendly `ma_rifles:m4a1`, enemy `ma_rifles:akm`, then alternatives), else
the first installed gun with a detachable magazine; four spare magazines, one `ma_grenades:m67`, a WFMedical kit, and the
modern-military pack armour when that pack is installed. Names are `Ally_<n>` / `Hostile_<n>`.

Soldiers are not saved: they leave when the server stops, and a dead soldier is removed the next tick (its drops stay).
At most `Soldiers.CAP` (40) exist at once.

## Limits
- A server with `pvp=false` makes enemy rounds harmless to people, because the victim refuses damage from another player.
- Soldiers show in the tab list and chunk-load around themselves like any player.
- All soldiers of a side form one fire team; there is no per-egg configuration yet.
- Tests: `SoldierGameTest` (GameTest server) and `Bot*Test` / `SoldierBrainTest` (JUnit).
