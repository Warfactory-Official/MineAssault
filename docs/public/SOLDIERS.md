# Soldiers (spawn eggs)

Package `soldier` (eggs, loadouts and the adapters), system id `soldier` (on by default; requires `pack`, `gun`, `fire`, `grenade`). The soldier player and the squad AI live in WFLib (`com.wf.wflib.soldier`, see its `docs/soldiers.md`, which also holds the plan for making them asynchronous); `MaWeapon`, `MaThrowables` and `MaMedical` plug MineAssault's guns, grenades and WFMedical into it.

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

## Judgement (shared with the filming harness)
- **Reloading** only when the best spare magazine holds clearly more than the one in the gun; a soldier with only
  half-empty spares keeps what it has, and with an empty gun and nothing to load it is *dry* and stays hidden.
- **Reload and heal behind cover:** with the enemy about, a soldier hides first, backs off from the corner (never toward
  the contact) and does it there, then comes back to a fresh position instead of reappearing at the same corner.
- **Pushing:** a contact that has not shown itself for 4 s, while the soldier is healthy, loaded, not pinned and has the
  squad's lease to move, is pressed: the next cover nearer to where it was (within 18 blocks of the post).
- **No open ground:** with no cover in reach a soldier takes the least exposed cell near it; quiet soldiers wait beside a
  wall or in a corner near their post instead of in the street. Dashing across open ground needs nobody in sight for 5 s.
- **Grenades:** one frag per soldier per 45 s and per team per 25 s, only at a contact that went to ground 10-24 blocks away
  and never within 7 blocks of a friend. Smoke (`ma_grenades:m18_white`, two per soldier) goes onto the line between a downed
  friend being reached and the enemy, or a few blocks ahead of a soldier crossing open ground with an enemy in sight.

## Limits
- A server with `pvp=false` makes enemy rounds harmless to people, because the victim refuses damage from another player.
- Soldiers show in the tab list and chunk-load around themselves like any player.
- All soldiers of a side form one fire team; there is no per-egg configuration yet.
- Tests: `SoldierGameTest` (GameTest server) and `Bot*Test` / `SoldierBrainTest` (JUnit).
