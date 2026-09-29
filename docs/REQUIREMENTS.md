# Requirements

User, 2026-09-27. Status: none started. taczwf discontinued.

## Feel
- Arma-like, not arcade. TACZ reads as Call of Duty => gunfights lose strategy.
- Weapon resting on cover, Arma-style.
- Leaning + advanced stances (Modular Movements set): mechanism AHF, rules (keys, speed, cooldowns) here.
- Suppression: vignette + light Kawase blur.
- Aim deadzone (Arma): client setting, 0 = off; server may cap.
- Carried weight (WFWeight) + stamina scale sway and ADS speed.
- Hit feedback (hitmarker, ADS crosshair): default off. Hip crosshair (user 2026-09-29): plus (guns, rocket launchers) / circle (shotguns, grenade launchers) sized by current spread; visibility per server, default on.
- ADS (Arma, user 2026-09-29): tap RMB toggles, hold RMB zooms (hip or on top of the sight); no sprint in ADS. View bob only while sprinting; gun walk sway at hip, reduced by crouch / kneel / prone / rest.
- HUD: Arma Reforger / Insurgency Sandstorm style. Ammo = vector magazine silhouette filled bottom -> top by fraction left; approximate, never an exact count.

## Models
- Gun models via GemRender. Content base: `../../modular-archive-gltf` (MW packs).
- Content converters: python scripts, TACZ pack -> MineAssault, MW pack -> MineAssault.
- Test assets: jonnyboy's (permission granted). Warzone + Levka packs = jonnyboy's => Warzone M4 is his M4; rocket launching platform location not yet supplied.
- PiP scopes; ADS.
- Attachments. Rails: slide sight fore/aft (notches). Piggyback + canted sights; switch between sights while ADS. Per-sight zeroing (user 2026-09-28).

## Magazines
- Magazine = item; reload swaps magazines, rounds left stay in the ejected one (taczwf semantics).
- Mixed loads: different round kinds in one magazine (taczwf `AmmoLoad`: primary + interleave `every_nth`/`last_n`).
- Round kind owns ballistics; any round with matching calibre tag loads.

## Ballistics
- Rounds = WFLib rounds; damage through WFLib damage system.
- Long-range engagements supported.
- Acceptance: 1000-block player-vs-player shot; chunks between unloaded server-side; client bridges terrain with LODs.
- Block penetration.

## Integration
- WFMedical + hitboxes via AHF.
- WFWeight first-party.

## Cooperative reload
Not done in any mod (user). Reference: Bellum.
- Per-weapon pack toggle; default on for belt-fed and rocket launchers.
- Second player links extra ammo (e.g. belt) into gunner's weapon via WFProbe action.

## Open
- HUD ammo: always shown vs on mag check / reload only; fill quantization step; spare-magazine display.
- Co-op reload: assistant range; gunner state (bipod/prone) required?

## Risks
- GemRender posed-bone translation dropped (ywzj loader); clip translation unverified => slides/bolts.
- GemRender clip layers overwrite in order; no weighted crossfade => transition pops.
- Direct (hand) path = own shader program => Iris packs do not shade guns.
- MW converter strips viewmodel arms; first person needs player-skinned arms.
