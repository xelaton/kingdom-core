# Act 2: bosses past the Snow Queen

Picked by the person 2026-12-18: **6 new gate bosses + a final boss, level cap raised to 60**
(Draft lineup: https://claude.ai/artifact/GBHKkTRY6fHULAwXsA457F). All are our own bosses (no Twilight Forest),
fought as dungeon raids like the first 8 gates.

| # | Boss | Ready | Gate | Status |
| --- | --- | --- | --- | --- |
| 9 | Drowned Bishop | Lv 48 | Sunken cathedral, swamps SE, 2750 blocks | built |
| 10 | Kharzul, the Forge Titan | Lv 50 | Molten foundry, badlands E, 3000 blocks | built |
| 11 | Vorath, the Rootmother | Lv 52 | Blighted grove, forests SW, 3250 blocks | built |
| 12 | Sereth, the Storm Wyrm | Lv 54 | Thunder peak, mountains NW, 3500 blocks | built |
| 13 | The Pale Choir | Lv 56 | Hall of echoes, NE, 3750 blocks | built |
| 14 | Sir Aldric the Oathbreaker | Lv 58 | Black citadel, S, 4000 blocks | built |
| 15 | The Hollow King (final) | Lv 60 | Throne of Ash, W, 4500 blocks | built |

## How a gate boss is built

- Entity: `boss/gate/<Boss>.java` extends `GateBoss` (boss bar, home leash, `stun` punish window = 2x damage,
  `ward` = 0.3x damage, telegraph helpers). Registered in `registry/ModGateBosses`, drawn by `EnemyRenderers`.
- Rules every gate boss follows: every class can solo it; no kiting (a pull or gap closer); every big move is
  telegraphed and followed by a punish window. Final health/damage come from the dungeon's party scaling and boss
  power, so the base attributes only matter without them.
- Model, animations and texture: `tools/enemies/act2.py` (sculpt.py toolkit, same style as `remodel.py`); item
  icons `tools/enemies/act2_items.py`. Quick look: `tools/enemies/viewer`.
- Data: `kingdom_dungeons/<id>.json` (tier 9+, `requires` the boss before, halls), `kingdom_bestiary/<id>.json`,
  `loot_table/entities/<id>.json` (gear part + `<id>_trophy`, first clear only), arena look in `ArenaTheme`, title in
  `titles.json`.
- New gates are built by themselves when the server starts on a world that already has gates
  (`BossGates.onServerStarted`); no admin command needed after an update.
- Boot check: the arena check spawns every gate boss; `GateBossSelfTest` checks the fight rules.

## Drowned Bishop (9)

Bell toll: 1.5 s wind-up (bubble ring), then a wave rolls out to 18 blocks: jump it. Every 3rd toll he reels for
3.5 s (double damage). Anchor hook: anyone over 10 blocks away gets a chain line for 0.9 s (every 3.5 s), then is hauled to his feet, slowed for 3 s and met by a bell toll, unless
they closed to 7 blocks. Tide at 66% and 33%: drowned servants (3 + 1 per extra player) and a ward until they fall
(max 20 s). Enraged below 25%: faster tolls and wave. Drops Tideglass (gear tier 11 part, 3-5) and the trophy.
Hall enemies: ghouls, mire grabbers, barrow knights, bone callers, crones, wisps; guardians The Bellringer and the
Drowned Templar.

## Kharzul the Forge Titan (10)

Armor plates: two shoulder plates and a back plate. While any stands he takes 40% of each hit and the plate soaks
the full hit (10% of his health each, grown to match if boss power ever has him take a share of hits). The back
plate only breaks from behind (a hint says so). All three gone = core exposed: full damage, +20% speed. Hammer slam:
1.4 s wind-up (flame ring, 6.5 blocks, 8 when enraged), big hit and throw inside, then a shockwave rolls out to 16
blocks: jump it. Every 2nd slam the hammer sticks (2.5 s punish window). Molten pour: red lanes toward each fighter
(three spread lanes vs a solo player) for 1.6 s, then they burn for 4 s (0.3x hit + fire every 0.5 s). Every 2nd
pour he overheats (4 s punish window). Chain claw: every 3.5 s anyone over 9 blocks away gets a 0.9 s warning, then is dragged in unless they
closed to 6 (no standing at range). Walks 0.29; slams every 6 s, pours every 9 s.
Enraged below 30%: faster slams, wider blast. The client hides each broken plate (`ForgeTitanRenderer`). Drops
Emberiron (gear tier 12 part) and the trophy. Hall enemies: goblins, shale slimes, bandits, golems, scorpions,
burrowers, duskblades, sun-cursed; guardians The Slagheart and Forgemaster Brann.

## Vorath the Rootmother (11)

Root eruption: a purple ring (2.5 blocks) under each fighter for 1.2 s, then roots burst up: 0.9x hit and held in
place for 1.5 s. Every 3rd eruption tears her roots loose (3.5 s punish window). Thorn lash: 0.9 s wind-up with the
cone marked (7.5 blocks, 60 degrees each side), then a full hit, a throw and 3 s of poison: get behind her. Vine
pull: every 3.5 s anyone over 10 blocks away gets a 0.9 s warning, then is dragged in unless they closed to 6.5
(standing at range and shooting does not work). Blight bloom at 75%, 50% and 25%:
thornlings (3 + 1 per extra player) sprout 6 blocks around her. She is not warded; each living thornling regrows
0.25% of her bar a second (sap lines show it), at most 10% per bloom, so it is a race, not a wall. Enraged below
25%: a second ring lands where each fighter is heading and eruptions come faster. Drops Heartwood (gear tier 13
part) and the trophy. Hall enemies: thornlings, moss wolves, greenwood archers and wardens, thorn boars, bog slimes,
crones, wisps, bats; guardians Old Mossjaw and Warden Ysolde the Lost.

## Sereth the Storm Wyrm (12)

Lightning call: a blue ring (2.2 blocks) under each fighter for 1.1 s, then a bolt (0.9x hit + slow). Storm
breath: a marked lane (13 blocks) toward its target for 0.9 s, then it crackles for 1.2 s (0.35x hits). Dive: every
3 s anyone over 9 blocks away gets a lane and a 0.9 s warning, then it charges down the lane and past them (1.0x hit
and throw). If a dive hits nobody it skids and lies dazed for 3 s (punish window). Storm at 66% and 33%: it rears up
and channels for 8 s without moving; bolts land on marked spots across the arena and on anyone outside the eye (6
blocks around it), so the answer is to get in close and hit it. Enraged below 25%: dives chain twice, lightning
comes faster. Walks 0.3. Immune to lightning. Drops Stormscale (gear tier 14 part) and the trophy. Hall enemies:
harpies, slimes, golems, duskblades, bats, wisps, wraiths, trolls; guardians The Lodestone and Old Galebeard.

## The Pale Choir (13)

Chord: three rings around it (0-4, 4-8, 8-12 blocks) are marked for 1.3 s; two purple, one pale. The purple ones
hit (1.0x + slow); stand in the pale one. Echo: a ghost ring under each fighter, 1.2 s later the song repeats there
(0.7x); twice when enraged. Blink: every 3.5 s anyone over 9 blocks away sees a ghost mark beside them for 0.9 s,
then the Choir appears there and shrieks in a cone (6.5 blocks, 0.8x + throw). Crescendo at 66% and 33%: warded
(0.3x) while three voice circles (8 blocks out) glow; standing in one for 2 s silences it; all three silenced = 4 s
punish window. A pulse hurts everyone (0.25x) every 2 s until then (20 s max). Moves 0.3. Drops Echo Silver (gear
tier 15 part) and the trophy. Hall enemies: ghouls, banshees, barrow knights, bone callers, bats, crones, wisps,
vampires; guardians Sister Lull and The Precentor.

## Sir Aldric the Oathbreaker (14)

A Souls-style duel. Combo: two quick cuts (0.6x each), then a big overhead with a red mark 3 blocks in front (raised
for 1.1 s, 0.8 s when enraged). Step out of it, block it with a shield or brace with Shield Wall: if it lands on
nobody who was in reach, he is staggered for 2 s (punish window); taking it is 1.3x. Shield bash up close (0.5 s
raise, 0.5x + shove + slow). Lunge: every 3 s (2.25 s enraged) anyone over 8 blocks away gets a red line for 0.8 s
(locked for the last 0.3 s), then he thrusts down it and past them (1.0x + throw); a combo can follow at once.
Nightmare steed below 50%: warded for 1.8 s while it comes, then he rides and charges along 20-block red lanes
(2.4 blocks wide, marked 1.2 s ahead, 0.9 s enraged; 1.2x + throw). After the third charge the steed throws him:
dazed 4 s. On foot for 20 s, then it comes again. Walks 0.3. Drops Oathsteel (gear tier 16 part) and the trophy.
Hall enemies: bandits, duskblades, barrow knights, bone callers, werewolves, wolves, ghouls, bloodthralls, vampires,
banshees; guardians The Black Seneschal and Sir Corvin the Faithless.

## The Hollow King (15, final)

Three phases. Phase 1 (100-66%), a duel: the same combo rules as Sir Aldric (two cuts, then an overhead on a red mark;
nobody hit = staggered 2 s), and an ash step: anyone over 9 blocks away gets an ash mark behind them for 0.9 s, then
he appears 2.2 blocks past them and cleaves (0.8x). Phase 2 (66-25%): warded 2.5 s while the six shards wake, then
every 5 s one echo of an Act 2 boss, telegraphed 1.2 s in that shard's colour, all six once per round in a random
order (never the same twice in a row): the Bishop's bell wave (jump it, 0.9x), the Titan's slam (ring 6.5, 1.1x), the
Rootmother's roots and the Wyrm's lightning (marks under each player, r 2.4, step off), the Choir's chord (stand in
the pale band) and Aldric's lunge (step out of the line). After every 3 echoes he kneels, spent, for 3 s (2x damage).
Phase 3 (below 25%): warded 2.5 s while the crown shatters, then echoes every 3.5 s with no rest, a quicker combo
(overhead at 1.9 s) but a 3 s stagger when it misses. Walks 0.3. Drops one of each Act 2 part (1-2) and the trophy;
beating him is the kingdom Crown requirement (`kingdom.json` `tier_bosses`, was `all_gates`). Hall enemies come from
every Act 2 region; guardians The Ashen Herald and Morwen, the Last Steward.

## Still to do

- Ready levels for tiers 9+ (48, 50, ... 60) in `BossPower.readyLevel` (PR 179) and `BossPath.readyLevel` (PR 140):
  both use 5 x tier + 5 today. Draft rule: tier <= 8: 5t + 5, tier >= 9: 30 + 2t.
- XP curve for Lv 45-60 (~10-12 h from the Snow Queen to the final boss).
- Gear tiers 11-16 (with the gear agent, issue #30), Ascended mode, the Hollow King reward (legendary weapon, crown cosmetic).
