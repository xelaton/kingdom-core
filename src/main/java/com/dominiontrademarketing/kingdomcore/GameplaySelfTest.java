package com.dominiontrademarketing.kingdomcore;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.dominiontrademarketing.kingdomcore.bestiary.Bestiary;
import com.dominiontrademarketing.kingdomcore.companion.CompanionManager;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.discord.DiscordBridge;
import com.dominiontrademarketing.kingdomcore.economy.Coins;
import com.dominiontrademarketing.kingdomcore.network.ClientSync;
import com.dominiontrademarketing.kingdomcore.npc.NpcEntity;
import com.dominiontrademarketing.kingdomcore.npc.NpcManager;
import com.dominiontrademarketing.kingdomcore.npc.TownNpcs;
import com.dominiontrademarketing.kingdomcore.party.PartyManager;
import com.dominiontrademarketing.kingdomcore.quest.QuestManager;
import com.dominiontrademarketing.kingdomcore.registry.ModEntities;
import com.dominiontrademarketing.kingdomcore.rules.ClassDefinition;
import com.dominiontrademarketing.kingdomcore.rules.QuestDefinition;
import com.dominiontrademarketing.kingdomcore.rules.ShopDefinition;
import com.dominiontrademarketing.kingdomcore.rules.SkillTree;
import com.dominiontrademarketing.kingdomcore.shop.ShopItems;
import com.dominiontrademarketing.kingdomcore.shop.ShopManager;
import com.dominiontrademarketing.kingdomcore.skills.Passives;
import com.dominiontrademarketing.kingdomcore.skills.SkillRegistry;
import com.dominiontrademarketing.kingdomcore.skills.Skills;
import com.mojang.authlib.GameProfile;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * Boot check part 2 (CI only): plays the game's main loops with fake players on a platform over world spawn.
 * Picks every class and buys and casts every skill, buys every shop item, takes and finishes every quest,
 * makes a party, calls a companion, opens the bestiary and every screen, and checks coins move the right way.
 * The server then keeps ticking for a few seconds so delayed skill effects (meteors, arrow rain, bleeds) run too.
 * Fake players aren't in the player list, so things that look players up by name or UUID (party kill sharing,
 * companions following you) still need an in-game play test.
 */
public final class GameplaySelfTest {
    /** Ticks to keep the server running after the casts, so delayed skill effects fire. */
    static final int SETTLE_TICKS = 160;

    private GameplaySelfTest() {}

    /** One feature's result: "OK ..." or "FAIL ...". */
    public record Result(String name, String detail) {
        boolean ok() {
            return detail.startsWith("OK");
        }
    }

    /** Runs every part. Each part is caught on its own so one crash doesn't hide the rest. */
    public static List<Result> run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        boolean spawning = server.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        BlockPos spawn = level.getSharedSpawnPos();
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, spawn.getX(), spawn.getZ());
        BlockPos center = new BlockPos(spawn.getX(), Math.min(ground + 30, level.getMaxBuildHeight() - 20), spawn.getZ());
        platform(level, center);
        FakePlayer hero = FakePlayerFactory.get(level, new GameProfile(UUID.fromString("00000000-0000-0000-0000-00000000c1c1"), "SmokeHero"));
        FakePlayer friend = FakePlayerFactory.get(level, new GameProfile(UUID.fromString("00000000-0000-0000-0000-00000000c1c2"), "SmokeFriend"));
        home(hero, center);
        friend.moveTo(center.getX() + 2.5, center.getY(), center.getZ() + 0.5, 0, 0);

        List<Result> out = new ArrayList<>();
        SCREENS.clear();
        // player levels: no XP (and so no level-up coins) while other parts check exact coin amounts
        com.dominiontrademarketing.kingdomcore.level.Levels.holdForTest = true;
        com.dominiontrademarketing.kingdomcore.network.KingdomPayloads.recorder = GameplaySelfTest::record;
        out.add(part("classes and skills", () -> classesAndSkills(level, hero, center)));
        out.add(part("spin-off classes: locked until earned, trial, free family switch, shared skills, Blood Frenzy, Moonblood, Hex, Nightblood, Affliction, Soul Harvest, Spirit Step, Wild Bond, Oath of Light, Soul Armor",
                () -> spinOffs(level, hero, center)));
        out.add(part("skills indoors and on rough ground: Arrow Rain under ceilings, aim at walls, Piercing Shot, Shadow Step, Earthshatter, Taunt",
                () -> com.dominiontrademarketing.kingdomcore.skills.SkillTerrainSelfTest.run(level, hero, center)));
        out.add(part("coins", () -> coins(hero)));
        out.add(part("shops", () -> shops(level, hero, center)));
        out.add(part("quests and bounties", () -> quests(level, hero, center)));
        out.add(part("every quest objective and daily contract shows where to go (arrow or Where line)", () -> questWhere(level, hero, center)));
        out.add(part("Getting started path: steps, HUD arrow, rewards, skip", () -> starterPath(level, hero, center)));
        out.add(part("town services: repair, cleanse, royal bounty", () -> townServices(level, hero, center)));
        out.add(part("mining: Jeweler sells, cuts, cracks geodes; vein mining, rich ore, ranks, Ore Sense, Frenzy", () -> jeweler(level, hero, center)));
        out.add(part("Gear path: Blacksmith buys tier 1, forges tiers 2-10 behind level and boss gates, Get stronger page", () -> gearPath(level, hero, center)));
        out.add(part("boss ready levels: boss path, level step", () -> bossReadyLevels(hero)));
        out.add(part("tips: once each, gap, buttons work", () -> tips(hero)));
        out.add(part("werewolf and vampire curses, Alchemist cure", () -> curses(level, hero, center)));
        out.add(part("party", () -> party(hero, friend)));
        out.add(part("bank: deposit, withdraw, death loss, interest, /pay, clan bank", () -> bank(level, hero, friend, center)));
        out.add(part("combat: dodge, counter, stagger, heavy attacks, combos, damage numbers",
                () -> com.dominiontrademarketing.kingdomcore.combat.CombatSelfTest.run(level, hero, center)));
        out.add(part("death keeps weapons and equipment only", () -> com.dominiontrademarketing.kingdomcore.rules.KeepGear.selfTest(friend)));
        out.add(part("dungeon death snapshot survives a restart", () -> com.dominiontrademarketing.kingdomcore.dungeon.DungeonManager.keptSelfTest(friend)));
        out.add(part("death grave: items and XP kept safe, compass, only the owner opens it", () -> com.dominiontrademarketing.kingdomcore.qol.Graves.selfTest(friend, hero)));
        out.add(part("loot pouch: pick-up, put in, take out, quests count it", () -> com.dominiontrademarketing.kingdomcore.qol.Pouch.selfTest(hero)));
        out.add(part("potions stack, empty bottles go to the pouch", () -> com.dominiontrademarketing.kingdomcore.qol.PotionStacks.selfTest(hero)));
        out.add(part("personal Vault: put in, stack, store gear, take out, equip, full, expand, mid-fight lock, save", () -> com.dominiontrademarketing.kingdomcore.storage.Vault.selfTest(hero)));
        out.add(part("clan storage: put in from inventory and pouch, Storehouse cap, take out, log, deposit materials", () -> com.dominiontrademarketing.kingdomcore.storage.ClanStorage.selfTest(hero, friend)));
        out.add(part("no hunger: food heals, no eating at full health, out-of-combat regen", () -> com.dominiontrademarketing.kingdomcore.qol.NoHunger.selfTest(hero)));
        out.add(part("lean loot: no vanilla XP orbs, no chicken eggs, no cut item in any enemy/cache/chest loot",
                () -> com.dominiontrademarketing.kingdomcore.qol.LeanLoot.selfTest(level, hero)));
        out.add(part("findable: every enemy can be met and says where it lives, every enemy drop a recipe needs drops on every kill",
                () -> com.dominiontrademarketing.kingdomcore.qol.Findable.selfTest(level, hero)));
        out.add(part("loot notes: one chat line for gear, gems and rare drops, junk stays quiet",
                () -> com.dominiontrademarketing.kingdomcore.qol.LootNotes.selfTest(hero)));
        out.add(part("item magnet pulls nearby loot", () -> com.dominiontrademarketing.kingdomcore.qol.Magnet.selfTest(hero)));
        out.add(part("burn and freeze kills count for the player: credit, raw meat, far drops come to you, burns last in rain", () -> com.dominiontrademarketing.kingdomcore.qol.KillCredit.selfTest(level, hero)));
        out.add(part("daily contracts: progress, coins once, Daily Chest, reset next day", () -> com.dominiontrademarketing.kingdomcore.qol.Contracts.selfTest(hero)));
        out.add(part("optional world events: opt-in only, waves, elite, rewards, fade", () -> com.dominiontrademarketing.kingdomcore.qol.WorldEvents.selfTest(level, hero, friend, center)));
        out.add(part("titles and collections: tiers pay once, titles earned and worn", () -> com.dominiontrademarketing.kingdomcore.qol.Titles.selfTest(hero)));
        out.add(part("wardrobe: costumes bought once, boss and level costumes only when earned, try-on never stays, armor pieces hide",
                () -> com.dominiontrademarketing.kingdomcore.look.Wardrobe.selfTest(hero)));
        out.add(part("profile: own and a friend's, clan, titles, stats, coins kept private", () -> com.dominiontrademarketing.kingdomcore.qol.Profile.selfTest(hero, friend)));
        out.add(part("underground: depth layers, +1 tier deep (not under town), way-out trail", () -> com.dominiontrademarketing.kingdomcore.world.Depths.worldTest(level, center)));
        out.add(part("old land ores: gems, silver and Deepsteel added to land explored before mining (not town, not twice)", () -> com.dominiontrademarketing.kingdomcore.world.OldLandOres.selfTest(level, center)));
        out.add(part("old land: ravines filled back to the ground (not with player blocks in them), marked cave entrances you can walk down", () -> com.dominiontrademarketing.kingdomcore.world.RavineFill.selfTest(level, center)));
        out.add(part("cave entrances: lined walls (no dirt pit), old ones found again from their lamp posts", () -> com.dominiontrademarketing.kingdomcore.world.EntranceRestyle.selfTest(level)));
        out.add(part("cave entrances: far fewer (a gap between them), extra ones closed up without a trace", () -> com.dominiontrademarketing.kingdomcore.world.EntranceRestyle.thinSelfTest(level, center)));
        out.add(part("cave light: glow spots on cave rock (not in the air, not under town), lantern trail from an entrance", () -> com.dominiontrademarketing.kingdomcore.world.CaveLight.selfTest(level, center)));
        out.add(part("wild sites: all 10 generate, guards lock the cache, own share each, journal pages", () -> com.dominiontrademarketing.kingdomcore.wild.WildSelfTest.run(level, hero, friend, center)));
        out.add(part("legendary relics: seven sites build, trials, one holder each, one relic per player, the item stays with its holder, going home, clues, powers",
                () -> com.dominiontrademarketing.kingdomcore.relic.RelicSelfTest.run(level, hero, friend, center)));
        out.add(part("underground finds: Delver's Caches, Miner Camps, Crystal Grottos built in caves (one per square per layer, never under town)", () -> com.dominiontrademarketing.kingdomcore.wild.CaveFinds.worldTest(level, center)));
        out.add(part("player levels: XP, level ups, rewards, stats, powers, name badge, Level screen", () -> com.dominiontrademarketing.kingdomcore.level.LevelSelfTest.run(level, hero)));
        out.add(part("class stats: every class has strengths and a weakness, and each one changes the player", () -> com.dominiontrademarketing.kingdomcore.skills.ClassStatHooks.selfTest(level, hero)));
        out.add(part("companions", () -> companions(level, hero, center)));
        out.add(part("companions tab: name a companion, change its look, shows on the one that is out and on the next call",
                () -> {
                    home(hero, center);
                    return verdict(CompanionManager.selfTestNamesAndLooks(hero), "looks="
                            + Definitions.companions().values().stream().mapToInt(d -> d.looks().size()).sum());
                }));
        out.add(part("companions fight: each one attacks in real AI ticks; Cleric heals and blesses, Vanguard taunts, Alchemist weakens; peaceful mobs left alone",
                () -> companionsFight(level, hero, center)));
        out.add(part("pets: tamed dogs never target or bite players, players can't hurt pets, the town keeps pets, a pet nobody is shown is tracked again",
                () -> com.dominiontrademarketing.kingdomcore.qol.Pets.selfTest(level, hero, friend)));
        out.add(part("mounts: whistle, Stablemaster, buy, coats, knock out", () -> com.dominiontrademarketing.kingdomcore.mount.MountSelfTest.run(level, hero, center)));
        out.add(part("bestiary", () -> bestiary(hero)));
        out.add(part("no kiting: shot melee enemies leap and rush, trolls throw rocks", () -> antiKite(level, hero, center)));
        out.add(part("enemy AI: power scaling, attack turns + wind-ups, pack alert, ledge leap, casters keep distance",
                () -> com.dominiontrademarketing.kingdomcore.enemy.ai.EnemyAiSelfTest.run(level, hero, center)));
        out.add(part("screens and HUD data", () -> screens(level, hero, center)));
        out.add(part("discord bridge off without a config", GameplaySelfTest::discord));
        out.add(part("/ask in game: question reaches Xela's helper, answer becomes chat with clickable commands, helper off is friendly",
                com.dominiontrademarketing.kingdomcore.discord.XelaAsk::selfTest));
        out.add(part("pistons and monsters can't grief protected land", () -> landGuards(level, center)));
        out.add(part("cave spiders find cave mouths", () -> caveMouths(level)));
        out.add(part("town building names", () -> townLabels(level)));
        out.add(part("training dummy: counts player hits, never dies, ignores monsters and falls, heals after a burst",
                () -> com.dominiontrademarketing.kingdomcore.town.TrainingDummy.selfTest(level, hero, center)));
        out.add(part("townsfolk chatter: a villager speaks, bubble over its head, line filled in, bubble goes away",
                () -> com.dominiontrademarketing.kingdomcore.town.TownChatter.selfTest(level, hero, center)));
        out.add(part("every item, mob and effect has a name, model and icon", GameplaySelfTest::assets));
        out.add(part("kingdom book and station screens", () -> kingdomScreens(level, hero)));
        out.add(part("fast travel: map screen, unlocking gates, costs, cooldown, Xaero map clicks", () -> fastTravel(level, hero, center)));
        out.add(part("teleport requests: /tpa, /tpahere, accept, deny, cancel, cooldown", () -> teleportRequests(hero, friend, center)));
        com.dominiontrademarketing.kingdomcore.network.KingdomPayloads.recorder = null;
        com.dominiontrademarketing.kingdomcore.level.Levels.holdForTest = false;
        out.add(part("screens saved for the client layout check", () -> saveScreens()));
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(spawning, server);
        return out;
    }

    private interface Part {
        String run();
    }

    private static Result part(String name, Part part) {
        String detail;
        try {
            detail = part.run();
        } catch (RuntimeException | LinkageError e) {
            KingdomCore.LOGGER.error("Gameplay self test part '{}' threw", name, e);
            detail = "FAIL threw " + e;
        }
        return new Result(name, detail);
    }

    private static String verdict(List<String> bad, String notes) {
        return (bad.isEmpty() ? "OK" : "FAIL " + bad.subList(0, Math.min(25, bad.size())) + (bad.size() > 25 ? " +" + (bad.size() - 25) + " more" : ""))
                + (notes.isEmpty() ? "" : " " + notes);
    }

    // ------------------------------------------------------------ quest guidance

    /**
     * Every objective of every quest (story, bounty, request, companion, mount) and every daily contract can tell a
     * player where to go: quest/QuestWhere has a plan for it, and the HUD step built from it has an arrow or a "Where:"
     * line. Play test 2026-12-18: a companion quest asked for Twilight Forest redcaps and boss scales with no arrow.
     */
    private static String questWhere(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>(com.dominiontrademarketing.kingdomcore.quest.QuestWhere.problems());
        home(hero, center);
        com.dominiontrademarketing.kingdomcore.data.KingdomData data = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(level.getServer());
        int steps = 0;
        for (QuestDefinition q : Definitions.quests().values()) {
            for (int i = 0; i < q.objectives().size(); i++) {
                QuestDefinition.Objective o = q.objectives().get(i);
                var plan = com.dominiontrademarketing.kingdomcore.quest.QuestWhere.plan(o);
                if (plan == null) continue; // already listed by problems()
                if (plan.where().isBlank()) bad.add(q.id() + " #" + (i + 1) + " has an empty Where line");
                if (o.type() == QuestDefinition.ObjectiveType.BOSS || o.type() == QuestDefinition.ObjectiveType.VISIT) continue; // the gate arrow: checked by the quest and boss path parts
                var step = com.dominiontrademarketing.kingdomcore.network.ClientSync.whereStep(hero, data, q.id() + "#" + i, o, "x");
                if (!step.has("x") && (!step.has("where") || step.get("where").getAsString().isBlank()))
                    bad.add(q.id() + " #" + (i + 1) + " HUD step has neither an arrow nor a Where line");
                steps++;
            }
        }
        // The companion quest from the play test: no Twilight Forest-only creatures, and the scales come from a creature.
        QuestDefinition cleric = Definitions.quests().get("cleric");
        if (cleric != null) {
            for (QuestDefinition.Objective o : cleric.objectives()) {
                var plan = com.dominiontrademarketing.kingdomcore.quest.QuestWhere.plan(o);
                if (plan == null || plan.kind() != com.dominiontrademarketing.kingdomcore.quest.QuestWhere.Kind.PREY)
                    bad.add("cleric objective " + o.target() + " isn't a hunt with an arrow");
            }
        }
        // Ore and logs: the block finder points at the nearest one.
        BlockPos ore = center.offset(5, -2, 3);
        net.minecraft.world.level.block.state.BlockState before = level.getBlockState(ore);
        try {
            level.setBlock(ore, Blocks.COAL_ORE.defaultBlockState(), 3);
            BlockPos found = com.dominiontrademarketing.kingdomcore.quest.QuestWhere.find(level, center,
                    s -> s.is(Blocks.COAL_ORE) || s.is(Blocks.DEEPSLATE_COAL_ORE), 8);
            if (found == null) bad.add("block finder missed coal ore 6 blocks away");
            else if (found.distSqr(center) > ore.distSqr(center)) bad.add("block finder found " + found + ", nearer coal ore is at " + ore);
            var coal = new QuestDefinition.Objective(QuestDefinition.ObjectiveType.DELIVER, "minecraft:coal", 4, "Coal", "");
            com.dominiontrademarketing.kingdomcore.quest.QuestWhere.forget(hero.getUUID());
            var step = com.dominiontrademarketing.kingdomcore.network.ClientSync.whereStep(hero, data, "selftest#coal", coal, "Get 4 Coal");
            if (!step.has("x")) bad.add("coal objective has no arrow with coal ore 6 blocks away");
        } finally {
            level.setBlock(ore, before, 3);
            com.dominiontrademarketing.kingdomcore.quest.QuestWhere.forget(hero.getUUID());
        }
        // A shop item points at the NPC who sells it.
        var bread = com.dominiontrademarketing.kingdomcore.quest.QuestWhere.plan(
                new QuestDefinition.Objective(QuestDefinition.ObjectiveType.DELIVER, "minecraft:bread", 4, "Bread", ""));
        if (bread == null || bread.kind() != com.dominiontrademarketing.kingdomcore.quest.QuestWhere.Kind.NPC)
            bad.add("bread isn't pointed at the Market Trader");
        // A quest asking for a creature that never spawns in our wilds is caught.
        if (com.dominiontrademarketing.kingdomcore.quest.QuestWhere.plan(
                new QuestDefinition.Objective(QuestDefinition.ObjectiveType.KILL, "minecraft:enderman", 1, "Endermen", "")) != null)
            bad.add("an objective for endermen (not in our wilds) counted as guided");
        return verdict(bad, steps + " quest steps checked, " + Definitions.contracts().contracts().size() + " contracts");
    }

    // ------------------------------------------------------------ classes and skills

    private static String classesAndSkills(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        List<String> noEffect = new ArrayList<>();
        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID());
        r.coins = 1_000_000;
        int savedLevel = r.level;
        r.level = 50; // every skill tier open by level; the level gate is checked below
        int casts = 0;

        // no Class Master nearby: refused
        Skills.choose(hero, "warrior");
        if (!r.classId.isEmpty()) bad.add("class picked away from the Class Master");

        NpcEntity master = npc(level, center, NpcManager.Role.CLASS_MASTER);
        // spin-off unlocks are checked in their own part; here every class just has to work
        java.util.Set<String> unlocksBefore = new java.util.LinkedHashSet<>(r.classUnlocks);
        Definitions.classes().values().stream().filter(ClassDefinition::spinOff).forEach(c -> r.classUnlocks.add(c.id()));
        try {
            boolean first = true;
            for (ClassDefinition cls : Definitions.classes().values()) {
                long before = r.coins;
                long expected = Skills.switchCost(r, cls);
                Skills.choose(hero, cls.id());
                if (!cls.id().equals(r.classId)) {
                    bad.add(cls.id() + " not picked");
                    continue;
                }
                long switchCost = before - r.coins;
                if (switchCost != expected) bad.add(cls.id() + " switch cost " + switchCost + " expected " + expected);
                if (first && expected != Definitions.economy().classCost("", cls.id())) bad.add("first class isn't free");
                first = false;

                // buy every skill, lowest tier first
                List<ClassDefinition.Skill> skills = new ArrayList<>(cls.skills());
                skills.sort(java.util.Comparator.comparingInt(ClassDefinition.Skill::tier));
                for (ClassDefinition.Skill s : skills) {
                    if (r.skillsFor(cls.id()).contains(s.id())) {
                        // a spin-off's kept base-class skill, bought as the base class: carried over, nothing to pay
                        if (s.from().isEmpty()) bad.add(cls.id() + ":" + s.id() + " known before it was bought");
                        continue;
                    }
                    long coinsBefore = r.coins;
                    int price = SkillTree.cost(cls, r.skillsFor(cls.id()), s.id(), Definitions.economy().tierCosts());
                    Skills.buy(hero, s.id());
                    if (!r.skillsFor(cls.id()).contains(s.id())) bad.add(cls.id() + ":" + s.id() + " not learned");
                    else if (coinsBefore - r.coins != price) bad.add(cls.id() + ":" + s.id() + " cost " + (coinsBefore - r.coins) + " expected " + price);
                }
                Passives.refresh(hero);
                ClientSync.openSkills(hero, true);

                // cast every active at a target dummy right in front
                for (ClassDefinition.Skill s : skills) {
                    if (!s.active()) continue;
                    SkillRegistry.Active active = SkillRegistry.active(s.key(cls.id()));
                    if (active == null) {
                        bad.add(s.key(cls.id()) + " has no code");
                        continue;
                    }
                    home(hero, center);
                    List<Mob> dummies = dummies(level, center);
                    // an ally beside the player, for skills that link or heal a friend
                    Entity ally = ModEntities.COMPANION.get().create(level);
                    if (ally != null) {
                        ally.moveTo(center.getX() + 2.5, center.getY(), center.getZ() + 0.5, 0, 0);
                        level.addFreshEntity(ally);
                    }
                    hero.lookAt(EntityAnchorArgument.Anchor.EYES, dummies.get(0).getEyePosition());
                    float healthBefore = dummies.get(0).getHealth();
                    try {
                        boolean used = active.use(hero);
                        casts++;
                        if (!used) bad.add(s.key(cls.id()) + " refused with a target in front");
                    } catch (RuntimeException e) {
                        KingdomCore.LOGGER.error("Skill {} threw", s.key(cls.id()), e);
                        bad.add(s.key(cls.id()) + " threw " + e);
                    }
                    boolean touched = dummies.stream().anyMatch(d -> !d.isAlive() || d.getHealth() < healthBefore || !d.getActiveEffects().isEmpty()
                            || d.getDeltaMovement().lengthSqr() > 1.0E-4 || d.getRemainingFireTicks() > 0);
                    if (!touched) noEffect.add(s.key(cls.id()));
                    // delayed effects (meteor, arrow rain) still run while the server ticks, just on empty ground
                    dummies.forEach(Entity::discard);
                    if (ally != null) ally.discard();
                }

                // the key slots: a skill on Z fires once, then waits for its cooldown
                String[] slots = r.slotsFor(cls.id());
                String onZ = slots[0];
                if (onZ == null || onZ.isEmpty()) {
                    bad.add(cls.id() + " nothing auto-equipped on Z");
                } else {
                    home(hero, center);
                    List<Mob> dummies = dummies(level, center);
                    hero.lookAt(EntityAnchorArgument.Anchor.EYES, dummies.get(0).getEyePosition());
                    Skills.forget(hero.getUUID());
                    Skills.useSlot(hero, 0);
                    var cd = Skills.cooldowns(hero.getUUID());
                    long now = level.getServer().overworld().getGameTime();
                    if (cd == null || cd.isReady(onZ, now)) bad.add(cls.id() + " Z key started no cooldown for " + onZ);
                    dummies.forEach(Entity::discard);
                }
            }
            // equipping: only known actives go on keys
            ClassDefinition cls = Definitions.classes().get(r.classId);
            if (cls != null) {
                ClassDefinition.Skill passive = cls.skills().stream().filter(s -> !s.active()).findFirst().orElse(null);
                if (passive != null) {
                    Skills.equip(hero, passive.id(), 1);
                    if (passive.id().equals(r.slotsFor(cls.id())[1])) bad.add("passive " + passive.id() + " went on a key");
                }
            }
            // switching back to an earlier class keeps what was bought
            String firstClass = Definitions.classes().keySet().iterator().next();
            Skills.choose(hero, firstClass);
            if (r.skillsFor(firstClass).size() != Definitions.classes().get(firstClass).skills().size()) bad.add("switching back lost skills");
        } finally {
            master.discard();
            home(hero, center);
            r.classUnlocks.clear();
            r.classUnlocks.addAll(unlocksBefore);
        }
        String notes = "casts=" + casts + (noEffect.isEmpty() ? "" : " noVisibleEffectOnDummy=" + noEffect);
        // skill tiers follow player level: a Lv 1 hero can't learn a tier 2 skill even with the tier open by skills
        r.level = 1;
        for (ClassDefinition cls : Definitions.classes().values()) {
            if (!cls.id().equals(r.classId)) continue;
            for (ClassDefinition.Skill s : cls.skills()) {
                if (s.tier() < 2 || Definitions.economy().tierLevel(s.tier()) <= 1) continue;
                java.util.Set<String> owned = r.skillsFor(cls.id());
                boolean had = owned.remove(s.id());
                Skills.buy(hero, s.id());
                if (owned.contains(s.id())) bad.add("Lv 1 learned tier " + s.tier() + " skill " + s.id());
                if (had) owned.add(s.id());
                break;
            }
        }
        r.level = savedLevel;
        return verdict(bad, notes);
    }

    // ------------------------------------------------------------ spin-off classes

    private static String spinOffs(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID());
        String classBefore = r.classId;
        int levelBefore = r.level;
        long time = level.getDayTime();
        java.util.Set<String> unlocks = new java.util.LinkedHashSet<>(r.classUnlocks);
        java.util.Set<String> rare = new java.util.LinkedHashSet<>(r.rareKills);
        java.util.Map<String, Integer> trials = new java.util.LinkedHashMap<>(r.trialKills);
        ClassDefinition berserker = Definitions.classes().get("berserker");
        ClassDefinition werewolf = Definitions.classes().get("werewolf");
        if (berserker == null || werewolf == null) return verdict(List.of("werewolf or berserker class missing"), "");
        NpcEntity master = npc(level, center, NpcManager.Role.CLASS_MASTER);
        net.minecraft.world.entity.monster.Zombie dummy = EntityType.ZOMBIE.create(level);
        try {
            r.coins = 1_000_000;
            r.classUnlocks.clear();
            r.trialKills.clear();
            r.rareKills.clear();
            r.level = 1;
            home(hero, center);
            Skills.choose(hero, "warrior");
            if (!"warrior".equals(r.classId)) bad.add("couldn't pick Warrior");
            for (String id : List.of("charge", "toughness")) {
                if (!r.skillsFor("warrior").contains(id)) Skills.buy(hero, id);
            }

            // locked spin-offs can't be picked, and say what they need
            Skills.choose(hero, "berserker");
            if ("berserker".equals(r.classId)) bad.add("picked the Berserker while locked");
            if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, berserker).size() != 2) bad.add("Berserker should need a level and a trial");

            // the trial counts skill kills as a Warrior, only from its level on
            Mob husk = EntityType.HUSK.create(level);
            husk.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 2.5, 0, 0);
            husk.setNoAi(true);
            level.addFreshEntity(husk);
            com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, husk, 1000f);
            if (r.trialKills.getOrDefault("berserker", 0) != 0) bad.add("trial counted a kill below level " + berserker.unlock().level());
            r.level = berserker.unlock().level();
            husk = EntityType.HUSK.create(level);
            husk.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 2.5, 0, 0);
            husk.setNoAi(true);
            level.addFreshEntity(husk);
            com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, husk, 1000f);
            if (r.trialKills.getOrDefault("berserker", 0) != 1) bad.add("trial didn't count a Warrior skill kill (" + r.trialKills + ")");
            r.trialKills.put("berserker", berserker.unlock().trialKills());
            com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
            if (!r.classUnlocks.contains("berserker")) bad.add("Berserker didn't unlock after the trial");

            // within the family: free, and the Warrior skills it keeps come along
            long coins = r.coins;
            Skills.choose(hero, "berserker");
            if (!"berserker".equals(r.classId)) bad.add("couldn't pick the unlocked Berserker");
            if (r.coins != coins) bad.add("Warrior to Berserker cost " + (coins - r.coins));
            if (!r.skillsFor("berserker").contains("charge")) bad.add("Charge didn't carry over to the Berserker");
            if (!com.dominiontrademarketing.kingdomcore.skills.Abilities.hasPassive(hero, "warrior", "toughness")) bad.add("kept Toughness isn't on as a Berserker");
            if (!"warrior".equals(Definitions.family("berserker"))) bad.add("Berserker isn't in the Warrior family");
            if (com.dominiontrademarketing.kingdomcore.npc.GearPath.sets("berserker").isEmpty()) bad.add("Berserker has no gear path");

            // Blood Frenzy: hurt, the Berserker hits harder
            home(hero, center);
            dummy.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 2.5, 0, 0);
            dummy.setNoAi(true);
            dummy.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
            dummy.setHealth(1000);
            level.addFreshEntity(dummy);
            hero.setHealth(hero.getMaxHealth());
            float h0 = dummy.getHealth();
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 10);
            float full = h0 - dummy.getHealth();
            hero.setHealth(Math.max(1f, hero.getMaxHealth() * 0.1f));
            h0 = dummy.getHealth();
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 10);
            float hurt = h0 - dummy.getHealth();
            if (!(hurt > full * 1.3f)) bad.add("Blood Frenzy: " + full + " at full health, " + hurt + " at 10%");
            hero.setHealth(hero.getMaxHealth());

            // Werewolf: the curse and the Pale Alpha unlock it; it masters the wolf any time
            Skills.choose(hero, "werewolf");
            if ("werewolf".equals(r.classId)) bad.add("picked the Werewolf while locked");
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, com.dominiontrademarketing.kingdomcore.curse.Curses.WEREWOLF);
            com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
            if (r.classUnlocks.contains("werewolf")) bad.add("Werewolf unlocked without the Pale Alpha");
            com.dominiontrademarketing.kingdomcore.skills.SpinOffs.onRareBossKilled(hero, "kingdom_core:pale_alpha");
            if (!r.classUnlocks.contains("werewolf")) bad.add("Werewolf didn't unlock with the curse and the Pale Alpha");
            Skills.choose(hero, "werewolf");
            if (!"werewolf".equals(r.classId)) bad.add("couldn't pick the unlocked Werewolf");
            level.setDayTime(24_000L * 3 + 6_000); // noon
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (!com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("Werewolf class can't turn by day");
            // claws hit like the best weapon in the bag
            hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            hero.getInventory().setItem(8, new ItemStack(Items.IRON_SWORD));
            if (com.dominiontrademarketing.kingdomcore.curse.Curses.clawBonus(hero) < 4f) bad.add("claws don't see the sword in the bag");
            h0 = dummy.getHealth();
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 1);
            float claw = h0 - dummy.getHealth();
            if (claw < 6f) bad.add("Moonblood claws hit for only " + claw);
            // cured: still the wolf's master
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, "");
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (!com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("Werewolf class lost the wolf when the curse was lifted");
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("Y didn't turn the Werewolf back");
            if (!r.classUnlocks.contains("werewolf")) bad.add("lifting the curse took the class away");

            // ---- the Assassin's pair
            ClassDefinition hexblade = Definitions.classes().get("hexblade");
            ClassDefinition vampire = Definitions.classes().get("vampire");
            if (hexblade == null || vampire == null) {
                bad.add("vampire or hexblade class missing");
            } else {
                Skills.choose(hero, "assassin");
                if (!"assassin".equals(r.classId)) bad.add("couldn't pick Assassin");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, hexblade).size() != 2) bad.add("Hexblade should need a level and a trial");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, vampire).size() != 2) bad.add("Vampire should need the curse and the Countess");
                Skills.choose(hero, "hexblade");
                if ("hexblade".equals(r.classId)) bad.add("picked the Hexblade while locked");
                r.trialKills.put("hexblade", hexblade.unlock().trialKills());
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
                if (!r.classUnlocks.contains("hexblade")) bad.add("Hexblade didn't unlock after the trial");
                long before = r.coins;
                Skills.choose(hero, "hexblade");
                if (!"hexblade".equals(r.classId)) bad.add("couldn't pick the unlocked Hexblade");
                if (r.coins != before) bad.add("Assassin to Hexblade cost " + (before - r.coins));
                if (!"assassin".equals(Definitions.family("hexblade"))) bad.add("Hexblade isn't in the Assassin family");

                // Hex: a skill hit hexes, and a hexed enemy takes more from the Hexblade
                hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                hero.setHealth(hero.getMaxHealth());
                dummy.setHealth(1000);
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                dummy.hurt(level.damageSources().playerAttack(hero), 10);
                float plain = h0 - dummy.getHealth();
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 1f);
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                dummy.hurt(level.damageSources().playerAttack(hero), 10);
                float hexed = h0 - dummy.getHealth();
                if (!(hexed > plain * 1.08f)) bad.add("Hex: " + plain + " before, " + hexed + " on a hexed enemy");

                // Vampire: the curse and the Crimson Countess unlock it; it keeps the gifts when cured
                Skills.choose(hero, "vampire");
                if ("vampire".equals(r.classId)) bad.add("picked the Vampire while locked");
                com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, com.dominiontrademarketing.kingdomcore.curse.Curses.VAMPIRE);
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
                if (r.classUnlocks.contains("vampire")) bad.add("Vampire unlocked without the Crimson Countess");
                if (!com.dominiontrademarketing.kingdomcore.curse.Curses.foodHalved(hero)) bad.add("a cursed vampire's food isn't halved any more");
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.onRareBossKilled(hero, "kingdom_core:crimson_countess");
                if (!r.classUnlocks.contains("vampire")) bad.add("Vampire didn't unlock with the curse and the Crimson Countess");
                Skills.choose(hero, "vampire");
                if (!"vampire".equals(r.classId)) bad.add("couldn't pick the unlocked Vampire");
                if (com.dominiontrademarketing.kingdomcore.curse.Curses.foodHalved(hero)) bad.add("Nightblood: food is still halved");
                com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, "");
                hero.setHealth(6f);
                dummy.invulnerableTime = 0;
                dummy.hurt(level.damageSources().playerAttack(hero), 10);
                if (!(hero.getHealth() > 6.5f)) bad.add("Nightblood: a hit healed nothing once the curse was lifted (" + hero.getHealth() + ")");
                level.setDayTime(24_000L * 3 + 6_000); // noon
                hero.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                com.dominiontrademarketing.kingdomcore.curse.Curses.forget(hero.getUUID()); // no dash cooldown left from another part
                com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
                if (hero.getDeltaMovement().lengthSqr() < 0.05) bad.add("Nightblood: no bat dash by day");
                hero.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                com.dominiontrademarketing.kingdomcore.curse.Curses.forget(hero.getUUID());
                if (!com.dominiontrademarketing.kingdomcore.curse.Curses.status(hero).getString().contains("Nightblood")) bad.add("curse status doesn't know the Vampire class");
            }

            // ---- the Mage's pair
            ClassDefinition witch = Definitions.classes().get("witch");
            ClassDefinition necromancer = Definitions.classes().get("necromancer");
            if (witch == null || necromancer == null) {
                bad.add("witch or necromancer class missing");
            } else {
                Skills.choose(hero, "mage");
                if (!"mage".equals(r.classId)) bad.add("couldn't pick Mage");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, witch).size() != 1) bad.add("Witch should need Mother Gloam only");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, necromancer).size() != 2) bad.add("Necromancer should need a level and a trial");
                Skills.choose(hero, "witch");
                if ("witch".equals(r.classId)) bad.add("picked the Witch while locked");
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.onRareBossKilled(hero, "kingdom_core:mother_gloam");
                if (!r.classUnlocks.contains("witch")) bad.add("Witch didn't unlock with Mother Gloam slain");
                long mageCoins = r.coins;
                Skills.choose(hero, "witch");
                if (!"witch".equals(r.classId)) bad.add("couldn't pick the unlocked Witch");
                if (r.coins != mageCoins) bad.add("Mage to Witch cost " + (mageCoins - r.coins));

                // Affliction: a skill hit poisons, and skills hit harder for each bad effect on the target
                dummy.removeAllEffects();
                dummy.setHealth(1000);
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 10f);
                float clean = h0 - dummy.getHealth();
                if (!dummy.hasEffect(net.minecraft.world.effect.MobEffects.WITHER) && !dummy.hasEffect(net.minecraft.world.effect.MobEffects.POISON)) {
                    bad.add("Affliction: a Witch's skill hit left no poison or wither");
                }
                dummy.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WEAKNESS, 200, 0));
                dummy.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 200, 0));
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 10f);
                float afflicted = h0 - dummy.getHealth();
                if (!(afflicted > clean * 1.08f)) bad.add("Affliction: " + clean + " on a clean enemy, " + afflicted + " with three bad effects");
                dummy.removeAllEffects();

                // Necromancer: the trial unlocks it; kills leave souls, and souls make skills hit harder
                r.trialKills.put("necromancer", necromancer.unlock().trialKills());
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
                if (!r.classUnlocks.contains("necromancer")) bad.add("Necromancer didn't unlock after the trial");
                Skills.choose(hero, "necromancer");
                if (!"necromancer".equals(r.classId)) bad.add("couldn't pick the unlocked Necromancer");
                dummy.setHealth(1000);
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 10f);
                float noSouls = h0 - dummy.getHealth();
                for (int i = 0; i < 3; i++) {
                    Mob prey = EntityType.HUSK.create(level);
                    prey.moveTo(center.getX() + 2.5, center.getY(), center.getZ() + 2.5, 0, 0);
                    prey.setNoAi(true);
                    level.addFreshEntity(prey);
                    com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, prey, 1000f);
                }
                int souls = com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.souls(hero);
                if (souls != 3) bad.add("Soul Harvest: 3 kills left " + souls + " souls");
                h0 = dummy.getHealth();
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 10f);
                float withSouls = h0 - dummy.getHealth();
                if (!(withSouls > noSouls * 1.08f)) bad.add("Soul Harvest: " + noSouls + " with no souls, " + withSouls + " with " + souls);
                // Grave Hounds come, belong to the caster, and leave with the class
                SkillRegistry.Active hounds = SkillRegistry.active("necromancer:grave_hounds");
                if (hounds == null || !hounds.use(hero)) bad.add("Grave Hounds refused");
                var pack = level.getEntitiesOfClass(net.minecraft.world.entity.animal.Wolf.class, hero.getBoundingBox().inflate(6),
                        w -> w.getTags().contains("kingdom_core_summoned"));
                if (pack.size() != 3) bad.add("Grave Hounds: " + pack.size() + " hounds for a soul (want 3)");
                if (pack.stream().anyMatch(w -> !hero.getUUID().equals(w.getOwnerUUID()))) bad.add("a Grave Hound isn't the caster's");
                Skills.choose(hero, "mage");
                if (pack.stream().anyMatch(w -> !w.isRemoved())) bad.add("Grave Hounds stayed after leaving the Necromancer class");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.souls(hero) != 0) bad.add("souls stayed after leaving the Necromancer class");
            }

            // ---- the Archer's pair
            ClassDefinition beastmaster = Definitions.classes().get("beastmaster");
            ClassDefinition spiritHunter = Definitions.classes().get("spirit_hunter");
            if (beastmaster == null || spiritHunter == null) {
                bad.add("beastmaster or spirit_hunter class missing");
            } else {
                Skills.choose(hero, "archer");
                if (!"archer".equals(r.classId)) bad.add("couldn't pick Archer");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, spiritHunter).size() != 1) bad.add("Spirit Hunter should need the Hollow Stag only");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, beastmaster).size() != 2) bad.add("Beastmaster should need a level and a trial");
                Skills.choose(hero, "spirit_hunter");
                if ("spirit_hunter".equals(r.classId)) bad.add("picked the Spirit Hunter while locked");
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.onRareBossKilled(hero, "kingdom_core:hollow_stag");
                if (!r.classUnlocks.contains("spirit_hunter")) bad.add("Spirit Hunter didn't unlock with the Hollow Stag slain");
                long archerCoins = r.coins;
                Skills.choose(hero, "spirit_hunter");
                if (!"spirit_hunter".equals(r.classId)) bad.add("couldn't pick the unlocked Spirit Hunter");
                if (r.coins != archerCoins) bad.add("Archer to Spirit Hunter cost " + (archerCoins - r.coins));

                // Spirit Step: Roll makes the hunter untouchable, and the next arrow hit (only that one) is stronger
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.untouchable(hero)) bad.add("Spirit Step: untouchable before rolling");
                SkillRegistry.Active roll = SkillRegistry.active("archer:roll");
                if (roll == null || !roll.use(hero)) bad.add("Roll refused");
                if (!com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.untouchable(hero)) bad.add("Spirit Step: Roll didn't make the Spirit Hunter untouchable");
                hero.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                dummy.removeAllEffects();
                float[] shots = new float[2];
                for (int i = 0; i < 2; i++) {
                    net.minecraft.world.entity.projectile.Arrow shot = new net.minecraft.world.entity.projectile.Arrow(level, hero,
                            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW), null);
                    dummy.setHealth(1000);
                    h0 = dummy.getHealth();
                    dummy.invulnerableTime = 0;
                    dummy.hurt(level.damageSources().arrow(shot, hero), 10f);
                    shots[i] = h0 - dummy.getHealth();
                    shot.discard();
                }
                if (!(shots[0] > shots[1] * 1.2f)) bad.add("Spirit Step: the arrow after a Roll did " + shots[0] + ", the next one " + shots[1]);

                // Beastmaster: the trial unlocks it; the pack comes, hunts what its master hits, and leaves with the class
                r.trialKills.put("beastmaster", beastmaster.unlock().trialKills());
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
                if (!r.classUnlocks.contains("beastmaster")) bad.add("Beastmaster didn't unlock after the trial");
                Skills.choose(hero, "beastmaster");
                if (!"beastmaster".equals(r.classId)) bad.add("couldn't pick the unlocked Beastmaster");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.untouchable(hero)) bad.add("Spirit Step stayed after leaving the Spirit Hunter class");
                SkillRegistry.Active wolfPack = SkillRegistry.active("beastmaster:wolf_pack");
                if (wolfPack == null || !wolfPack.use(hero)) bad.add("Wolf Pack refused");
                var wolves = level.getEntitiesOfClass(net.minecraft.world.entity.animal.Wolf.class, hero.getBoundingBox().inflate(6),
                        w -> w.getTags().contains("kingdom_core_summoned"));
                if (wolves.size() != 2) bad.add("Wolf Pack: " + wolves.size() + " wolves (want 2)");
                if (wolves.stream().anyMatch(w -> !hero.getUUID().equals(w.getOwnerUUID()))) bad.add("a Pack Wolf isn't the caster's");
                dummy.setHealth(1000);
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 1f);
                if (wolves.stream().anyMatch(w -> w.getTarget() != dummy)) bad.add("Wild Bond: the pack didn't go for the enemy its master hit");
                Skills.choose(hero, "archer");
                if (wolves.stream().anyMatch(w -> !w.isRemoved())) bad.add("the Wolf Pack stayed after leaving the Beastmaster class");
            }

            // ---- the Bastion's pair
            ClassDefinition paladin = Definitions.classes().get("paladin");
            ClassDefinition graveKnight = Definitions.classes().get("grave_knight");
            if (paladin == null || graveKnight == null) {
                bad.add("paladin or grave_knight class missing");
            } else {
                Skills.choose(hero, "bastion");
                if (!"bastion".equals(r.classId)) bad.add("couldn't pick Bastion");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, graveKnight).size() != 1) bad.add("Grave Knight should need Ilvrae only");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffs.requirements(hero, paladin).size() != 2) bad.add("Paladin should need a level and a trial");
                Skills.choose(hero, "paladin");
                if ("paladin".equals(r.classId)) bad.add("picked the Paladin while locked");

                // Paladin: the trial unlocks it, and Oath of Light heals on a hit
                r.trialKills.put("paladin", paladin.unlock().trialKills());
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.checkUnlocks(hero);
                if (!r.classUnlocks.contains("paladin")) bad.add("Paladin didn't unlock after the trial");
                long bastionCoins = r.coins;
                Skills.choose(hero, "paladin");
                if (!"paladin".equals(r.classId)) bad.add("couldn't pick the unlocked Paladin");
                if (r.coins != bastionCoins) bad.add("Bastion to Paladin cost " + (bastionCoins - r.coins));
                hero.setHealth(hero.getMaxHealth() * 0.5f);
                float healthBefore = hero.getHealth();
                dummy.removeAllEffects();
                dummy.setHealth(1000);
                dummy.invulnerableTime = 0;
                com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 10f);
                if (!(hero.getHealth() > healthBefore)) bad.add("Oath of Light: a Paladin's hit didn't heal (" + healthBefore + " -> " + hero.getHealth() + ")");
                hero.setHealth(hero.getMaxHealth());

                // Grave Knight: Ilvrae unlocks it; hits build Soul Armor, which leaves with the class
                com.dominiontrademarketing.kingdomcore.skills.SpinOffs.onRareBossKilled(hero, "kingdom_core:ilvrae");
                if (!r.classUnlocks.contains("grave_knight")) bad.add("Grave Knight didn't unlock with Ilvrae slain");
                Skills.choose(hero, "grave_knight");
                if (!"grave_knight".equals(r.classId)) bad.add("couldn't pick the unlocked Grave Knight");
                for (int i = 0; i < 3; i++) {
                    dummy.invulnerableTime = 0;
                    com.dominiontrademarketing.kingdomcore.skills.Abilities.hit(hero, dummy, 1f);
                }
                int armor = com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.soulArmor(hero);
                if (armor != 3) bad.add("Soul Armor: 3 hits gave " + armor + " stacks");
                Skills.choose(hero, "bastion");
                if (com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.soulArmor(hero) != 0) bad.add("Soul Armor stayed after leaving the Grave Knight class");
            }
        } finally {
            com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.clear(hero.getUUID());
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, "");
            master.discard();
            dummy.discard();
            r.classId = classBefore;
            r.level = levelBefore;
            r.classUnlocks.clear();
            r.classUnlocks.addAll(unlocks);
            r.rareKills.clear();
            r.rareKills.addAll(rare);
            r.trialKills.clear();
            r.trialKills.putAll(trials);
            level.setDayTime(time);
            hero.removeAllEffects();
            hero.setHealth(hero.getMaxHealth());
            hero.getInventory().clearContent();
            Passives.refresh(hero);
            home(hero, center);
        }
        return verdict(bad, "");
    }

    /** Three husks (no AI, don't burn) in a row in front of the player. */
    private static List<Mob> dummies(ServerLevel level, BlockPos center) {
        List<Mob> out = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Mob m = EntityType.HUSK.create(level);
            if (m == null) throw new IllegalStateException("no husk");
            m.moveTo(center.getX() + 0.5 + (i - 1) * 1.2, center.getY(), center.getZ() + 3.0, 180, 0);
            m.setNoAi(true);
            m.setPersistenceRequired();
            level.addFreshEntity(m);
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------ coins

    private static String coins(FakePlayer hero) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(hero.server).player(hero.getUUID());
        r.coins = 10;
        if (Coins.spend(hero, 11)) bad.add("spent more than the balance");
        if (r.coins != 10) bad.add("failed spend changed the balance");
        if (!Coins.spend(hero, 10) || r.coins != 0) bad.add("exact spend");
        Coins.give(hero, 25, null);
        if (r.coins != 25) bad.add("give");
        Coins.give(hero, -5, null);
        if (r.coins != 25) bad.add("negative give changed the balance");
        r.coins = Long.MAX_VALUE - 1;
        Coins.give(hero, 1000, null);
        if (r.coins < 0) bad.add("balance overflowed");
        r.coins = 0;
        return verdict(bad, "");
    }

    // ------------------------------------------------------------ shops

    private static String shops(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        int bought = 0;
        for (ShopDefinition shop : Definitions.shops().values()) {
            NpcManager.Role role = NpcManager.Role.byId(shop.npc());
            if (role == null) {
                bad.add(shop.id() + " has no NPC");
                continue;
            }
            // away from the trader: refused, nothing taken
            r.coins = 1_000_000;
            ShopManager.buy(hero, shop.id(), 0, 1);
            if (r.coins != 1_000_000) bad.add(shop.id() + " sold from across the map");

            NpcEntity trader = npc(level, center, role);
            try {
                ShopManager.open(hero, shop.id());
                for (int i = 0; i < shop.entries().size(); i++) {
                    ShopDefinition.Entry e = shop.entries().get(i);
                    hero.getInventory().clearContent();
                    r.coins = 1_000_000;
                    ShopManager.buy(hero, shop.id(), i, 2);
                    Item item = ShopItems.stack(e).getItem();
                    int got = count(hero, item);
                    if (r.coins != 1_000_000 - 2L * e.price()) bad.add(shop.id() + "#" + i + " " + e.item() + " charged " + (1_000_000 - r.coins));
                    if (got != 2 * e.count()) bad.add(shop.id() + "#" + i + " " + e.item() + " gave " + got + " expected " + 2 * e.count());
                    bought++;
                    // too poor: refused, nothing given
                    if (e.price() > 0) {
                        hero.getInventory().clearContent();
                        r.coins = e.price() - 1;
                        ShopManager.buy(hero, shop.id(), i, 1);
                        if (r.coins != e.price() - 1 || count(hero, item) != 0) bad.add(shop.id() + "#" + i + " sold without enough coins");
                    }
                }
                // bag full: the goods land at your feet marked as yours, so they never count toward collections
                for (int i = 0; i < shop.entries().size(); i++) {
                    if (!shop.entries().get(i).item().equals("minecraft:oak_log")) continue;
                    hero.getInventory().clearContent();
                    for (int slot = 0; slot < 36; slot++) hero.getInventory().setItem(slot, new ItemStack(net.minecraft.world.item.Items.BEDROCK, 64));
                    r.coins = 1_000_000;
                    ShopManager.buy(hero, shop.id(), i, 1);
                    var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, hero.getBoundingBox().inflate(4),
                            e -> e.getItem().is(net.minecraft.world.item.Items.OAK_LOG));
                    if (drops.isEmpty()) bad.add("full bag: bought logs weren't dropped");
                    for (var d : drops) {
                        if (!d.saveWithoutId(new net.minecraft.nbt.CompoundTag()).hasUUID("Thrower")) bad.add("bought logs dropped with no owner (would count for collections)");
                        d.discard();
                    }
                    hero.getInventory().clearContent();
                }
                r.coins = 1_000_000;
                ShopManager.buy(hero, shop.id(), shop.entries().size() + 5, 1);
                ShopManager.buy(hero, shop.id(), -1, 1);
                if (r.coins != 1_000_000) bad.add(shop.id() + " charged for an entry that isn't there");
            } finally {
                trader.discard();
                hero.getInventory().clearContent();
            }
        }
        r.coins = 0;
        // bounties pay back market goods at cost, never for profit; and the test's own purchases mustn't cut later bounty pay
        if (com.dominiontrademarketing.kingdomcore.shop.MarketLedger.open(hero) == 0) bad.add("shop purchases weren't written to the market ledger");
        bad.addAll(com.dominiontrademarketing.kingdomcore.shop.MarketLedger.selfTest(hero));
        com.dominiontrademarketing.kingdomcore.shop.MarketLedger.clear(hero);
        return verdict(bad, "bought=" + bought);
    }

    private static int count(FakePlayer p, Item item) {
        int n = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    // ------------------------------------------------------------ quests

    /** Takes and finishes every quest the real way: accept at its NPC, kill real mobs, carry real items, hand in. */
    private static String quests(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID());
        int done = 0;
        int kills = 0;
        for (QuestDefinition quest : Definitions.quests().values()) {
            r.activeQuests.clear();
            r.completedQuests.clear();
            r.bossClears.clear();
            r.questReadyAt.clear();
            hero.getInventory().clearContent();
            if (!quest.requiresQuest().isEmpty()) {
                if (!Definitions.quests().containsKey(quest.requiresQuest())) bad.add(quest.id() + " requires missing quest " + quest.requiresQuest());
                r.completedQuests.add(quest.requiresQuest());
            }
            if (!quest.requiresBoss().isEmpty()) {
                if (Definitions.dungeon(quest.requiresBoss()) == null) bad.add(quest.id() + " requires missing boss " + quest.requiresBoss());
                r.bossClears.add(quest.requiresBoss());
            }
            if (!quest.rewardCompanion().isEmpty() && !Definitions.companions().containsKey(quest.rewardCompanion())) {
                bad.add(quest.id() + " rewards missing companion " + quest.rewardCompanion());
            }
            NpcManager.Role role = NpcManager.Role.byId(quest.giver());
            if (role == null) {
                bad.add(quest.id() + " giver " + quest.giver() + " is not an NPC");
                continue;
            }
            home(hero, center);
            NpcEntity giver = npc(level, center, role);
            try {
                QuestManager.talk(hero, role);
                QuestManager.accept(hero, quest.id());
                if (!r.activeQuests.containsKey(quest.id())) {
                    bad.add(quest.id() + " could not be accepted");
                    continue;
                }
                // Kill-only bounties pay out on the last kill, in the field (QuestManager.autoComplete).
                boolean auto = QuestManager.autoFinishes(quest)
                        && quest.objectives().stream().allMatch(o -> o.type() == QuestDefinition.ObjectiveType.KILL
                                || o.type() == QuestDefinition.ObjectiveType.VISIT);
                QuestDefinition.Objective lastObjective = quest.objectives().isEmpty() ? null : quest.objectives().get(quest.objectives().size() - 1);
                for (QuestDefinition.Objective o : quest.objectives()) {
                    // Every creature a quest sends you after must spawn in our wilds, so the arrow and the hunt helper can
                    // lead you to it (play test 2026-12-18: "How do you find this?" for Twilight Forest redcaps), and every
                    // modded hand-in item must name the creature that drops it.
                    if (!o.hunt().isEmpty()) {
                        var huntType = EntityType.byString(o.hunt());
                        // monsters only: farm animals (the Tanner's cows) live everywhere already
                        if (huntType.isPresent() && huntType.get().getCategory() == net.minecraft.world.entity.MobCategory.MONSTER
                                && com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns.info(huntType.get()) == null)
                            bad.add(quest.id() + " sends players after " + o.hunt() + ", which never spawns in the wilds");
                    }
                    if (o.type() == QuestDefinition.ObjectiveType.DELIVER && !o.target().startsWith("minecraft:") && o.from().isEmpty())
                        bad.add(quest.id() + " asks for " + o.target() + " with no creature that drops it (\"from\")");
                    switch (o.type()) {
                        case KILL -> {
                            var type = EntityType.byString(o.target());
                            if (type.isEmpty()) {
                                bad.add(quest.id() + " kill target " + o.target() + " doesn't exist");
                                break;
                            }
                            for (int i = 0; i < o.count(); i++) {
                                if (auto && o == lastObjective && i == o.count() - 1) {
                                    if (!r.activeQuests.containsKey(quest.id())) bad.add(quest.id() + " finished before the last kill");
                                    com.dominiontrademarketing.kingdomcore.qol.Contracts.settleForTest(hero);
                                    r.coins = 0;
                                }
                                if (!killOne(level, hero, type.get(), center)) {
                                    bad.add(quest.id() + " couldn't kill a " + o.target());
                                    break;
                                }
                                kills++;
                            }
                        }
                        case DELIVER -> {
                            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(o.target()));
                            if (item == Items.AIR) bad.add(quest.id() + " deliver item " + o.target() + " doesn't exist");
                            else hero.getInventory().placeItemBackInInventory(new ItemStack(item, o.count()));
                        }
                        case BOSS -> {
                            if (Definitions.dungeon(o.target()) == null) bad.add(quest.id() + " boss " + o.target() + " doesn't exist");
                            r.bossClears.add(o.target());
                        }
                        case VISIT -> {
                            // a Discover quest: talking to the NPC finishes it on the spot
                            NpcManager.Role who = NpcManager.Role.byId(o.target());
                            if (who == null) bad.add(quest.id() + " visit target " + o.target() + " is not an NPC");
                            else QuestManager.visited(hero, who);
                        }
                    }
                }
                if (auto) {
                    if (r.activeQuests.containsKey(quest.id())) {
                        bad.add(quest.id() + " didn't finish by itself on the last kill " + java.util.Arrays.toString(r.activeQuests.get(quest.id())));
                        continue;
                    }
                    // the last kill can pay its own kill coins on top of the bounty
                    if (r.coins < quest.rewardCoins()) bad.add(quest.id() + " paid " + r.coins + " in the field, expected " + quest.rewardCoins());
                } else {
                    com.dominiontrademarketing.kingdomcore.qol.Contracts.settleForTest(hero);
                    r.coins = 0;
                    // Bounties hand in from anywhere (quest log "Hand in now"): try it away from the board.
                    if (!QuestManager.fieldTurnIn(quest)) QuestManager.talk(hero, role);
                    QuestManager.turnIn(hero, quest.id());
                    if (r.activeQuests.containsKey(quest.id())) {
                        bad.add(quest.id() + " not finished after doing every objective " + java.util.Arrays.toString(r.activeQuests.get(quest.id())));
                        continue;
                    }
                    if (r.coins != quest.rewardCoins()) bad.add(quest.id() + " paid " + r.coins + " expected " + quest.rewardCoins());
                }
                if (!quest.rewardCompanion().isEmpty() && !r.companions.contains(quest.rewardCompanion())) bad.add(quest.id() + " companion not given");
                for (QuestDefinition.Objective o : quest.objectives()) {
                    if (o.type() == QuestDefinition.ObjectiveType.DELIVER && QuestManager.countItem(hero, o.target()) != 0) bad.add(quest.id() + " items not taken");
                }
                // Main story: handing in a part starts the next one by itself (quest/StoryChains).
                QuestDefinition nextPart = com.dominiontrademarketing.kingdomcore.quest.StoryChains.after(quest.id());
                if (nextPart != null && !r.activeQuests.containsKey(nextPart.id())) bad.add(quest.id() + " handed in but the next story part " + nextPart.id() + " didn't start");
                var after = QuestManager.status(hero, r, quest);
                var want = quest.repeatable() && quest.cooldownMinutes() > 0 ? QuestDefinition.Status.COOLDOWN
                        : quest.repeatable() ? QuestDefinition.Status.AVAILABLE : QuestDefinition.Status.DONE;
                if (after != want) bad.add(quest.id() + " status after turn in " + after + " expected " + want);
                // can't hand the same quest in twice
                long coins = r.coins;
                QuestManager.turnIn(hero, quest.id());
                if (r.coins != coins) bad.add(quest.id() + " paid twice");
                done++;
            } finally {
                giver.discard();
            }
        }
        // Venom Tracks: every spider drops an eye while the hero still needs them (person: "can't find enough spiders").
        QuestDefinition venomQuest = Definitions.quests().get("venom_tracks");
        if (venomQuest != null) {
            r.activeQuests.clear();
            r.activeQuests.put("venom_tracks", new int[venomQuest.objectives().size()]);
            hero.getInventory().clearContent();
            home(hero, center);
            AABB around = new AABB(center).inflate(10);
            level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, around).forEach(Entity::discard);
            int need = venomQuest.objectives().get(0).count();
            // Quest tracker (quest/QuestHunt): a spider nearby is what the HUD points at, and it gets a marker.
            if (!"minecraft:spider".equals(venomQuest.objectives().get(0).hunt())) bad.add("venom_tracks doesn't name spiders as the eye source (\"from\")");
            net.minecraft.world.entity.monster.Spider prey = EntityType.SPIDER.create(level);
            if (prey != null) {
                prey.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 6.5, 0, 0);
                prey.setNoAi(true);
                level.addFreshEntity(prey);
                com.dominiontrademarketing.kingdomcore.quest.QuestHunt.scan(hero);
                BlockPos seen = com.dominiontrademarketing.kingdomcore.quest.QuestHunt.lastSeen(hero, EntityType.SPIDER);
                if (seen == null) bad.add("quest tracker didn't find a spider 6 blocks away");
                else if (seen.distSqr(prey.blockPosition()) > 4) bad.add("quest tracker points at " + seen + ", spider is at " + prey.blockPosition());
                if (!com.dominiontrademarketing.kingdomcore.quest.QuestHunt.marked(hero).contains(prey.getId())) bad.add("nearby quest prey has no marker");
                // the marker is for the hunter only: no glow effect that every player would see
                if (prey.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING)) bad.add("quest prey glows for everyone");
                if (!com.dominiontrademarketing.kingdomcore.network.ClientSync.json(hero).contains("\"prey\":[")) bad.add("HUD sync has no prey list");
                var step = com.dominiontrademarketing.kingdomcore.network.ClientSync.huntStep(hero, venomQuest.objectives().get(0), "x");
                if (!step.has("x")) bad.add("hunt step with a spider nearby has no arrow");
                prey.discard();
            }
            BlockPos out = com.dominiontrademarketing.kingdomcore.quest.QuestHunt.outward(level, center, 2);
            BlockPos c0 = com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns.center(level.getServer());
            double outDist = com.dominiontrademarketing.kingdomcore.rules.EnemyRings.distance(out.getX(), out.getZ(), c0.getX(), c0.getZ());
            if (com.dominiontrademarketing.kingdomcore.rules.EnemyRings.tierAt(outDist) != 2) bad.add("'head out' arrow for tier 2 ends " + (int) outDist + " blocks from town");
            for (int i = 0; i < need; i++) {
                killOne(level, hero, EntityType.SPIDER, center);
                // Pick the drops up, as a player walking over them would.
                for (var drop : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, around)) {
                    if (drop.getItem().is(Items.SPIDER_EYE)) hero.getInventory().placeItemBackInInventory(drop.getItem().copy());
                    drop.discard();
                }
            }
            int eyes = QuestManager.countItem(hero, "minecraft:spider_eye");
            if (eyes < need) bad.add("venom_tracks: " + eyes + " spider eyes from " + need + " spiders (should be guaranteed)");
            if (QuestManager.needs(hero, "minecraft:spider_eye")) bad.add("venom_tracks: still needs eyes with " + eyes);
            hero.getInventory().clearContent();
        }
        // bounty limit
        r.activeQuests.clear();
        r.questReadyAt.clear();
        NpcEntity board = npc(level, center, NpcManager.Role.QUEST_BOARD);
        try {
            int held = 0;
            for (QuestDefinition q : Definitions.quests().values()) {
                if (!q.repeatable() || !q.giver().equals("quest_board") || !q.requiresBoss().isEmpty() || !q.requiresQuest().isEmpty()) continue;
                QuestManager.accept(hero, q.id());
                if (r.activeQuests.containsKey(q.id())) held++;
            }
            ClientSync.sync(hero, true);
            snapshot("questlog", "bounties held");
            QuestManager.openBoard(hero);
            if (held != Math.min(QuestManager.MAX_BOUNTIES, held)) bad.add("held " + held + " bounties");
            if (held > QuestManager.MAX_BOUNTIES) bad.add("bounty limit not kept: " + held);
        } finally {
            board.discard();
        }
        // a locked story step can't be taken early
        r.activeQuests.clear();
        r.completedQuests.clear();
        r.bossClears.clear();
        for (QuestDefinition q : Definitions.quests().values()) {
            if (q.requiresQuest().isEmpty() && q.requiresBoss().isEmpty()) continue;
            NpcManager.Role role = NpcManager.Role.byId(q.giver());
            if (role == null) continue;
            NpcEntity giver = npc(level, center, role);
            try {
                QuestManager.accept(hero, q.id());
                if (r.activeQuests.containsKey(q.id())) bad.add(q.id() + " taken while locked");
            } finally {
                giver.discard();
            }
            r.activeQuests.clear();
        }
        // HUD next step: on a story quest it is that quest's step (with its hint), and the Naga is never suggested
        // before its story chain is done.
        String savedClass = r.classId;
        int savedStarter = r.starterStep;
        try {
            ClassDefinition anyClass = Definitions.classes().values().iterator().next();
            r.classId = anyClass.id();
            // past the Getting started path (its own part checks that), so the HUD shows quest steps
            r.starterStep = com.dominiontrademarketing.kingdomcore.rules.StarterSteps.STEPS.size();
            com.dominiontrademarketing.kingdomcore.npc.Waypoints.clear(hero);
            if (r.skillsFor(anyClass.id()).isEmpty()) r.skillsFor(anyClass.id()).add("hud_goal_check");
            r.activeQuests.clear();
            r.completedQuests.clear();
            r.bossClears.clear();
            QuestDefinition venom = Definitions.quests().get("venom_tracks");
            if (venom != null) {
                r.activeQuests.put(venom.id(), new int[venom.objectives().size()]);
                com.google.gson.JsonObject goal = hudGoal(hero);
                String want = venom.objectives().get(0).hint();
                if (want.isEmpty()) bad.add("venom_tracks objective has no hint");
                String got = goal.get("text").getAsString();
                // the main story step is labelled with its place in the chain (quest/StoryChains)
                if (!got.startsWith("Naga story 1/")) bad.add("HUD step on venom_tracks has no story label: '" + got + "'");
                got = got.replaceFirst("^Naga story \\d+/\\d+: ", "");
                // Near town the tracker points out to the spiders' lands instead (quest/QuestHunt), with an arrow.
                boolean outward = got.startsWith("Leave town") || got.startsWith("Head out");
                if (!want.equals(got) && !outward) bad.add("HUD step on venom_tracks is '" + got + "', expected '" + want + "'");
                if (outward && !goal.has("x")) bad.add("HUD step on venom_tracks says '" + got + "' but has no arrow");
                if (!goal.has("quest")) bad.add("HUD step on venom_tracks isn't tied to the quest");
                r.activeQuests.clear();
            }
            String idle = hudGoal(hero).get("text").getAsString();
            if (idle.contains("Defeat the Naga")) bad.add("HUD sends a new player at the Naga before its story: '" + idle + "'");
            if (!idle.contains("Venom Tracks")) bad.add("HUD doesn't point a player with no quests at the main story: '" + idle + "'");
            var chains = com.dominiontrademarketing.kingdomcore.quest.StoryChains.chains();
            if (chains.isEmpty() || !chains.get(0).quests().equals(List.of("venom_tracks", "swamp_scout_recon", "the_poison_coil", "slay_the_naga")))
                bad.add("Naga story chain is " + chains);
            // every boss has its own story after the Naga's, each starting right after the boss quest before it
            for (var d : com.dominiontrademarketing.kingdomcore.quest.BossPath.order()) {
                if (chains.stream().noneMatch(c -> c.boss().equals(d.id()))) bad.add("no story chain leads to the " + d.id());
            }
            for (int ci = 1; ci < chains.size(); ci++) {
                var prev = chains.get(ci - 1);
                QuestDefinition first = Definitions.quests().get(chains.get(ci).quests().get(0));
                String prevEnd = prev.quests().get(prev.quests().size() - 1);
                if (first == null || !prevEnd.equals(first.requiresQuest()))
                    bad.add(chains.get(ci).title() + " doesn't start after " + prevEnd);
                var started = com.dominiontrademarketing.kingdomcore.quest.StoryChains.after(prevEnd);
                if (started == null || first == null || !started.id().equals(first.id()))
                    bad.add("after " + prevEnd + " the story goes to " + (started == null ? "nothing" : started.id()));
            }
            // The story lock (rules/StoryLock, person 2026-12-18): every boss fight is sealed until the lead-up parts of
            // its story are handed in, the sealed gate names the next part, and a boss already beaten stays open.
            {
                var savedDone = new java.util.HashSet<>(r.completedQuests);
                var savedClears = new java.util.HashSet<>(r.bossClears);
                try {
                    for (var c : chains) {
                        var def = Definitions.dungeon(c.boss());
                        if (def == null) continue;
                        if (c.parts() < 2) bad.add(c.title() + " has no lead-up quest, so nothing locks the fight");
                        r.completedQuests.clear();
                        r.bossClears.clear();
                        var sealed = com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(hero, def);
                        QuestDefinition firstPart = Definitions.quests().get(c.quests().get(0));
                        if (sealed == null) bad.add("the " + c.boss() + " fight is open with none of its story done");
                        else if (firstPart != null && !sealed.getString().contains(firstPart.name()))
                            bad.add("sealed " + c.boss() + " gate doesn't name " + firstPart.name() + ": '" + sealed.getString() + "'");
                        if (c.parts() >= 2) {
                            r.completedQuests.addAll(c.quests().subList(0, c.parts() - 2));
                            var almost = com.dominiontrademarketing.kingdomcore.quest.StoryChains.blocking(r, c.boss());
                            if (almost == null || !almost.id().equals(c.quests().get(c.parts() - 2)))
                                bad.add("the " + c.boss() + " fight opens with a story part still to do");
                            r.completedQuests.add(c.quests().get(c.parts() - 2));
                            if (com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(hero, def) != null)
                                bad.add("the " + c.boss() + " fight is still sealed after its whole lead-up story");
                        }
                        r.completedQuests.clear();
                        r.bossClears.add(c.boss());
                        if (com.dominiontrademarketing.kingdomcore.quest.StoryChains.lockedMessage(hero, def) != null)
                            bad.add("the " + c.boss() + " fight is sealed for a player who already beat it");
                    }
                } finally {
                    r.completedQuests.clear();
                    r.completedQuests.addAll(savedDone);
                    r.bossClears.clear();
                    r.bossClears.addAll(savedClears);
                }
            }
            // Quest log groups (quest/QuestGuide): every quest sorts into a kind, and a new player is pointed at the story.
            java.util.Map<String, String> kinds = java.util.Map.of("venom_tracks", "story", "zombie_cull", "bounty",
                    "bread_for_the_watch", "request", "stable_moss_pup", "mount", "alchemist", "companion");
            kinds.forEach((id, kind) -> {
                QuestDefinition q = Definitions.quests().get(id);
                if (q != null && !com.dominiontrademarketing.kingdomcore.quest.QuestGuide.category(q).equals(kind))
                    bad.add(id + " sorted as " + com.dominiontrademarketing.kingdomcore.quest.QuestGuide.category(q) + ", expected " + kind);
            });
            QuestDefinition nagaQ = Definitions.quests().get("slay_the_naga");
            if (nagaQ != null && !com.dominiontrademarketing.kingdomcore.quest.QuestGuide.area(nagaQ).startsWith("Boss dungeon"))
                bad.add("slay_the_naga area is '" + com.dominiontrademarketing.kingdomcore.quest.QuestGuide.area(nagaQ) + "'");
            QuestDefinition cull = Definitions.quests().get("zombie_cull");
            if (cull != null && !com.dominiontrademarketing.kingdomcore.quest.QuestGuide.area(cull).contains("blocks from town"))
                bad.add("zombie_cull area is '" + com.dominiontrademarketing.kingdomcore.quest.QuestGuide.area(cull) + "'");
            var next = com.dominiontrademarketing.kingdomcore.quest.QuestGuide.next(hero, r);
            QuestDefinition storyNow = com.dominiontrademarketing.kingdomcore.quest.StoryChains.current(r);
            if (r.activeQuests.isEmpty() && storyNow != null && QuestManager.status(hero, r, storyNow) == QuestDefinition.Status.AVAILABLE
                    && (next == null || !next.id().equals(storyNow.id())))
                bad.add("quest log's 'Next' for a new player is " + (next == null ? "nothing" : next.id()) + ", not the main story");
            // Boss path (quest/BossPath): every boss in order, the Naga first and current for a new player, with its
            // four story parts as the road to the fight and one button for the next step.
            if (r.bossClears.isEmpty()) {
                com.google.gson.JsonObject path = com.dominiontrademarketing.kingdomcore.quest.BossPath.json(hero);
                var list = path.getAsJsonArray("bosses");
                if (list.size() != Definitions.dungeons().size()) bad.add("boss path shows " + list.size() + " of " + Definitions.dungeons().size() + " bosses");
                if (!path.has("current") || !path.get("current").getAsString().equals("naga")) bad.add("boss path current is " + path.get("current"));
                var first = list.get(0).getAsJsonObject();
                if (!first.get("state").getAsString().equals("current")) bad.add("boss path: the Naga isn't current");
                // the "Get to Lv 10" step (fix #10), then the four story parts
                if (first.getAsJsonArray("steps").size() != 5) bad.add("boss path: Naga road has " + first.getAsJsonArray("steps").size() + " steps");
                if (!first.has("action")) bad.add("boss path: no next-step button for the Naga");
                if (first.getAsJsonArray("unlocks").isEmpty()) bad.add("boss path: the Naga unlocks nothing");
                var naUnlocks = com.dominiontrademarketing.kingdomcore.quest.BossPath.unlockLines("naga");
                if (naUnlocks.stream().noneMatch(l -> l.contains("gear")) || naUnlocks.stream().noneMatch(l -> l.contains("expedition")))
                    bad.add("first-clear 'Unlocked' list for the Naga misses gear or the expedition: " + naUnlocks);
                if (!list.get(1).getAsJsonObject().get("state").getAsString().equals("locked")) bad.add("boss path: boss 2 isn't locked");
            }
            QuestDefinition naga = Definitions.quests().get("slay_the_naga");
            if (naga != null) {
                r.activeQuests.put(naga.id(), new int[naga.objectives().size()]);
                com.google.gson.JsonObject goal = hudGoal(hero);
                if (!goal.get("text").getAsString().contains("Naga")) bad.add("HUD step on slay_the_naga is '" + goal.get("text").getAsString() + "'");
                if (KingdomData.get(level.getServer()).gates().containsKey("naga") && !goal.has("x") && !goal.has("elsewhere")) bad.add("HUD step on slay_the_naga has no place");
            }
        } finally {
            r.skillsFor(r.classId).remove("hud_goal_check");
            r.classId = savedClass;
            r.starterStep = savedStarter;
        }
        r.activeQuests.clear();
        r.completedQuests.clear();
        r.bossClears.clear();
        r.coins = 0;
        hero.getInventory().clearContent();
        return verdict(bad, "quests=" + done + "/" + Definitions.quests().size() + " kills=" + kills);
    }

    // ------------------------------------------------------------ getting started

    /** A new player walks the whole Getting started path: each step finishes on its own, pays once, and moves the HUD on. */
    private static String starterPath(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID());
        var steps = com.dominiontrademarketing.kingdomcore.rules.StarterSteps.STEPS;
        String savedClass = r.classId;
        ClassDefinition cls = Definitions.classes().values().iterator().next();
        java.util.Set<String> savedSkills = new java.util.LinkedHashSet<>(r.skillsFor(cls.id()));
        try {
            r.classId = "";
            r.skillsFor(cls.id()).clear();
            r.starterStep = 0;
            r.starterKills = 0;
            r.coins = 0;
            r.activeQuests.clear();
            r.completedQuests.clear();
            r.bossClears.clear();
            com.dominiontrademarketing.kingdomcore.npc.Waypoints.clear(hero);
            hero.getInventory().clearContent();

            com.google.gson.JsonObject goal = hudGoal(hero);
            if (!goal.has("path")) bad.add("a new player's HUD has no Getting started step: '" + goal.get("text").getAsString() + "'");
            else if (!goal.get("text").getAsString().equals(steps.get(0).text())) bad.add("first step on the HUD is '" + goal.get("text").getAsString() + "'");
            if (!goal.has("reward") || goal.get("reward").getAsString().isEmpty()) bad.add("HUD step shows no reward");
            if (data.npcs().containsKey(NpcManager.Role.CLASS_MASTER.id()) && !goal.has("x") && !goal.has("elsewhere")) bad.add("pick-a-class step has no arrow");
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.check(hero);
            if (r.starterStep != 0) bad.add("step 1 finished without a class");
            // the guide as a new player sees it (the longest version), for the client layout check
            ClientSync.openGuide(hero);
            if (data.clanOf(hero.getUUID()) == null) com.dominiontrademarketing.kingdomcore.kingdom.KingdomBook.open(hero, "build");

            r.classId = cls.id();
            expectStep(hero, r, 1, "picking a class", bad);
            if (cls.skills().isEmpty()) bad.add("class " + cls.id() + " has no skills");
            else r.skillsFor(cls.id()).add(cls.skills().get(0).id());
            expectStep(hero, r, 2, "learning a skill", bad);

            for (int i = 0; i < com.dominiontrademarketing.kingdomcore.rules.StarterSteps.HUNT_KILLS - 1; i++) {
                com.dominiontrademarketing.kingdomcore.quest.StarterPath.countKill(hero);
            }
            expectStep(hero, r, 2, "one kill short of the hunt", bad);
            if (!hudGoal(hero).get("text").getAsString().contains((com.dominiontrademarketing.kingdomcore.rules.StarterSteps.HUNT_KILLS - 1) + "/")) {
                bad.add("hunt step doesn't show the count: '" + hudGoal(hero).get("text").getAsString() + "'");
            }
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.countKill(hero);
            expectStep(hero, r, 3, "hunting", bad);
            if (hero.getInventory().countItem(Items.COOKED_BEEF) < 1) bad.add("hunt reward item missing");

            QuestDefinition bounty = Definitions.quests().values().stream().filter(QuestDefinition::repeatable).findFirst().orElse(null);
            if (bounty == null) bad.add("no bounty quest for the bounty step");
            else r.activeQuests.put(bounty.id(), new int[bounty.objectives().size()]);
            expectStep(hero, r, 4, "taking a bounty", bad);

            QuestDefinition story = Definitions.quests().get(com.dominiontrademarketing.kingdomcore.rules.StarterSteps.FIRST_STORY);
            if (story == null) bad.add("story quest " + com.dominiontrademarketing.kingdomcore.rules.StarterSteps.FIRST_STORY + " is missing");
            else r.activeQuests.put(story.id(), new int[story.objectives().size()]);
            net.minecraft.core.GlobalPos gate = data.gates().get(com.dominiontrademarketing.kingdomcore.rules.StarterSteps.FIRST_BOSS);
            // with no Naga gate built (the boot check's bare world) the scout step is skipped rather than pointing nowhere
            expectStep(hero, r, gate != null ? 5 : steps.size(), "starting the story", bad);
            if (gate != null && gate.dimension().equals(level.dimension())) {
                goal = hudGoal(hero);
                if (!goal.has("x")) bad.add("scout step has no arrow to the Naga's gate");
                if (hero.blockPosition().distSqr(gate.pos()) > 40 * 40) expectStep(hero, r, 5, "being far from the gate", bad);
                hero.moveTo(gate.pos().getX() + 0.5, gate.pos().getY(), gate.pos().getZ() + 0.5, 0, 0);
            }
            expectStep(hero, r, steps.size(), "scouting the gate", bad);
            if (r.coins != com.dominiontrademarketing.kingdomcore.rules.StarterSteps.totalCoins()) {
                bad.add("path paid " + r.coins + " coins, expected " + com.dominiontrademarketing.kingdomcore.rules.StarterSteps.totalCoins());
            }
            if (hudGoal(hero).has("path")) bad.add("HUD still shows Getting started after the last step");
            long paid = r.coins;
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.check(hero);
            if (r.coins != paid) bad.add("finished path paid again");

            // skip and restart
            r.starterStep = 2;
            r.starterKills = 0;
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.skip(hero);
            if (!com.dominiontrademarketing.kingdomcore.quest.StarterPath.finished(r)) bad.add("skip didn't end the path");
            r.activeQuests.clear();
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.restart(hero);
            if (r.starterStep != 2) bad.add("restart went to step " + r.starterStep + ", expected the hunt (2)");
            if (r.coins != paid) bad.add("restart paid coins");
            // veterans who beat the Naga skip it
            r.bossClears.add(com.dominiontrademarketing.kingdomcore.rules.StarterSteps.FIRST_BOSS);
            com.dominiontrademarketing.kingdomcore.quest.StarterPath.check(hero);
            if (!com.dominiontrademarketing.kingdomcore.quest.StarterPath.finished(r) || r.coins != paid) bad.add("Naga beaten: path not skipped quietly");
        } finally {
            r.classId = savedClass;
            r.skillsFor(cls.id()).clear();
            r.skillsFor(cls.id()).addAll(savedSkills);
            r.activeQuests.clear();
            r.completedQuests.clear();
            r.bossClears.clear();
            r.coins = 0;
            r.starterKills = 0;
            hero.getInventory().clearContent();
            home(hero, center);
        }
        return verdict(bad, "steps=" + steps.size() + " coins=" + com.dominiontrademarketing.kingdomcore.rules.StarterSteps.totalCoins());
    }

    private static void expectStep(FakePlayer hero, PlayerRecord r, int want, String after, List<String> bad) {
        com.dominiontrademarketing.kingdomcore.quest.StarterPath.check(hero);
        if (r.starterStep != want) bad.add("after " + after + " the path is on step " + r.starterStep + ", expected " + want);
    }

    private static com.google.gson.JsonObject hudGoal(FakePlayer hero) {
        return com.google.gson.JsonParser.parseString(ClientSync.json(hero)).getAsJsonObject().getAsJsonObject("goal");
    }

    /** Spawns one mob and kills it with a player hit, so the real death events run. */
    private static boolean killOne(ServerLevel level, FakePlayer hero, EntityType<?> type, BlockPos center) {
        Entity e = type.create(level);
        if (!(e instanceof LivingEntity living)) {
            if (e != null) e.discard();
            return false;
        }
        living.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 3.5, 0, 0);
        if (living instanceof Mob mob) mob.setNoAi(true);
        level.addFreshEntity(living);
        for (int i = 0; i < 5 && living.isAlive(); i++) {
            living.invulnerableTime = 0;
            living.hurt(hero.damageSources().playerAttack(hero), Math.max(1000f, living.getMaxHealth() * 2));
        }
        boolean dead = !living.isAlive();
        if (!living.isRemoved()) living.discard();
        // slimes split: clear the little ones
        level.getEntities((Entity) null, new AABB(center).inflate(8), x -> x.getType() == type).forEach(Entity::discard);
        return dead;
    }

    // ------------------------------------------------------------ town services

    private static String townServices(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        home(hero, center);
        // /quest, /blacksmith ...: land next to the NPC, facing it
        {
            var npcs = KingdomData.get(level.getServer()).npcs();
            var role = NpcManager.Role.BLACKSMITH;
            var saved = npcs.get(role.id());
            try {
                npcs.put(role.id(), net.minecraft.core.GlobalPos.of(level.dimension(), center));
                hero.teleportTo(level, center.getX() + 40.5, center.getY(), center.getZ() + 0.5, 0f, 0f);
                com.dominiontrademarketing.kingdomcore.travel.Travel.toNpc(hero, role);
                double dist = Math.sqrt(hero.distanceToSqr(center.getX() + 0.5, center.getY(), center.getZ() + 0.5));
                if (dist > 4.5) bad.add("/blacksmith landed " + Math.round(dist) + " blocks from the NPC");
                if (!com.dominiontrademarketing.kingdomcore.travel.Travel.NPC_COMMANDS.containsKey("quest")) bad.add("no /quest command");
            } finally {
                if (saved != null) npcs.put(role.id(), saved);
                else npcs.remove(role.id());
                home(hero, center);
            }
        }

        // Blacksmith: gear never wears out, so nothing needs (or costs) a repair
        NpcEntity smith = npc(level, center, NpcManager.Role.BLACKSMITH);
        try {
            ItemStack sword = new ItemStack(Items.IRON_SWORD);
            hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, sword);
            sword.hurtAndBreak(100, hero, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
            if (sword.getDamageValue() != 0) bad.add("sword wore out");
            r.coins = 100_000;
            com.dominiontrademarketing.kingdomcore.npc.TownNpcs.repair(hero, false);
            com.dominiontrademarketing.kingdomcore.npc.TownNpcs.repair(hero, true);
            if (r.coins != 100_000) bad.add("charged for a repair");
            hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            bad.addAll(com.dominiontrademarketing.kingdomcore.qol.Salvage.selfTest(hero));
            bad.addAll(com.dominiontrademarketing.kingdomcore.npc.Reforge.selfTest(hero));
            var silverWolf = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.WEREWOLF.get().create(level);
            var silverBandit = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.ROAD_BANDIT.get().create(level);
            if (silverWolf == null || silverBandit == null) bad.add("silver bane: could not make test enemies");
            else bad.addAll(com.dominiontrademarketing.kingdomcore.enemy.SilverBane.selfTest(hero, silverWolf, silverBandit));
        } finally {
            smith.discard();
            hero.getInventory().clearContent();
        }

        // Alchemist: poison and slowness removed for coins, good effects kept
        NpcEntity alchemist = npc(level, center, NpcManager.Role.ALCHEMIST);
        try {
            hero.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.POISON, 600));
            hero.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 600));
            hero.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 600));
            r.coins = 100_000;
            com.dominiontrademarketing.kingdomcore.npc.TownNpcs.cleanse(hero);
            if (hero.hasEffect(net.minecraft.world.effect.MobEffects.POISON) || hero.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)) bad.add("not cleansed");
            if (!hero.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION)) bad.add("cleanse took a good effect");
            if (r.coins != 100_000 - Definitions.town().cleanseCost()) bad.add("cleanse cost " + (100_000 - r.coins));
        } finally {
            alchemist.discard();
            hero.removeAllEffects();
        }

        // King: one royal bounty per beaten boss, paid once
        NpcEntity king = npc(level, center, NpcManager.Role.KING);
        int claimed = 0;
        try {
            r.bossClears.clear();
            for (var e : Definitions.bestiary().values()) {
                if (e.kingBounty() <= 0) continue;
                r.coins = 0;
                com.dominiontrademarketing.kingdomcore.npc.TownNpcs.claimBounty(hero, e.id());
                if (r.coins != 0) bad.add(e.id() + " bounty paid before the boss was beaten");
                r.bossClears.add(e.dungeon());
                com.dominiontrademarketing.kingdomcore.npc.TownNpcs.claimBounty(hero, e.id());
                if (r.coins != e.kingBounty()) bad.add(e.id() + " bounty paid " + r.coins + " expected " + e.kingBounty());
                com.dominiontrademarketing.kingdomcore.npc.TownNpcs.claimBounty(hero, e.id());
                if (r.coins != e.kingBounty()) bad.add(e.id() + " bounty paid twice");
                claimed++;
            }
        } finally {
            king.discard();
            r.bossClears.clear();
            r.coins = 0;
        }
        return verdict(bad, "royalBounties=" + claimed);
    }

    // ------------------------------------------------------------ party

    private static String party(FakePlayer a, FakePlayer b) {
        List<String> bad = new ArrayList<>();
        PartyManager.invite(a, b);
        if (PartyManager.sameParty(a.getUUID(), b.getUUID())) bad.add("in a party before accepting");
        if (!a.getUUID().equals(PartyManager.pendingInviteFrom(b))) bad.add("invite not pending");
        PartyManager.accept(b);
        if (!PartyManager.sameParty(a.getUUID(), b.getUUID())) bad.add("accept did not join");
        if (!PartyManager.isLeader(a)) bad.add("inviter is not leader");
        if (PartyManager.members(a.getUUID()).size() != 2) bad.add("members " + PartyManager.members(a.getUUID()).size());
        // where your mates are, for the outline, markers and map faces (party/MatesSync)
        {
            var mates = com.dominiontrademarketing.kingdomcore.party.MatesSync.json(a, id -> id.equals(b.getUUID()) ? b : null);
            if (mates.size() != 1) bad.add("mates list has " + mates.size() + " entries, expected the one party mate");
            else {
                var m = mates.get(0).getAsJsonObject();
                if (!"party".equals(m.get("kind").getAsString())) bad.add("mate kind " + m.get("kind"));
                if (!b.getUUID().toString().equals(m.get("id").getAsString())) bad.add("mate id is not the friend");
                if (Math.abs(m.get("x").getAsDouble() - b.getX()) > 0.1) bad.add("mate x " + m.get("x") + " vs " + b.getX());
            }
            if (!com.dominiontrademarketing.kingdomcore.party.MatesSync.json(a, id -> null).isEmpty()) bad.add("offline mate listed");
        }
        PartyManager.invite(a, a);
        PartyManager.hud(a);
        PartyManager.openScreen(a, "Party", "minecraft:writable_book", List.of());

        // a friend's kill: kill coins for the party mate too (Level XP is shared by Levels; no vanilla XP)
        {
            var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(a.serverLevel());
            if (zombie == null) {
                bad.add("no zombie for the party share check");
            } else {
                zombie.moveTo(a.getX() + 2, a.getY(), a.getZ(), 0, 0);
                PlayerRecord rb = KingdomData.get(a.server).player(b.getUUID());
                long coinsBefore = rb.coins;
                int xpBefore = b.totalExperience;
                PartyManager.shareKill(a, zombie, b);
                zombie.discard();
                int wantCoins = (int) Math.round(Definitions.economy().mobKillCoins() * Definitions.town().partyCoinShare());
                if (rb.coins - coinsBefore != wantCoins) bad.add("party mate got " + (rb.coins - coinsBefore) + " kill coins, expected " + wantCoins);
                if (b.totalExperience != xpBefore) bad.add("party mate got vanilla XP from a friend's kill (vanilla XP is cut)");
            }
        }

        // shared loot: a friend gets their own roll of a kill straight into their bag, once per kill
        {
            var cow = net.minecraft.world.entity.EntityType.COW.create(a.serverLevel());
            if (cow == null) {
                bad.add("no cow for the shared loot check");
            } else {
                cow.moveTo(a.getX() + 2, a.getY(), a.getZ(), 0, 0);
                int before = b.getInventory().countItem(net.minecraft.world.item.Items.BEEF);
                var source = a.damageSources().playerAttack(a);
                com.dominiontrademarketing.kingdomcore.qol.SharedLoot.claim(cow, a.getUUID());
                com.dominiontrademarketing.kingdomcore.qol.SharedLoot.share(cow, source, a);
                com.dominiontrademarketing.kingdomcore.qol.SharedLoot.share(cow, source, b);
                int got = b.getInventory().countItem(net.minecraft.world.item.Items.BEEF) - before;
                com.dominiontrademarketing.kingdomcore.qol.SharedLoot.share(cow, source, b);
                int again = b.getInventory().countItem(net.minecraft.world.item.Items.BEEF) - before - got;
                cow.discard();
                if (got < 1) bad.add("party mate got no shared loot from a kill");
                if (again != 0) bad.add("party mate rolled the same kill twice");
                if (a.getInventory().countItem(net.minecraft.world.item.Items.BEEF) > 0) bad.add("killer got a shared roll on top of the drops");
                b.getInventory().clearOrCountMatchingItems(st -> st.is(net.minecraft.world.item.Items.BEEF), -1, b.inventoryMenu.getCraftSlots());
                // the leather of that roll went to the mate's pouch (qol/Pouch.give); leave it as it was
                com.dominiontrademarketing.kingdomcore.qol.Pouch.take(b, "minecraft:leather", Long.MAX_VALUE);
            }
        }

        // no friendly fire, from a hit or a skill projectile
        var hit = new LivingIncomingDamageEvent(b, new DamageContainer(a.damageSources().playerAttack(a), 4f));
        NeoForge.EVENT_BUS.post(hit);
        if (!hit.isCanceled()) bad.add("party member could hurt a friend");

        PartyManager.leave(b);
        if (PartyManager.sameParty(a.getUUID(), b.getUUID())) bad.add("still in party after leaving");
        if (PartyManager.inParty(a)) bad.add("party of one left behind");
        var after = new LivingIncomingDamageEvent(b, new DamageContainer(a.damageSources().playerAttack(a), 4f));
        NeoForge.EVENT_BUS.post(after);
        String notes = "friendlyFireAfterLeaving=" + (after.isCanceled() ? "blocked" : "allowed");

        // kick (by name: the name comes from the server's list of players who have joined)
        if (a.server.getProfileCache() != null) a.server.getProfileCache().add(b.getGameProfile());
        PartyManager.invite(a, b);
        PartyManager.accept(b);
        PartyManager.kick(a, "SmokeFriend");
        if (PartyManager.sameParty(a.getUUID(), b.getUUID())) bad.add("kick did not remove");
        PartyManager.decline(b);

        // welcome kit: 32 bread, once
        PlayerRecord ra = KingdomData.get(a.server).player(a.getUUID());
        ra.starterKits.remove("welcome");
        int breadBefore = a.getInventory().countItem(net.minecraft.world.item.Items.BREAD);
        if (!com.dominiontrademarketing.kingdomcore.skills.Skills.giveWelcomeKit(a, ra)) bad.add("welcome kit not given");
        int bread = a.getInventory().countItem(net.minecraft.world.item.Items.BREAD) - breadBefore;
        if (bread != 32) bad.add("welcome kit gave " + bread + " bread");
        if (com.dominiontrademarketing.kingdomcore.skills.Skills.giveWelcomeKit(a, ra)) bad.add("welcome kit given twice");
        a.getInventory().clearOrCountMatchingItems(st -> st.is(net.minecraft.world.item.Items.BREAD), -1, a.inventoryMenu.getCraftSlots());

        // archers never run out of arrows (and can't pick the free ones up); other classes need arrows
        String classBefore = ra.classId;
        a.getInventory().clearOrCountMatchingItems(st -> st.is(net.minecraft.world.item.Items.ARROW), -1, a.inventoryMenu.getCraftSlots());
        ItemStack bow = new ItemStack(net.minecraft.world.item.Items.BOW);
        ra.classId = "archer";
        ItemStack ammo = a.getProjectile(bow);
        if (ammo.isEmpty()) bad.add("archer with no arrows has no ammo");
        else if (!ammo.has(net.minecraft.core.component.DataComponents.INTANGIBLE_PROJECTILE)) bad.add("archer's free arrow could be picked up");
        ra.classId = "warrior";
        if (!a.getProjectile(bow).isEmpty()) bad.add("non-archer with no arrows got ammo");
        ra.classId = classBefore;
        return verdict(bad, notes);
    }

    // ------------------------------------------------------------ companions

    private static String companions(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        home(hero, center);
        r.companions.clear();
        r.activeCompanion = "";
        if (!CompanionManager.summon(hero, "").getString().toLowerCase().contains("companion")) bad.add("summon without a companion");
        int count = 0;
        for (String id : Definitions.companions().keySet()) {
            CompanionManager.unlock(hero, id);
            if (!r.companions.contains(id)) bad.add(id + " not unlocked");
            r.companionReadyAt = 0;
            CompanionManager.summon(hero, id);
            List<Entity> out = level.getEntities((Entity) null, hero.getBoundingBox().inflate(6), e -> e instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity);
            if (out.size() != 1) bad.add(id + " summoned " + out.size());
            if (out.size() == 1 && Definitions.companions().get(id).animal() != out.get(0) instanceof com.dominiontrademarketing.kingdomcore.companion.AnimalCompanionEntity)
                bad.add(id + " is the wrong kind of entity (animal or person)");
            // its ability does what it says: a hurt hero, a zombie after the hero
            if (out.size() == 1 && out.get(0) instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity c) {
                String ability = Definitions.companions().get(id).ability();
                hero.removeAllEffects();
                hero.setHealth(hero.getMaxHealth() * 0.5f); // under the Cleric's 70% heal line
                var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
                if (zombie != null) {
                    zombie.moveTo(c.getX() + 3, c.getY(), c.getZ());
                    zombie.setNoAi(true);
                    zombie.setTarget(hero);
                    level.addFreshEntity(zombie);
                }
                float before = zombie != null ? zombie.getHealth() : 0;
                float heroBefore = hero.getHealth();
                c.useAbilityNow(hero);
                String miss = switch (ability) {
                    case "heal" -> hero.getHealth() > heroBefore ? null : "did not heal";
                    case "strength" -> hero.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST) ? null : "gave no strength";
                    case "resistance" -> hero.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE) ? null : "gave no resistance";
                    case "taunt" -> !hero.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE) ? "gave no resistance"
                            : zombie != null && zombie.getTarget() != c ? "did not pull the zombie off the hero" : null;
                    case "lightning", "burst", "breath" -> zombie != null && (!zombie.isAlive() || zombie.getHealth() < before) ? null : "did not hurt the zombie";
                    case "pounce" -> zombie == null || !(zombie.isAlive() && zombie.getHealth() >= before) && zombie.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)
                            ? null : "did not bite and slow the zombie";
                    case "howl" -> hero.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED) && hero.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST)
                            ? null : "gave no speed and strength";
                    case "fairy" -> zombie != null && zombie.hasEffect(net.minecraft.world.effect.MobEffects.LEVITATION) ? null : "did not lift the zombie";
                    case "mark" -> zombie != null && com.dominiontrademarketing.kingdomcore.companion.CompanionEntity.marked(zombie)
                            && zombie.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING) ? null : "did not mark the zombie";
                    default -> "unknown ability " + ability;
                };
                if (miss != null) bad.add(id + " " + miss);
                if (zombie != null) zombie.discard();
                hero.removeAllEffects();
                hero.setHealth(hero.getMaxHealth());
            }
            CompanionManager.dismiss(hero);
            List<Entity> left = level.getEntities((Entity) null, hero.getBoundingBox().inflate(6), e -> e instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity && e.isAlive());
            if (!left.isEmpty()) bad.add(id + " still out after dismiss");
            count++;
        }
        return verdict(bad, "companions=" + count);
    }

    /**
     * Each companion, with its real AI ticking for 12 seconds next to a zombie that is after the hero (play test
     * 2026-12-18: "I have a cleric and he's doing nothing"). Every companion must hurt the zombie on its own; the Cleric
     * must heal the hurt hero and bless them; the Vanguard must pull the zombie onto itself; the Alchemist must weaken it
     * and give the hero Strength. A cow nobody is fighting must be left alone.
     */
    private static String companionsFight(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        StringBuilder notes = new StringBuilder();
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        for (String id : Definitions.companions().keySet()) {
            home(hero, center);
            var def = Definitions.companions().get(id);
            r.companions.add(id);
            r.companionReadyAt = 0;
            CompanionManager.summon(hero, id);
            List<Entity> out = level.getEntities((Entity) null, hero.getBoundingBox().inflate(6), e -> e instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity);
            if (out.size() != 1 || !(out.get(0) instanceof com.dominiontrademarketing.kingdomcore.companion.CompanionEntity c)) {
                bad.add(id + " not summoned");
                CompanionManager.dismiss(hero);
                continue;
            }
            boolean healer = "heal".equals(def.ability()) || "fairy".equals(def.ability());
            if (healer) hero.setHealth(hero.getMaxHealth() * ("fairy".equals(def.ability()) ? 0.4f : 0.5f));
            var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
            var cow = net.minecraft.world.entity.EntityType.COW.create(level);
            if (zombie == null || cow == null) {
                bad.add("could not make test mobs");
                break;
            }
            zombie.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 7.5, 180, 0);
            zombie.setNoAi(true);
            zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
            zombie.setHealth(1000);
            zombie.setTarget(hero);
            level.addFreshEntity(zombie);
            cow.moveTo(center.getX() - 5.5, center.getY(), center.getZ() + 0.5, 0, 0);
            cow.setNoAi(true);
            level.addFreshEntity(cow);
            float heroStart = hero.getHealth();
            boolean blessed = false, taunted = false, weakened = false, strength = false, slowed = false, speed = false, burned = false, markedZ = false;
            double startY = c.getY();
            boolean rose = false;
            String seen = "";
            for (int t = 0; t < 240 && c.isAlive(); t++) {
                zombie.invulnerableTime = 0;
                c.tickCount++; // the level does this when it ticks entities
                c.tick();
                if (hero.hasEffect(net.minecraft.world.effect.MobEffects.ABSORPTION)) blessed = true;
                if (zombie.getTarget() == c) taunted = true;
                if (zombie.hasEffect(net.minecraft.world.effect.MobEffects.WEAKNESS)) weakened = true;
                if (hero.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST)) strength = true;
                if (zombie.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)) slowed = true;
                if (hero.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED)) speed = true;
                if (zombie.isOnFire()) burned = true;
                if (com.dominiontrademarketing.kingdomcore.companion.CompanionEntity.marked(zombie)) markedZ = true;
                if (c.getY() > startY + 1) rose = true;
                if (!c.status().equals("Following") && !seen.contains(c.status())) seen += (seen.isEmpty() ? "" : "/") + c.status();
            }
            float dealt = 1000 - zombie.getHealth();
            float healed = hero.getHealth() - heroStart;
            if (!c.isAlive()) bad.add(id + " died or vanished in the test");
            if (dealt <= 0) bad.add(id + " never hurt the zombie");
            if (cow.getHealth() < cow.getMaxHealth()) bad.add(id + " hit a peaceful cow");
            if (healer && healed <= 0) bad.add(id + " did not heal the hurt hero");
            if ("heal".equals(def.ability()) && !blessed) bad.add(id + " gave no blessing in the fight");
            if ("pounce".equals(def.ability()) && !slowed) bad.add(id + " never slowed the zombie");
            if ("howl".equals(def.ability()) && !(speed && strength)) bad.add(id + " never howled (speed + strength)");
            if ("breath".equals(def.ability()) && !burned) bad.add(id + " never set the zombie alight");
            if ("mark".equals(def.ability()) && !markedZ) bad.add(id + " never marked the zombie");
            if (def.flies() && !rose) bad.add(id + " flies but never rose off the ground");
            if (healer) {
                // balance (play test 2026-12-18 "the cleric literally heals 24/7"): someone only a little hurt gets no
                // healing; heals only cover real trouble
                hero.removeAllEffects();
                hero.setHealth(hero.getMaxHealth() * 0.8f);
                // Judged by what the companion says it is doing, not by the hero's health: other systems heal too
                // (out-of-combat regen, gear), and in a batch with them the hero's health rose without the companion.
                String healedAs = "";
                for (int t = 0; t < 200 && c.isAlive(); t++) {
                    zombie.invulnerableTime = 0;
                    hero.setHealth(hero.getMaxHealth() * 0.8f);
                    c.tickCount++;
                    c.tick();
                    String st = c.status();
                    // the first 2 seconds can still show the status of the heal from the fight above
                    if (t > 45 && (st.startsWith("Healing") || st.startsWith("Saving") || st.startsWith("Mending"))) healedAs = st;
                }
                if (!healedAs.isEmpty()) bad.add(id + " still heals someone at 80% health (" + healedAs + ")");
            }
            if ("taunt".equals(def.ability()) && !taunted) bad.add(id + " did not taunt the zombie");
            if ("strength".equals(def.ability()) && !weakened) bad.add(id + " flasks did not weaken the zombie");
            if ("strength".equals(def.ability()) && !strength) bad.add(id + " gave no Strength");
            if (CompanionManager.hud(hero) == null) bad.add(id + " has no party frame row");
            if (CompanionManager.allOf(hero).size() != 1) bad.add(id + ": " + CompanionManager.allOf(hero).size() + " companions out");
            notes.append(id).append(": ").append(Math.round(dealt)).append(" dmg")
                    .append(healer ? ", healed " + Math.round(healed) : "").append(" [").append(seen).append("] ");
            zombie.discard();
            cow.discard();
            CompanionManager.dismiss(hero);
            hero.removeAllEffects();
            hero.setHealth(hero.getMaxHealth());
        }
        String first = Definitions.companions().keySet().stream().findFirst().orElse("");
        if (!first.isEmpty()) {
            home(hero, center);
            for (String b : CompanionManager.selfTestOnlyOne(hero, first)) bad.add("one per player: " + b);
        }
        return verdict(bad, notes.toString().trim());
    }

    // ------------------------------------------------------------ bestiary

    private static String bestiary(FakePlayer hero) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(hero.server).player(hero.getUUID());
        r.bossClears.clear();
        for (var e : Definitions.bestiary().values()) {
            if (Bestiary.status(hero, e) == Bestiary.Status.BEATEN) bad.add(e.id() + " beaten before fighting");
            r.bossClears.add(e.dungeon());
            if (Bestiary.status(hero, e) != Bestiary.Status.BEATEN) bad.add(e.id() + " not beaten after clear");
        }
        Bestiary.open(hero);
        r.bossClears.clear();
        return verdict(bad, "entries=" + Definitions.bestiary().size());
    }

    // ------------------------------------------------------------ screens

    /** Builds every screen's data on the server (the client draws it), with and without a class. */
    private static String screens(ServerLevel level, FakePlayer hero, BlockPos center) {
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        String cls = r.classId;
        r.classId = "";
        ClientSync.sync(hero, true);
        ClientSync.openSkills(hero, false);
        ClientSync.openGuide(hero);
        r.classId = cls;
        ClientSync.sync(hero, true);
        ClientSync.openSkills(hero, true);
        int talked = 0;
        for (NpcManager.Role role : NpcManager.Role.values()) {
            NpcEntity npc = npc(level, center, role);
            try {
                var event = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract(hero,
                        net.minecraft.world.InteractionHand.MAIN_HAND, npc);
                NeoForge.EVENT_BUS.post(event);
                talked++;
            } finally {
                npc.discard();
            }
        }
        String json = ClientSync.json(hero);
        boolean ok = json.length() < (1 << 18) && json.startsWith("{");
        return (ok ? "OK" : "FAIL") + " npcsTalkedTo=" + talked + " syncBytes=" + json.length();
    }

    private static String bank(ServerLevel level, FakePlayer hero, FakePlayer friend, BlockPos center) {
        NpcEntity banker = npc(level, center, NpcManager.Role.BANKER);
        try {
            return verdict(com.dominiontrademarketing.kingdomcore.economy.Bank.selfTest(hero, friend), "");
        } finally {
            banker.discard();
        }
    }

    // ------------------------------------------------------------ discord

    private static String discord() {
        if (DiscordBridge.isEnabled()) return "FAIL enabled with no webhook set";
        DiscordBridge.announce("smoke test");
        // outdated-client check: same jar = fine, other or no report = warn, dev builds never warn
        var cv = com.dominiontrademarketing.kingdomcore.update.ClientVersion.class;
        String own = com.dominiontrademarketing.kingdomcore.update.ClientVersion.jarHash();
        if (!own.matches("[0-9a-f]{64}") && !own.equals("dev")) return "FAIL jar hash " + own;
        if (com.dominiontrademarketing.kingdomcore.update.ClientVersion.outdated("aa", "aa")
                || !com.dominiontrademarketing.kingdomcore.update.ClientVersion.outdated("aa", "bb")
                || !com.dominiontrademarketing.kingdomcore.update.ClientVersion.outdated("aa", null)
                || com.dominiontrademarketing.kingdomcore.update.ClientVersion.outdated("dev", "bb")
                || com.dominiontrademarketing.kingdomcore.update.ClientVersion.outdated("aa", "dev"))
            return "FAIL client version check (" + cv.getSimpleName() + ")";
        // /join and !join answer with this; Discord refuses messages over 2000 characters
        String join = DiscordBridge.joinText();
        if (join.length() > 2000) return "FAIL join guide too long for Discord (" + join.length() + ")";
        if (!join.contains("Install%20Kingdom%20Core.bat") || !join.contains("cried-welch.tun.ply.gg") || !join.contains("shortcut"))
            return "FAIL join guide is missing the installer, address or shortcut step";
        return "OK joinGuide=" + join.length() + " jarHash=" + own.substring(0, Math.min(12, own.length()));
    }

    // ------------------------------------------------------------ land guards

    /** A pit with a tunnel going in counts as a cave mouth (enemy/CaveSpiders); flat ground and a shallow dip don't. */
    private static String caveMouths(ServerLevel level) {
        List<String> bad = new ArrayList<>();
        int x0 = 430_000, z0 = 430_000;
        // a block of stone up to y 70, nothing above
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                for (int y = 55; y < level.getMaxBuildHeight(); y++) {
                    BlockPos p = new BlockPos(x0 + dx, y, z0 + dz);
                    if (y <= 70) level.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
                    else if (!level.getBlockState(p).isAir()) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        if (com.dominiontrademarketing.kingdomcore.enemy.CaveSpiders.caveMouth(level, x0 + 2, z0 + 2) != null) bad.add("flat ground counted as a cave");
        // a shaft 6 deep with a tunnel going in at the bottom
        for (int y = 65; y <= 70; y++) level.setBlock(new BlockPos(x0, y, z0), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(new BlockPos(x0 + 1, 65, z0), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(new BlockPos(x0 + 2, 65, z0), Blocks.AIR.defaultBlockState(), 2);
        BlockPos mouth = com.dominiontrademarketing.kingdomcore.enemy.CaveSpiders.caveMouth(level, x0, z0);
        if (mouth == null || mouth.getY() != 65) bad.add("cave mouth not found in a shaft with a tunnel (got " + mouth + ", surface y "
                + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0, z0) + ", rim y "
                + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0 + 5, z0) + ", floor "
                + level.getBlockState(new BlockPos(x0, 65, z0)) + ", tunnel " + level.getBlockState(new BlockPos(x0 + 1, 65, z0)) + ")");
        // a 2-deep dip is just a dip
        level.setBlock(new BlockPos(x0 - 2, 70, z0 - 2), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(new BlockPos(x0 - 2, 69, z0 - 2), Blocks.AIR.defaultBlockState(), 2);
        if (com.dominiontrademarketing.kingdomcore.enemy.CaveSpiders.caveMouth(level, x0 - 2, z0 - 2) != null) bad.add("a 2-block dip counted as a cave");
        return bad.isEmpty() ? "OK" : "FAIL " + bad;
    }

    private static String landGuards(ServerLevel level, BlockPos center) {
        List<String> bad = new ArrayList<>();
        KingdomData data = KingdomData.get(level.getServer());
        data.zones().put("smoke_guard", com.dominiontrademarketing.kingdomcore.rules.Area.box(
                com.dominiontrademarketing.kingdomcore.rules.Area.OVERWORLD, 410_000, 410_000, 410_100, 410_100));
        try {
            // a piston just outside the zone pushing a block over the border: stopped
            BlockPos piston = new BlockPos(409_998, 80, 410_050);
            level.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(net.minecraft.world.level.block.piston.PistonBaseBlock.FACING,
                    net.minecraft.core.Direction.EAST), 2);
            level.setBlock(piston.east(), Blocks.COBBLESTONE.defaultBlockState(), 2);
            level.setBlock(piston.east(2), Blocks.AIR.defaultBlockState(), 2);
            var into = new net.neoforged.neoforge.event.level.PistonEvent.Pre(level, piston, net.minecraft.core.Direction.EAST,
                    net.neoforged.neoforge.event.level.PistonEvent.PistonMoveType.EXTEND);
            NeoForge.EVENT_BUS.post(into);
            if (!into.isCanceled()) bad.add("piston pushed a block into a protected zone");
            // the same piston further out, all in the wild: works
            BlockPos wild = new BlockPos(409_980, 80, 410_050);
            level.setBlock(wild, Blocks.PISTON.defaultBlockState().setValue(net.minecraft.world.level.block.piston.PistonBaseBlock.FACING,
                    net.minecraft.core.Direction.EAST), 2);
            level.setBlock(wild.east(), Blocks.COBBLESTONE.defaultBlockState(), 2);
            level.setBlock(wild.east(2), Blocks.AIR.defaultBlockState(), 2);
            var free = new net.neoforged.neoforge.event.level.PistonEvent.Pre(level, wild, net.minecraft.core.Direction.EAST,
                    net.neoforged.neoforge.event.level.PistonEvent.PistonMoveType.EXTEND);
            NeoForge.EVENT_BUS.post(free);
            if (free.isCanceled()) bad.add("piston stopped in the wild");
        } finally {
            data.zones().remove("smoke_guard");
        }
        // an enderman at spawn can't take blocks; one in the wild can; a villager at spawn still farms
        Entity enderman = EntityType.ENDERMAN.create(level);
        Entity villager = EntityType.VILLAGER.create(level);
        if (enderman == null || villager == null) return "FAIL no enderman or villager";
        enderman.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        villager.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        boolean rule = level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
        var e1 = new net.neoforged.neoforge.event.entity.EntityMobGriefingEvent(level, enderman);
        NeoForge.EVENT_BUS.post(e1);
        if (e1.canGrief()) bad.add("enderman can take blocks at spawn");
        var v1 = new net.neoforged.neoforge.event.entity.EntityMobGriefingEvent(level, villager);
        NeoForge.EVENT_BUS.post(v1);
        if (v1.canGrief() != rule) bad.add("villager farming changed at spawn");
        enderman.moveTo(520_000.5, 80, 520_000.5);
        var e2 = new net.neoforged.neoforge.event.entity.EntityMobGriefingEvent(level, enderman);
        NeoForge.EVENT_BUS.post(e2);
        if (e2.canGrief() != rule) bad.add("enderman griefing changed in the wild");
        enderman.discard();
        villager.discard();
        return verdict(bad, "mobGriefing=" + rule);
    }

    // ------------------------------------------------------------ town labels

    /** The floating building names over the town the boot check built: they load with their text and size. */
    private static String townLabels(ServerLevel level) {
        List<String> bad = new ArrayList<>();
        AABB box = new AABB(299_000, level.getMinBuildHeight(), 299_000, 301_000, level.getMaxBuildHeight(), 301_000);
        List<Entity> labels = level.getEntities((Entity) null, box, e -> e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.TownLabels.TAG)
                && !e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.TownLabels.POSTER_TAG));
        if (labels.isEmpty()) return "OK none near the boot-check town (not built here)";
        int i = 0;
        for (Entity e : labels) {
            var tag = e.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            String text = tag.getString("text");
            if (i++ == 0) KingdomCore.LOGGER.info("{}town label saved as {}", SmokeTest.RESULT_PREFIX, tag);
            if (text.isEmpty() || text.equals("\"\"") || text.contains("\"text\":\"\"")) bad.add("label with no text at " + e.blockPosition().toShortString());
            var tr = tag.getCompound("transformation");
            var scale = tr.getList("scale", net.minecraft.nbt.Tag.TAG_FLOAT);
            if (scale.size() != 3 || scale.getFloat(0) < 2f) bad.add("label not scaled up at " + e.blockPosition().toShortString() + " " + tr);
        }
        return verdict(bad, "labels=" + labels.size());
    }

    // ------------------------------------------------------------ screens for the client layout check

    /** Every screen a fake player was sent, with the HUD state it was sent with (one JSON object per line). */
    private static final List<String> SCREENS = new ArrayList<>();
    private static String lastSync = "{}";

    private static void record(net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        if (payload instanceof com.dominiontrademarketing.kingdomcore.network.KingdomPayloads.Sync sync) {
            lastSync = sync.json();
        } else if (payload instanceof com.dominiontrademarketing.kingdomcore.network.KingdomPayloads.OpenScreen open) {
            String name = "";
            try {
                var o = com.google.gson.JsonParser.parseString(open.json()).getAsJsonObject();
                name = o.has("title") ? o.get("title").getAsString() : o.has("tab") ? o.get("tab").getAsString() : "";
            } catch (RuntimeException ignored) {
                // not an object: keep it unnamed
            }
            add(open.screen(), name, open.json());
        }
    }

    private static void snapshot(String screen, String name) {
        add(screen, name, "{}");
    }

    private static void add(String screen, String name, String json) {
        com.google.gson.JsonObject rec = new com.google.gson.JsonObject();
        rec.addProperty("screen", screen);
        rec.addProperty("name", name);
        rec.addProperty("json", json);
        rec.addProperty("sync", lastSync);
        SCREENS.add(rec.toString());
    }

    private static String saveScreens() {
        java.nio.file.Path file = net.neoforged.fml.loading.FMLPaths.GAMEDIR.get().resolve("screens.jsonl");
        try {
            java.nio.file.Files.write(file, SCREENS, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "FAIL " + e;
        }
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (String line : SCREENS) {
            kinds.merge(com.google.gson.JsonParser.parseString(line).getAsJsonObject().get("screen").getAsString(), 1, Integer::sum);
        }
        boolean ok = kinds.keySet().containsAll(List.of("dialog", "shop", "skills", "bestiary", "questlog", "kingdom", "travel", "pouch", "vault", "clan_storage"));
        return (ok ? "OK" : "FAIL missing kinds") + " " + kinds + " -> " + file;
    }

    /** A small kingdom for the fake player, so the Blueprint book and a crafting station get opened (and saved) too. */
    private static String kingdomScreens(ServerLevel level, FakePlayer hero) {
        KingdomData data = KingdomData.get(level.getServer());
        var clan = new com.dominiontrademarketing.kingdomcore.data.Clan("smokescreens", "SmokeScreens", hero.getUUID());
        int baseX = (730_000 >> 4) * 16;
        int baseZ = (730_000 >> 4) * 16;
        int y = 120;
        List<String> notes = new ArrayList<>();
        try {
            for (int x = baseX - 32; x < baseX + 48; x++) {
                for (int z = baseZ - 32; z < baseZ + 48; z++) level.setBlock(new BlockPos(x, y, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            }
            clan.heart = new BlockPos(baseX + 8, y + 1, baseZ + 8);
            clan.heartDim = level.dimension().location().toString();
            level.setBlock(clan.heart, Blocks.LODESTONE.defaultBlockState(), 2);
            clan.tier = 5;
            clan.bank = 1_000_000;
            data.clans().put(clan.id, clan);
            PlayerRecord r = data.player(hero.getUUID());
            r.bossClears.add("naga");
            for (var e : BuiltInRegistries.ITEM.entrySet()) {
                if (e.getKey().location().getNamespace().equals("minecraft") || e.getKey().location().getNamespace().equals(KingdomCore.MODID)) {
                    clan.stock.put(e.getKey().location().toString(), 5_000);
                }
            }
            hero.moveTo(baseX + 8.5, y + 1, baseZ + 8.5, 0, 0);
            com.dominiontrademarketing.kingdomcore.kingdom.Kingdoms.unlockTheme(hero, "stone");
            String[] mods = {"keep", "forge", "apothecary", "storehouse", "watchtower"};
            int[][] at = {{3, 3}, {16 + 4, 4}, {-16 + 4, 4}, {4, 16 + 4}, {4, -16 + 4}};
            for (int i = 0; i < mods.length; i++) {
                var placed = com.dominiontrademarketing.kingdomcore.kingdom.Kingdoms.placeResult(hero, mods[i], "stone",
                        new BlockPos(baseX + at[i][0], y, baseZ + at[i][1]), 0, 0);
                com.dominiontrademarketing.kingdomcore.kingdom.ModuleBuilder.finishAll();
                if (!placed.ok()) notes.add(mods[i] + ": " + placed.message().getString());
            }
            for (String tab : List.of("build", "buildings", "treasury", "kingdom")) {
                com.dominiontrademarketing.kingdomcore.kingdom.KingdomBook.open(hero, tab);
            }
            for (String station : List.of("forge", "apothecary")) {
                var m = clan.firstOf(station);
                if (m == null) continue;
                var def = Definitions.modules().get(m.module);
                double cx = m.origin.getX() + com.dominiontrademarketing.kingdomcore.rules.ModuleShape.width(def.sizeX(), def.sizeZ(), m.rot) / 2.0;
                double cz = m.origin.getZ() + com.dominiontrademarketing.kingdomcore.rules.ModuleShape.depth(def.sizeX(), def.sizeZ(), m.rot) / 2.0;
                hero.moveTo(cx, y + 1, cz, 0, 0);
                com.dominiontrademarketing.kingdomcore.kingdom.KingdomStations.open(hero, m.uid);
            }
        } finally {
            data.clans().remove(clan.id);
            data.player(hero.getUUID()).bossClears.clear();
        }
        return "OK modules=" + clan.modules.size() + (notes.isEmpty() ? "" : " notes=" + notes);
    }

    // ------------------------------------------------------------ assets

    /**
     * Every kingdom_core item, mob and effect has an English name (no raw "item.kingdom_core.x" in game),
     * every item has a model whose kingdom_core textures are in the jar, and every effect has an icon.
     */
    private static String assets() {
        List<String> bad = new ArrayList<>();
        com.google.gson.JsonObject lang;
        try (var in = KingdomCore.class.getResourceAsStream("/assets/kingdom_core/lang/en_us.json")) {
            if (in == null) return "FAIL no en_us.json";
            lang = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            return "FAIL " + e;
        }
        int items = 0;
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            ResourceLocation id = e.getKey().location();
            if (!id.getNamespace().equals(KingdomCore.MODID)) continue;
            items++;
            if (!lang.has(e.getValue().getDescriptionId())) bad.add("name " + e.getValue().getDescriptionId());
            String model = "/assets/kingdom_core/models/item/" + id.getPath() + ".json";
            try (var in = KingdomCore.class.getResourceAsStream(model)) {
                if (in == null) {
                    bad.add("model " + id.getPath());
                    continue;
                }
                var json = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                if (json.has("textures")) {
                    for (var t : json.getAsJsonObject("textures").entrySet()) {
                        String tex = t.getValue().getAsString();
                        if (tex.startsWith(KingdomCore.MODID + ":")
                                && KingdomCore.class.getResource("/assets/kingdom_core/textures/" + tex.substring(KingdomCore.MODID.length() + 1) + ".png") == null) {
                            bad.add("texture " + tex);
                        }
                    }
                }
            } catch (java.io.IOException | RuntimeException ex) {
                bad.add("model " + id.getPath() + " " + ex.getMessage());
            }
        }
        int mobs = 0;
        for (var e : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
            if (!e.getKey().location().getNamespace().equals(KingdomCore.MODID)) continue;
            mobs++;
            if (!lang.has(e.getValue().getDescriptionId())) bad.add("name " + e.getValue().getDescriptionId());
        }
        int effects = 0;
        for (var e : BuiltInRegistries.MOB_EFFECT.entrySet()) {
            ResourceLocation id = e.getKey().location();
            if (!id.getNamespace().equals(KingdomCore.MODID)) continue;
            effects++;
            if (!lang.has(e.getValue().getDescriptionId())) bad.add("name " + e.getValue().getDescriptionId());
            if (KingdomCore.class.getResource("/assets/kingdom_core/textures/mob_effect/" + id.getPath() + ".png") == null) bad.add("icon " + id.getPath());
        }
        return verdict(bad, "items=" + items + " mobs=" + mobs + " effects=" + effects);
    }

    // ------------------------------------------------------------ fast travel

    /**
     * A made-up gate 300 blocks east: locked until the hero walks near it, then travel there (warm-up finished at once),
     * pay for it, hit the cooldown, travel home for free, and turn Xaero "Teleport here" clicks into trips.
     */
    /** True if the player's map landmarks have {@code id} with that found state, at the right gate name. */
    private static boolean landmarkKnown(FakePlayer hero, String id, boolean known) {
        for (var e : com.dominiontrademarketing.kingdomcore.travel.Landmarks.forPlayer(hero, null)) {
            var o = e.getAsJsonObject();
            if (o.get("id").getAsString().equals(id)) return o.get("known").getAsBoolean() == known && o.get("name").getAsString().endsWith(" Gate");
        }
        return false;
    }

    private static String fastTravel(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        var travel = com.dominiontrademarketing.kingdomcore.travel.FastTravel.class;
        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID());
        String gateId = "smoke_travel";
        String pointId = com.dominiontrademarketing.kingdomcore.travel.FastTravel.GATE_PREFIX + gateId;
        BlockPos gate = new BlockPos(center.getX() + 300, level.getSeaLevel(), center.getZ());
        long coinsBefore = r.coins;
        try {
            home(hero, center);
            com.dominiontrademarketing.kingdomcore.dungeon.DungeonManager.forgetCombat(hero.getUUID());
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.resetCooldown(hero);
            data.gates().put(gateId, net.minecraft.core.GlobalPos.of(net.minecraft.world.level.Level.OVERWORLD, gate));
            r.coins = 100;
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.open(hero);
            var points = com.dominiontrademarketing.kingdomcore.travel.FastTravel.points(hero);
            if (points.isEmpty() || !points.get(0).id().equals("town") || !points.get(0).unlocked()) bad.add("town isn't the first, open point");
            var p = points.stream().filter(x -> x.id().equals(pointId)).findFirst().orElse(null);
            if (p == null) bad.add("the test gate isn't on the map");
            else if (p.unlocked()) bad.add("the gate is open before visiting it");
            String msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.travel(hero, pointId).getString();
            if (!msg.contains("isn't unlocked")) bad.add("locked gate: " + msg);
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.travel(hero, "town").getString();
            if (!msg.contains("already")) bad.add("trip to where you stand: " + msg);

            // the map's named places (Xaero's minimap and world map): the gate is there before it's found, greyed out
            if (!landmarkKnown(hero, pointId, false)) bad.add("landmarks: the gate isn't on the map as not found yet");
            hero.moveTo(gate.getX() + 10.5, center.getY(), gate.getZ() + 0.5, 0, 0);
            if (com.dominiontrademarketing.kingdomcore.travel.FastTravel.discover(hero) != 1) bad.add("walking up to the gate didn't unlock it");
            if (!r.travelSpots.contains(pointId)) bad.add("unlock not saved");
            if (!landmarkKnown(hero, pointId, true)) bad.add("landmarks: the gate isn't marked found after visiting it");
            if (!ClientSync.json(hero).contains("\"landmarks\"")) bad.add("landmarks missing from the HUD sync");
            // later gates stay off the maps until the boss before them is beaten
            {
                java.util.Set<String> clears = new java.util.HashSet<>(r.bossClears);
                java.util.Set<String> spots = new java.util.HashSet<>(r.travelSpots);
                try {
                    r.bossClears.clear();
                    r.travelSpots.removeIf(x -> x.equals("gate_lich"));
                    if (!com.dominiontrademarketing.kingdomcore.travel.FastTravel.gateRevealed(r, "naga")) bad.add("the Naga gate is hidden at the start");
                    if (com.dominiontrademarketing.kingdomcore.travel.FastTravel.gateRevealed(r, "lich")) bad.add("the Lich gate shows before the Naga is beaten");
                    r.bossClears.add("naga");
                    if (!com.dominiontrademarketing.kingdomcore.travel.FastTravel.gateRevealed(r, "lich")) bad.add("the Lich gate stays hidden after the Naga is beaten");
                } finally {
                    r.bossClears.clear();
                    r.bossClears.addAll(clears);
                    r.travelSpots.clear();
                    r.travelSpots.addAll(spots);
                }
            }
            home(hero, center);

            int cost = com.dominiontrademarketing.kingdomcore.travel.FastTravel.cost(hero,
                    com.dominiontrademarketing.kingdomcore.travel.FastTravel.points(hero).stream().filter(x -> x.id().equals(pointId)).findFirst().orElseThrow());
            if (cost != Definitions.travel().cost(300, false)) bad.add("cost " + cost);
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.travel(hero, pointId).getString();
            if (Definitions.travel().warmupSeconds() > 0) {
                if (!com.dominiontrademarketing.kingdomcore.travel.FastTravel.isWarmingUp(hero)) bad.add("no warm-up: " + msg);
                msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.finishNow(hero).getString();
            }
            if (!msg.startsWith("You arrive")) bad.add("trip to the gate: " + msg);
            var landed = com.dominiontrademarketing.kingdomcore.travel.FastTravel.lastLanding(hero);
            if (landed == null || Math.abs(landed.pos().getX() - gate.getX()) > 20 || Math.abs(landed.pos().getZ() - gate.getZ()) > 20) {
                bad.add("landed at " + landed + ", gate at " + gate.toShortString());
            } else if (!level.getBlockState(landed.pos()).isAir() && !level.getBlockState(landed.pos()).canBeReplaced()) {
                bad.add("landed inside a block at " + landed.pos().toShortString());
            }
            if (r.coins != 100 - cost) bad.add("coins after the trip " + r.coins + ", expected " + (100 - cost));

            hero.moveTo(gate.getX() + 0.5, center.getY(), gate.getZ() + 0.5, 0, 0); // standing at the gate now
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.travel(hero, "town").getString();
            if (!msg.contains("ready again")) bad.add("no cooldown: " + msg);
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.resetCooldown(hero);
            long coins = r.coins;
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.travel(hero, "town").getString();
            if (com.dominiontrademarketing.kingdomcore.travel.FastTravel.isWarmingUp(hero)) msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.finishNow(hero).getString();
            landed = com.dominiontrademarketing.kingdomcore.travel.FastTravel.lastLanding(hero);
            BlockPos spawn = level.getSharedSpawnPos();
            if (!msg.startsWith("You arrive") || landed == null || Math.abs(landed.pos().getX() - spawn.getX()) > 2 || Math.abs(landed.pos().getZ() - spawn.getZ()) > 2) {
                bad.add("trip home: " + msg + " landed " + landed);
            }
            if (Definitions.travel().townFree() && r.coins != coins) bad.add("town trip wasn't free");

            home(hero, center);
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.resetCooldown(hero);
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.fromMap(hero, gate.getX() - 40, gate.getZ() + 30).getString();
            if (!msg.contains("Travelling") && !msg.startsWith("You arrive")) bad.add("Xaero click near the gate: " + msg);
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.cancel(hero);
            msg = com.dominiontrademarketing.kingdomcore.travel.FastTravel.fromMap(hero, center.getX() + 5000, center.getZ() + 5000).getString();
            if (!msg.contains("no fast travel point")) bad.add("Xaero click in the wild: " + msg);
            var click = com.dominiontrademarketing.kingdomcore.rules.TravelSettings.parseTeleport("tp @s " + gate.getX() + " ~ " + gate.getZ(), 0, 0);
            if (click == null || click.x() != gate.getX()) bad.add("Xaero /tp line not understood");
            for (String icon : List.of("town", "kingdom", "gate", "gate_locked")) {
                if (travel.getResource("/assets/kingdom_core/textures/gui/travel/" + icon + ".png") == null) bad.add("missing map icon " + icon);
            }
        } finally {
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.cancel(hero);
            com.dominiontrademarketing.kingdomcore.travel.FastTravel.resetCooldown(hero);
            data.gates().remove(gateId);
            r.travelSpots.remove(pointId);
            r.coins = coinsBefore;
            home(hero, center);
        }
        return verdict(bad, "class=" + travel.getSimpleName());
    }

    // ------------------------------------------------------------ teleport requests

    /** /tpa and /tpahere between the two fake players: ask, deny, replace, cancel, accept, warm-up, land, cooldown. */
    private static String teleportRequests(FakePlayer hero, FakePlayer friend, BlockPos center) {
        List<String> bad = new ArrayList<>();
        var tp = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.class;
        try {
            home(hero, center);
            friend.moveTo(center.getX() + 6.5, center.getY(), center.getZ() + 0.5, 0, 0);
            for (FakePlayer p : List.of(hero, friend)) {
                com.dominiontrademarketing.kingdomcore.dungeon.DungeonManager.forgetCombat(p.getUUID());
                com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.resetCooldown(p);
            }
            String msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, hero, false).getString();
            if (!msg.contains("yourself")) bad.add("request to yourself: " + msg);

            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, false).getString();
            var open = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.requestsTo(friend);
            if (open.size() != 1 || open.get(0).here()) bad.add("tpa not waiting for the friend: " + msg);
            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.deny(friend, null).getString();
            if (!msg.contains("denied") || !com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.requestsTo(friend).isEmpty()) bad.add("deny: " + msg);

            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, false);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, true);
            open = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.requestsTo(friend);
            if (open.size() != 1 || !open.get(0).here()) bad.add("a new request didn't replace the old one: " + open.size());
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.cancel(hero);
            if (!com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.requestsTo(friend).isEmpty()) bad.add("/tpcancel left the request open");
            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.accept(friend, null).getString();
            if (!msg.contains("no teleport requests")) bad.add("accept with nothing open: " + msg);

            // /tpa: hero goes to friend
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, false);
            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.acceptFrom(friend, hero).getString();
            if (com.dominiontrademarketing.kingdomcore.data.Definitions.travel().tpaWarmupSeconds() > 0) {
                if (!com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.isWarmingUp(hero)) bad.add("no warm-up after accept: " + msg);
                msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.finishNow(hero, friend).getString();
            }
            var landed = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.lastLanding(hero);
            if (landed == null || landed.pos().distManhattan(friend.blockPosition()) > 1) bad.add("tpa didn't land next to the friend: " + msg + " at " + landed);
            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, false).getString();
            if (com.dominiontrademarketing.kingdomcore.data.Definitions.travel().tpaCooldownSeconds() > 0 && !msg.contains("again in")) bad.add("no cooldown: " + msg);

            // /tpahere: friend comes to hero
            home(hero, center);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.resetCooldown(hero);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.request(hero, friend, true);
            msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.acceptFrom(friend, hero).getString();
            if (com.dominiontrademarketing.kingdomcore.data.Definitions.travel().tpaWarmupSeconds() > 0) {
                if (!com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.isWarmingUp(friend)) bad.add("tpahere: the friend isn't warming up: " + msg);
                msg = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.finishNow(friend, hero).getString();
            }
            landed = com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.lastLanding(friend);
            if (landed == null || landed.pos().distManhattan(hero.blockPosition()) > 1) bad.add("tpahere didn't bring the friend: " + msg + " at " + landed);

            if (com.dominiontrademarketing.kingdomcore.rules.TravelSettings.parsePlayerTeleport("/tp " + friend.getGameProfile().getName()) == null) bad.add("/tp Name not understood");
        } finally {
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.cancel(hero);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.cancel(friend);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.resetCooldown(hero);
            com.dominiontrademarketing.kingdomcore.travel.TeleportRequests.resetCooldown(friend);
            home(hero, center);
            friend.moveTo(center.getX() + 2.5, center.getY(), center.getZ() + 0.5, 0, 0);
        }
        return verdict(bad, "class=" + tp.getSimpleName());
    }

    // ------------------------------------------------------------ helpers

    private static void platform(ServerLevel level, BlockPos center) {
        for (int x = -10; x <= 10; x++) {
            for (int z = -6; z <= 14; z++) {
                level.setBlock(center.offset(x, -1, z), Blocks.SMOOTH_STONE.defaultBlockState(), 2);
                for (int y = 0; y < 6; y++) level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    private static void home(FakePlayer p, BlockPos center) {
        p.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 0, 0);
        p.setHealth(p.getMaxHealth());
        p.setDeltaMovement(0, 0, 0);
        p.removeAllEffects();
    }

    /** An NPC standing two blocks from the player, so "talk to the NPC" checks pass. */
    private static String antiKite(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        var bandit = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.ROAD_BANDIT.get().create(level);
        var troll = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.MOSSBACK_TROLL.get().create(level);
        var arrow = new net.minecraft.world.entity.projectile.Arrow(level, hero, new ItemStack(Items.ARROW), null);
        try {
            home(hero, center);
            bandit.moveTo(center.getX() + 12.5, center.getY(), center.getZ() + 0.5, 0, 0);
            bandit.setOnGround(true);
            level.addFreshEntity(bandit);
            if (!com.dominiontrademarketing.kingdomcore.enemy.AntiKite.reacts(bandit)) bad.add("bandit not covered");
            var shot = new LivingIncomingDamageEvent(bandit, new DamageContainer(level.damageSources().arrow(arrow, hero), 2f));
            com.dominiontrademarketing.kingdomcore.enemy.AntiKite.onIncomingDamage(shot);
            if (bandit.getTarget() != hero) bad.add("shot bandit didn't target the archer");
            // First the warning (stops, crouches), then the leap and rush, then it lands winded.
            if (!bandit.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)) bad.add("shot bandit gave no warning");
            if (bandit.getDeltaMovement().y >= 0.3) bad.add("shot bandit leapt without a warning");
            if (!com.dominiontrademarketing.kingdomcore.enemy.AntiKite.pounce(bandit, hero)) bad.add("bandit couldn't pounce");
            if (!bandit.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED)) bad.add("shot bandit didn't rush");
            if (bandit.getDeltaMovement().y < 0.3) bad.add("shot bandit didn't leap (dy " + bandit.getDeltaMovement().y + ")");
            if (bandit.getDeltaMovement().x >= 0) bad.add("bandit leapt away from the archer");
            com.dominiontrademarketing.kingdomcore.enemy.AntiKite.winded(bandit);
            if (!bandit.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)) bad.add("bandit didn't land winded");

            troll.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 10.5, 0, 0);
            level.addFreshEntity(troll);
            if (!com.dominiontrademarketing.kingdomcore.enemy.AntiKite.throwRock(troll, hero, 16)) bad.add("troll didn't throw a rock at 10 blocks");
            else if (level.getEntitiesOfClass(com.dominiontrademarketing.kingdomcore.enemy.Trolls.Boulder.class,
                    new AABB(center).inflate(20)).isEmpty()) bad.add("no boulder in the air");
        } finally {
            level.getEntitiesOfClass(com.dominiontrademarketing.kingdomcore.enemy.Trolls.Boulder.class, new AABB(center).inflate(40)).forEach(Entity::discard);
            bandit.discard();
            troll.discard();
            arrow.discard();
            home(hero, center);
        }
        return verdict(bad, "");
    }

    private static String curses(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        long time = level.getDayTime();
        var r = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(level.getServer()).player(hero.getUUID());
        NpcEntity alchemist = npc(level, center, NpcManager.Role.ALCHEMIST);
        net.minecraft.world.entity.monster.Zombie dummy = EntityType.ZOMBIE.create(level);
        try {
            home(hero, center);
            dummy.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 2.5, 0, 0);
            dummy.setNoAi(true);
            dummy.setInvulnerable(false);
            dummy.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1000);
            dummy.setHealth(1000);
            level.addFreshEntity(dummy);

            // Werewolf: by day nothing happens; at night (not a full moon) Y turns you
            level.setDayTime(24_000L * 3 + 6_000); // noon, day 3
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, com.dominiontrademarketing.kingdomcore.curse.Curses.WEREWOLF);
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("wolf form by day");
            level.setDayTime(24_000L * 3 + 18_000); // midnight, moon phase 3
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (!com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("no wolf form at night");
            if (!hero.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED)) bad.add("wolf has no speed");
            hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            float before = dummy.getHealth();
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 5);
            if (dummy.getHealth() < before) bad.add("wolf hit with a sword");
            hero.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 5);
            if (dummy.getHealth() >= before) bad.add("wolf claws did no damage");
            if (!dummy.hasEffect(com.dominiontrademarketing.kingdomcore.registry.ModEffects.BLEEDING)) bad.add("claws didn't cause bleeding");
            com.dominiontrademarketing.kingdomcore.curse.Curses.usePower(hero);
            if (com.dominiontrademarketing.kingdomcore.curse.Curses.inWolfForm(hero)) bad.add("Y didn't turn the wolf back");

            // Vampire: melee hits heal
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, com.dominiontrademarketing.kingdomcore.curse.Curses.VAMPIRE);
            hero.setHealth(10);
            dummy.invulnerableTime = 0;
            dummy.hurt(level.damageSources().playerAttack(hero), 10);
            if (hero.getHealth() <= 10) bad.add("vampire hit didn't heal");

            // Alchemist lifts it for coins
            r.coins = 100_000;
            com.dominiontrademarketing.kingdomcore.npc.TownNpcs.cureCurse(hero);
            if (!r.curse.isEmpty()) bad.add("curse not lifted");
            if (r.coins != 100_000 - com.dominiontrademarketing.kingdomcore.curse.Curses.CURE_COST) bad.add("cure cost " + (100_000 - r.coins));
            r.coins = 0;
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, com.dominiontrademarketing.kingdomcore.curse.Curses.VAMPIRE);
            com.dominiontrademarketing.kingdomcore.npc.TownNpcs.cureCurse(hero);
            if (r.curse.isEmpty()) bad.add("cured with no coins");
        } finally {
            com.dominiontrademarketing.kingdomcore.curse.Curses.set(hero, "");
            level.setDayTime(time);
            alchemist.discard();
            dummy.discard();
            hero.removeAllEffects();
            hero.setHealth(hero.getMaxHealth());
            hero.getInventory().clearContent();
        }
        // selling back to shops that buy (Market Trader): prices, junk, change, buyback, safety
        for (ShopDefinition shop : Definitions.shops().values()) {
            if (shop.buying() == null) continue;
            NpcManager.Role role = NpcManager.Role.byId(shop.npc());
            if (role == null) continue;
            bad.addAll(com.dominiontrademarketing.kingdomcore.shop.Merchant.selfTest(hero, shop, () -> npc(level, center, role)));
            hero.getInventory().clearContent();
        }
        return verdict(bad, "");
    }

    private static String jeweler(ServerLevel level, FakePlayer hero, BlockPos center) {
        NpcEntity jeweler = npc(level, center, NpcManager.Role.JEWELER);
        try {
            List<String> bad = new ArrayList<>(com.dominiontrademarketing.kingdomcore.mining.Jeweler.selfTest(hero));
            bad.addAll(com.dominiontrademarketing.kingdomcore.mining.MiningPerks.selfTest(level, hero, center));
            bad.addAll(com.dominiontrademarketing.kingdomcore.accessory.AccessoryShop.selfTest(hero));
            return verdict(bad, "");
        } finally {
            jeweler.discard();
        }
    }

    /**
     * Each class's 10-tier gear ladder at the Blacksmith: tier 1 pieces are for sale, every later tier turns the piece
     * below into the next one (Naga Steel shows as from the clan Forge), a tier stays locked until the player has its
     * level and boss, and the dialogs (Blacksmith, Get stronger) open with and without a class.
     */
    private static String gearPath(ServerLevel level, FakePlayer hero, BlockPos center) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(level.getServer()).player(hero.getUUID());
        String savedClass = r.classId;
        long savedCoins = r.coins;
        int savedLevel = r.level;
        java.util.Set<String> savedClears = new java.util.LinkedHashSet<>(r.bossClears);
        NpcEntity smith = npc(level, center, NpcManager.Role.BLACKSMITH);
        int forged = 0;
        try {
            r.classId = "";
            hero.getInventory().clearContent();
            com.dominiontrademarketing.kingdomcore.npc.GetStronger.open(hero);
            TownNpcs.talk(hero, NpcManager.Role.BLACKSMITH);
            for (var cls : Definitions.classes().values()) {
                r.classId = cls.id();
                hero.getInventory().clearContent();
                var sets = com.dominiontrademarketing.kingdomcore.npc.GearPath.sets(cls.id());
                if (sets.size() != 10) { bad.add(cls.id() + " has " + sets.size() + " gear sets"); continue; }
                r.level = 1;
                r.bossClears.clear();
                var steps = com.dominiontrademarketing.kingdomcore.npc.GearPath.next(hero, cls);
                if (steps.size() != 5 || !steps.stream().allMatch(com.dominiontrademarketing.kingdomcore.npc.GearPath.Step::bought)) {
                    bad.add(cls.id() + ": a new player should see 5 tier 1 pieces to buy, got " + steps.size());
                    continue;
                }
                r.coins = 1_000_000;
                for (var s : steps) TownNpcs.buyGear(hero, s.shopIndex());
                if (com.dominiontrademarketing.kingdomcore.npc.GearPath.owned(hero, sets.get(0)) != 5) bad.add(cls.id() + ": buying from the path didn't give the tier 1 set");
                for (int tier = 2; tier <= sets.size(); tier++) {
                    steps = com.dominiontrademarketing.kingdomcore.npc.GearPath.next(hero, cls);
                    if (steps.size() != 5 || steps.get(0).set().tier() != tier) { bad.add(cls.id() + ": expected 5 tier " + tier + " steps, got " + steps.size()); break; }
                    // locked below the tier's level (and boss), then opened
                    var rung = com.dominiontrademarketing.kingdomcore.gear.GearTiers.ladder().tier(tier);
                    r.level = rung.level() - 1;
                    if (steps.get(0).lock() == null) bad.add(cls.id() + ": tier " + tier + " open at level " + r.level);
                    if (!com.dominiontrademarketing.kingdomcore.npc.GearPath.forge(hero, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(steps.get(0).item()).toString())
                            .getString().contains("needs")) bad.add(cls.id() + ": forged tier " + tier + " while locked");
                    r.level = rung.level();
                    if (!rung.boss().isEmpty()) r.bossClears.add(rung.boss());
                    steps = com.dominiontrademarketing.kingdomcore.npc.GearPath.next(hero, cls);
                    if (steps.get(0).lock() != null) bad.add(cls.id() + ": tier " + tier + " still locked: " + steps.get(0).lock());
                    // The mage's tier 3 part (Gloom Gel): the Need line says where Gloom Slimes live, and the hunt
                    // helper treats them as prey while a piece still needs gel (a mage looked for an hour, 2026-12-18).
                    if (tier == 3 && cls.id().equals("mage")) {
                        var gloom = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.GLOOM_SLIME.get();
                        if (!com.dominiontrademarketing.kingdomcore.npc.GearPath.prey(hero).contains(gloom)) bad.add("mage: Gloom Slimes aren't hunt prey while tier 3 needs Gloom Gel");
                        if (!com.dominiontrademarketing.kingdomcore.quest.QuestHunt.prey(hero).contains(gloom)) bad.add("mage: the spawner doesn't favour Gloom Slimes for tier 3");
                        String need = com.dominiontrademarketing.kingdomcore.npc.GearPath.strip(com.dominiontrademarketing.kingdomcore.npc.GearPath.needText(steps.get(0).needs()));
                        if (!need.contains("Gloom Slime: 600+ blocks from town, in any cave, or anywhere at night")) bad.add("mage: tier 3 doesn't say where Gloom Slimes live: " + need);
                    }
                    for (var s : steps) {
                        if (s.bought() || s.needs().isEmpty()) { bad.add(cls.id() + ": " + s.name() + " has no recipe"); continue; }
                        if (s.ready()) bad.add(cls.id() + ": " + s.name() + " ready before having the parts");
                        if (tier == 3 && s.needs().stream().noneMatch(n -> n.where().equals("Blacksmith or clan Forge"))) bad.add(cls.id() + ": " + s.name() + " doesn't say Naga Steel comes from the Blacksmith or a clan Forge");
                        if (s.needs().stream().anyMatch(n -> n.where().isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(n.item()).getNamespace().equals("kingdom_core")
                                && com.dominiontrademarketing.kingdomcore.gear.Gear.of(new ItemStack(n.item())) == null)) {
                            bad.add(cls.id() + ": " + s.name() + " needs a part with no known source: " + s.needs().stream()
                                    .map(n -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(n.item()) + "='" + com.dominiontrademarketing.kingdomcore.npc.GearPath.name(n.item()) + "'@" + n.where())
                                    .toList() + " bestiary=" + Definitions.bestiary().size());
                        }
                        for (var n : s.needs()) {
                            int missing = n.need() - n.have();
                            if (missing > 0 && com.dominiontrademarketing.kingdomcore.gear.Gear.of(new ItemStack(n.item())) == null) hero.getInventory().add(new ItemStack(n.item(), missing));
                        }
                    }
                    TownNpcs.talk(hero, NpcManager.Role.BLACKSMITH);
                    for (var s : com.dominiontrademarketing.kingdomcore.npc.GearPath.next(hero, cls)) {
                        if (!s.ready()) { bad.add(cls.id() + ": " + s.name() + " not ready with all parts: " + com.dominiontrademarketing.kingdomcore.npc.GearPath.strip(com.dominiontrademarketing.kingdomcore.npc.GearPath.needText(s.needs()))); continue; }
                        com.dominiontrademarketing.kingdomcore.npc.GearPath.forge(hero, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.item()).toString());
                        if (count(hero, s.item()) != 1) bad.add(cls.id() + ": forging " + s.name() + " gave " + count(hero, s.item()));
                        else forged++;
                    }
                    if (com.dominiontrademarketing.kingdomcore.npc.GearPath.owned(hero, sets.get(tier - 1)) != 5) bad.add(cls.id() + ": tier " + tier + " set incomplete after forging");
                }
                if (tier3Left(hero, cls)) bad.add(cls.id() + ": still has steps after the best set");
                if (cls.id().equals(savedClass) || savedClass.isEmpty()) com.dominiontrademarketing.kingdomcore.npc.GetStronger.open(hero);
            }
            // the Blacksmith smelts every gear alloy from the clan Forge recipe's parts plus a fee, once its gear tier is open
            r.classId = Definitions.classes().keySet().iterator().next();
            for (String alloyId : com.dominiontrademarketing.kingdomcore.kingdom.KingdomItems.ALLOYS) {
                var alloy = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("kingdom_core", alloyId));
                var parts = com.dominiontrademarketing.kingdomcore.npc.GearPath.alloyNeeds(hero, alloy);
                if (parts.isEmpty()) { bad.add("no Forge recipe for alloy " + alloyId); continue; }
                hero.getInventory().clearContent();
                r.level = 1;
                r.bossClears.clear();
                r.coins = 1_000_000;
                for (var n : parts) hero.getInventory().add(new ItemStack(n.item(), n.need()));
                String id = "kingdom_core:" + alloyId;
                if (!alloyId.equals("naga_steel") && count(hero, alloy) == 0) {
                    com.dominiontrademarketing.kingdomcore.npc.GearPath.makeAlloy(hero, id);
                    if (count(hero, alloy) != 0) bad.add("Blacksmith made " + alloyId + " before its gear tier opened");
                }
                r.level = 50;
                for (var d : Definitions.dungeons().keySet()) r.bossClears.add(d);
                int fee = com.dominiontrademarketing.kingdomcore.npc.GearPath.alloyFee(alloy);
                int before = count(hero, alloy);
                com.dominiontrademarketing.kingdomcore.npc.GearPath.makeAlloy(hero, id);
                if (count(hero, alloy) != before + 1) bad.add("Blacksmith didn't make " + alloyId + " with all parts: " + parts);
                else if (r.coins != 1_000_000 - fee) bad.add("Blacksmith fee for " + alloyId + " was " + (1_000_000 - r.coins) + ", expected " + fee);
                else forged++;
                r.coins = 0;
                for (var n : parts) hero.getInventory().add(new ItemStack(n.item(), n.need()));
                com.dominiontrademarketing.kingdomcore.npc.GearPath.makeAlloy(hero, id);
                if (count(hero, alloy) != before + 1) bad.add("Blacksmith made " + alloyId + " without the coin fee");
            }
            // away from the Blacksmith: refused
            smith.discard();
            hero.getInventory().clearContent();
            r.classId = Definitions.classes().keySet().iterator().next();
            var first = com.dominiontrademarketing.kingdomcore.npc.GearPath.sets(r.classId).get(1);
            if (!com.dominiontrademarketing.kingdomcore.npc.GearPath.forge(hero, "kingdom_core:" + first.id() + "_helmet").getString().contains("Blacksmith")) bad.add("forged away from the Blacksmith");
        } finally {
            if (!smith.isRemoved()) smith.discard();
            hero.getInventory().clearContent();
            r.classId = savedClass;
            r.coins = savedCoins;
            r.level = savedLevel;
            r.bossClears.clear();
            r.bossClears.addAll(savedClears);
        }
        return verdict(bad, "forged=" + forged);
    }

    /**
     * Every boss says the level it's meant for (the level of the gear tier it opens, rising with the boss order), the
     * boss path shows it with a "Get to Lv N" step while the player is under it, and the step is done once they reach it.
     */
    /**
     * The one-time tips (qol/Tips): ids are unique, every button runs a real command, a tip shows once (relog or
     * death don't repeat it), and a second tip waits for the two-minute gap.
     */
    private static String tips(FakePlayer hero) {
        List<String> bad = new ArrayList<>();
        var tips = com.dominiontrademarketing.kingdomcore.qol.Tips.TIPS;
        java.util.Set<String> ids = new java.util.HashSet<>();
        var dispatcher = hero.server.getCommands().getDispatcher();
        var source = hero.createCommandSourceStack();
        for (var t : tips) {
            if (!ids.add(t.id())) bad.add("tip id twice: " + t.id());
            var parsed = dispatcher.parse(t.command(), source);
            if (parsed.getReader().canRead() || !parsed.getExceptions().isEmpty() || parsed.getContext().getCommand() == null)
                bad.add("tip " + t.id() + " button runs no command: /" + t.command());
        }
        com.dominiontrademarketing.kingdomcore.qol.Tips.reset(hero);
        try {
            com.dominiontrademarketing.kingdomcore.qol.Tips.trigger(hero, "death");
            if (!com.dominiontrademarketing.kingdomcore.qol.Tips.shown(hero, "death")) bad.add("death tip not remembered");
            if (com.dominiontrademarketing.kingdomcore.qol.Tips.due(hero) != null) bad.add("a second tip came without the gap");
            com.dominiontrademarketing.kingdomcore.qol.Tips.trigger(hero, "death");
            if (com.dominiontrademarketing.kingdomcore.qol.Tips.shown(hero, "death")
                    && hero.getPersistentData().getCompound(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG)
                            .getString("kingdom_core_tips").split(",").length != 1) bad.add("death tip saved twice");
            // Discover quests: every one exists, the bank tip starts its quest, talking to the Banker finishes it
            for (var e : com.dominiontrademarketing.kingdomcore.qol.Tips.DISCOVER.entrySet()) {
                var q = Definitions.quests().get(e.getValue());
                if (q == null) bad.add("tip " + e.getKey() + " starts missing quest " + e.getValue());
                else if (q.objectives().isEmpty() || q.objectives().get(0).type() != QuestDefinition.ObjectiveType.VISIT
                        || NpcManager.Role.byId(q.objectives().get(0).target()) == null) bad.add(e.getValue() + " doesn't send you to a town NPC");
            }
            PlayerRecord pr = KingdomData.get(hero.server).player(hero.getUUID());
            pr.activeQuests.remove("discover_banker");
            pr.completedQuests.remove("discover_banker");
            com.dominiontrademarketing.kingdomcore.qol.Tips.trigger(hero, "bank");
            if (!pr.activeQuests.containsKey("discover_banker")) bad.add("bank tip didn't start the Discover quest");
            QuestManager.visited(hero, NpcManager.Role.BANKER);
            if (pr.activeQuests.containsKey("discover_banker") || !pr.completedQuests.contains("discover_banker"))
                bad.add("talking to the Banker didn't finish the Discover quest");
            pr.completedQuests.remove("discover_banker");
        } finally {
            com.dominiontrademarketing.kingdomcore.qol.Tips.reset(hero);
        }
        return verdict(bad, tips.size() + " tips");
    }

    private static String bossReadyLevels(FakePlayer hero) {
        List<String> bad = new ArrayList<>();
        PlayerRecord r = KingdomData.get(hero.server).player(hero.getUUID());
        int savedLevel = r.level;
        java.util.Set<String> savedClears = new java.util.LinkedHashSet<>(r.bossClears);
        try {
            int last = 0;
            for (var d : com.dominiontrademarketing.kingdomcore.quest.BossPath.order()) {
                int ready = com.dominiontrademarketing.kingdomcore.quest.BossPath.readyLevel(d.id());
                if (ready <= 0) bad.add(d.id() + " has no ready level");
                else if (ready <= last) bad.add(d.id() + " ready at Lv " + ready + ", not above the boss before (Lv " + last + ")");
                last = Math.max(last, ready);
            }
            r.bossClears.clear();
            r.level = 1;
            var first = com.dominiontrademarketing.kingdomcore.quest.BossPath.json(hero).getAsJsonArray("bosses").get(0).getAsJsonObject();
            if (!first.has("ready")) bad.add("boss path has no ready level for " + first.get("id").getAsString());
            String steps = first.getAsJsonArray("steps").toString();
            if (!steps.contains("Get to Lv")) bad.add("boss path at Lv 1 has no level step: " + steps);
            r.level = 50;
            steps = com.dominiontrademarketing.kingdomcore.quest.BossPath.json(hero).getAsJsonArray("bosses").get(0).getAsJsonObject().getAsJsonArray("steps").toString();
            if (steps.contains("Get to Lv")) bad.add("boss path at Lv 50 still asks to level up: " + steps);
        } finally {
            r.level = savedLevel;
            r.bossClears.clear();
            r.bossClears.addAll(savedClears);
        }
        return verdict(bad, "");
    }

    private static boolean tier3Left(FakePlayer hero, com.dominiontrademarketing.kingdomcore.rules.ClassDefinition cls) {
        return !com.dominiontrademarketing.kingdomcore.npc.GearPath.next(hero, cls).isEmpty();
    }

    private static NpcEntity npc(ServerLevel level, BlockPos center, NpcManager.Role role) {
        return NpcManager.spawn(level, center.getX() - 1.5, center.getY(), center.getZ() + 0.5, 0f, role);
    }
}
