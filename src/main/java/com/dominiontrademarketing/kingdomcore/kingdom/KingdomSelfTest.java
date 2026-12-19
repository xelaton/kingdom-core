package com.dominiontrademarketing.kingdomcore.kingdom;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.Clan;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.rules.Area;
import com.dominiontrademarketing.kingdomcore.rules.ModuleDefinition;
import com.dominiontrademarketing.kingdomcore.rules.ThemeDefinition;
import com.mojang.authlib.GameProfile;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Boot check for clan kingdoms (CI only): every module's blocks exist in every theme, then a fake King builds,
 * upgrades, re-themes, moves and demolishes real modules on a test platform far away in the overworld.
 * This is not an in-game play test.
 */
public final class KingdomSelfTest {
    private static final int Y = 200;

    private KingdomSelfTest() {}

    /** Checks every module, level, roof style and theme resolves to real blocks and items. */
    public static String dataCheck() {
        List<String> bad = new ArrayList<>();
        int tokens = 0;
        for (ModuleDefinition def : Definitions.modules().values()) {
            // the Kingdom Book shows each building's painted icon
            if (com.dominiontrademarketing.kingdomcore.KingdomCore.class.getResource("/assets/kingdom_core/textures/gui/kingdom/module/" + def.id() + ".png") == null) {
                bad.add("no book icon for " + def.id());
            }
            for (int l = 1; l <= def.maxLevel(); l++) {
                for (ThemeDefinition t : Definitions.themes().values()) {
                    for (String token : def.level(l).shape(t.roof()).palette()) {
                        tokens++;
                        String resolved = t.resolve(token);
                        if (resolved == null || ModuleBlocks.parse(resolved) == null) bad.add(def.id() + "/" + t.id() + ":" + token);
                    }
                    Map<String, Integer> cost = def.cost(l).materials();
                    if (ModuleBlocks.materials(cost, t).size() != cost.size()) bad.add(def.id() + " L" + l + " materials in " + t.id() + " " + cost.keySet());
                }
            }
        }
        for (int tier = 0; tier < Definitions.kingdom().tierMaterials().size(); tier++) {
            Map<String, Integer> m = Definitions.kingdom().tierMaterials().get(tier);
            if (ModuleBlocks.materials(m, null).size() != m.size()) bad.add("tier " + tier + " materials " + m.keySet());
        }
        // round 7 art: crests, tier badges, worker portraits and the Heart pedestal faces are in the jar
        List<String> art = new ArrayList<>();
        Kingdoms.CRESTS.forEach(c -> art.add("gui/kingdom/crest/" + c));
        for (int i = 0; i <= 5; i++) art.add("gui/kingdom/tier/" + i);
        Definitions.clanNpcs().roles().keySet().forEach(r -> art.add("gui/kingdom/portrait/" + r));
        for (HeartPedestal.Look l : HeartPedestal.Look.values()) {
            art.add("block/heart_pedestal_" + l.getSerializedName() + "_top");
            art.add("block/heart_pedestal_" + l.getSerializedName() + "_side");
        }
        // round 8 art: raid banners, theme cards, the expedition map and chronicle scenes
        art.add("gui/kingdom/raid/victory");
        art.add("gui/kingdom/raid/defeat");
        art.add("gui/kingdom/expedition_map");
        for (String theme : Definitions.themes().keySet()) {
            art.add("gui/kingdom/card/" + theme);
            art.add("gui/kingdom/scene/" + theme);
        }
        for (var e : Definitions.clanNpcs().expeditions()) {
            if (!e.onMap() || e.mapX() > 1 || e.mapY() > 1) bad.add("expedition " + e.boss() + " not on the map: " + e.mapX() + "," + e.mapY());
        }
        for (String a : art) {
            if (KingdomCore.class.getResource("/assets/kingdom_core/textures/" + a + ".png") == null) bad.add("missing art " + a);
        }
        for (ThemeDefinition t : Definitions.themes().values()) {
            String heart = t.roles().get("HEART");
            BlockState hs = heart == null ? null : ModuleBlocks.parse(heart);
            if (hs == null || !hs.is(HeartPedestal.BLOCK.get())) bad.add("theme " + t.id() + " Heart isn't the pedestal: " + heart);
        }
        boolean ok = bad.isEmpty() && Definitions.modules().size() >= 40 && Definitions.themes().size() == 5;
        return (ok ? "OK" : "FAIL " + bad.subList(0, Math.min(20, bad.size()))) + " modules=" + Definitions.modules().size()
                + " themes=" + Definitions.themes().keySet() + " tokens=" + tokens;
    }

    /** Builds real modules with a fake King and checks the blocks. */
    /** The kingdom guide is on the step {@code want} for this player. */
    private static void guideStep(net.minecraft.server.level.ServerPlayer player, String want, List<String> bad) {
        KingdomGuide.Step s = KingdomGuide.step(player);
        String got = s == null ? "done" : s.id();
        if (!got.equals(want)) bad.add("guide step for " + player.getGameProfile().getName() + ": " + got + ", want " + want);
    }

    public static String buildCheck(MinecraftServer server) {
        ServerLevel level = server.overworld();
        KingdomData data = KingdomData.get(server);
        FakePlayer king = FakePlayerFactory.get(level, new GameProfile(UUID.fromString("00000000-0000-0000-0000-00000000c1b1"), "SmokeBuilder"));
        Clan clan = new Clan("smokebuild", "SmokeBuild", king.getUUID());
        int cx = 700_000 >> 4;
        int cz = 700_000 >> 4;
        int baseX = cx * 16;
        int baseZ = cz * 16;
        List<String> bad = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        try {
            // a flat grass platform 5 x 5 cells around the Heart's cell, high in the sky, plus a cell all round for the
            // wall ring (wallsCheck)
            for (int x = baseX - 48; x < baseX + 64; x++) {
                for (int z = baseZ - 48; z < baseZ + 64; z++) {
                    level.setBlock(new BlockPos(x, Y, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                }
            }
            clan.heart = new BlockPos(baseX + 8, Y + 1, baseZ + 8);
            clan.heartDim = level.dimension().location().toString();
            level.setBlock(clan.heart, Blocks.LODESTONE.defaultBlockState(), 2);
            clan.tier = 5;
            clan.bank = 1_000_000;
            data.clans().put(clan.id, clan);
            data.player(king.getUUID()).bossClears.add("naga");
            for (String id : Kingdoms.materialIds(clan)) clan.stock.put(id, 100_000);

            // the kingdom guide: a player who beat the Naga without a clan is told to found one, and gets the guide
            FakePlayer loner = FakePlayerFactory.get(level, new GameProfile(UUID.fromString("00000000-0000-0000-0000-00000000c1b2"), "SmokeLoner"));
            data.player(loner.getUUID()).bossClears.add("naga");
            guideStep(loner, "clan", bad);
            KingdomGuide.onBossClear(loner, "naga", true);
            if (!KingdomGuide.pending(loner.getUUID())) bad.add("guide not queued after the first Naga clear");
            KingdomGuide.open(loner);
            if (KingdomGuide.goal(loner) == null) bad.add("guide: no HUD step for a player with no clan");
            // fix #8: while the story holds the HUD, the kingdom step is the grey second line
            String also = KingdomGuide.alsoLine(loner);
            if (also == null || !also.startsWith("Kingdom 2/")) bad.add("guide: HUD second line for a player with no clan: " + also);
            // the King with a Heart and no theme: choose the free theme, in the Kingdom Book
            guideStep(king, "theme", bad);
            if (!KingdomBook.json(king, clan, "build").has("guide")) bad.add("guide: Kingdom Book has no next step");

            // themes: the first is free, the rest cost coins
            long before = clan.bank;
            Kingdoms.unlockTheme(king, "stone");
            if (clan.bank != before) bad.add("first theme not free");
            for (String t : Definitions.themes().keySet()) Kingdoms.unlockTheme(king, t);
            if (clan.themes.size() != Definitions.themes().size()) bad.add("themes not all unlocked " + clan.themes);
            if (clan.bank != before - 1000L * (Definitions.themes().size() - 1)) notes.add("theme cost bank=" + clan.bank);

            // the King picks a crest; a made-up one is refused
            Kingdoms.setCrest(king, "wolf");
            Kingdoms.setCrest(king, "unicorn");
            if (!clan.crest.equals("wolf")) bad.add("crest: " + clan.crest);

            guideStep(king, "keep", bad);
            // the first Keep can be moved to another cell of the land: the Heart goes with it
            Planner.Plan aimed = Planner.plan(level, clan, Definitions.modules().get("keep"), 1, new BlockPos(baseX + 3 - 16, Y, baseZ + 3 + 16), 0, null);
            if (!aimed.ok() || aimed.origin().getX() != baseX - 16 || aimed.origin().getZ() != baseZ + 16)
                bad.add("first keep aimed one cell over: " + aimed.origin() + " " + aimed.problem());
            BlockPos movedHeart = Planner.heartIn(Definitions.modules().get("keep"), aimed);
            if (!aimed.area(clan.heartDim).contains(clan.heartDim, movedHeart.getX(), movedHeart.getZ())) bad.add("moved keep's heart outside it: " + movedHeart);
            // the Waykeeper's landing by a far gate whose chunk isn't loaded is on the ground, not the bottom of the world
            BlockPos farGate = new BlockPos(baseX + 4000, 90, baseZ + 4000);
            boolean wasLoaded = level.hasChunk((farGate.getX() + 12) >> 4, (farGate.getZ() + 12) >> 4);
            BlockPos land = ClanNpcs.besideGate(level.getServer(), level, farGate);
            if (land.getY() <= level.getMinBuildHeight() + 1) bad.add("waykeeper landing at the world floor: " + land);
            notes.add("waykeeper landing " + land.toShortString() + (wasLoaded ? " (chunk was loaded)" : " (chunk was not loaded)"));
            // Keep on the Heart's cell takes the Heart in
            Kingdoms.Placed keep = Kingdoms.placeResult(king, "keep", "stone", new BlockPos(baseX + 3, Y, baseZ + 3), 0, 0);
            ModuleBuilder.finishAll();
            if (!keep.ok()) bad.add("keep: " + keep.message().getString());
            else {
                if (ClanNpcs.slotsUsed(clan) == 0) guideStep(king, "steward", bad);
                if (!level.getBlockState(clan.heart).is(HeartPedestal.BLOCK.get())) bad.add("heart pedestal not in keep at " + clan.heart + ": " + level.getBlockState(clan.heart));
                if (!clan.heart.equals(new BlockPos(baseX + 8, Y + 1, baseZ + 8)) && clan.heart.getX() >> 4 != cx) bad.add("heart left its cell");
                check(level, clan.firstOf("keep"), bad);
                // the Heart's crystal floats over it in the Keep's theme, once
                net.minecraft.world.entity.Entity crystal = HeartCrystals.ensure(level, clan);
                if (crystal == null) notes.add("heart crystal: chunk not live");
                else {
                    HeartCrystals.ensure(level, clan);
                    if (HeartCrystals.near(level, clan.heart).size() != 1) bad.add("heart crystals: " + HeartCrystals.near(level, clan.heart).size());
                    var shown = ((net.minecraft.world.entity.Display.ItemDisplay) crystal).getSlot(0).get();
                    var cmd = shown.get(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA);
                    if (!shown.is(KingdomItems.KINGDOM_HEART.get()) || cmd == null || cmd.value() != KingdomItems.look("stone"))
                        bad.add("heart crystal shows " + shown);
                }
            }

            // Repair: a knocked-out wall comes back, dirt in the hall goes, a player's own block stays
            Clan.PlacedModule keepM = clan.firstOf("keep");
            if (keepM != null) {
                BlockPos wallAt = null;
                BlockPos airAt = null;
                BlockPos airAt2 = null;
                for (var e : ModuleBlocks.blocks(keepM).entrySet()) {
                    if (e.getKey().getY() != keepM.origin.getY() + 2) continue;
                    BlockState t = e.getValue();
                    if (wallAt == null && !t.isAir() && !t.hasBlockEntity() && t.isCollisionShapeFullBlock(level, e.getKey())) wallAt = e.getKey();
                    else if (t.isAir() && airAt == null) airAt = e.getKey();
                    else if (t.isAir() && airAt2 == null) airAt2 = e.getKey();
                }
                if (wallAt == null || airAt2 == null) bad.add("repair: no wall or open space found in the Keep");
                else {
                    BlockState wallWas = level.getBlockState(wallAt);
                    level.setBlock(wallAt, Blocks.AIR.defaultBlockState(), 2);
                    level.setBlock(airAt, Blocks.DIRT.defaultBlockState(), 2);
                    level.setBlock(airAt2, Blocks.DIAMOND_BLOCK.defaultBlockState(), 2);
                    net.minecraft.network.chat.Component msg = Kingdoms.repair(king, keepM.uid);
                    ModuleBuilder.finishAll();
                    if (!level.getBlockState(wallAt).equals(wallWas)) bad.add("repair: wall not restored (" + msg.getString() + ")");
                    if (!level.getBlockState(airAt).isAir()) bad.add("repair: dirt in the hall not cleared");
                    if (!level.getBlockState(airAt2).is(Blocks.DIAMOND_BLOCK)) bad.add("repair: removed a player's block");
                    // after an update changes the blueprint, the building catches up on its own; a player's block stays
                    keepM.blueprint = 0;
                    level.setBlock(wallAt, Blocks.AIR.defaultBlockState(), 2);
                    Clan.PlacedModule refreshed = null;
                    for (int i = 0; i < 64 && refreshed != keepM; i++) {
                        refreshed = Kingdoms.refreshOutdated(server);
                        ModuleBuilder.finishAll();
                        if (keepM.blueprint == Kingdoms.stampOf(keepM)) break;
                    }
                    if (keepM.blueprint != Kingdoms.stampOf(keepM)) bad.add("auto refresh: Keep not brought up to its blueprint");
                    if (!level.getBlockState(wallAt).equals(wallWas)) bad.add("auto refresh: wall not restored");
                    if (!level.getBlockState(airAt2).is(Blocks.DIAMOND_BLOCK)) bad.add("auto refresh: removed a player's block");
                    level.setBlock(airAt2, Blocks.AIR.defaultBlockState(), 2);
                    if (!Kingdoms.repairOps(level, keepM, Definitions.modules().get("keep"), Definitions.themes().get(keepM.theme)).isEmpty())
                        bad.add("repair: still blocks to fix after repairing");
                }
                // anyone standing inside is sent out of the front door before builders start
                net.minecraft.world.entity.monster.Zombie inside = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
                if (inside != null) {
                    inside.setPersistenceRequired();
                    inside.moveTo(clan.heart.getX() + 1.5, clan.heart.getY() + 1, clan.heart.getZ() + 1.5);
                    level.addFreshEntity(inside);
                    BlockPos exit = Kingdoms.clearOut(level, keepM, Definitions.modules().get("keep"));
                    var fp = Planner.footprint(keepM, Definitions.modules().get("keep"), clan.heartDim);
                    if (fp.contains(clan.heartDim, inside.getBlockX(), inside.getBlockZ())) bad.add("evacuate: still inside at " + inside.blockPosition());
                    if (fp.contains(clan.heartDim, exit.getX(), exit.getZ())) bad.add("evacuate: exit inside the Keep " + exit);
                    // and kingdom land is monster free: no wild spawns on it, wanderers sent away
                    if (!KingdomEvents.blocksSpawn(level, inside, net.minecraft.world.entity.MobSpawnType.NATURAL, clan.heart.getX(), clan.heart.getZ()))
                        bad.add("monsters may spawn on kingdom land");
                    if (KingdomEvents.blocksSpawn(level, inside, net.minecraft.world.entity.MobSpawnType.NATURAL, clan.heart.getX() + 3000, clan.heart.getZ()))
                        bad.add("monster spawns blocked far from the kingdom");
                    if (KingdomEvents.blocksSpawn(level, inside, net.minecraft.world.entity.MobSpawnType.SPAWNER, clan.heart.getX(), clan.heart.getZ()))
                        bad.add("spawner mobs blocked on kingdom land");
                    inside.discard();
                }
                net.minecraft.world.entity.monster.Zombie wanderer = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
                if (wanderer != null) {
                    wanderer.moveTo(baseX - 20.5, Y + 1, baseZ - 20.5);
                    level.addFreshEntity(wanderer);
                    KingdomEvents.clearLand(level);
                    if (wanderer.isAlive()) bad.add("a wild monster on kingdom land wasn't sent away");
                }
            }

            // one building per theme in the cells around, turned every way
            String[] themes = Definitions.themes().keySet().toArray(new String[0]);
            int[][] cells = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}};
            String[] mods = {"forge", "watchtower", "barracks", "apothecary", "storehouse"};
            for (int i = 0; i < mods.length; i++) {
                BlockPos target = new BlockPos(baseX + cells[i][0] * 16 + 4, Y, baseZ + cells[i][1] * 16 + 4);
                Kingdoms.Placed p = Kingdoms.placeResult(king, mods[i], themes[i % themes.length], target, i % 4, 0);
                ModuleBuilder.finishAll();
                if (!p.ok()) bad.add(mods[i] + ": " + p.message().getString());
                else check(level, clan.firstOf(mods[i]), bad);
            }
            // once other buildings stand, the Keep (were it rebuilt) snaps to the Heart's cell again
            Planner.Plan snapped = Planner.plan(level, clan, Definitions.modules().get("keep"), 1, new BlockPos(baseX + 3 - 16, Y, baseZ + 3 + 16), 0, clan.firstOf("keep"));
            if (!snapped.area(clan.heartDim).contains(clan.heartDim, clan.heart.getX(), clan.heart.getZ()))
                bad.add("keep with buildings around didn't snap to the Heart: " + snapped.origin());
            // a wall along the north side of an empty cell, and a tower in its far corner
            Kingdoms.Placed wall = Kingdoms.placeResult(king, "wall", "dread", new BlockPos(baseX - 16 + 8, Y, baseZ - 16 + 1), 0, 0);
            ModuleBuilder.finishAll();
            if (!wall.ok()) bad.add("wall: " + wall.message().getString());
            else check(level, clan.firstOf("wall"), bad);
            Kingdoms.Placed tower = Kingdoms.placeResult(king, "tower", "sylvan", new BlockPos(baseX - 16 + 14, Y, baseZ - 16 + 14), 0, 0);
            ModuleBuilder.finishAll();
            if (!tower.ok()) bad.add("tower: " + tower.message().getString());
            else check(level, clan.firstOf("tower"), bad);
            // a wall can't cut through a building
            Kingdoms.Placed cut = Kingdoms.placeResult(king, "wall", "stone", new BlockPos(baseX + 16 + 8, Y, baseZ + 1), 0, 0);
            if (cut.ok()) bad.add("wall allowed through a building");
            Kingdoms.Placed lamp = Kingdoms.placeResult(king, "lamp_post", "arcane", new BlockPos(baseX - 16 - 16 + 3, Y, baseZ - 16 - 16 + 3), 0, 0);
            ModuleBuilder.finishAll();
            if (!lamp.ok()) bad.add("lamp: " + lamp.message().getString());

            // overlapping is refused
            Kingdoms.Placed overlap = Kingdoms.placeResult(king, "farm", "stone", new BlockPos(baseX + 16 + 4, Y, baseZ + 4), 0, 0);
            if (overlap.ok()) bad.add("overlap allowed");

            Clan.PlacedModule forge = clan.firstOf("forge");
            if (forge != null) {
                // a player block inside the forge survives the upgrade
                Map<BlockPos, BlockState> l1 = ModuleBlocks.blocks(forge);
                Clan.PlacedModule probe = new Clan.PlacedModule(0, forge.module, forge.theme, 2, forge.origin, forge.rot, 0);
                Map<BlockPos, BlockState> l2 = ModuleBlocks.blocks(probe);
                BlockPos mine = null;
                for (Map.Entry<BlockPos, BlockState> e : l1.entrySet()) {
                    BlockState next = l2.get(e.getKey());
                    if (!e.getValue().isAir() && next != null && next != e.getValue() && e.getKey().getY() > Y + 1) {
                        mine = e.getKey();
                        break;
                    }
                }
                if (mine == null) {
                    for (Map.Entry<BlockPos, BlockState> e : l1.entrySet()) {
                        if (!e.getValue().isAir() && e.getKey().getY() > Y + 1) { mine = e.getKey(); break; }
                    }
                }
                if (mine != null) level.setBlock(mine, Blocks.DIAMOND_BLOCK.defaultBlockState(), 2);
                // a wall left over from an older version of the blueprint (another theme's block in a spot the upgrade
                // doesn't change): the upgrade must still bring it to the new blueprint, no Repair needed
                BlockPos stale = null;
                BlockState staleWant = null;
                BlockState staleBlock = null;
                for (BlockState other : ModuleBlocks.blocks(Definitions.modules().get(forge.module),
                        Definitions.themes().get(forge.theme.equals("dread") ? "arcane" : "dread"), 1, forge.origin, forge.rot).values()) {
                    if (!other.isAir() && !other.hasBlockEntity() && other.isCollisionShapeFullBlock(level, forge.origin)) { staleBlock = other; break; }
                }
                for (Map.Entry<BlockPos, BlockState> e : l1.entrySet()) {
                    BlockState next = l2.get(e.getKey());
                    if (staleBlock != null && !e.getValue().isAir() && !e.getValue().hasBlockEntity() && next != null && next.equals(e.getValue())
                            && e.getKey().getY() > Y + 1 && !e.getKey().equals(mine) && next.getBlock() != staleBlock.getBlock()) {
                        stale = e.getKey();
                        staleWant = next;
                        break;
                    }
                }
                if (stale != null) level.setBlock(stale, staleBlock, 2);
                long bank = clan.bank;
                var msg = Kingdoms.upgrade(king, forge.uid);
                ModuleBuilder.finishAll();
                if (forge.level != 2) bad.add("upgrade: " + msg.getString());
                if (clan.bank >= bank) bad.add("upgrade was free");
                if (mine != null && !level.getBlockState(mine).is(Blocks.DIAMOND_BLOCK)) bad.add("player block lost in upgrade");
                if (stale == null) bad.add("upgrade: no spot found for the old-blueprint check");
                else if (!ModuleBuilder.same(level.getBlockState(stale), staleWant))
                    bad.add("upgrade left an old-blueprint block at " + stale + ": " + level.getBlockState(stale) + " (needed Repair)");
                check(level, forge, bad, mine);
                // re-theme
                String to = forge.theme.equals("dread") ? "arcane" : "dread";
                Kingdoms.retheme(king, forge.uid, to);
                ModuleBuilder.finishAll();
                if (!forge.theme.equals(to)) bad.add("retheme");
                check(level, forge, bad, mine);
                // template blocks drop nothing when broken
                BlockPos wallBlock = null;
                for (Map.Entry<BlockPos, BlockState> e : ModuleBlocks.blocks(forge).entrySet()) {
                    if (!e.getValue().isAir() && e.getKey().getY() > Y + 1 && !e.getKey().equals(mine)
                            && ModuleBuilder.same(level.getBlockState(e.getKey()), e.getValue())) { wallBlock = e.getKey(); break; }
                }
                if (wallBlock != null) {
                    BlockEvent.BreakEvent ev = new BlockEvent.BreakEvent(level, wallBlock, level.getBlockState(wallBlock), king);
                    NeoForge.EVENT_BUS.post(ev);
                    if (!ev.isCanceled() || !level.getBlockState(wallBlock).isAir()) bad.add("template block break not handled");
                }
                // demolish refunds everything when it's quick
                long bankBefore = clan.bank;
                Kingdoms.demolish(king, forge.uid);
                ModuleBuilder.finishAll();
                if (clan.module(forge.uid) != null) bad.add("demolish kept the module");
                if (clan.bank <= bankBefore) bad.add("no refund");
                if (mine != null && !level.getBlockState(mine).is(Blocks.DIAMOND_BLOCK)) bad.add("player block lost in demolish");
                int left = 0;
                String leftExample = "";
                for (Map.Entry<BlockPos, BlockState> e : ModuleBlocks.blocks(forge).entrySet()) {
                    // the ground layer turns to grass on purpose, so only count what stood above it
                    if (e.getKey().getY() > forge.origin.getY() && !e.getValue().isAir()
                            && ModuleBuilder.same(level.getBlockState(e.getKey()), e.getValue())) {
                        left++;
                        if (leftExample.isEmpty()) leftExample = " e.g. " + e.getKey().toShortString() + " " + e.getValue();
                    }
                }
                if (left > 0) bad.add("demolish left " + left + " blocks" + leftExample);
            }

            // moving the lamp post
            Clan.PlacedModule lampM = clan.firstOf("lamp_post");
            if (lampM != null) {
                BlockPos from = lampM.origin;
                Kingdoms.Placed moved = Kingdoms.placeResult(king, "lamp_post", lampM.theme, new BlockPos(baseX - 16 - 16 + 9, Y, baseZ - 16 - 16 + 9), 0, lampM.uid);
                ModuleBuilder.finishAll();
                if (!moved.ok() || lampM.origin.equals(from)) bad.add("move: " + moved.message().getString());
                else check(level, lampM, bad);
            }

            // tier up needs the boss
            clan.tier = 0;
            if (Kingdoms.tierUpProblem(server, clan) == null) bad.add("tier up without the Lich");
            data.player(king.getUUID()).bossClears.add("lich");
            Kingdoms.tierUp(king);
            ModuleBuilder.finishAll();
            if (clan.tier != 1) bad.add("tier up failed: " + Kingdoms.tierUpProblem(server, clan));
            else {
                // every tier-up raises the Keep a level, built right away
                Clan.PlacedModule grown = clan.firstOf("keep");
                if (grown == null || grown.level < 2) bad.add("tier up: Keep didn't grow to level II (" + (grown == null ? "no keep" : grown.level) + ")");
                else check(level, grown, bad);
            }

            // Crown: the final boss, the Hollow King (2026-12-19; was every boss gate before he existed)
            int tierWas = clan.tier;
            clan.tier = com.dominiontrademarketing.kingdomcore.rules.KingdomTiers.MAX_TIER - 1;
            String crown = Kingdoms.tierUpProblem(server, clan);
            if (crown == null || !crown.contains("Hollow King")) bad.add("crown without the Hollow King: " + crown);
            java.util.Set<String> clears = data.player(king.getUUID()).bossClears;
            java.util.Set<String> clearsWas = new java.util.HashSet<>(clears);
            clears.add("hollow_king");
            if (Kingdoms.tierUpProblem(server, clan) != null) bad.add("crown blocked with the Hollow King beaten: " + Kingdoms.tierUpProblem(server, clan));
            // the old "all_gates" rule still works for a server whose kingdom.json keeps it
            if (!Kingdoms.isAllGates("all_gates")) bad.add("all_gates rule gone");
            clears.retainAll(clearsWas);
            clan.tier = tierWas;

            // crafting stations, wards, runes and production
            craftCheck(server, king, clan, bad, notes, baseX, baseZ);
            // clan NPCs: hiring, wages, perks, expeditions, training and their entities
            npcCheck(server, king, clan, bad, notes);
            // monster raids and theme chronicles
            raidCheck(server, clan, bad, notes);
            // the kingdom's own walls, its roads and the town-growth rules
            wallsCheck(server, clan, bad, notes);

            // the book builds
            String book = KingdomBook.json(king, clan, "build").toString();
            if (book.length() < 1000) bad.add("book json too small");
            notes.add("modules=" + clan.modules.size() + " book=" + book.length() + "B");

            // the Build tab's plot map, and building and turning a building from it
            plotCheck(level, king, clan, bad, notes);
        } catch (RuntimeException e) {
            KingdomCore.LOGGER.error("Kingdom build check threw", e);
            bad.add("threw " + e);
        } finally {
            ClanNpcs.removeAll(server, clan.id);
            data.clans().remove(clan.id);
            data.player(king.getUUID()).bossClears.clear();
        }
        return (bad.isEmpty() ? "OK" : "FAIL " + bad) + " " + notes;
    }

    /**
     * The plot map: the Keep's plot shows a building, the plot inside the north gate shows the gate road and is refused,
     * a building goes up on an open plot from the map (the plot command), and turning it in place works.
     */
    private static void plotCheck(ServerLevel level, FakePlayer king, Clan clan, List<String> bad, List<String> notes) {
        com.google.gson.JsonObject plots = KingdomPlots.json(level, clan);
        int n = plots == null ? 0 : plots.get("n").getAsInt();
        if (n != com.dominiontrademarketing.kingdomcore.rules.KingdomTiers.cells(clan.tier)) {
            bad.add("plot map is " + n + " plots across at tier " + clan.tier);
            return;
        }
        com.dominiontrademarketing.kingdomcore.rules.Area land = clan.territory();
        com.google.gson.JsonArray rows = plots.getAsJsonArray("rows");
        int hi = Math.floorDiv(clan.heart.getX() - land.minX(), 16);
        int hj = Math.floorDiv(clan.heart.getZ() - land.minZ(), 16);
        char keepPlot = rows.get(hj).getAsString().charAt(hi);
        if (keepPlot != 'B') bad.add("plot map: the Keep's plot shows '" + keepPlot + "'");
        int mid = n / 2;
        char gate = rows.get(0).getAsString().charAt(mid);
        if (gate != 'g') bad.add("plot map: the north gate plot shows '" + gate + "'");
        ModuleBuilder.finishAll();
        String pick = null;
        for (ModuleDefinition d : Definitions.modules().values()) {
            if (d.snap() == ModuleDefinition.Snap.CELL && !d.isCore() && d.sizeX() == 16 && d.sizeZ() == 16
                    && Kingdoms.lockedReason(clan, d, "stone", 1) == null) {
                pick = d.id();
                break;
            }
        }
        if (pick != null) {
            String refused = KingdomPlots.build(king, mid, 0, 0, pick, "stone", 0).getString();
            if (!refused.contains("gate")) bad.add("plot map: building on the gate plot gave '" + refused + "'");
        }
        String outside = KingdomPlots.build(king, n, 0, 0, "farm", "stone", 0).getString();
        if (!outside.contains("outside")) bad.add("plot map: a plot off the land gave '" + outside + "'");
        // an open plot with nothing on it, and a one-plot building the clan may build
        int pi = -1, pj = -1;
        for (int j = 0; j < n && pi < 0; j++) {
            for (int i = 0; i < n; i++) {
                if (rows.get(j).getAsString().charAt(i) != '.') continue;
                com.dominiontrademarketing.kingdomcore.rules.Area here = new com.dominiontrademarketing.kingdomcore.rules.Area(land.dim(),
                        land.minX() + i * 16, land.minZ() + j * 16, land.minX() + i * 16 + 15, land.minZ() + j * 16 + 15);
                boolean empty = true;
                for (Clan.PlacedModule m : clan.modules) {
                    ModuleDefinition d = Definitions.modules().get(m.module);
                    if (d != null && Planner.footprint(m, d, land.dim()).intersects(here)) empty = false;
                }
                if (empty) {
                    pi = i;
                    pj = j;
                    break;
                }
            }
        }
        if (pi < 0 || pick == null) {
            notes.add("plot build skipped (open plot " + pi + "," + pj + ", building " + pick + ")");
            return;
        }
        long bankWas = clan.bank;
        clan.bank += 100_000;
        try {
            int before = clan.modules.size();
            String made = KingdomPlots.build(king, pi, pj, 1, pick, "stone", 0).getString();
            ModuleBuilder.finishAll();
            if (clan.modules.size() != before + 1) {
                bad.add("plot map: building a " + pick + " on plot " + pi + "," + pj + " gave '" + made + "'");
                return;
            }
            Clan.PlacedModule built = clan.modules.get(clan.modules.size() - 1);
            int[] cell = KingdomPlots.cellOf(clan, built, Definitions.modules().get(pick));
            if (cell == null || cell[0] != pi || cell[1] != pj || built.rot != 1) {
                bad.add("plot map: the " + pick + " stands at " + (cell == null ? "?" : cell[0] + "," + cell[1]) + " turned " + built.rot + ", want " + pi + "," + pj + " turned 1");
            } else {
                check(level, built, bad);
            }
            // turn it in place from the map: door to the north
            String turned = KingdomPlots.move(king, pi, pj, 2, built.uid).getString();
            ModuleBuilder.finishAll();
            if (built.rot != 2) bad.add("plot map: turning the " + pick + " gave '" + turned + "'");
            else check(level, built, bad);
            notes.add("plot map " + n + "x" + n + ", built " + pick + " on " + pi + "," + pj);
        } finally {
            clan.bank = bankWas;
        }
    }

    private static void check(ServerLevel level, Clan.PlacedModule m, List<String> bad) {
        check(level, m, bad, null);
    }

    /**
     * At Camp size (the test platform), the free wall ring goes up round the land with a gatehouse on every side and a
     * tower on every corner, roads run from the Keep out through the gates and to the other buildings with lamp posts,
     * the gate plots and far-off plots are refused, and raiders outside head for a gate.
     */
    private static void wallsCheck(MinecraftServer server, Clan clan, List<String> bad, List<String> notes) {
        ServerLevel level = server.overworld();
        int tierWas = clan.tier;
        clan.tier = 0;
        try {
            Area band = clan.territory().grow(com.dominiontrademarketing.kingdomcore.rules.KingdomTiers.WALL_BAND + 4);
            for (int x = band.minX(); x <= band.maxX() + 15; x += 16) for (int z = band.minZ(); z <= band.maxZ() + 15; z += 16) level.getChunk(x >> 4, z >> 4);
            clan.walls.clear();
            clan.wallTier = -1;
            if (!KingdomWalls.wanted(clan)) bad.add("walls: not wanted once the Keep stands");
            if (!KingdomWalls.build(level, clan)) { bad.add("walls: not built (ground not loaded?)"); return; }
            ModuleBuilder.finishAll();
            int gates = 0, towers = 0, walls = 0;
            for (Clan.PlacedModule m : clan.walls) {
                switch (m.module) {
                    case "gatehouse" -> gates++;
                    case "tower" -> towers++;
                    case "wall" -> walls++;
                    default -> bad.add("walls: odd piece " + m.module);
                }
                check(level, m, bad);
            }
            if (gates != 4 || towers != 4 || walls != 16) bad.add("walls: " + gates + " gates, " + towers + " towers, " + walls + " walls (want 4, 4, 16)");
            if (KingdomWalls.wanted(clan)) bad.add("walls: still wanted after building");
            // building the ring again over the standing one puts every piece back at the same height (live
            // 2026-12-19: a rebuild stood the new ring on top of the old one, then left it hanging in the air)
            Map<String, Integer> heightWas = new java.util.HashMap<>();
            for (Clan.PlacedModule m : clan.walls) heightWas.put(m.module + m.origin.getX() + "," + m.origin.getZ(), m.origin.getY());
            clan.wallBuild = 0;
            if (!KingdomWalls.build(level, clan)) bad.add("walls: rebuild not started");
            ModuleBuilder.finishAll();
            for (Clan.PlacedModule m : clan.walls) {
                Integer was = heightWas.get(m.module + m.origin.getX() + "," + m.origin.getZ());
                if (was == null) bad.add("walls: rebuild moved " + m.module + " to " + m.origin);
                else if (was != m.origin.getY()) bad.add("walls: rebuild put " + m.module + " at y " + m.origin.getY() + " (was " + was + ")");
                BlockPos under = m.origin.below();
                if (level.getBlockState(under).isAir()) bad.add("walls: " + m.module + " at " + m.origin + " hangs over air after a rebuild");
            }
            Area land = clan.territory();
            for (Clan.PlacedModule m : clan.walls) {
                Area f = KingdomWalls.footprint(m);
                if (f.intersects(land)) bad.add("walls: " + m.module + " on the land at " + m.origin);
                if (!clan.walledLand().contains(clan.heartDim, f.minX(), f.minZ()) || !clan.walledLand().contains(clan.heartDim, f.maxX(), f.maxZ()))
                    bad.add("walls: " + m.module + " outside the wall band at " + m.origin);
            }
            List<int[]> gateList = KingdomWalls.gates(clan);
            if (gateList.size() != 4) bad.add("walls: " + gateList.size() + " gates usable");
            for (int[] g : gateList) {
                BlockPos arch = new BlockPos(g[0], ModuleBuilder.groundY(level, g[0], g[1]) + 2, g[1]);
                if (!level.getBlockState(arch).isAir()) bad.add("walls: gate arch shut at " + arch + ": " + level.getBlockState(arch));
            }
            // the walls protect like the land: no drops from kingdom blocks, outsiders can't edit
            if (com.dominiontrademarketing.kingdomcore.land.Land.ownerAt(server, level.dimension(), clan.walls.get(0).origin) == null)
                bad.add("walls: the wall band isn't the clan's");

            // roads
            List<ModuleBuilder.Op> ops = KingdomRoads.update(level, clan);
            ModuleBuilder.queue(level, ops, null);
            ModuleBuilder.finishAll();
            int center = 0, lamps = 0;
            for (byte k : clan.roads.values()) {
                if (k == KingdomRoads.CENTER) center++;
                if (k == KingdomRoads.LAMP) lamps++;
            }
            if (center < 40) bad.add("roads: only " + center + " road blocks");
            if (lamps < 2) bad.add("roads: " + lamps + " lamp posts");
            int reached = 0;
            for (int[] g : gateList) {
                boolean hit = false;
                for (long key : clan.roads.keySet()) {
                    BlockPos p = BlockPos.of(key);
                    if (Math.abs(p.getX() - (g[0] + g[2] * 5)) + Math.abs(p.getZ() - (g[1] + g[3] * 5)) <= 2) hit = true;
                }
                if (hit) reached++;
            }
            if (reached < 3) bad.add("roads: only " + reached + " of " + gateList.size() + " gates reached");
            int wrong = 0;
            for (Map.Entry<Long, Byte> e : clan.roads.entrySet()) {
                BlockState want = KingdomRoads.block(Definitions.themes().get(clan.firstOf("keep").theme), e.getValue());
                if (level.getBlockState(BlockPos.of(e.getKey())).getBlock() != want.getBlock()) wrong++;
            }
            if (wrong > 0) bad.add("roads: " + wrong + " road blocks not laid");
            // laying again changes nothing
            List<ModuleBuilder.Op> again = KingdomRoads.update(level, clan);
            if (!again.isEmpty()) bad.add("roads: second pass still changes " + again.size() + " blocks, e.g. " + again.get(0).pos());
            // the clan's crest hangs over every gate and the Keep's door, and follows a change of crest
            String crestWas = clan.crest;
            clan.crest = "lion";
            int want = KingdomCrests.spots(clan).size();
            if (want != 5) bad.add("crests: " + want + " places (want 4 gates + the Keep)");
            int hung = KingdomCrests.refresh(level, clan);
            if (hung == 0) notes.add("crests: chunks not live");
            else {
                if (hung != want) bad.add("crests: " + hung + " of " + want + " hung");
                if (KingdomCrests.refresh(level, clan) != hung) bad.add("crests: a second pass changed them");
                clan.crest = "wolf";
                int swapped = KingdomCrests.refresh(level, clan);
                if (swapped != want) bad.add("crests: " + swapped + " of " + want + " after changing the crest");
            }
            clan.crest = "";
            if (KingdomCrests.refresh(level, clan) != 0) bad.add("crests: still up with no crest");
            clan.crest = crestWas;
            notes.add("crests " + hung + "/" + want);
            notes.add("walls " + clan.walls.size() + " pieces, roads " + center + " (+" + lamps + " lamps), gates reached " + reached + " (" + KingdomRoads.lastReport + ")");

            // the town grows together, gate plots stay open
            int cx = Math.floorDiv(clan.heart.getX(), 16) * 16, cz = Math.floorDiv(clan.heart.getZ(), 16) * 16;
            Planner.Plan gatePlot = Planner.plan(level, clan, Definitions.modules().get("farm"), 1, new BlockPos(cx + 4, Y, cz - 32 + 4), 0, null);
            if (gatePlot.ok() || !gatePlot.problem().contains("gate")) bad.add("planner: gate plot allowed: " + gatePlot.problem());
            Planner.Plan far = Planner.plan(level, clan, Definitions.modules().get("farm"), 1, new BlockPos(cx - 32 + 4, Y, cz - 32 + 4), 0, null);
            if (far.ok() || !far.problem().contains("closer")) bad.add("planner: far plot allowed: " + far.problem());

            // raiders outside the walls make for a gate, inside for the Heart
            BlockPos outside = new BlockPos(land.minX() - 30, Y + 1, clan.heart.getZ() + 20);
            BlockPos to = Raids.waypoint(level, clan, outside);
            if (to.equals(clan.heart) || land.contains(clan.heartDim, to.getX(), to.getZ())) bad.add("raid: raider outside walls heads to " + to);
            if (!Raids.waypoint(level, clan, clan.heart.offset(5, 0, 5)).equals(clan.heart)) bad.add("raid: raider inside doesn't head for the Heart");
        } finally {
            clan.tier = tierWas;
            clan.wallTier = tierWas;
        }
    }

    /** Every template block of the module should be in the world (except ones a player changed). */
    private static void check(ServerLevel level, Clan.PlacedModule m, List<String> bad, BlockPos skip) {
        if (m == null) {
            bad.add("module missing");
            return;
        }
        int total = 0;
        int wrong = 0;
        String example = "";
        for (Map.Entry<BlockPos, BlockState> e : ModuleBlocks.blocks(m).entrySet()) {
            if (e.getKey().equals(skip)) continue;
            total++;
            BlockState world = level.getBlockState(e.getKey());
            // fences, panes and walls change shape to join neighbours; compare the block only
            if (world.getBlock() != e.getValue().getBlock()) {
                wrong++;
                if (example.isEmpty()) example = e.getKey() + " has " + world + " not " + e.getValue();
            }
        }
        if (total == 0 || wrong > total / 100) bad.add(m.module + "/" + m.theme + " L" + m.level + " rot" + m.rot + ": " + wrong + "/" + total + " wrong, e.g. " + example);
    }

    /** Every recipe, rune and ward resolves to real items, attributes and effects. */
    public static String craftDataCheck() {
        List<String> bad = new ArrayList<>();
        for (com.dominiontrademarketing.kingdomcore.rules.StationRecipe r : Definitions.recipes().values()) {
            if (com.dominiontrademarketing.kingdomcore.shop.ShopItems.stack(r.output(), 1, r.potion()).isEmpty()) bad.add(r.id() + " output " + r.output());
            for (String in : r.inputs().keySet()) if (ModuleBlocks.itemOf(in) == null) bad.add(r.id() + " input " + in);
            for (String st : r.stations()) if (!Definitions.modules().containsKey(st)) bad.add(r.id() + " station " + st);
        }
        for (String rune : KingdomItems.RUNES) {
            var r = Definitions.gearMagic().runes().get(rune);
            if (r == null) { bad.add("rune " + rune + " not in gear_magic.json"); continue; }
            var id = net.minecraft.resources.ResourceLocation.tryParse(r.attribute());
            if (id == null || net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.getHolder(id).isEmpty()) bad.add("rune " + rune + " attribute " + r.attribute());
        }
        for (String ward : KingdomItems.WARDS) {
            var w = Definitions.gearMagic().wards().get(ward);
            if (w == null) { bad.add("ward " + ward + " not in gear_magic.json"); continue; }
            for (String e : w.blocks()) {
                var id = net.minecraft.resources.ResourceLocation.tryParse(e);
                if (id == null || net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getHolder(id).isEmpty()) bad.add("ward " + ward + " blocks " + e);
            }
        }
        for (String mod : Definitions.production().modules().keySet()) {
            if (!Definitions.modules().containsKey(mod)) bad.add("production module " + mod);
            for (Map<String, Double> lv : Definitions.production().modules().get(mod)) {
                for (String item : lv.keySet()) if (ModuleBlocks.itemOf(item) == null) bad.add("production " + mod + " " + item);
            }
        }
        for (String id : KingdomItems.ids()) if (ModuleBlocks.itemOf(id) == null) bad.add("item " + id);
        boolean ok = bad.isEmpty() && Definitions.recipes().size() >= 25;
        return (ok ? "OK" : "FAIL " + bad.subList(0, Math.min(20, bad.size()))) + " recipes=" + Definitions.recipes().size()
                + " items=" + KingdomItems.ids().size();
    }

    private static void craftCheck(MinecraftServer server, FakePlayer king, Clan clan, List<String> bad, List<String> notes, int baseX, int baseZ) {
        Clan.PlacedModule apothecary = clan.firstOf("apothecary");
        if (apothecary == null) {
            bad.add("no apothecary to craft at");
            return;
        }
        BlockPos at = KingdomStations.center(apothecary);
        king.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        king.getInventory().clearContent();
        king.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE, 16));
        king.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SPIDER_EYE, 16));
        clan.stock.put("twilightforest:liveroot", 10);
        var made = KingdomStations.craft(king, apothecary.uid, "poison_ward", 2);
        int wards = Kingdoms.carried(king).getOrDefault("kingdom_core:poison_ward", 0);
        if (wards != 4) bad.add("craft poison_ward: " + made.getString() + " carried=" + wards);
        if (clan.stock.getOrDefault("twilightforest:liveroot", 0) != 8) bad.add("craft didn't take liveroot from the stock");
        var locked = KingdomStations.craft(king, apothecary.uid, "frost_ward", 1);
        if (Kingdoms.carried(king).containsKey("kingdom_core:frost_ward")) bad.add("level II recipe made at level I: " + locked.getString());
        String json = KingdomStations.json(king, clan, apothecary).toString();
        if (!json.contains("poison_ward")) bad.add("station json");

        // a poison ward stops poison
        KingdomItems.drink(king, "poison_ward");
        king.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.POISON, 200));
        if (king.hasEffect(net.minecraft.world.effect.MobEffects.POISON)) bad.add("poison ward let poison through");
        king.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 200));
        if (!king.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION)) bad.add("ward blocked the wrong effect");
        king.removeAllEffects();

        // a rune adds its attribute and keeps the sword's own damage
        net.minecraft.world.item.ItemStack sword = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD);
        String err = KingdomStations.applyRune(sword, "rune_of_might");
        var mods = sword.get(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS);
        int damageMods = 0;
        if (mods != null) {
            for (var e : mods.modifiers()) if (e.attribute().value() == net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE.value()) damageMods++;
        }
        if (err != null || damageMods != 2) bad.add("rune of might: " + err + " damage modifiers=" + damageMods);
        if (KingdomStations.socketProblem(sword, "rune_of_might") == null) bad.add("second rune allowed");
        if (KingdomStations.socketProblem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD), "rune_of_vigor") == null) bad.add("armor rune allowed on a sword");

        // production: a farm two hours after it last ran
        Kingdoms.Placed farm = Kingdoms.placeResult(king, "farm", "stone", new BlockPos(baseX + 32 + 4, Y, baseZ + 4), 0, 0);
        ModuleBuilder.finishAll();
        Clan.PlacedModule f = clan.firstOf("farm");
        if (!farm.ok() || f == null) {
            bad.add("farm: " + farm.message().getString());
        } else {
            clan.stock.remove("minecraft:wheat");
            long now = System.currentTimeMillis();
            f.lastProduced = now - 2 * 3_600_000L;
            int madeItems = Production.run(clan, now, false);
            int wheat = clan.stock.getOrDefault("minecraft:wheat", 0);
            double expect = Definitions.production().rates("farm", 1).getOrDefault("minecraft:wheat", 0.0) * 2 * (1 + Definitions.production().bonus(Production.pylons(clan)));
            if (wheat != (int) Math.floor(expect)) bad.add("farm made " + wheat + " wheat, expected " + expect);
            notes.add("produced=" + madeItems);
            // the Steward sells the farm's goods into the clan bank
            long bankBefore = clan.bank;
            Production.run(clan, now);
            if (clan.bank <= bankBefore) bad.add("steward sold nothing (bank " + bankBefore + " -> " + clan.bank + ")");
            if (clan.stock.getOrDefault("minecraft:wheat", 0) >= wheat) bad.add("steward left the wheat in the stock");
        }
        king.getInventory().clearContent();
    }

    /** Every clan NPC role points at real buildings, items, bosses and loot. */
    public static String npcDataCheck() {
        List<String> bad = new ArrayList<>();
        var s = Definitions.clanNpcs();
        if (!s.roles().containsKey(ClanNpcs.STEWARD)) bad.add("no steward");
        for (var r : s.roles().values()) {
            if (!Definitions.modules().containsKey(r.building())) bad.add(r.id() + " building " + r.building());
            if (ModuleBlocks.itemOf(r.hand()) == null) bad.add(r.id() + " hand " + r.hand());
            if (!r.boosts().isEmpty() && Definitions.production().rates(r.boosts(), 1).isEmpty()) bad.add(r.id() + " boosts " + r.boosts());
        }
        for (String item : s.merchantPrices().keySet()) if (ModuleBlocks.itemOf(item) == null) bad.add("merchant buys " + item);
        for (var e : s.expeditions()) {
            if (Definitions.dungeon(e.boss()) == null) bad.add("expedition boss " + e.boss());
            for (String item : e.loot().keySet()) if (ModuleBlocks.itemOf(item) == null) bad.add("expedition loot " + item);
        }
        // fix #15: every boss gate has an expedition that brings its alloy's boss parts home
        for (String boss : Definitions.dungeons().keySet()) if (s.expedition(boss) == null) bad.add("no expedition for " + boss);
        var keep = Definitions.modules().get("keep");
        if (keep == null || keep.level(1).npcs().get("steward") == null) bad.add("keep has no steward mark");
        boolean ok = bad.isEmpty() && s.roles().size() >= 10 && !s.expeditions().isEmpty();
        return (ok ? "OK" : "FAIL " + bad.subList(0, Math.min(20, bad.size()))) + " roles=" + s.roles().size() + " expeditions=" + s.expeditions().size();
    }

    private static void npcCheck(MinecraftServer server, FakePlayer king, Clan clan, List<String> bad, List<String> notes) {
        ServerLevel level = server.overworld();
        KingdomData data = KingdomData.get(server);
        int tier = clan.tier;
        clan.tier = 5;
        clan.bank = 100_000;
        clan.hires.clear();
        clan.unpaid = false;
        long now = System.currentTimeMillis();

        // hiring
        if (ClanNpcs.hire(server, clan, ClanNpcs.STEWARD) == null) bad.add("steward hired as a paid NPC");
        String p = ClanNpcs.hire(server, clan, "farmer");
        if (p != null) bad.add("hire farmer: " + p);
        if (clan.bank != 100_000 - Definitions.clanNpcs().roles().get("farmer").hire()) bad.add("farmer hire cost bank=" + clan.bank);
        if (ClanNpcs.hire(server, clan, "farmer") == null) bad.add("second farmer allowed");
        if (ClanNpcs.hire(server, clan, "priest") == null) bad.add("priest hired without a chapel");

        // a working Farmer doubles the farm
        Clan.PlacedModule farm = clan.firstOf("farm");
        if (farm != null) {
            clan.stock.remove("minecraft:wheat");
            farm.lastProduced = now - 2 * 3_600_000L;
            Production.run(clan, now, false);
            int wheat = clan.stock.getOrDefault("minecraft:wheat", 0);
            double expect = Definitions.production().rates("farm", farm.level).getOrDefault("minecraft:wheat", 0.0) * 2
                    * (1 + Definitions.production().bonus(Production.pylons(clan))) * 2;
            int want = Math.min((int) Math.floor(expect), Definitions.production().cap(clan.levelOf("storehouse")));
            if (wheat != want) bad.add("farm with farmer made " + wheat + " wheat, expected " + want);
        } else {
            bad.add("no farm for the farmer");
        }

        // wages: paid, paused in a quiet week, unpaid stops work, paid back later
        long week = com.dominiontrademarketing.kingdomcore.rules.ClanNpcSettings.weekOf(now);
        long wages = ClanNpcs.wages(clan);
        clan.bank = 1000;
        clan.lastWageWeek = week - 1;
        clan.activeWeek = true;
        ClanNpcs.wagesFor(server, clan, now);
        if (clan.bank != 1000 - wages || clan.unpaid || wages <= 0) bad.add("wage day bank=" + clan.bank + " wages=" + wages);
        clan.lastWageWeek = week - 1;
        clan.activeWeek = false;
        ClanNpcs.wagesFor(server, clan, now);
        if (clan.bank != 1000 - wages) bad.add("wages taken in a quiet week");
        clan.bank = 1;
        clan.lastWageWeek = week - 1;
        clan.activeWeek = true;
        ClanNpcs.wagesFor(server, clan, now);
        if (!clan.unpaid || ClanNpcs.boost(clan, "farm") != 1.0) bad.add("unpaid farmer still working");
        clan.bank = 1000;
        ClanNpcs.wagesFor(server, clan, now);
        if (clan.unpaid || clan.bank != 1000 - wages) bad.add("back pay bank=" + clan.bank);

        // the Alchemist brews one extra
        clan.bank = 100_000;
        if ((p = ClanNpcs.hire(server, clan, "alchemist")) != null) bad.add("hire alchemist: " + p);
        Clan.PlacedModule apothecary = clan.firstOf("apothecary");
        if (apothecary != null) {
            BlockPos at = KingdomStations.center(apothecary);
            king.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            king.getInventory().clearContent();
            king.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE, 16));
            king.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SPIDER_EYE, 16));
            clan.stock.put("twilightforest:liveroot", 10);
            var made = KingdomStations.craft(king, apothecary.uid, "poison_ward", 1);
            int wards = Kingdoms.carried(king).getOrDefault("kingdom_core:poison_ward", 0);
            int base = Definitions.recipes().get("poison_ward").count();
            if (wards != base + 1) bad.add("alchemist brew: " + made.getString() + " carried=" + wards);
            king.getInventory().clearContent();
        }

        // a Guard's expedition brings loot back
        if ((p = ClanNpcs.hire(server, clan, "guard")) != null) bad.add("hire guard: " + p);
        clan.stock.remove("twilightforest:naga_scale");
        if ((p = ClanNpcs.expedition(server, clan, "naga", now)) != null) bad.add("expedition: " + p);
        if (ClanNpcs.expedition(server, clan, "snow_queen", now) == null) bad.add("expedition to an unbeaten boss allowed");
        ClanNpcs.returns(server, clan, now + 1000);
        if (clan.stock.containsKey("twilightforest:naga_scale")) bad.add("guard came back early");
        ClanNpcs.returns(server, clan, now + 24 * 3_600_000L);
        int scales = clan.stock.getOrDefault("twilightforest:naga_scale", 0);
        if (scales != Definitions.clanNpcs().expedition("naga").loot().getOrDefault("twilightforest:naga_scale", 0)) bad.add("expedition loot scales=" + scales);

        // companion training at the Barracks
        Clan.PlacedModule barracks = clan.firstOf("barracks");
        String companion = Definitions.companions().keySet().stream().findFirst().orElse(null);
        if (barracks != null && companion != null) {
            var rec = data.player(king.getUUID());
            rec.companions.add(companion);
            rec.coins = 10_000;
            BlockPos at = KingdomStations.center(barracks);
            king.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            var msg = ClanNpcs.train(king, companion);
            if (rec.training.isEmpty()) bad.add("training didn't start: " + msg.getString());
            ClanNpcs.finishTraining(king, now + 24 * 3_600_000L);
            if (rec.companionLevel(companion) != 2) bad.add("training level=" + rec.companionLevel(companion));
            // the daily drill gives XP once a day (fix #15)
            rec.drillDay = -1;
            ClanNpcs.drill(king);
            if (rec.drillDay < 0) bad.add("drill didn't count");
            var again = ClanNpcs.drill(king);
            if (!again.getString().contains("already")) bad.add("second drill the same day: " + again.getString());
            if (ClanNpcs.drillXp(10, true, true) <= ClanNpcs.drillXp(10, false, false)) bad.add("Training Grounds/Trainer don't add drill XP");
            rec.companions.remove(companion);
            rec.companionLevels.clear();
            rec.coins = 0;
        } else {
            notes.add("training skipped (barracks=" + (barracks != null) + " companion=" + companion + ")");
        }

        // entities stand in their buildings and leave when let go
        ClanNpcs.sync(server, clan, true);
        BlockPos keepAt = clan.firstOf("keep") == null ? clan.heart : KingdomStations.center(clan.firstOf("keep"));
        int standing = ClanNpcs.entitiesNear(level, keepAt, clan.id);
        // steward, farmer, alchemist and the guard (back home)
        if (standing < 4) bad.add("clan NPC entities=" + standing + " expected 4");
        clan.hires.removeIf(h -> h.role.equals("farmer"));
        ClanNpcs.sync(server, clan, true);
        int after = ClanNpcs.entitiesNear(level, keepAt, clan.id);
        if (after != standing - 1) bad.add("farmer entity not removed: " + standing + " -> " + after);
        notes.add("npcs=" + standing);
        clan.tier = tier;
    }

    /** Every raider is a real mob, every theme has raiders and a chronicle, and chronicle steps point at real things. */
    public static String raidDataCheck() {
        List<String> bad = new ArrayList<>();
        var s = Definitions.raids();
        for (String theme : Definitions.themes().keySet()) {
            var r = s.raiders().get(theme);
            if (r == null) { bad.add("no raiders for " + theme); continue; }
            for (String id : r.wave().keySet()) if (net.minecraft.world.entity.EntityType.byString(id).isEmpty()) bad.add(theme + " raider " + id);
            if (!r.captain().isEmpty() && net.minecraft.world.entity.EntityType.byString(r.captain()).isEmpty()) bad.add(theme + " captain " + r.captain());
            for (String item : r.loot().keySet()) if (ModuleBlocks.itemOf(item) == null) bad.add(theme + " loot " + item);
            if (!r.captainHand().isEmpty() && ModuleBlocks.itemOf(r.captainHand()) == null) bad.add(theme + " captain hand " + r.captainHand());
            if (!s.guardians().containsKey(theme)) bad.add("no guardian name for " + theme);
            var c = Definitions.chronicles().get(theme);
            if (c == null) { bad.add("no chronicle for " + theme); continue; }
            for (var step : c.steps()) {
                switch (step.type()) {
                    case BUILD -> {
                        var def = Definitions.modules().get(step.target());
                        if (def == null) bad.add(theme + " chronicle builds " + step.target());
                        else if (!def.themeOnly().isEmpty() && !def.themeOnly().equals(theme)) bad.add(theme + " chronicle needs " + step.target() + " which is " + def.themeOnly() + " only");
                    }
                    case STOCK -> { if (ModuleBlocks.itemOf(step.target()) == null) bad.add(theme + " chronicle stock " + step.target()); }
                    default -> { }
                }
                for (String item : step.stock().keySet()) if (ModuleBlocks.itemOf(item) == null) bad.add(theme + " chronicle reward " + item);
            }
        }
        boolean ok = bad.isEmpty() && !s.raiders().isEmpty();
        return (ok ? "OK" : "FAIL " + bad.subList(0, Math.min(20, bad.size()))) + " raiders=" + s.raiders().size() + " chronicles=" + Definitions.chronicles().size();
    }

    private static void raidCheck(MinecraftServer server, Clan clan, List<String> bad, List<String> notes) {
        ServerLevel level = server.overworld();
        int tier = clan.tier;
        clan.tier = 3;
        clan.raidsWon = 0;
        clan.raidsLost = 0;
        try {
            // a raid won: every wave beaten, with a Statue woken as a guardian
            long bank = clan.bank;
            Clan.PlacedModule statue = new Clan.PlacedModule(9999, "statue", "dwarven", 1, clan.heart.offset(-6, -1, 4), 0, 0);
            clan.modules.add(statue);
            Clan.PlacedModule roost = new Clan.PlacedModule(9998, "beast_roost", "sylvan", 2, clan.heart.offset(4, -1, -12), 0, 0);
            clan.modules.add(roost);
            // the ground all round, loaded, so the war camp has somewhere to go
            for (int dx = -48; dx <= 48; dx += 16) {
                for (int dz = -48; dz <= 48; dz += 16) level.getChunk(clan.heart.offset(dx, 0, dz));
            }
            String p = Raids.start(server, clan, true);
            if (p != null) { bad.add("raid start: " + p); return; }
            WarCamps.Camp camp = WarCamps.active(clan.id);
            if (camp == null || Raids.active(clan.id).camp == null) bad.add("no war camp pitched");
            else {
                if (camp.changes.size() < 60) bad.add("war camp too small: " + camp.changes.size() + " blocks");
                int wrong = 0;
                for (WarCamps.Change ch : camp.changes) if (!level.getBlockState(ch.pos()).equals(ch.after())) wrong++;
                if (wrong > 0) bad.add("war camp blocks not placed: " + wrong);
                if (!WarCamps.guarded(camp.changes.get(0).pos())) bad.add("war camp not guarded");
                WarCamps.Camp back = WarCamps.load(level, WarCamps.save(camp));
                if (back == null || back.changes.size() != camp.changes.size() || !back.changes.get(0).before().equals(camp.changes.get(0).before()))
                    bad.add("war camp save/load");
                if (clan.camp == null) bad.add("war camp not in the clan save");
                notes.add("war camp " + camp.changes.size() + " blocks at " + camp.center);
            }
            long t = server.getTickCount();
            int firstWave = -1;
            int waves = 0;
            boolean[] sawCaptain = {false};
            List<Integer> sizes = new ArrayList<>();
            for (int i = 0; i < 40 && Raids.active(clan.id) != null; i++) {
                Raids.Raid r = Raids.active(clan.id);
                if (r.nextWaveAt > t) t = r.nextWaveAt;
                t = (t + 9) / 10 * 10;
                int before = r.wave;
                Raids.step(server, r, t);
                if (r.wave > before) {
                    sizes.add(r.waveSize);
                    if (r.waveSize <= 0) bad.add("wave " + r.wave + " came empty");
                }
                if (Raids.active(clan.id) == null) break;
                if (i == 0) {
                    if (r.guardians.size() != 2) bad.add("statue guardian + roost beast not woken: " + r.guardians.size());
                    int beasts = 0;
                    for (java.util.UUID g : r.guardians) {
                        var ge = level.getEntity(g);
                        if (ge instanceof RoostBeast rb) {
                            beasts++;
                            if (!rb.variant().equals("sylvan")) bad.add("roost beast variant " + rb.variant());
                            if (rb.getMaxHealth() != 70) bad.add("roost beast health " + rb.getMaxHealth());
                        } else if (!(ge instanceof KingdomGuardian kg) || !kg.theme().equals("dwarven")) bad.add("guardian theme");
                    }
                    if (beasts != 1) bad.add("roost beasts woken: " + beasts);
                }
                if (firstWave < 0 && r.wave == 1) firstWave = r.waveSize;
                waves = r.wave;
                for (java.util.UUID id : List.copyOf(r.alive)) {
                    var e = level.getEntity(id);
                    if (e != null) {
                        if (!e.getPersistentData().getString(Raids.TAG).equals(clan.id)) bad.add("raider not tagged");
                        String theme = r.raiders.theme();
                        if (e instanceof RaidTrooper tr && !tr.variant().equals(theme)) bad.add("trooper variant " + tr.variant() + " in a " + theme + " raid");
                        if (e instanceof RaidCaptain cap) {
                            sawCaptain[0] = true;
                            if (!cap.variant().equals(theme)) bad.add("captain variant " + cap.variant() + " in a " + theme + " raid");
                        }
                        e.kill();
                    }
                }
                t += 10;
            }
            clan.modules.remove(statue);
            clan.modules.remove(roost);
            if (camp != null) {
                if (WarCamps.active(clan.id) != null || clan.camp != null) bad.add("war camp not packed away after the raid");
                int left = 0;
                for (WarCamps.Change ch : camp.changes) if (!level.getBlockState(ch.pos()).equals(ch.before())) left++;
                if (left > 0) bad.add("war camp left " + left + " blocks changed");
                if (WarCamps.guarded(camp.changes.get(0).pos())) bad.add("war camp still guarded after the raid");
            }
            if (!sawCaptain[0]) bad.add("no raid captain in the last wave");
            if (firstWave <= 0) bad.add("no raiders spawned in wave 1");
            if (Raids.active(clan.id) != null) bad.add("raid didn't end after every wave was beaten (wave " + waves + ")");
            if (clan.raidsWon != 1) bad.add("raid win not counted: won=" + clan.raidsWon + " lost=" + clan.raidsLost);
            if (clan.bank != bank + Definitions.raids().winCoins(3)) bad.add("raid win coins bank=" + clan.bank + " was " + bank);
            notes.add("raid waves=" + waves + " firstWave=" + firstWave + " sizes=" + sizes);

            // a raid lost: time runs out, the raiders take a share of the stock and leave
            clan.stock.put("minecraft:iron_ingot", 100);
            Raids.start(server, clan, true);
            Raids.Raid r = Raids.active(clan.id);
            if (r != null) {
                t = (server.getTickCount() + 9) / 10 * 10 + 1000;
                Raids.step(server, r, t);
                java.util.List<java.util.UUID> left = List.copyOf(r.alive);
                r.deadline = t + 10;
                Raids.step(server, r, t + 10);
                if (Raids.active(clan.id) != null) bad.add("raid didn't end at the time limit");
                int iron = clan.stock.getOrDefault("minecraft:iron_ingot", 0);
                if (iron != 100 - (int) Math.floor(100 * Definitions.raids().lossShare())) bad.add("raid loss iron=" + iron);
                for (java.util.UUID id : left) {
                    var e = level.getEntity(id);
                    if (e != null && e.isAlive()) bad.add("raider left behind after the raid");
                }
                if (clan.raidsLost != 1) bad.add("raid loss not counted");
            }

            // theme chronicles: hand in stock, count raids, refuse what isn't done
            clan.themes.add("stone");
            clan.chronicles.put("stone", 1);
            clan.stock.put("minecraft:wheat", 100);
            long before = clan.bank;
            String c1 = Chronicles.complete(server, clan, "stone");
            if (c1 != null || clan.stock.getOrDefault("minecraft:wheat", 0) != 36 || clan.bank != before + 150
                    || clan.chronicles.getOrDefault("stone", 0) != 2) bad.add("chronicle stock step: " + c1 + " wheat=" + clan.stock.get("minecraft:wheat"));
            String c2 = Chronicles.complete(server, clan, "stone");
            if (c2 != null || clan.chronicles.getOrDefault("stone", 0) != 3) bad.add("chronicle raid step: " + c2);
            if (Chronicles.complete(server, clan, "stone") == null) bad.add("chronicle step done without the Jousting Lists");
        } finally {
            Raids.reset();
            clan.tier = tier;
        }
    }
}
