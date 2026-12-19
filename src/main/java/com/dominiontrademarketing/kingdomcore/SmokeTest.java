package com.dominiontrademarketing.kingdomcore;

import java.util.ArrayList;
import java.util.List;

import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.dungeon.DungeonManager;
import com.dominiontrademarketing.kingdomcore.registry.ModEntities;
import com.dominiontrademarketing.kingdomcore.town.TownBuilder;
import com.dominiontrademarketing.kingdomcore.skills.Passives;
import com.dominiontrademarketing.kingdomcore.skills.SkillRegistry;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Boot check used by CI (./gradlew runSmokeTestServer).
 * Only active when the JVM is started with -Dkingdom_core.smokeTest=true.
 * Once the server has fully started, it checks the mods, data files and dungeon setup,
 * logs PASS or FAIL and shuts the server down. This is not a play test.
 */
public final class SmokeTest {
    public static final String RESULT_PREFIX = "KINGDOM_CORE_SMOKE_TEST: ";

    private static final ResourceKey<Level> TWILIGHT_FOREST = ResourceKey.create(
            Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("twilightforest", "twilight_forest"));

    private SmokeTest() {}

    static boolean isEnabled() {
        return Boolean.getBoolean("kingdom_core.smokeTest");
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        List<String> failures = new ArrayList<>();
        if ("only".equals(System.getProperty("kingdom_core.smokeTest.town"))) {
            townSection(server, failures, true);
            pending = failures;
            finishAt = server.getTickCount() + 20;
            return;
        }

        check(failures, "kingdom_core loaded", ModList.get().isLoaded(KingdomCore.MODID));
        check(failures, "twilightforest loaded", ModList.get().isLoaded("twilightforest"));
        check(failures, "regions_unexplored loaded", ModList.get().isLoaded("regions_unexplored"));
        check(failures, "tectonic loaded", ModList.get().isLoaded("tectonic"));
        check(failures, "regions_unexplored biomes in overworld", server.overworld().getChunkSource().getGenerator()
                .getBiomeSource().possibleBiomes().stream()
                .anyMatch(b -> b.unwrapKey().map(k -> k.location().getNamespace().equals("regions_unexplored")).orElse(false)));
        check(failures, "twilight_forest dimension", server.levelKeys().contains(TWILIGHT_FOREST));
        check(failures, "kingdom_core:dungeons dimension", server.getLevel(DungeonManager.DUNGEON_DIMENSION) != null);
        check(failures, "naga dungeon file", Definitions.dungeon("naga") != null);
        check(failures, "cleric quest file", Definitions.quests().containsKey("cleric"));
        check(failures, "bounties for the Bounty Master", Definitions.quests().values().stream().filter(q -> q.repeatable() && q.giver().equals("quest_board")).count() >= 5);
        check(failures, "Naga story chain links up", Definitions.quests().containsKey("slay_the_naga") && Definitions.quests().values().stream().allMatch(q -> q.requiresQuest().isEmpty() || Definitions.quests().containsKey(q.requiresQuest())));
        check(failures, "cleric companion file", Definitions.companions().containsKey("cleric"));
        check(failures, "discord config template", java.nio.file.Files.exists(
                net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("kingdom_core-discord.json")));
        // Xela (tools/xela) reads the player command list; it must hold player commands and no op-only ones.
        List<String> playerCommands = com.dominiontrademarketing.kingdomcore.discord.PlayerCommandList.list(server);
        check(failures, "player command list for Xela", playerCommands.contains("/hub") && playerCommands.stream().anyMatch(c -> c.startsWith("/tpa "))
                && playerCommands.contains("/ask <question>")
                && playerCommands.stream().noneMatch(c -> c.startsWith("/kingdom admin") || c.startsWith("/op ")));
        check(failures, "5 base classes", Definitions.classes().values().stream().filter(c -> !c.spinOff()).count() == 5);
        // spin-off classes: every one has a base class, a trait, a way to unlock it and a hint saying how
        List<String> badSpinOffs = new ArrayList<>();
        for (var cls : Definitions.classes().values()) {
            if (!cls.spinOff()) continue;
            if (!Definitions.classes().containsKey(cls.parent())) badSpinOffs.add(cls.id() + " parent");
            if (cls.traitName().isEmpty()) badSpinOffs.add(cls.id() + " trait");
            var u = cls.unlock();
            if (u.level() <= 0 && u.curse().isEmpty() && u.boss().isEmpty() && u.trialKills() <= 0) badSpinOffs.add(cls.id() + " has no unlock");
            if (u.hint().isEmpty()) badSpinOffs.add(cls.id() + " hint");
            if (!u.boss().isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse(u.boss())).isEmpty()) {
                badSpinOffs.add(cls.id() + " boss " + u.boss());
            }
            if (cls.skills().size() != 11) badSpinOffs.add(cls.id() + " has " + cls.skills().size() + " skills");
        }
        badSpinOffs.addAll(com.dominiontrademarketing.kingdomcore.skills.SpinOffSkills.selfCheckPublic());
        KingdomCore.LOGGER.info("{}spin-off classes: {} bad {}", RESULT_PREFIX,
                Definitions.classes().values().stream().filter(c -> c.spinOff()).map(c -> c.id()).toList(), badSpinOffs);
        check(failures, "spin-off classes", badSpinOffs.isEmpty() && Definitions.classes().keySet().containsAll(java.util.List.of("werewolf", "berserker", "vampire", "hexblade", "witch", "necromancer", "beastmaster", "spirit_hunter", "paladin", "grave_knight")));
        // biome names for the world map: enough named areas, and every label points at a real biome
        var regions = com.dominiontrademarketing.kingdomcore.world.BiomeRegions.build(server, 0, 0);
        int regionCount = regions.getAsJsonArray("labels").size();
        KingdomCore.LOGGER.info("{}biome names for the map: {} areas, {} biomes, {} bytes", RESULT_PREFIX, regionCount,
                regions.getAsJsonArray("biomes").size(), regions.toString().length());
        check(failures, "biome names for the map", regionCount >= 10 && regions.toString().length() < 200_000);
        List<String> missing = new ArrayList<>();
        for (var cls : Definitions.classes().values()) {
            for (var skill : cls.skills()) {
                String key = skill.key(cls.id());
                boolean known = skill.active() ? SkillRegistry.active(key) != null : Passives.KNOWN.contains(key);
                if (!known) missing.add(key);
            }
        }
        KingdomCore.LOGGER.info("{}skills without code: {}", RESULT_PREFIX, missing);
        check(failures, "every skill has code", missing.isEmpty());
        // class stats: no class without a strength and a weakness (kingdom_settings/class_stats.json)
        List<String> noStats = com.dominiontrademarketing.kingdomcore.skills.ClassStatHooks.stats().problems(Definitions.classes().keySet());
        KingdomCore.LOGGER.info("{}class stats problems: {}", RESULT_PREFIX, noStats);
        check(failures, "every class has stats with a strength and a weakness", noStats.isEmpty());
        // Shops, bestiary and town NPC spots: every item, potion and icon must exist.
        check(failures, "market, alchemist and blacksmith shops", Definitions.shops().containsKey("market") && Definitions.shops().containsKey("alchemist") && Definitions.shops().containsKey("blacksmith"));
        List<String> badShop = new ArrayList<>();
        for (var shop : Definitions.shops().values()) {
            if (com.dominiontrademarketing.kingdomcore.npc.NpcManager.Role.byId(shop.npc()) == null) badShop.add(shop.id() + " npc " + shop.npc());
            for (var e : shop.entries()) {
                var stack = com.dominiontrademarketing.kingdomcore.shop.ShopItems.stack(e);
                if (stack.isEmpty()) badShop.add(shop.id() + " " + e.item());
                if (!e.potion().isEmpty() && net.minecraft.core.registries.BuiltInRegistries.POTION.getHolder(ResourceLocation.parse(e.potion())).isEmpty()) {
                    badShop.add(shop.id() + " " + e.potion());
                }
            }
        }
        KingdomCore.LOGGER.info("{}bad shop entries: {}", RESULT_PREFIX, badShop);
        check(failures, "every shop item exists", badShop.isEmpty());
        List<String> badBoss = new ArrayList<>();
        for (var b : Definitions.bestiary().values()) {
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(b.icon()))) badBoss.add(b.id() + " icon " + b.icon());
            if (!net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.containsKey(ResourceLocation.parse(b.entity()))) badBoss.add(b.id() + " entity " + b.entity());
        }
        KingdomCore.LOGGER.info("{}bad bestiary entries: {}", RESULT_PREFIX, badBoss);
        check(failures, "a bestiary page with real icon and entity for every gate boss", Definitions.bestiary().size() == Definitions.dungeons().size() && badBoss.isEmpty());
        // every rare boss and world enemy has a bestiary page (summons, raiders and town folk don't)
        List<String> badCreature = new ArrayList<>();
        java.util.Set<String> noPage = java.util.Set.of("spirit_wolf", "ilvrae_shade", "countess_mirror", "raid_captain", "raid_trooper",
                "roost_beast", "guardian", "companion", "npc", "boulder");
        for (var type : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE) {
            var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (!key.getNamespace().equals(KingdomCore.MODID) || noPage.contains(key.getPath())) continue;
            if (type.getCategory() == net.minecraft.world.entity.MobCategory.MISC) continue;
            if (Definitions.bestiary().containsKey(key.getPath())) continue; // our own gate bosses: on the boss pages
            if (!Definitions.creatures().containsKey(key.getPath())) badCreature.add(key.getPath() + " has no page");
        }
        for (var b : Definitions.creatures().values()) {
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(b.icon()))) badCreature.add(b.id() + " icon " + b.icon());
            if (!net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.containsKey(ResourceLocation.parse(b.entity()))) badCreature.add(b.id() + " entity " + b.entity());
            if (b.description().isEmpty() || b.tips().isEmpty() || b.drops().isEmpty()) badCreature.add(b.id() + " page is missing text");
        }
        long rare = Definitions.creatures().values().stream().filter(b -> b.category().equals("rare")).count();
        KingdomCore.LOGGER.info("{}bestiary creatures: {} ({} rare), problems: {}", RESULT_PREFIX, Definitions.creatures().size(), rare, badCreature);
        check(failures, "every rare boss and world enemy has a bestiary page", badCreature.isEmpty()
                && rare == com.dominiontrademarketing.kingdomcore.boss.RareBosses.BOSSES.size());
        var spots = TownBuilder.loadMeta(server);
        List<String> noRole = new ArrayList<>();
        if (spots != null) {
            for (String spot : spots.npcs().keySet()) {
                if (com.dominiontrademarketing.kingdomcore.town.TownNpcSpots.roleForSpot(spot) == null) noRole.add(spot);
            }
        }
        check(failures, "every town NPC spot has a role " + noRole, spots != null && noRole.isEmpty());
        List<String> missingSkins = new ArrayList<>();
        for (var role : com.dominiontrademarketing.kingdomcore.npc.NpcManager.Role.values()) {
            if (com.dominiontrademarketing.kingdomcore.npc.NpcManager.customSkin(role)
                    && KingdomCore.class.getResource("/assets/kingdom_core/textures/entity/npc/" + role.id() + ".png") == null) {
                missingSkins.add(role.id());
            }
        }
        check(failures, "every painted NPC skin is in the jar " + missingSkins, missingSkins.isEmpty());
        List<String> mining = com.dominiontrademarketing.kingdomcore.mining.MiningSelfTest.check(server);
        check(failures, "mining ores, gems and ore spawning by land " + mining, mining.isEmpty());
        check(failures, "npc entity", ModEntities.NPC.get().create(server.overworld()) != null);
        check(failures, "companion entity", ModEntities.COMPANION.get().create(server.overworld()) != null);
        check(failures, "animal companion entity", ModEntities.ANIMAL_COMPANION.get().create(server.overworld()) != null);
        // every animal companion's model, animations (idle, walk, attack) and texture are in the jar
        for (var def : Definitions.companions().values()) {
            if (!def.animal()) continue;
            String m = def.model();
            boolean ok = KingdomCore.class.getResource("/assets/kingdom_core/geo/entity/" + m + ".geo.json") != null
                    && KingdomCore.class.getResource("/assets/kingdom_core/textures/entity/" + m + ".png") != null;
            var anims = KingdomCore.class.getResourceAsStream("/assets/kingdom_core/animations/entity/" + m + ".animation.json");
            if (anims == null) ok = false;
            else {
                try (var r = new java.io.InputStreamReader(anims, java.nio.charset.StandardCharsets.UTF_8)) {
                    var all = com.google.gson.JsonParser.parseReader(r).getAsJsonObject().getAsJsonObject("animations");
                    for (String n : List.of("idle", "walk", "attack")) if (!all.has(n)) ok = false;
                } catch (java.io.IOException | RuntimeException e) {
                    ok = false;
                }
            }
            check(failures, "animal companion model " + def.id() + " (" + m + ")", ok);
        }
        check(failures, "progress_naga advancement", server.getAdvancements().get(ResourceLocation.parse("twilightforest:progress_naga")) != null);

        // Every boss dungeon: its file, its advancement, its arena (each theme) and its boss spawning with a home point.
        check(failures, "14 boss dungeons", Definitions.dungeons().size() == 14);
        List<String> arenas = new ArrayList<>();
        int slot = 0;
        for (var def : Definitions.dungeons().values()) {
            String arena;
            try {
                arena = DungeonManager.selfTest(server, def.id(), slot++);
            } catch (RuntimeException e) {
                KingdomCore.LOGGER.error("Arena self test threw for {}", def.id(), e);
                arena = "FAIL " + e;
            }
            KingdomCore.LOGGER.info("{}arena {}: {}", RESULT_PREFIX, def.id(), arena);
            if (!arena.startsWith("OK")) arenas.add(def.id());
            if (!def.advancement().isEmpty() && server.getAdvancements().get(ResourceLocation.parse(def.advancement())) == null) arenas.add(def.id() + " advancement");
            if (!def.requires().isEmpty() && Definitions.dungeon(def.requires()) == null) arenas.add(def.id() + " requires " + def.requires());
            if (!com.dominiontrademarketing.kingdomcore.dungeon.ArenaTheme.IDS.contains(def.theme())) arenas.add(def.id() + " theme " + def.theme());
        }
        check(failures, "every boss arena builds and its boss spawns " + arenas, arenas.isEmpty());
        check(failures, "every bestiary boss has a dungeon", Definitions.bestiary().values().stream().allMatch(b -> Definitions.dungeon(b.dungeon()) != null));

        String gate;
        try {
            gate = gateSelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Gate self test threw", e);
            gate = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}gate: {}", RESULT_PREFIX, gate);
        check(failures, "boss gate site search and shrine", gate.startsWith("OK"));

        // kingdom_core.smokeTest.town: true = all town checks here, false = skip the slow ones (another job or
        // no town change), only = nothing but the town checks (CI's own town job)
        townSection(server, failures, !"false".equals(System.getProperty("kingdom_core.smokeTest.town")));

        String land;
        try {
            land = landSelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Land self test threw", e);
            land = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}land: {}", RESULT_PREFIX, land);
        check(failures, "land protection and kingdom claims", land.startsWith("OK"));

        String kingdomData = com.dominiontrademarketing.kingdomcore.kingdom.KingdomSelfTest.dataCheck();
        KingdomCore.LOGGER.info("{}kingdom modules: {}", RESULT_PREFIX, kingdomData);
        check(failures, "every kingdom module has real blocks in every theme", kingdomData.startsWith("OK"));
        String craftData = com.dominiontrademarketing.kingdomcore.kingdom.KingdomSelfTest.craftDataCheck();
        KingdomCore.LOGGER.info("{}kingdom crafting data: {}", RESULT_PREFIX, craftData);
        check(failures, "every kingdom recipe, rune and ward is real", craftData.startsWith("OK"));
        String npcData = com.dominiontrademarketing.kingdomcore.kingdom.KingdomSelfTest.npcDataCheck();
        KingdomCore.LOGGER.info("{}clan npc data: {}", RESULT_PREFIX, npcData);
        check(failures, "every clan NPC role, price and expedition is real", npcData.startsWith("OK"));
        String raidData = com.dominiontrademarketing.kingdomcore.kingdom.KingdomSelfTest.raidDataCheck();
        KingdomCore.LOGGER.info("{}kingdom raid data: {}", RESULT_PREFIX, raidData);
        check(failures, "every raider is a real mob and every theme has a chronicle", raidData.startsWith("OK"));
        String kingdomBuild = com.dominiontrademarketing.kingdomcore.kingdom.KingdomSelfTest.buildCheck(server);
        KingdomCore.LOGGER.info("{}kingdom build: {}", RESULT_PREFIX, kingdomBuild);
        check(failures, "kingdom modules build, upgrade, re-theme, move, demolish, craft, produce, hire NPCs, raids and chronicles", kingdomBuild.startsWith("OK"));
        String enemies;
        try {
            enemies = enemySelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Enemy self test threw", e);
            enemies = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}enemies: {}", RESULT_PREFIX, enemies);
        check(failures, "world enemies spawn, drop loot and have spawn rules", enemies.startsWith("OK"));
        String wilds;
        try {
            wilds = wildsSelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Wilds spawn self test threw", e);
            wilds = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}natural spawning: {}", RESULT_PREFIX, wilds);
        check(failures, "world enemies spawn naturally out in the wilds (not in town)", wilds.startsWith("OK"));
        check(failures, "geckolib loaded", ModList.get().isLoaded("geckolib"));
        check(failures, "better combat + player animator + cloth config loaded", ModList.get().isLoaded("bettercombat")
                && ModList.get().isLoaded("playeranimator") && ModList.get().isLoaded("cloth_config"));
        String swings = com.dominiontrademarketing.kingdomcore.combat.CombatSelfTest.weaponAttributes(server);
        KingdomCore.LOGGER.info("{}better combat swings for our weapons: {}", RESULT_PREFIX, swings);
        check(failures, "every Kingdom weapon has a Better Combat swing set", swings.startsWith("OK"));
        check(failures, "enemy bounties", Definitions.quests().containsKey("troll_trouble")
                && Definitions.quests().containsKey("wolf_at_the_door") && Definitions.quests().containsKey("knives_in_the_dark"));
        String bosses;
        try {
            bosses = bossSelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Rare boss self test threw", e);
            bosses = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}rare bosses: {}", RESULT_PREFIX, bosses);
        check(failures, "rare bosses spawn, die cleanly and have their secret items", bosses.startsWith("OK"));
        check(failures, "rare boss health bar only shows near the boss (not from 100 blocks away)",
                com.dominiontrademarketing.kingdomcore.boss.RareBossCore.showsBar(20 * 20, false)
                        && !com.dominiontrademarketing.kingdomcore.boss.RareBossCore.showsBar(100 * 100, false)
                        && !com.dominiontrademarketing.kingdomcore.boss.RareBossCore.showsBar(50 * 50, false)
                        && com.dominiontrademarketing.kingdomcore.boss.RareBossCore.showsBar(50 * 50, true));

        String vanillaCuts = com.dominiontrademarketing.kingdomcore.qol.VanillaCuts.selfTest(server);
        KingdomCore.LOGGER.info("{}vanilla cuts: {}", RESULT_PREFIX, vanillaCuts);
        check(failures, "vanilla shortcuts cut (diamond/netherite gear, mace, totems; Nether and End closed)", vanillaCuts.startsWith("OK"));
        String gateBosses;
        try {
            gateBosses = com.dominiontrademarketing.kingdomcore.boss.gate.GateBossSelfTest.run(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Gate boss self test threw", e);
            gateBosses = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}act 2 gate bosses: {}", RESULT_PREFIX, gateBosses);
        check(failures, "Act 2 gate bosses: punish windows, wards and moves work", gateBosses.startsWith("OK"));

        String twilight = com.dominiontrademarketing.kingdomcore.dungeon.TwilightTrim.selfTest(server);
        KingdomCore.LOGGER.info("{}twilight forest trim: {}", RESULT_PREFIX, twilight);
        check(failures, "Twilight Forest bosses drop only useful loot and no Twilight gear can be made", twilight.startsWith("OK"));
        String gear = com.dominiontrademarketing.kingdomcore.gear.GearSelfTest.run(server);
        KingdomCore.LOGGER.info("{}gear: {}", RESULT_PREFIX, gear);
        check(failures, "class weapons and armor", gear.startsWith("OK"));
        String bows = bowArtSelfTest();
        KingdomCore.LOGGER.info("{}bow art: {}", RESULT_PREFIX, bows);
        check(failures, "bow icons face the vanilla way (limbs top left), so they sit right in the hand", bows.startsWith("OK"));
        String skillAnims = com.dominiontrademarketing.kingdomcore.anim.SkillAnims.selfTest();
        KingdomCore.LOGGER.info("{}skill animations: {}", RESULT_PREFIX, skillAnims);
        check(failures, "every animated class's active skills have a readable animation", skillAnims.startsWith("OK"));
        String sheathed = com.dominiontrademarketing.kingdomcore.look.SheathedWeapons.selfTest(server);
        KingdomCore.LOGGER.info("{}put-away weapons: {}", RESULT_PREFIX, sheathed);
        check(failures, "put-away weapons show on the back (never the held one, never a twin)", sheathed.startsWith("OK"));
        String looks = com.dominiontrademarketing.kingdomcore.look.GearLooks.selfTest();
        KingdomCore.LOGGER.info("{}gear looks: {}", RESULT_PREFIX, looks);
        check(failures, "every class gear set wears a Fantasy Armor look and a Fantasy Weapons model that exist", looks.startsWith("OK"));
        String costumes = com.dominiontrademarketing.kingdomcore.look.Costumes.selfTest();
        KingdomCore.LOGGER.info("{}costumes: {}", RESULT_PREFIX, costumes);
        check(failures, "every costume's pieces, boss and level exist and no two look the same", costumes.startsWith("OK"));

        // Play the main loops with fake players, then let the server tick so delayed skill effects run.
        for (GameplaySelfTest.Result r : GameplaySelfTest.run(server)) {
            KingdomCore.LOGGER.info("{}gameplay {}: {}", RESULT_PREFIX, r.name(), r.detail());
            check(failures, "gameplay: " + r.name(), r.ok());
        }
        pending = failures;
        finishAt = server.getTickCount() + GameplaySelfTest.SETTLE_TICKS;
    }

    /**
     * Farm animals: every pen animal stands inside its pen, one that got out is put back, and wild animals don't
     * spawn in town (play test 2026-12-17: animals stood outside the pens).
     */
    /**
     * The town: tiles load, townsfolk, and (when {@code slow}) every town block placed and the real build on real
     * terrain (about 5 minutes). CI runs the slow part in its own job, beside the rest of the boot check.
     */
    private static void townSection(MinecraftServer server, List<String> failures, boolean slow) {
        String town;
        try {
            town = townSelfTest(server);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Town self test threw", e);
            town = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}town: {}", RESULT_PREFIX, town);
        check(failures, "town tiles load and place", town.startsWith("OK"));
        var townMeta = com.dominiontrademarketing.kingdomcore.town.TownBuilder.loadMeta(server);
        java.util.List<String> badMobs = townMeta == null ? java.util.List.of("no town.json") : townMeta.mobs().stream()
                .map(com.dominiontrademarketing.kingdomcore.town.TownBuilder.MobSpot::type)
                .filter(t -> net.minecraft.world.entity.EntityType.byString(t).isEmpty()).distinct().toList();
        KingdomCore.LOGGER.info("{}town mobs={} unknown types={}", RESULT_PREFIX, townMeta == null ? 0 : townMeta.mobs().size(), badMobs);
        check(failures, "town townsfolk and animals", townMeta != null && townMeta.mobs().size() > 40 && badMobs.isEmpty());
        // no mobs during the town checks: hostiles (a Gloom Slime eats lanterns) would change blocks mid-check
        boolean spawning = server.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING);
        server.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING).set(false, server);
        clearHostiles(server);
        // CI skips the two slow town checks (about 5 minutes) for pull requests that touch neither the town nor
        // world generation; main, batches and the nightly run always do them.
        if (!slow) {
            KingdomCore.LOGGER.info("{}town check: skipped here (CI runs it in its own job, or the change doesn't touch the town or world generation)", RESULT_PREFIX);
            KingdomCore.LOGGER.info("{}town on real terrain: skipped", RESULT_PREFIX);
        } else {
        String full;
        try {
            full = com.dominiontrademarketing.kingdomcore.town.TownCheck.run(server, new net.minecraft.core.BlockPos(-300_000, 230, -300_000));
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Town check threw", e);
            full = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}town check: {}", RESULT_PREFIX, full);
        check(failures, "every town block placed and supported", full.startsWith("OK"));
        // the real in-game build on real terrain: clear, blend the land around it, place, spawn, sweep
        String real;
        try {
            var lvl = server.overworld();
            var m = com.dominiontrademarketing.kingdomcore.town.TownBuilder.loadMeta(server);
            int cx = 300_000, cz = 300_000;
            int gy = com.dominiontrademarketing.kingdomcore.town.TownBuilder.groundFor(lvl, m, cx, cz);
            var o = new net.minecraft.core.BlockPos(cx - m.sizeX() / 2, gy - m.groundY(), cz - m.sizeZ() / 2);
            // any error logged while building (e.g. a bad floating name) fails the check
            java.util.List<String> logged = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            var ctx = (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
            var catcher = new org.apache.logging.log4j.core.appender.AbstractAppender("kingdom_core_smoke", null, null, true,
                    org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
                @Override
                public void append(org.apache.logging.log4j.core.LogEvent e) {
                    if (e.getLevel().isMoreSpecificThan(org.apache.logging.log4j.Level.ERROR)) {
                        logged.add(e.getLoggerName() + ": " + e.getMessage().getFormattedMessage());
                    }
                }
            };
            catcher.start();
            ctx.getRootLogger().addAppender(catcher);
            // an older town 2 blocks higher first, like re-placing the town on the live server: nothing may drop
            int dropped = com.dominiontrademarketing.kingdomcore.town.TownBuilder.buildNow(lvl, m, o.above(2));
            dropped += com.dominiontrademarketing.kingdomcore.town.TownBuilder.buildNow(lvl, m, o);
            ctx.getRootLogger().removeAppender(catcher);
            // cave entrances generated here were just levelled with the hills: the entrance walk leaves them out
            com.dominiontrademarketing.kingdomcore.world.RavineFill.testTown = new net.minecraft.core.BlockPos(cx, 0, cz);
            clearHostiles(server);
            String placed = com.dominiontrademarketing.kingdomcore.town.TownCheck.check(server, o, false);
            String edges = com.dominiontrademarketing.kingdomcore.town.TownCheck.edges(lvl, m, o);
            int items = com.dominiontrademarketing.kingdomcore.town.TownBuilder.itemsAround(lvl, m, o);
            if (items > 0) {
                var box = new net.minecraft.world.phys.AABB(o).inflate(400);
                java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
                for (var it : lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box)) {
                    kinds.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it.getItem().getItem()).getPath()
                            + "@" + it.blockPosition().subtract(o).toShortString(), 1, Integer::sum);
                }
                KingdomCore.LOGGER.info("{}dropped items near the real-terrain town: {}", RESULT_PREFIX, kinds);
            }
            // building names floating over the town, and each town NPC exactly once even after re-placing them
            var area = new net.minecraft.world.phys.AABB(o).inflate(m.sizeX() + 40, 400, m.sizeZ() + 40);
            var labelEntities = lvl.getEntities((net.minecraft.world.entity.Entity) null, area,
                    e -> e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.TownLabels.TAG)
                            && !e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.TownLabels.POSTER_TAG)
                            && !e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.OutskirtsBuilder.TAG));
            int labels = labelEntities.size();
            java.util.Set<String> shown = new java.util.TreeSet<>();
            for (var e : labelEntities) shown.add(com.dominiontrademarketing.kingdomcore.town.TownLabels.savedText(e));
            boolean textsOk = true;
            java.util.List<String> labelProblems = new java.util.ArrayList<>();
            for (var l : m.labels()) {
                if (shown.stream().noneMatch(t -> t.contains("\"" + l.name() + "\"") || t.contains(":\"" + l.name()))) {
                    labelProblems.add(l.name() + " text missing");
                }
                // in open air, so it is lit and not hidden inside a wall
                var at = o.offset(l.pos());
                if (!lvl.getBlockState(at).isAir()) labelProblems.add(l.name() + " inside " + lvl.getBlockState(at).getBlock().getDescriptionId());
                if (l.sign() != null && !l.name().equals(com.dominiontrademarketing.kingdomcore.town.TownLabels.signText(lvl, o.offset(l.sign())))) {
                    labelProblems.add(l.name() + " sign text missing");
                }
            }
            if (shown.stream().anyMatch(String::isBlank)) labelProblems.add("a name with empty text");
            textsOk = labelProblems.isEmpty();
            com.dominiontrademarketing.kingdomcore.town.TownNpcSpots.placeMissing(server);
            com.dominiontrademarketing.kingdomcore.npc.NpcManager.spawn(lvl, o.getX() + 0.5, o.getY() + 10, o.getZ() + 0.5, 0f,
                    com.dominiontrademarketing.kingdomcore.npc.NpcManager.Role.TAVERN);
            java.util.Map<String, Integer> roles = new java.util.TreeMap<>();
            for (var e : lvl.getEntities((net.minecraft.world.entity.Entity) null, area,
                    e -> com.dominiontrademarketing.kingdomcore.npc.NpcManager.isNpc(e))) {
                if (!e.isRemoved()) roles.merge(com.dominiontrademarketing.kingdomcore.npc.NpcManager.roleOf(e).id(), 1, Integer::sum);
            }
            boolean once = !roles.isEmpty() && roles.values().stream().allMatch(c -> c == 1);
            // town mobs: one full set from the latest placement, none left from the first build, none added
            // again by "town npcs" (which brings back only the ones that died)
            int mobsNow = com.dominiontrademarketing.kingdomcore.town.TownMobs.countCurrent(lvl, area);
            int mobsStale = com.dominiontrademarketing.kingdomcore.town.TownMobs.countStale(lvl, area);
            int mobsRefilled = com.dominiontrademarketing.kingdomcore.town.TownMobs.refill(lvl, m, o);
            boolean mobsOk = mobsNow == m.mobs().size() && mobsStale == 0 && mobsRefilled == 0;
            String pens = penSelfTest(lvl, m, o);
            mobsOk = mobsOk && pens.startsWith("OK");
            // every signpost and notice sign has its words
            java.util.List<String> blankSigns = new java.util.ArrayList<>();
            for (var sg : m.signs()) {
                String text = com.dominiontrademarketing.kingdomcore.town.TownLabels.allSignText(lvl, o.offset(sg.pos()));
                if (text.replace("|", "").isBlank()) blankSigns.add(sg.pos().toShortString());
            }
            boolean signsOk = blankSigns.isEmpty() && !m.signs().isEmpty();
            String market = marketSelfTest(lvl, m, o, area);
            signsOk = signsOk && market.startsWith("OK");
            boolean labelsOk = labels == m.labels().size() && labels > 0 && textsOk;
            // roads out of the gates, the farmstead, lumber camp and quarry yard, signposts (town life plan item 5)
            String outskirts = com.dominiontrademarketing.kingdomcore.town.OutskirtsBuilder.selfTest(lvl, m, o,
                    com.dominiontrademarketing.kingdomcore.town.OutskirtsBuilder.load(server));
            // the market bell, the smith's anvil, the bard's stage and the gate guard for the town's sounds
            String ambience = com.dominiontrademarketing.kingdomcore.town.TownAmbience.selfTest(lvl, o);
            real = (placed.startsWith("OK") && edges.startsWith("OK") && items == 0 && dropped == 0 && once && labelsOk && logged.isEmpty()
                    && mobsOk && signsOk && outskirts.startsWith("OK") && ambience.startsWith("OK") ? "OK" : "FAIL")
                    + " outskirts=[" + outskirts + "] ambience=[" + ambience + "]"
                    + " townMobs=" + mobsNow + "/" + m.mobs().size() + " staleMobs=" + mobsStale + " refilledRightAway=" + mobsRefilled
                    + " pens=[" + pens + "]"
                    + " signs=" + m.signs().size() + (blankSigns.isEmpty() ? "" : " blankSigns=" + blankSigns) + " market=[" + market + "]"
                    + " ground=" + gy + " town=[" + placed + "] edges=[" + edges + "] droppedItems=" + items + " droppedWhileBuilding=" + dropped
                    + " labels=" + labels + "/" + m.labels().size() + (textsOk ? "" : " labelProblems=" + labelProblems + " texts=" + shown) + " npcsPerRole=" + roles
                    + " errorsLogged=" + logged.size() + (logged.isEmpty() ? "" : " e.g. " + logged.subList(0, Math.min(3, logged.size())));
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Real-terrain town build threw", e);
            real = "FAIL " + e;
        }
        KingdomCore.LOGGER.info("{}town on real terrain: {}", RESULT_PREFIX, real);
        check(failures, "town built on real terrain fits in", real.startsWith("OK"));
        }
        server.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING).set(spawning, server);
    }

    /**
     * Market square (play test 2026-12-17): the bounty board posters are up with readable text (no vanilla
     * monsters that never spawn), the fountain is closed in by a parapet a villager can't path over, and
     * "town redo fountain" re-places it without dropping anything.
     */
    private static String marketSelfTest(net.minecraft.server.level.ServerLevel lvl, com.dominiontrademarketing.kingdomcore.town.TownBuilder.Meta m,
            net.minecraft.core.BlockPos o, net.minecraft.world.phys.AABB area) {
        java.util.List<String> problems = new java.util.ArrayList<>();
        var posters = lvl.getEntities((net.minecraft.world.entity.Entity) null, area,
                e -> e.getTags().contains(com.dominiontrademarketing.kingdomcore.town.TownLabels.POSTER_TAG));
        StringBuilder all = new StringBuilder();
        for (var e : posters) all.append(com.dominiontrademarketing.kingdomcore.town.TownLabels.savedText(e));
        if (posters.size() != m.posters().size() || m.posters().size() < 3) problems.add("posters " + posters.size() + "/" + m.posters().size());
        if (!all.toString().contains("BOUNTY BOARD")) problems.add("no board title");
        if (all.toString().contains("Zombie")) problems.add("posters name zombies");
        int[] f = m.regions().get("fountain");
        if (f == null) return "FAIL no fountain region";
        net.minecraft.core.BlockPos c = o.offset((f[0] + f[2]) / 2, m.groundY(), (f[1] + f[3]) / 2);
        String redo = com.dominiontrademarketing.kingdomcore.town.TownBuilder.redo(lvl, m, o, "fountain").getString();
        if (!redo.startsWith("Rebuilt")) problems.add("redo: " + redo);
        int items = lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(c).inflate(12)).size();
        if (items > 0) problems.add(items + " items dropped by redo");
        // walk around the basin: every water cell's open neighbours must be water or a wall (no step-in edge)
        int water = 0, walls = 0, openEdges = 0;
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                var p = c.offset(dx, 1, dz);
                var st = lvl.getBlockState(p);
                if (st.getBlock() instanceof net.minecraft.world.level.block.WallBlock) walls++;
                if (!st.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) continue;
                water++;
                for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var q = p.relative(d);
                    var n = lvl.getBlockState(q);
                    // a wall touching the water gets waterlogged when the tiles are placed and spills it out
                    boolean held = n.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock || n.isCollisionShapeFullBlock(lvl, q);
                    if (!held) openEdges++;
                }
            }
        }
        // play test 2026-12-18: the square flooded. Any waterlogged block (or water) beside open air must spill
        // straight down into the basin, never onto the paving.
        int spills = 0;
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                for (int dy = 0; dy <= 7; dy++) {
                    var p = c.offset(dx, dy, dz);
                    var st = lvl.getBlockState(p);
                    if (!st.getFluidState().isSource()) continue;
                    for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        var q = p.relative(d);
                        if (!lvl.getBlockState(q).isAir()) continue;
                        var down = q.mutable();
                        while (lvl.getBlockState(down).isAir() && down.getY() > c.getY() - 3) down.move(net.minecraft.core.Direction.DOWN);
                        if (!lvl.getBlockState(down).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) spills++;
                    }
                }
            }
        }
        if (water < 50 || walls < 30 || openEdges > 0 || spills > 0)
            problems.add("basin water=" + water + " walls=" + walls + " openEdges=" + openEdges + " spills=" + spills);
        // a villager just outside the parapet can't find a way into the water
        var v = net.minecraft.world.entity.EntityType.VILLAGER.create(lvl);
        if (v != null) {
            v.moveTo(c.getX() + 0.5, c.getY() + 1, c.getZ() - 9.5, 0f, 0f);
            lvl.addFreshEntity(v);
            var path = v.getNavigation().createPath(c.offset(3, 1, 0), 0);
            boolean reaches = path != null && path.canReach();
            if (reaches) problems.add("villager can path into the fountain");
            v.discard();
        }
        return (problems.isEmpty() ? "OK" : "FAIL " + problems) + " posters=" + posters.size() + " basinWater=" + water + " parapet=" + walls;
    }

    private static String penSelfTest(net.minecraft.server.level.ServerLevel lvl,
            com.dominiontrademarketing.kingdomcore.town.TownBuilder.Meta m, net.minecraft.core.BlockPos o) {
        var data = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(lvl.getServer());
        java.util.List<String> problems = new java.util.ArrayList<>();
        int penned = 0, merchants = 0;
        net.minecraft.world.entity.Mob stray = null;
        com.dominiontrademarketing.kingdomcore.town.TownBuilder.MobSpot straySpot = null;
        for (int i = 0; i < m.mobs().size(); i++) {
            var spot = m.mobs().get(i);
            if (spot.pen() == null) continue;
            var id = data.townMobIds().get(i);
            var e = id == null ? null : lvl.getEntity(id);
            if (!(e instanceof net.minecraft.world.entity.Mob mob)) {
                problems.add("missing " + spot.type() + "@" + spot.pos().toShortString());
                continue;
            }
            penned++;
            if (spot.merchant() != null) {
                merchants++;
                if (!(e instanceof net.minecraft.world.entity.npc.Villager v) || !v.isNoAi() || v.getOffers().isEmpty()
                        || v.getVillagerData().getProfession() == net.minecraft.world.entity.npc.VillagerProfession.NONE) {
                    problems.add("stall trader not set up at " + spot.pos().toShortString());
                }
            }
            if (!spot.inPen(o, e.getX(), e.getZ())) problems.add("outside " + spot.type() + "@" + e.blockPosition().subtract(o).toShortString());
            if (!mob.hasRestriction()) problems.add("free to roam " + spot.type());
            if (stray == null) {
                stray = mob;
                straySpot = spot;
            }
        }
        if (penned == 0) problems.add("no pen animals");
        if (merchants < 8) problems.add("only " + merchants + " market stall traders");
        if (stray != null) {
            int[] b = straySpot.pen();
            stray.teleportTo(o.getX() + b[2] + 3.5, stray.getY(), o.getZ() + b[3] + 3.5);
            int back = com.dominiontrademarketing.kingdomcore.town.TownMobs.keepInPens(lvl, m, o);
            if (back != 1 || !straySpot.inPen(o, stray.getX(), stray.getZ())) problems.add("stray not put back (" + back + ")");
        }
        // buildNow skips the zone that "town place" sets when it starts; set it the same way for the spawn checks
        var oldZone = data.zones().get("town");
        data.zones().put("town", com.dominiontrademarketing.kingdomcore.land.ZoneAdmin.townArea(o.getX(), o.getZ(), m));
        var cow = net.minecraft.world.entity.EntityType.COW.create(lvl);
        double cx = o.getX() + m.sizeX() / 2.0, cz = o.getZ() + m.sizeZ() / 2.0;
        if (!com.dominiontrademarketing.kingdomcore.town.TownMobs.blocksSpawn(lvl, cow, net.minecraft.world.entity.MobSpawnType.NATURAL, cx, cz)) {
            problems.add("wild cow can spawn in town");
        }
        if (com.dominiontrademarketing.kingdomcore.town.TownMobs.blocksSpawn(lvl, cow, net.minecraft.world.entity.MobSpawnType.NATURAL, cx + 2000, cz)) {
            problems.add("wild cow blocked far from town");
        }
        if (com.dominiontrademarketing.kingdomcore.town.TownMobs.blocksSpawn(lvl, cow, net.minecraft.world.entity.MobSpawnType.BREEDING, cx, cz)) {
            problems.add("breeding blocked in town");
        }
        // the town is safe: no monster spawns on the slope outside the walls, none left pressed against them
        var zone = data.zones().get("town");
        var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(lvl);
        if (!com.dominiontrademarketing.kingdomcore.town.TownMobs.blocksSpawn(lvl, zombie, net.minecraft.world.entity.MobSpawnType.NATURAL, cx, zone.minZ() - 140)) {
            problems.add("monster can spawn in the safe ring outside the wall");
        }
        if (com.dominiontrademarketing.kingdomcore.town.TownMobs.blocksSpawn(lvl, zombie, net.minecraft.world.entity.MobSpawnType.NATURAL, cx, zone.minZ() - 200)) {
            problems.add("monster blocked far outside the wall");
        }
        int wallY = o.getY() + m.groundY() + 1;
        java.util.List<net.minecraft.world.entity.Mob> testMobs = new java.util.ArrayList<>();
        String[] what = {"at wall", "named at wall", "far out"};
        double[] dz = {-3, -3, -60};
        for (int i = 0; i < 3; i++) {
            var z = net.minecraft.world.entity.EntityType.ZOMBIE.create(lvl);
            z.moveTo(cx + i * 3, wallY + 40, zone.minZ() + dz[i], 0, 0);
            z.setNoAi(true);
            z.setNoGravity(true);
            if (i == 1) z.setCustomName(net.minecraft.network.chat.Component.literal("Test"));
            if (!lvl.addFreshEntity(z)) problems.add("test zombie " + what[i] + " not added");
            testMobs.add(z);
        }
        int cleared = com.dominiontrademarketing.kingdomcore.town.TownMobs.clearWalls(lvl);
        if (testMobs.get(0).isAlive()) problems.add("monster at the wall not cleared");
        if (!testMobs.get(1).isAlive()) problems.add("named monster at the wall removed");
        if (!testMobs.get(2).isAlive()) problems.add("monster far out removed");
        for (var t : testMobs) t.discard();
        // inside the walls nothing hostile stays, even named and persistent (event waves, raiders, quest mobs)
        int midZ = (zone.minZ() + zone.maxZ()) / 2;
        var named = net.minecraft.world.entity.EntityType.ZOMBIE.create(lvl);
        named.moveTo(cx + 0.5, wallY + 40, midZ + 0.5, 0, 0);
        named.setNoGravity(true);
        named.setPersistenceRequired();
        named.setCustomName(net.minecraft.network.chat.Component.literal("Raider"));
        named.addTag("kingdom_core_world_event");
        var allowed = net.minecraft.world.entity.EntityType.ZOMBIE.create(lvl);
        allowed.moveTo(cx + 3.5, wallY + 40, midZ + 0.5, 0, 0);
        allowed.setNoGravity(true);
        allowed.addTag(com.dominiontrademarketing.kingdomcore.town.TownMobs.ALLOWED_TAG);
        var boss = net.minecraft.world.entity.EntityType.ZOMBIE.create(lvl);
        boss.moveTo(cx + 6.5, wallY + 40, midZ + 0.5, 0, 0);
        boss.setNoGravity(true);
        boss.setPersistenceRequired();
        boss.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(300);
        var golem = net.minecraft.world.entity.EntityType.IRON_GOLEM.create(lvl);
        golem.moveTo(cx + 9.5, wallY + 40, midZ + 0.5, 0, 0);
        golem.setNoGravity(true);
        for (var t : java.util.List.of(named, allowed, boss, golem)) lvl.addFreshEntity(t);
        int inside = com.dominiontrademarketing.kingdomcore.town.TownMobs.clearInside(lvl);
        if (named.isAlive()) problems.add("named, persistent hostile inside town not removed");
        if (!allowed.isAlive()) problems.add("hostile an admin allowed in town was removed");
        if (!golem.isAlive()) problems.add("an iron golem inside town was removed");
        if (boss.isAlive() && zone.contains(com.dominiontrademarketing.kingdomcore.rules.Area.OVERWORLD, boss.getBlockX(), boss.getBlockZ())) {
            problems.add("boss still inside town at " + boss.blockPosition().toShortString());
        }
        for (var e : lvl.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                new net.minecraft.world.phys.AABB(zone.minX(), lvl.getMinBuildHeight(), zone.minZ(), zone.maxX() + 1, lvl.getMaxBuildHeight(), zone.maxZ() + 1),
                com.dominiontrademarketing.kingdomcore.town.TownMobs::hostileInTown)) {
            if (e != allowed) problems.add("hostile left inside town: " + e.getType().getDescriptionId() + " at " + e.blockPosition().toShortString());
        }
        for (var t : java.util.List.of(named, allowed, boss, golem)) t.discard();
        if (inside < 2) problems.add("only " + inside + " hostiles handled inside town");
        if (oldZone == null) data.zones().remove("town");
        else data.zones().put("town", oldZone);
        return (problems.isEmpty() ? "OK" : "FAIL " + problems) + " penAnimals=" + penned + " wallCleared=" + cleared;
    }

    private static List<String> pending;
    private static int finishAt;

    /** A few seconds after the checks: if the server is still running (no skill effect crashed it), report and stop. */
    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (pending == null || event.getServer().getTickCount() < finishAt) return;
        List<String> failures = pending;
        pending = null;
        KingdomCore.LOGGER.info("{}server ticked {} times after the gameplay checks without a crash", RESULT_PREFIX, GameplaySelfTest.SETTLE_TICKS);
        boolean pass = failures.isEmpty();
        if (!pass) KingdomCore.LOGGER.error("{}failed checks: {}", RESULT_PREFIX, failures);
        KingdomCore.LOGGER.info("{}{}", RESULT_PREFIX, pass ? "PASS" : "FAIL");
        event.getServer().halt(false);
    }

    /** Finds a site for every gate (terrain heights only, no chunks made), then builds one shrine far away and checks it. */
    private static String gateSelfTest(MinecraftServer server) {
        var level = server.overworld();
        StringBuilder sites = new StringBuilder();
        for (var def : Definitions.dungeons().values()) {
            long t0 = System.currentTimeMillis();
            var p = com.dominiontrademarketing.kingdomcore.dungeon.BossGates.findSite(level, def, 0, 0, List.of(), null);
            sites.append(System.currentTimeMillis() - t0).append("ms ");
            sites.append(def.id()).append('@').append(p.getX()).append(',').append(p.getZ()).append(' ');
        }
        int x = -250_000;
        int z = -250_000;
        level.getChunk(x >> 4, z >> 4);
        int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        net.minecraft.core.BlockPos g = com.dominiontrademarketing.kingdomcore.dungeon.GateBuilder.build(level, x, ground, z, "hydra", 45);
        var stone = level.getBlockState(g.below());
        boolean ok = stone.is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN) && level.getBlockState(g).isAir();
        // The Naga's serpent shrine (to the Gemini concept): gate stone in a portal frame, a clear way in, the head reared up on the right.
        int nx = -250_200;
        level.getChunk(nx >> 4, z >> 4);
        int nGround = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, nx, z) - 1;
        net.minecraft.core.BlockPos n = com.dominiontrademarketing.kingdomcore.dungeon.GateBuilder.build(level, nx, nGround, z, "naga", 0);
        List<String> naga = new ArrayList<>();
        if (!level.getBlockState(n.below()).is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)) naga.add("no gate stone");
        for (int f = 1; f <= 14; f++) {
            for (int y = 0; y < 5; y++) {
                if (!level.getBlockState(n.offset(0, y, -f)).isAir()) naga.add("way in blocked at " + f + "," + y);
            }
        }
        // Bearing 0: the shrine faces north, so local f is -z and local s is +x; n sits one above the floor.
        if (!level.getBlockState(n.offset(2, 1, 0)).is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)) naga.add("no portal frame");
        if (!level.getBlockState(n.offset(0, 6, 0)).is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)) naga.add("no portal lintel");
        if (!level.getBlockState(n.offset(-5, 15, -6)).is(net.minecraft.world.level.block.Blocks.OCHRE_FROGLIGHT)) naga.add("no snake eye");
        if (!level.getBlockState(n.offset(-7, 8, -13)).is(net.minecraft.world.level.block.Blocks.RED_CONCRETE)) naga.add("no tongue");
        if (!level.getBlockState(n.offset(-7, 12, -8)).isAir()) naga.add("jaws not open");
        if (!level.getBlockState(n.offset(3, -1, -3)).is(net.minecraft.world.level.block.Blocks.LIME_STAINED_GLASS)) naga.add("no venom pool");
        int body = 0;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int y = 0; y < 8; y++) {
                    if (level.getBlockState(n.offset(dx, y, dz)).is(net.minecraft.world.level.block.Blocks.GREEN_TERRACOTTA)) body++;
                }
            }
        }
        if (body < 150) naga.add("serpent body only " + body + " blocks");
        if (!naga.isEmpty()) ok = false;
        return (ok ? "OK" : "FAIL") + " gate=" + g.toShortString() + " stone=" + stone.getBlock() + " naga=" + (naga.isEmpty() ? "OK body" : naga.toString()) + " sites: " + sites;
    }

    /**
     * Spawns every world enemy next to world spawn (then removes it), and checks its loot table, the biome
     * spawn files, drop item textures and the GeckoLib model files are all in place.
     */
    private static String enemySelfTest(MinecraftServer server) {
        var level = server.overworld();
        List<String> problems = new ArrayList<>();
        net.minecraft.core.BlockPos at = level.getSharedSpawnPos().above(2);
        int spawned = 0;
        for (var holder : com.dominiontrademarketing.kingdomcore.registry.ModEnemies.all()) {
            var type = holder.get();
            String id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
            var mob = type.spawn(level, at, net.minecraft.world.entity.MobSpawnType.COMMAND);
            if (mob == null || !mob.isAlive()) {
                problems.add(id + " did not spawn");
            } else {
                spawned++;
                mob.tick();
                mob.discard();
            }
            var table = server.reloadableRegistries().getLootTable(type.getDefaultLootTable());
            if (table == net.minecraft.world.level.storage.loot.LootTable.EMPTY) problems.add(id + " loot table");
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, id + "_spawn_egg"))) {
                problems.add(id + " spawn egg");
            }
        }
        for (String drop : com.dominiontrademarketing.kingdomcore.registry.ModItems.DROPS) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/textures/item/" + drop + ".png") == null) problems.add("texture " + drop);
        }
        for (String geo : List.of("mossback_troll", "werewolf_beast", "hill_troll", "frost_troll", "thornling", "moss_wolf", "thorn_boar", "marsh_wisp", "mire_grabber", "cliff_harpy", "crystal_golem", "dune_scorpion", "dune_burrower", "night_bat")) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/geo/entity/" + geo + ".geo.json") == null) problems.add("model " + geo);
            if (KingdomCore.class.getResource("/assets/kingdom_core/animations/entity/" + geo + ".animation.json") == null) problems.add("animations " + geo);
        }
        var modifiers = server.registryAccess().registryOrThrow(net.neoforged.neoforge.registries.NeoForgeRegistries.Keys.BIOME_MODIFIERS);
        for (String m : List.of("enemies_forest", "enemies_swamp", "enemies_mountains", "enemies_overworld", "enemies_plains", "enemies_desert", "enemies_snow")) {
            if (!modifiers.containsKey(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, m))) problems.add("biome modifier " + m);
        }
        // The rings work out the right tier around town.
        int tierNear = com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns.tierAt(server, level.getSharedSpawnPos());
        return (problems.isEmpty() ? "OK" : "FAIL " + problems) + " spawned=" + spawned + " tierAtSpawn=" + tierNear;
    }

    /**
     * Natural spawning, the way players meet enemies: every biome spawn file reaches its biomes, every overworld
     * biome lists some of our enemies, and the wilds spawner really puts enemies down far from town (day and night)
     * but never in town.
     */
    private static String wildsSelfTest(MinecraftServer server) {
        var level = server.overworld();
        List<String> problems = new ArrayList<>();
        var biomes = server.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME);
        // One enemy from each biome spawn file, and a tag its file targets.
        String[][] files = {{"minecraft:is_forest", "greenwood_archer"}, {"c:is_swamp", "bog_slime"}, {"minecraft:is_mountain", "cliff_harpy"},
                {"c:is_desert", "dune_scorpion"}, {"c:is_plains", "road_bandit"}, {"c:is_snowy", "frost_troll"}, {"minecraft:is_overworld", "werewolf"}};
        for (String[] f : files) {
            var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BIOME, ResourceLocation.parse(f[0]));
            var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, f[1]));
            boolean found = false;
            for (var holder : biomes.getTagOrEmpty(tag)) {
                if (holder.value().getMobSettings().getMobs(net.minecraft.world.entity.MobCategory.MONSTER).unwrap().stream().anyMatch(d -> d.type == type)) {
                    found = true;
                    break;
                }
            }
            if (!found) problems.add(f[1] + " not on any #" + f[0] + " biome");
        }
        int bare = 0;
        for (var holder : biomes.getTagOrEmpty(net.minecraft.tags.BiomeTags.IS_OVERWORLD)) {
            if (holder.value().getMobSettings().getMobs(net.minecraft.world.entity.MobCategory.MONSTER).unwrap().stream()
                    .noneMatch(d -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(d.type).getNamespace().equals(KingdomCore.MODID))) bare++;
        }
        if (bare > 0) problems.add(bare + " overworld biomes with none of our enemies");

        net.minecraft.core.BlockPos town = com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns.center(server);
        long time = level.getDayTime();
        var random = net.minecraft.util.RandomSource.create(42);
        StringBuilder seen = new StringBuilder();
        int day = 0, night = 0;
        try {
            // Tier 3 lands, about 1,300 blocks out: the first dry spot (preferring one with a biome group's enemies).
            net.minecraft.core.BlockPos wild = null;
            boolean group = false;
            for (int i = 0; i < 16 && !group; i++) {
                double a = i * Math.PI / 8;
                int px = town.getX() + (int) (Math.cos(a) * 1300), pz = town.getZ() + (int) (Math.sin(a) * 1300);
                level.getChunk(px >> 4, pz >> 4);
                net.minecraft.core.BlockPos p = new net.minecraft.core.BlockPos(px,
                        level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, px, pz), pz);
                if (!level.getFluidState(p.below()).isEmpty()) continue;
                int choices = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.candidates(level, p).size();
                if (wild == null || choices > 11) {
                    wild = p;
                    group = choices > 11;
                }
            }
            if (wild == null) return "FAIL no dry land 1300 blocks from town";
            int x = wild.getX(), z = wild.getZ();
            for (int cx = (x >> 4) - 3; cx <= (x >> 4) + 3; cx++) {
                for (int cz = (z >> 4) - 3; cz <= (z >> 4) + 3; cz++) level.getChunk(cx, cz);
            }
            seen.append("biome=").append(level.getBiome(wild).unwrapKey().map(k -> k.location().getPath()).orElse("?"));
            seen.append(" choices=").append(com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.candidates(level, wild).size());
            level.setDayTime(24_000L * 10 + 6_000);
            for (int i = 0; i < 40 && day == 0; i++) day += com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, wild, random);
            seen.append(" day=").append(names(level, wild));
            clearOurs(level, wild);
            level.setDayTime(24_000L * 10 + 18_000);
            for (int i = 0; i < 40 && night == 0; i++) night += com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, wild, random);
            seen.append(" night=").append(names(level, wild));
            clearOurs(level, wild);
            gloomSlimes(level, wild, random, problems, seen);
            if (day == 0 && group) problems.add("nothing spawned by day in the wilds");
            if (night == 0) problems.add("nothing spawned at night in the wilds");
            // Never in the safe ring around town.
            net.minecraft.core.BlockPos inTown = new net.minecraft.core.BlockPos(town.getX(), level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, town.getX(), town.getZ()), town.getZ());
            level.getChunk(inTown);
            int inSafe = 0;
            for (int i = 0; i < 20; i++) inSafe += com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, inTown, random);
            if (inSafe > 0) problems.add(inSafe + " spawned in the safe ring");
            firstRing(level, town, random, problems, seen);
            vanillaFilter(level, problems);
        } finally {
            level.setDayTime(time);
        }
        return (problems.isEmpty() ? "OK" : "FAIL " + problems) + " " + seen + " difficulty=" + level.getDifficulty().getKey();
    }

    /**
     * The first ring just outside town (play test 2026-12-17: "only bandits", spiders needed for the first quests):
     * by day spiders spawn and the mix has at least two kinds, spiders spawn at night too, and wildlife is topped up.
     */
    private static void firstRing(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos town,
            net.minecraft.util.RandomSource random, List<String> problems, StringBuilder seen) {
        net.minecraft.core.BlockPos ring = null;
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI / 8;
            int px = town.getX() + (int) (Math.cos(a) * 440), pz = town.getZ() + (int) (Math.sin(a) * 440);
            level.getChunk(px >> 4, pz >> 4);
            net.minecraft.core.BlockPos p = new net.minecraft.core.BlockPos(px,
                    level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, px, pz), pz);
            if (!level.getFluidState(p.below()).isEmpty()) continue;
            boolean grass = level.getBlockState(p.below()).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
            if (ring == null || grass) ring = p;
            if (grass) break;
        }
        if (ring == null) {
            problems.add("no dry land 440 blocks from town");
            return;
        }
        for (int cx = (ring.getX() >> 4) - 4; cx <= (ring.getX() >> 4) + 4; cx++) {
            for (int cz = (ring.getZ() >> 4) - 4; cz <= (ring.getZ() >> 4) + 4; cz++) level.getChunk(cx, cz);
        }
        seen.append(" ring1=").append(level.getBiome(ring).unwrapKey().map(k -> k.location().getPath()).orElse("?"));
        java.util.Set<String> day = new java.util.TreeSet<>(), night = new java.util.TreeSet<>();
        level.setDayTime(24_000L * 11 + 6_000);
        for (int i = 0; i < 120 && (day.size() < 3 || !day.contains("spider")); i++) {
            if (com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, ring, random) > 0) day.addAll(hostiles(level, ring, true));
        }
        level.setDayTime(24_000L * 11 + 18_000);
        for (int i = 0; i < 120 && !night.contains("spider"); i++) {
            if (com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, ring, random) > 0) night.addAll(hostiles(level, ring, true));
        }
        seen.append(" ring1day=").append(day).append(" ring1night=").append(night);
        if (!day.contains("spider")) problems.add("no spiders by day just outside town");
        if (!night.contains("spider")) problems.add("no spiders at night just outside town");
        if (day.size() < 2) problems.add("only " + day + " by day just outside town");
        // Calm wilds (play test 2026-12-18: "15 mobs if I stand still for 10 seconds"): standing still never piles
        // up more than the ring's cap, and a quest hunter mostly gets their prey.
        hostiles(level, ring, true);
        for (int i = 0; i < 60; i++) com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, ring, random);
        int crowd = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.nearby(level, ring);
        seen.append(" ring1crowd=").append(crowd);
        if (crowd > com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.LOCAL_CAP_RING1) problems.add(crowd + " enemies piled up just outside town");
        hostiles(level, ring, true);
        int preyGroups = 0, otherGroups = 0, otherCount = 0;
        for (int i = 0; i < 80 && preyGroups + otherGroups < 20; i++) {
            int n = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.trySpawn(level, ring, random,
                    java.util.Set.of(net.minecraft.world.entity.EntityType.SPIDER));
            if (n == 0) continue;
            List<String> got = hostiles(level, ring, true);
            if (got.contains("spider")) preyGroups++;
            else {
                otherGroups++;
                otherCount += n;
            }
        }
        seen.append(" huntPrey=").append(preyGroups).append(" huntOther=").append(otherGroups);
        if (preyGroups < 8) problems.add("quest prey only " + preyGroups + " of " + (preyGroups + otherGroups) + " spawns");
        if (otherCount > otherGroups) problems.add("non-prey enemies came in groups during a hunt");
        // The vanilla spawner no longer adds wild monsters on top (only this spawner does).
        var bandit = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.ROAD_BANDIT.get().create(level);
        var spider = net.minecraft.world.entity.EntityType.SPIDER.create(level);
        if (!com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.blocksNatural(level, bandit, net.minecraft.world.entity.MobSpawnType.NATURAL)) problems.add("vanilla spawner still places our enemies");
        if (!com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.blocksNatural(level, spider, net.minecraft.world.entity.MobSpawnType.NATURAL)) problems.add("vanilla spawner still places spiders");
        if (com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.blocksNatural(level, bandit, net.minecraft.world.entity.MobSpawnType.COMMAND)) problems.add("commands can't summon enemies");
        if (com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.blocksNatural(level, spider, net.minecraft.world.entity.MobSpawnType.SPAWNER)) problems.add("spider spawners blocked");
        bandit.discard();
        spider.discard();
        // Wildlife top-up, by day on grass.
        level.setDayTime(24_000L * 11 + 6_000);
        level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, new net.minecraft.world.phys.AABB(ring).inflate(80))
                .forEach(net.minecraft.world.entity.Entity::discard);
        boolean hasAnimals = !level.getBiome(ring).value().getMobSettings().getMobs(net.minecraft.world.entity.MobCategory.CREATURE).isEmpty();
        int animals = 0;
        for (int i = 0; i < 40 && animals == 0; i++) animals += com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.tryWildlife(level, ring, random);
        java.util.Set<String> kinds = new java.util.TreeSet<>();
        level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, new net.minecraft.world.phys.AABB(ring).inflate(80))
                .forEach(a -> kinds.add(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(a.getType()).getPath()));
        seen.append(" wildlife=").append(kinds);
        if (hasAnimals && level.getBlockState(ring.below()).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) && animals == 0) {
            problems.add("no wildlife topped up just outside town");
        }
        // Inside town nothing tops up.
        net.minecraft.core.BlockPos inTown = new net.minecraft.core.BlockPos(town.getX(), level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, town.getX(), town.getZ()), town.getZ());
        int townAnimals = 0;
        for (int i = 0; i < 10; i++) townAnimals += com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.tryWildlife(level, inTown, random);
        if (townAnimals > 0) problems.add(townAnimals + " wild animals topped up in town");
    }

    /**
     * Vanilla hostiles the overworld no longer spawns in the wild (person 2026-12-17: "no creepers at all"), except
     * spiders, slimes and cave spiders, which quests use. Commands still work, and phantoms are off.
     */
    private static void vanillaFilter(net.minecraft.server.level.ServerLevel level, List<String> problems) {
        net.minecraft.core.BlockPos at = level.getSharedSpawnPos();
        for (var t : List.of(net.minecraft.world.entity.EntityType.CREEPER, net.minecraft.world.entity.EntityType.ZOMBIE,
                net.minecraft.world.entity.EntityType.SKELETON, net.minecraft.world.entity.EntityType.ENDERMAN,
                net.minecraft.world.entity.EntityType.WITCH, net.minecraft.world.entity.EntityType.DROWNED,
                net.minecraft.world.entity.EntityType.SPIDER, net.minecraft.world.entity.EntityType.SLIME)) {
            var mob = t.create(level);
            if (mob == null) continue;
            mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            // Through the real spawn event, as the natural spawner does.
            net.neoforged.neoforge.event.EventHooks.finalizeMobSpawn(mob, level, level.getCurrentDifficultyAt(at),
                    net.minecraft.world.entity.MobSpawnType.NATURAL, null);
            boolean allowed = com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns.ALLOWED.contains(t);
            String id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(t).getPath();
            if (!allowed && !mob.isSpawnCancelled()) problems.add("vanilla " + id + " still spawns naturally");
            if (allowed && com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns.blocks(level, mob, net.minecraft.world.entity.MobSpawnType.NATURAL)) {
                problems.add(id + " blocked but quests need it");
            }
            if (com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns.blocks(level, mob, net.minecraft.world.entity.MobSpawnType.COMMAND)) {
                problems.add(id + " blocked for commands");
            }
            mob.discard();
        }
        if (level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOINSOMNIA)) problems.add("phantoms still on");
        // Every quest kill target can still be found: our enemies, a Twilight Forest boss, or an allowed vanilla mob.
        for (var e : com.dominiontrademarketing.kingdomcore.data.Definitions.quests().entrySet()) {
            for (var o : e.getValue().objectives()) {
                if (o.type() != com.dominiontrademarketing.kingdomcore.rules.QuestDefinition.ObjectiveType.KILL || !o.target().startsWith("minecraft:")) continue;
                var t = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(o.target()));
                if (!com.dominiontrademarketing.kingdomcore.enemy.VanillaSpawns.ALLOWED.contains(t)) problems.add("quest " + e.getKey() + " needs " + o.target() + ", which no longer spawns");
            }
        }
    }

    /** Names of our enemies and spiders near a spot; removes them when {@code clear}. */
    private static List<String> hostiles(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at, boolean clear) {
        var mobs = level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, new net.minecraft.world.phys.AABB(at).inflate(64),
                m -> m.getType() == net.minecraft.world.entity.EntityType.SPIDER
                        || net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getNamespace().equals(KingdomCore.MODID));
        List<String> out = mobs.stream().map(m -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath()).distinct().toList();
        if (clear) mobs.forEach(net.minecraft.world.entity.Entity::discard);
        return out;
    }

    /**
     * Gloom Slimes carry the mage's tier 3 gear part, so they must be easy to meet (a mage found none in an hour,
     * 2026-12-18): under any roof at any height in any light, on open ground at night but not by day, and every
     * kill drops Gloom Gel.
     */
    private static void gloomSlimes(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos wild,
                                    net.minecraft.util.RandomSource random, List<String> problems, StringBuilder seen) {
        var type = com.dominiontrademarketing.kingdomcore.registry.ModEnemies.GLOOM_SLIME.get();
        // A stone room in the sky: floor, 4 blocks of air, a wide roof (well above Y 40, where they used to be banned).
        net.minecraft.core.BlockPos floor = wild.above(30);
        List<net.minecraft.core.BlockPos> placed = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                placed.add(floor.offset(dx, 0, dz));
                placed.add(floor.offset(dx, 5, dz));
            }
        }
        long time = level.getDayTime();
        try {
            for (var p : placed) level.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            net.minecraft.core.BlockPos inside = floor.above(), onRoof = floor.above(6);
            level.setDayTime(24_000L * 10 + 6_000);
            level.updateSkyBrightness(); // the sky's darkness is only refreshed once a tick
            boolean roofDay = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.fits(type, level, inside, random);
            boolean openDay = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.fits(type, level, onRoof, random);
            level.setDayTime(24_000L * 10 + 18_000);
            level.updateSkyBrightness();
            boolean openNight = com.dominiontrademarketing.kingdomcore.enemy.WildsSpawner.fits(type, level, onRoof, random);
            if (!roofDay) problems.add("Gloom Slimes can't spawn under a roof above Y 40");
            if (openDay) problems.add("Gloom Slimes spawn on open ground by day");
            if (!openNight) problems.add("Gloom Slimes can't spawn on open ground at night");
            seen.append(" gloom=").append(roofDay).append('/').append(openDay).append('/').append(openNight);
        } finally {
            level.setDayTime(time);
            level.updateSkyBrightness();
            for (var p : placed) level.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        }
        var table = level.getServer().reloadableRegistries().getLootTable(type.getDefaultLootTable());
        var mob = type.create(level);
        if (mob == null) return;
        mob.moveTo(wild.getX() + 0.5, wild.getY(), wild.getZ() + 0.5);
        var gel = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "gloom_gel"));
        int empty = 0;
        for (int i = 0; i < 50; i++) {
            var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.THIS_ENTITY, mob)
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, mob.position())
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.DAMAGE_SOURCE, level.damageSources().generic())
                    .create(net.minecraft.world.level.storage.loot.parameters.LootContextParamSets.ENTITY);
            if (table.getRandomItems(params).stream().noneMatch(s -> s.is(gel))) empty++;
        }
        mob.discard();
        if (empty > 0) problems.add("Gloom Slime dropped no Gloom Gel in " + empty + " of 50 kills");
    }

    private static String names(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at) {
        return level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, new net.minecraft.world.phys.AABB(at).inflate(64),
                m -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getNamespace().equals(KingdomCore.MODID))
                .stream().map(m -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath()).distinct().toList().toString();
    }

    private static void clearOurs(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at) {
        level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, new net.minecraft.world.phys.AABB(at).inflate(64),
                m -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getNamespace().equals(KingdomCore.MODID))
                .forEach(net.minecraft.world.entity.Entity::discard);
    }

    /**
     * Spawns each rare boss the way the timer does (then kills it), and checks loot tables, spawn eggs,
     * models, and that every secret item exists with a texture.
     */
    /**
     * Held bows use vanilla's hand transforms, which expect vanilla's layout: limbs along the top and left, string
     * from top right to bottom left. A mirrored icon sits sideways across the screen, so each 16x16 bow's opaque
     * pixels must lean to the upper left.
     */
    private static String bowArtSelfTest() {
        List<String> bad = new ArrayList<>();
        int checked = 0;
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
            var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
            if (!key.getNamespace().equals(KingdomCore.MODID) || !(item instanceof net.minecraft.world.item.BowItem)) continue;
            try (var in = KingdomCore.class.getResourceAsStream("/assets/kingdom_core/textures/item/" + key.getPath() + ".png")) {
                if (in == null) {
                    bad.add(key.getPath() + " no texture");
                    continue;
                }
                var img = javax.imageio.ImageIO.read(in);
                if (img.getWidth() != 16) continue; // hand-painted large icons (Hollowhorn) are checked by eye
                double sx = 0, sy = 0;
                int n = 0;
                for (int y = 0; y < 16; y++) {
                    for (int x = 0; x < 16; x++) {
                        if ((img.getRGB(x, y) >>> 24) != 0) {
                            sx += x;
                            sy += y;
                            n++;
                        }
                    }
                }
                checked++;
                if (n == 0 || sx / n > 7.2 || sy / n > 7.2) bad.add(key.getPath() + String.format(" leans %.1f,%.1f", n == 0 ? 0 : sx / n, n == 0 ? 0 : sy / n));
            } catch (java.io.IOException e) {
                bad.add(key.getPath() + " " + e.getMessage());
            }
        }
        if (checked == 0) bad.add("no bows checked");
        return (bad.isEmpty() ? "OK" : "FAIL " + bad) + " checked=" + checked;
    }

    private static String bossSelfTest(MinecraftServer server) {
        var level = server.overworld();
        List<String> problems = new ArrayList<>();
        net.minecraft.core.BlockPos at = level.getSharedSpawnPos().offset(6, 2, 6);
        int killed = 0;
        // Spawn spots are dry ground, even for the river troll (play test 2026-12-18: Grimtooth stuck in a river).
        int dryChecked = 0;
        for (var boss : com.dominiontrademarketing.kingdomcore.boss.RareBosses.BOSSES) {
            if (boss.underground()) continue;
            for (int i = 0; i < 1; i++) {
                var spot = com.dominiontrademarketing.kingdomcore.boss.RareBosses.findSpot(level, com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns.center(server).offset(1200, 0, 0), boss);
                if (spot == null) continue;
                dryChecked++;
                if (!level.getFluidState(spot).isEmpty() || !level.getFluidState(spot.below()).isEmpty()) problems.add(boss.id() + " spawn spot in water at " + spot.toShortString());
            }
        }
        if (dryChecked == 0) problems.add("no rare boss spawn spot found to check");
        // Grimtooth's toll bridge over a test river (8 water wide, stone banks), high in the sky.
        {
            net.minecraft.core.BlockPos o = level.getSharedSpawnPos().offset(300, 0, 300).atY(200);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                level.setBlock(o.offset(x, -1, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(o.offset(x, 0, z), (x >= 4 && x <= 11 ? net.minecraft.world.level.block.Blocks.WATER : net.minecraft.world.level.block.Blocks.STONE).defaultBlockState(), 2);
            }
            var stand = com.dominiontrademarketing.kingdomcore.boss.Grimtooth.buildBridge(level, o.offset(3, 1, 8));
            if (stand == null) problems.add("grimtooth: no bridge over the test river");
            else {
                if (!level.getBlockState(stand.below()).is(net.minecraft.world.level.block.Blocks.SPRUCE_PLANKS)) problems.add("grimtooth bridge deck missing under " + stand.toShortString());
                if (!level.getFluidState(stand).isEmpty()) problems.add("grimtooth bridge spot is wet");
            }
            // Stuck under trees (play test 2026-12-18: "having trouble moving"): he tears through leaves, nothing else.
            for (int x = 2; x <= 4; x++) for (int z = 7; z <= 9; z++) for (int y = 1; y <= 4; y++) {
                level.setBlock(o.offset(x, y, z), (y == 1 && x == 2 && z == 7 ? net.minecraft.world.level.block.Blocks.OAK_LOG
                        : net.minecraft.world.level.block.Blocks.OAK_LEAVES).defaultBlockState(), 2);
            }
            var troll = com.dominiontrademarketing.kingdomcore.registry.ModBosses.GRIMTOOTH.get().create(level);
            var dummy = net.minecraft.world.entity.EntityType.ARMOR_STAND.create(level);
            troll.moveTo(o.getX() + 1.5, o.getY() + 1, o.getZ() + 8.5);
            dummy.moveTo(o.getX() + 14.5, o.getY() + 1, o.getZ() + 8.5);
            int broke = troll.clearLeavesToward(dummy);
            if (broke < 30) problems.add("grimtooth broke only " + broke + " leaves in his way");
            if (!level.getBlockState(o.offset(2, 1, 7)).is(net.minecraft.world.level.block.Blocks.OAK_LOG)) problems.add("grimtooth broke a log");
            if (troll.getBbWidth() > 2.0f) problems.add("grimtooth too wide for 2-block gaps");
            troll.discard();
            dummy.discard();
            for (int x = -3; x < 19; x++) for (int z = -3; z < 19; z++) for (int y = -14; y < 5; y++) {
                level.setBlock(o.offset(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
            }
        }
        for (var boss : com.dominiontrademarketing.kingdomcore.boss.RareBosses.BOSSES) {
            var mob = com.dominiontrademarketing.kingdomcore.boss.RareBosses.spawn(level, boss, at, false);
            if (mob == null || !mob.isAlive()) {
                problems.add(boss.id() + " did not spawn");
            } else {
                if (!boss.id().equals(com.dominiontrademarketing.kingdomcore.data.KingdomData.get(server).rareBoss)) problems.add(boss.id() + " not tracked");
                mob.tick();
                mob.kill();
                if (mob.isAlive()) problems.add(boss.id() + " did not die");
                else killed++;
                if (!com.dominiontrademarketing.kingdomcore.data.KingdomData.get(server).rareBoss.isEmpty()) problems.add(boss.id() + " slot not cleared");
                mob.discard();
            }
            var table = server.reloadableRegistries().getLootTable(boss.type().get().getDefaultLootTable());
            if (table == net.minecraft.world.level.storage.loot.LootTable.EMPTY) problems.add(boss.id() + " loot table");
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, boss.id() + "_spawn_egg"))) {
                problems.add(boss.id() + " spawn egg");
            }
            if (com.dominiontrademarketing.kingdomcore.registry.ModItems.drop(boss.item()) == net.minecraft.world.item.Items.AIR) problems.add("item " + boss.item());
        }
        // The Hollow Stag's reworked moves (play test 2026-12-19): charge lane, stomp reach, wolves for the party.
        String stag = com.dominiontrademarketing.kingdomcore.boss.HollowStag.selfTest();
        if (stag != null) problems.add("hollow stag: " + stag);
        for (String item : com.dominiontrademarketing.kingdomcore.registry.ModItems.SECRETS) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/textures/item/" + item + ".png") == null) problems.add("texture " + item);
        }
        for (String geo : List.of("grimtooth", "pale_alpha", "hollow_stag", "spirit_wolf", "cinderwing")) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/geo/entity/" + geo + ".geo.json") == null) problems.add("model " + geo);
        }
        for (String layer : List.of("gelheart", "moonhide", "veilstep")) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/textures/models/armor/" + layer + "_layer_1.png") == null) problems.add("armor " + layer);
        }
        // Shades and spirit wolves a boss calls fade on a timer; ones made by /summon or a spawn egg stay put.
        for (boolean timed : new boolean[] {false, true}) {
            var shade = com.dominiontrademarketing.kingdomcore.registry.ModBosses.ILVRAE_SHADE.get().create(level);
            var wolf = com.dominiontrademarketing.kingdomcore.registry.ModBosses.SPIRIT_WOLF.get().create(level);
            if (shade == null || wolf == null) {
                problems.add("shade/spirit wolf create");
                break;
            }
            shade.timed = timed;
            wolf.timed = timed;
            for (net.minecraft.world.entity.Mob m : List.of(shade, wolf)) {
                m.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
                level.addFreshEntity(m);
                m.tickCount = 2000;
                m.tick();
                if (m.isAlive() == timed) problems.add(m.getType().getDescriptionId() + (timed ? " never faded" : " faded though summoned"));
                m.discard();
            }
        }
        // Leave the timer as a fresh server would have it.
        var data = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(server);
        // A boss left behind where nobody goes never ticks: its slot is freed once its lifetime is long over.
        long now = level.getGameTime();
        data.rareBoss = "grimtooth";
        data.rareBossNextAt = now - com.dominiontrademarketing.kingdomcore.boss.RareBossCore.LIFETIME_TICKS
                - com.dominiontrademarketing.kingdomcore.boss.RareBosses.LOST_GRACE_TICKS - 1;
        if (!com.dominiontrademarketing.kingdomcore.boss.RareBosses.checkLost(server, now) || !data.rareBoss.isEmpty()) problems.add("lost boss slot never freed");
        data.rareBoss = "grimtooth";
        data.rareBossNextAt = now - 100;
        if (com.dominiontrademarketing.kingdomcore.boss.RareBosses.checkLost(server, now)) problems.add("fresh boss slot freed too early");
        data.rareBoss = "";
        data.rareBossNextAt = 0;
        data.setDirty();
        return (problems.isEmpty() ? "OK" : "FAIL " + problems) + " killed=" + killed;
    }

    /** Loads every town tile and places the gate tile far away in the overworld, then looks for its blocks. */
    private static String townSelfTest(MinecraftServer server) {
        TownBuilder.Meta meta = TownBuilder.loadMeta(server);
        if (meta == null) return "FAIL no town.json";
        var level = server.overworld();
        int blocks = 0;
        for (TownBuilder.Tile t : meta.tiles()) {
            var tpl = TownBuilder.tile(level, t);
            if (tpl.isEmpty() || tpl.get().getSize().getX() == 0) return "FAIL tile " + t.name();
        }
        TownBuilder.Tile gate = meta.tiles().stream().filter(t -> t.name().equals("tile_3_5")).findFirst().orElse(null);
        if (gate == null) return "FAIL no gate tile";
        net.minecraft.core.BlockPos origin = new net.minecraft.core.BlockPos(200_000, 80, 200_000);
        if (!TownBuilder.placeTile(level, meta, gate, origin)) return "FAIL place";
        net.minecraft.core.BlockPos.MutableBlockPos m = new net.minecraft.core.BlockPos.MutableBlockPos();
        java.util.Map<String, Integer> seen = new java.util.TreeMap<>();
        for (int x = 0; x < 50; x++) {
            for (int z = 0; z < 50; z++) {
                for (int y = 0; y < 40; y++) {
                    m.set(origin.getX() + gate.x() + x, origin.getY() + y, origin.getZ() + gate.z() + z);
                    var s = level.getBlockState(m);
                    if (!s.isAir()) {
                        blocks++;
                        seen.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath(), 1, Integer::sum);
                    }
                }
            }
        }
        boolean ok = blocks > 12_000 && seen.getOrDefault("stone_bricks", 0) > 300 && seen.containsKey("spruce_stairs");
        return (ok ? "OK" : "FAIL") + " tiles=" + meta.tiles().size() + " npcs=" + meta.npcs().keySet() + " gateBlocks=" + blocks
                + " stone_bricks=" + seen.getOrDefault("stone_bricks", 0) + " kinds=" + seen.size();
    }

    /**
     * Fires real block-break events for fake players: protected zones and the dungeon deny everyone,
     * kingdom land allows only its members, the Heart can't be broken, and wild land is open.
     */
    private static String landSelfTest(MinecraftServer server) {
        var data = com.dominiontrademarketing.kingdomcore.data.KingdomData.get(server);
        var level = server.overworld();
        var member = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-00000000c1a1"), "SmokeKing"));
        var stranger = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-00000000c1a2"), "SmokeStranger"));
        data.zones().put("smoke_zone", com.dominiontrademarketing.kingdomcore.rules.Area.box(
                com.dominiontrademarketing.kingdomcore.rules.Area.OVERWORLD, 400_000, 400_000, 400_100, 400_100));
        var clan = new com.dominiontrademarketing.kingdomcore.data.Clan("smoke", "Smoke", member.getUUID());
        clan.heart = new net.minecraft.core.BlockPos(450_008, 80, 450_008);
        clan.heartDim = com.dominiontrademarketing.kingdomcore.rules.Area.OVERWORLD;
        data.clans().put(clan.id, clan);
        try {
            List<String> bad = new ArrayList<>();
            var zonePos = new net.minecraft.core.BlockPos(400_050, 80, 400_050);
            var landPos = new net.minecraft.core.BlockPos(450_030, 80, 450_000);
            var wildPos = new net.minecraft.core.BlockPos(500_000, 80, 500_000);
            if (!blocked(level, zonePos, member)) bad.add("zone open to player");
            if (!blocked(level, landPos, stranger)) bad.add("kingdom open to stranger");
            if (blocked(level, landPos, member)) bad.add("kingdom closed to member");
            if (!blocked(level, clan.heart, member)) bad.add("heart breakable");
            if (blocked(level, wildPos, stranger)) bad.add("wild land closed");
            // Camp is 5 x 5 chunks plus its wall band: 52 blocks out is outside, until the clan grows.
            // (the wall band, 8 blocks round the land, is protected too)
            var edge = new net.minecraft.core.BlockPos(450_008 + 52, 80, 450_008);
            if (blocked(level, edge, stranger)) bad.add("camp too big");
            clan.tier = 1;
            if (!blocked(level, edge, stranger)) bad.add("outpost did not grow");
            var dungeon = server.getLevel(DungeonManager.DUNGEON_DIMENSION);
            if (dungeon != null) {
                var diver = net.neoforged.neoforge.common.util.FakePlayerFactory.get(dungeon,
                        new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-00000000c1a3"), "SmokeDiver"));
                if (!blocked(dungeon, new net.minecraft.core.BlockPos(0, 64, 0), diver)) bad.add("dungeon open");
            }
            var townZones = com.dominiontrademarketing.kingdomcore.land.Land.protectedZones(server);
            String nearZone = com.dominiontrademarketing.kingdomcore.rules.KingdomTiers.plantProblem(
                    com.dominiontrademarketing.kingdomcore.rules.Area.OVERWORLD, 400_200, 400_050, townZones, List.of());
            if (nearZone == null) bad.add("heart allowed next to a zone");
            return (bad.isEmpty() ? "OK" : "FAIL " + bad) + " zones=" + townZones.keySet();
        } finally {
            data.zones().remove("smoke_zone");
            data.clans().remove(clan.id);
        }
    }

    private static boolean blocked(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
                                   net.minecraft.world.entity.player.Player player) {
        var event = new net.neoforged.neoforge.event.level.BlockEvent.BreakEvent(level, pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), player);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(event);
        return event.isCanceled();
    }

    private static void check(List<String> failures, String name, boolean ok) {
        KingdomCore.LOGGER.info("{}{}={}", RESULT_PREFIX, name, ok);
        if (!ok) failures.add(name);
    }

    /** Removes every hostile mob in the overworld (boot check only), so none can change town blocks during a check. */
    private static void clearHostiles(net.minecraft.server.MinecraftServer server) {
        java.util.List<net.minecraft.world.entity.Entity> hostile = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.Entity e : server.overworld().getAllEntities()) {
            if (e instanceof net.minecraft.world.entity.monster.Enemy) hostile.add(e);
        }
        hostile.forEach(net.minecraft.world.entity.Entity::discard);
        int n = hostile.size();
        if (n > 0) KingdomCore.LOGGER.info("{}cleared {} hostile mobs before the town check", RESULT_PREFIX, n);
    }
}
