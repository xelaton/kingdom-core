# Kingdom Core player guide

Short, player-facing basics. Xela (the Discord helper, `tools/xela`) reads this file, plus the game's own data
(bestiary, quests, dungeons, classes, gear, mounts, shops, rules), the default keys and the class notes in the
code. Keep each section true to the game: when you change something players do, update the section here too.
Each `## ` heading becomes one page in Xela's notes.

## How to join the server

- Windows, normal Minecraft Launcher, about 5 minutes, once: open the Minecraft Launcher once and sign in, then close it.
- Download **Install Kingdom Core.bat** (type `/join` or `!join` in the Discord channel for the link) and double-click it. If Windows says "Windows protected your PC", click More info, then Run anyway.
- Wait for "All set!". It adds NeoForge, the mods, a Kingdom Core launcher profile and a desktop shortcut.
- Always start the game from the **Kingdom Core desktop shortcut**. It updates your mods to match the server, then opens the launcher. Pick the Kingdom Core profile, Play, then Multiplayer: the server is already listed.
- Server address: `cried-welch.tun.ply.gg`
- Mac or Linux: use Prism Launcher and import the Prism pack (the `/join` message has the link).
- The server has a whitelist. Not whitelisted yet? Post your Minecraft name in the Discord channel.

## Problems joining or after an update

- "Channel missing", "mismatched mod" or a version error: close Minecraft completely and start again from the Kingdom Core desktop shortcut. It fetches the right mods.
- Don't launch the plain "NeoForge" profile; it has no Kingdom Core mods.
- The server updates itself often. If the game says your client is out of date, restart from the shortcut.
- Can't connect at all: the server may be off. Check with `!status` in Discord.

## Is the server on? Starting it

- The server is not on all the time. Type `!status` in the Discord channel to see if it's up.
- `!start` in the Discord channel starts it (only for people the owner allowed). It takes a minute or two to be ready.
- `/online` or `!online` in Discord lists who is playing right now.
- When the server updates, it restarts by itself with a one-minute warning in chat if players are on.

## Asking Xela

- Xela is the server's helper. Ask her about the game in Discord with `/ask`, `!ask your question`, or by mentioning the bot.
- In game, type `/ask your question` in chat, like `/ask how do I get a mount?`. Her answer shows up in your chat about 15 seconds later; keep playing while she thinks. Only you see your question and her answer.
- Commands in her in-game answer are clickable: click one and it lands in your chat box.
- One question at a time, with a few seconds between questions.
- In Discord, reply to her answer to ask a follow-up.
- She only knows what's in the game's data and this guide. If she isn't sure, check the ` menu or the guide (H) in game.

## Your first hour

- A "Getting started" box on the right of your screen always shows your next step with an arrow, and each step pays coins.
- The steps: pick a class at the Class Master, learn your first skill there (free, use it with Z), hunt 5 monsters outside the town walls, take a bounty from the Bounty Master in the market, ask the Tavern Keeper for the story quest, then scout the Naga's gate (look, don't go in yet). Scouting unlocks fast travel to the gate.
- Your first class is free. Switching class later costs coins at the Class Master.
- Press ` (the key under Esc) for the Kingdom menu: quests, skills, pouch, bestiary, town, map, travel, mounts, party, kingdom and the guide are all there.
- Press H for the in-game guide.

## Coins and money

- Coins are the server's money. You earn them from monster kills, bounties (Bounty Master, repeatable), quests and the story (Tavern Keeper), the King's royal bounties for beaten bosses, boss dungeons, and by selling to the Market Trader or ores and gems to the Jeweler.
- You spend them on class switches, skills (Class Master), gear (Blacksmith, Market Trader), potions (Alchemist), fast travel, mounts (Stablemaster) and your clan's kingdom.
- Don't feel like chopping trees or fishing? The Market Trader sells the basics: Food (fish, bread, meat, all marked with how much they heal), Wood (every log, 16 for 5 coins), Stone (cobblestone, sand, glass...), Farming (seeds, crops, bone meal) and Crafting (leather, string, feathers, wool). Ores, ingots, gems, alloys and monster drops are never for sale. Repeatable bounties pay market goods back at what they cost you, so buying skips the grind but never makes coins; gather them yourself for the full pay.
- Coins you carry can be lost when you die (see the Bank rules). Coins in the bank (Banker, in the market house) are always safe and earn a little interest each day.

## Storing your things

- **Pouch** (menu > Pouch): loot and materials go in by themselves, whether you pick them up or the game hands them to you (party loot, boss loot, raid rewards, chests that open into your bag, things you make at a kingdom station). No size limit. Start typing to search it by name; right-click the search box to clear it. The **Stash** button under your inventory sends any loot still in your bag there in one click.
- **Potions stack** to 16 of the same kind in one slot. The empty bottle goes to your pouch.
- **Archers** shoot free arrows, so arrows they get go to the pouch instead of the bag, and raid supplies skip them.
- **Vault** (menu > Character > Vault, Alt+V, the Vault button under your inventory, or /vault): your own storage for gear and anything else, anywhere out of combat. Search, filter (weapons, armor, tools) and sort by tier, rarity or name. Hover or click an item to compare it with what you wear or hold: the same verdict and green/red numbers as item tooltips (see Getting stronger). Right-click puts it on, Shift-click takes it out. "Store gear" moves the spare gear in your bag (not your hotbar) in one go. It starts with 45 slots; buy 45 more at a time with coins, up to 180. Nothing in it is lost when you die.
- **Clan storage** (Vault > Clan storage, or the Kingdom Book): your clan's shared materials, from anywhere, no chests. Click items in your inventory or pouch to put them in; "Deposit materials" puts in every kingdom material you carry. Any clan member can take things out, and the log shows who put in or took what. The Storehouse sets how much of each item it holds; upgrade it for more space.

## Health, food and dying

- There is no hunger. Food heals you instead; you can't eat at full health.
- Out of combat (about 10 seconds without being hit) your health refills by itself, except while poisoned, withering or burning, and not inside dungeon runs.
- When you die you can lose some of the coins you carry. Low-level players are safe. Banked coins are never lost.
- Dying never takes your gear: weapons, armor, your offhand and your jewelry (rings, amulet, charm) stay on you. Everything else waits in a grave where you fell.

## Getting stronger

- You gain XP and levels from kills, bosses, quests, bounties, events and finding new places. Levels raise your damage, speed and hearts on their own; there are no points to spend.
- New skills are bought at the Class Master (K opens your skills). Abilities go on Z, X, C and V.
- Every class has its own stats, always on, with strengths and a weakness. The Class Master screen shows them under the skill tree (or hover the class name at the top):
  - **Warrior**: +2 hearts, +10% melee damage, shrugs off 25% of knockback. Bow damage -25%, fire and magic hurt 10% more.
  - **Assassin**: +10% attack speed, +6% movement speed. -1 heart, bow damage -15%.
  - **Archer**: +8% movement speed, dodge cooldown 25% shorter. -1 heart, melee damage -25%.
  - **Mage**: skill cooldowns 10% shorter, fire and magic hurt 20% less. -2 hearts, melee damage -30%.
  - **Bastion**: +3 hearts, enemy hits hurt 8% less, shrugs off 40% of knockback, +15% healing received. -5% movement speed, melee damage -10%, dodge cooldown 20% longer.
- **Bows and staffs aim for you a little.** An Archer's bow fires on a single click or keeps firing while you hold right-click (sneak to hold a shot), and arrows curve onto an enemy near your crosshair. Mage bolts do the same. Archer and Mage skills (Triple Shot, Arrow Rain, Piercing Shot, Fireball, Chain Lightning, Meteor, Blizzard and the rest) snap onto the enemy nearest your crosshair too, so you don't need a perfect aim. Shadow Step, Death Mark, Feral Leap and Curse Brand work the same way; an enemy behind a wall or far off your crosshair is never picked.
- Better gear comes from the Blacksmith and from bosses. Beating bosses in order opens the next tier.
- **Is this drop better?** Hover any weapon or armor piece. The first line under its name tells you: green **▲ Upgrade** or red **▼ Weaker**, by how much, and against which of your items (the bow or weapon in your hand, else your best one of that kind on the hotbar; for armor, what you wear in that slot). Below it are the real numbers, each with a green ▲ or red ▼ change:
  - **Weapons**: damage per second (the number the verdict goes by), damage per hit and attacks per second; bows show arrow damage (low to high, as full-power arrows can crit) and draw time (0.5 s for Archers, 1 s for everyone else); staffs show bolt damage. The Hollowhorn's 2 homing ghost arrows are counted too: they land on the same enemy as the main arrow. Rolls (crit chance, life steal, extra damage or speed), ruby gems and runes are all counted.
  - **Armor**: a defense rating (armor + half of toughness + half of extra health), then armor, toughness, health and anything else the piece gives.
  - A weapon above your tier shows what it does for you now, so a locked drop can read "Weaker" until you unlock its tier. The Vault's compare pane shows the same numbers.
- Every weapon has its own rarity and perks. The Blacksmith can **reforge** one for coins: he makes 2 new versions at the same rarity and you take one or keep yours, so a weapon never gets worse by accident. He can also **raise its rarity** for coins once you have the level (Rare at 10, Epic at 20, Legendary at 30); that keeps everything and adds more. A clan's own Blacksmith does your first reforge each day for free.
- Boss dungeons go in this order, with the level each is meant for: **Act 1**: Naga (10), Lich (15), Minoshroom (20), Hydra (25), Knight Phantoms (30), Ur-Ghast (35), Alpha Yeti (40), Snow Queen (45). **Act 2** (after the Snow Queen): Drowned Bishop (48), Kharzul the Forge Titan (50), Vorath the Rootmother (52), Sereth the Storm Wyrm (54), The Pale Choir (56), Sir Aldric the Oathbreaker (58), and last the **Hollow King** (60). The Dungeon Scout points the way, and each gate unlocks fast travel once you find it.
- **Hollow King** (final boss): a sword duel first (dodge or block the glowing last hit of his combo to stagger him; if you stand far off he steps out of the ash behind you). Below two thirds his crown shards wake and he borrows one move from each Act 2 boss, each shown before it lands; after every three he kneels, spent, so hit hard then. Below a quarter the crown breaks: faster, but open longer after a missed overhead. Beating him lets your clan raise its kingdom to a **Crown** and gives the title Crownbearer.
- **Fighting basics:** every boss warns before its big moves (a red ring or lane, a sound, a chat line). Get out of it or **dodge (Left Alt)**, then hit hard while it's dazed or stuck. Hold **sneak and swing at full charge** for a heavy attack (hammers and axes slam the ground, daggers add extra cuts, a sneaking full-draw bow shot hits harder). Standing far back and shooting doesn't work: every boss has a way to reach you.
- **Rare bosses** (Grimtooth, Mother Gloam, the Crimson Countess, the Pale Alpha, the Hollow Stag, Ilvrae, Cinderwing) roam the wilds instead of having a gate. The Bestiary's Rare tab shows each one, what it drops and how to fight it.
- **Naga**: when it rattles, a red lane shows its charge. Let it come close, then sidestep or dodge: it crashes and is dazed (extra damage) for a few seconds. A charge that never gets near anyone doesn't daze it, and it spits venom rings at anyone more than 10 blocks away, so a bow user has to get in close too.

## Gear tiers and boss alloys

- Gear has 10 tiers. Tier 1 is bought from the Blacksmith. Every later piece is forged by the Blacksmith from your piece of the tier below, plus that tier's part (iron, then a boss alloy such as Naga Steel or Lichbound Silver, or a mined ingot) and one monster material for your class. The Gear tab (` menu, under Journey) lists your next piece and what you still need.
- Boss alloys (Naga Steel, Lichbound Silver, Hydrafire Bronze and so on) are made by the Blacksmith for a fee, or free at a clan's Forge, from what that boss drops. You don't find them lying around.
- Not sure where something comes from? Ask about it by name: every item has its own page in Xela's notes (where it drops, who sells or makes it, what it's for).

## Getting around

- Alt+M opens the fast travel map. Trips back to town are free; other trips cost a few coins.
- `/hub` takes you to town. `/sethome` and `/home` for your own home point.
- `/tpa <player>` asks to teleport to a friend, `/tpahere <player>` asks them to come to you.
- Mounts: buy or earn one at the Stablemaster, then whistle for it with Alt+R. Ctrl+R opens the Mount Journal.
- Companions: the **Companions** tab (beside Mounts in the ` menu, or `/kingdom companion`) lists your companions. Click one to call it, give it a name of your own (up to 16 letters) or change its look: each companion has 4 looks, all free. G calls or dismisses your companion.

## Camera: first and third person

- **F5** switches to third person. The camera sits over your right shoulder and the crosshair shows exactly what you will hit (it turns red with a ring on an enemy), so you can fight, mine, build and use skills the whole game in third person.
- **U** swaps the camera to your left shoulder, then centered, then back. Your choice is remembered.
- Walls and tunnels pull the camera in; it glides back out in the open. Sprinting and riding pull it back a little further.
- First person: the view tilts a little when you strafe or turn fast, dips when you land, and your weapon sways. Turn **View Bobbing** off in Video Settings to switch all of that off.
- Press F5 twice for the front view (good for looking at your costume).

## Playing with friends

- O opens your party. Party members near a kill share its XP and coins, and kills count for everyone's quests.
- Clans and clan kingdoms start at the Clan Registrar in town. A clan needs to beat the Naga before it can found a kingdom.
- I opens the Kingdom Book (blueprints) once your clan has a kingdom.

## Wardrobe: costumes and hiding armor
- Open it from the ` menu (Character, **Looks**) or type `/kingdom wardrobe`. It stays open while you wear, buy and hide things.
- Tabs across the top sort the costumes: **All, Mine, Coins, Bosses, Journey, Clan, Gear** (keys 1-7; Gear holds the class armor looks you unlocked). Click a costume (or use the arrow keys) and you see yourself wearing it right away, before you own it. Only you see that preview.
- A **costume** shows instead of your armor. It only changes how you look: your armor keeps protecting you and your stats stay the same. Everyone else sees it too.
- Costumes are not items and never fill your bag. A few cost coins (buy them right in the Wardrobe). The rest you earn by playing: every gate boss and rare world boss gives one, and so do levels 20, 40 and 60, titles (bestiary, world events, Daily Chests, wild sites, lore), mining ranks, quests and bounties, companions, mounts, and your clan kingdom and its sieges. A banner tells you the moment you earn one, and it is yours for good.
- One button under the preview does the rest: **Wear it**, **Buy for N coins**, or **Take it off**. A costume you don't have yet says how to get it and how far along you are.
- Every class's armor look unlocks with its gear tier, so you can keep a look you like over stronger armor.
- **Armor pieces**: the Helmet, Chest, Legs and Boots switches under the preview hide or show each piece (gold means shown). `/kingdom wardrobe toggle all` or `none` does all four at once. A hidden piece still protects you. Hiding works on costume pieces too.

## Titles and collections

- Open the Titles screen with the **Titles** button in the quest log (J), from your Profile tab in the ` menu, or by typing `/kingdom titles`.
- Titles you have earned are listed first. Click one to wear it; "Wear no title" takes it off. You wear one title at a time, and it shows before your name in chat and the player list.
- Titles you haven't earned yet are listed below with what it takes and your progress.
- Titles come from bosses, hunts, the bestiary, world events, Daily Chests and finished collections.
- Collections count what you gather (bones, ores, logs, crops, monster trophies). Each tier pays coins once.

## Legendary relics

- Seven relics from old myths rest in the world: the Golden Fleece, Excalibur, the Holy Grail, Mjölnir, Pandora's Box, the Philosopher's Stone and Gjallarhorn. **Only one of each exists**, and you can carry **one relic** at a time.
- Open the Relics page with `/relics`, or from the **Legendary relics** button in your Journal. It shows where each relic is, who holds it and your clues.
- Each relic opens after a boss: Fleece after the Naga, Excalibur after the Lich (and level 15), Grail after the Minoshroom, Mjölnir after the Hydra, Pandora's Box after the Knight Phantoms, the Stone after the Ur-Ghast, Gjallarhorn after the Alpha Yeti.
- **Finding one:** Wild Caches sometimes hold a relic clue page. Three pages lead you there: the legend, then how far and which way from town, then the exact X and Z. You are never more than three caches from the next page.
- **Earning one:** right-click the pedestal at the relic's resting place. Excalibur only asks that you are worthy. The Stone asks for a royal gem. The others have guardians to beat first (bring friends: everyone in the fight may take it, the first to take it holds it). At the Lost Chapel you also choose a cup. Choose humbly.
- A relic gives one new trick, not bigger numbers. Excalibur and Mjölnir hit like the best weapon tier you have unlocked, whatever your class.
- A relic **can't be dropped, stored, traded or lost on death**. If it leaves your bag it comes back.
- To earn a different relic, give yours back first on the Relics page. A relic also goes home by itself if its holder doesn't play for 14 days. Then anyone worthy can earn it.

## Where to find things (menu)

- Press ` (the key under Esc) for the Kingdom menu. Every screen is a tab there: Profile, Looks, Quests, Bosses, Skills, Level, Stronger, Pouch, Bestiary, Town, World map, Travel, Mounts, Companions, Party, Kingdom, Journal, Guide.
- Not sure what to do next? The box on the right of your screen always shows your next step with an arrow. The **Stronger** tab lists every way to grow and who helps. The **Bosses** tab shows the boss path.
- Most things in town are done by right-clicking the NPC who handles them (see the town NPC list).

## Things that are not in the menu (mining, shops, bank)

- These things have **no tab** of their own: rings, amulet and charm slots (the small button beside your character in the inventory; the G key only calls or dismisses your companion), mining rank and perks (type `/kingdom mining`), shops, the Blacksmith and the bank (talk to the NPC in town, or type `/blacksmith`, `/market`, `/bank` to go there).

## Sending coins to a friend

- Talk to the Banker in town (`/bank` takes you there) and click **Send to a player**, or type `/kingdom banker send` and pick your friend from the list. No fee.
- Your friend must be **online**. Coins can't be sent to someone who is offline.
- You choose whether the coins come from your bank or from the coins you carry.

## Spin-off classes (how to get the new classes)

- Every starting class has **two spin-off classes**. They play like the class they come from with a twist, and they are locked until you earn them.
- The **Class Master** (`/classmaster`) shows every locked class, what it needs and how far you are. When you earn one you get a message, and you pick it at the Class Master.
- Skills you bought in your class carry over, and switching between a class and its own spin-offs is free.
- Warrior: **Berserker** (reach level 15 as a Warrior, then finish 30 enemies with Warrior skills). **Werewolf** (carry the werewolf curse and slay the Pale Alpha).
- Assassin: **Hexblade** (reach level 15 as an Assassin, then finish 30 enemies with Assassin skills). **Vampire** (carry the vampire curse and slay the Crimson Countess).
- Mage: **Necromancer** (reach level 15 as a Mage, then finish 30 enemies with Mage skills). **Witch** (slay Mother Gloam).
- Archer: **Beastmaster** (reach level 15 as an Archer, then finish 30 enemies with Archer skills). **Spirit Hunter** (slay the Hollow Stag).
- Bastion: **Paladin** (reach level 15 as a Bastion, then finish 15 enemies with Bastion skills, like Shield Bash). **Grave Knight** (slay Ilvrae, the Dusk Matriarch).
- For the boss ones, helping to slay the rare boss counts. The 30 enemies only count once you are level 15 and playing the starting class.

## Werewolf and vampire curses

- You catch a curse by being **bitten**: werewolf beasts (and the Pale Alpha) can give you the werewolf curse, vampire nobles the vampire curse. Each bite only has a chance.
- You never get a curse by attacking or biting them yourself.

## Finding people and places in town

- Type a short command to go straight to a town NPC (free; not during a fight or in a dungeon): `/tavern` or `/quest` (Tavern Keeper), `/bounty` (Bounty Master), `/classmaster`, `/blacksmith`, `/market` (Market Trader), `/alchemist`, `/king`, `/registrar` (Clan Registrar), `/scout` (Dungeon Scout), `/stable` (Stablemaster), `/jeweler`, `/bank` (Banker).
- `/hub` takes you back to town from anywhere.
- P opens the town map with every building's name. The Gate Guard at the main gate gives directions.
- Right-click an NPC to talk to them.

## Parties

- Press O (or the Party tab in the ` menu) to open your party screen. Invite a friend from there; they get a Join button in chat and on their own party screen.
- To join a party, someone in it has to invite you first. Then click the Join button, or type `/kingdom party accept`.
- Party members near a kill share its XP and coins, and the kill counts for everyone's quests.

## Bounties and daily contracts

- Bounties come from the Bounty Master in the market (`/bounty` takes you there). They are repeatable hunts that pay coins and XP; take one, do it, and take it again later.
- Daily contracts are three small goals a day, the same for everyone. They count by themselves (no NPC to visit), each pays coins, and finishing all three gives a Daily Chest. They reset at midnight. See them in the quest log (J).
- The story quests come from the Tavern Keeper, and the King pays a royal bounty once for each boss you beat.

## Boss dungeons: how to enter

- Each boss has a gate out in the world. The Dungeon Scout (`/scout`) shows where each one is, and the Bosses tab in the ` menu shows which boss is next.
- You have to finish a boss's story quests before you can fight it (see "Am I ready for a boss?").
- Walk up to the gate to enter; you have to be standing at it. Entering opens a lobby for a short time so friends at the gate can join, then the run starts.
- A run is a few rooms of enemies and then the boss. Each gate inside opens when its room is clear. Clearing a room heals everyone, and if you fall you come back at the room you're on.
- Once you have found a gate, you can fast travel to it (Alt+M).

## Mining rank

- Your mining rank goes up as your **total of ores mined** with a pickaxe grows; it takes many ores to reach each new rank, not one. Ores mined with Silk Touch don't count.
- Each new rank pays coins once and adds perks (such as Ore Sense and Miner's Frenzy).
- There is no Mining tab in the menu. Type `/kingdom mining` to see your rank, progress and perks.
- **Telling ores apart:** every Kingdom Core ore has its own shape as well as its colour. Silver: white slanted streaks. Deepsteel: dark bars with a glowing blue edge. Ruby: one big pink-red stone on its point. Sapphire: tall thin blue crystals. Topaz: orange triangles. Jade: round green beads. Onyx: black stones in a violet frame. Moonstone: pale blue crescent moons.

## Am I ready for a boss?

- No level is needed to **enter** a boss dungeon. The lock is the boss's story: finish the story quests that lead up to it (Tavern Keeper, or the Bosses tab) and its gate opens. Each boss's story starts once you beat the boss before it.
- This goes for joining a friend's fight too: everyone needs that boss's story done. A boss you have already beaten stays open, so you can always go back and help.
- At a sealed gate the game tells you which story part is next, with a button to start it.
- The levels in the gear tiers are for **wearing** that gear. Gear named after a boss is unlocked by beating that boss; you never need it to get in.
- The Bosses tab in the ` menu shows which boss is next for you.
