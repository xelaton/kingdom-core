package com.dominiontrademarketing.kingdomcore.wild;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Guard;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Page;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Site;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * Boot check (CI): every wild site is set up (template with one cache that names it, worldgen structure, biome tag,
 * loot table, guards that are real enemies, journal pages), every site generates for real, and the loop works with
 * two fake players: find a site, guards come out and keep the cache shut, beat them, each player gets their own share
 * once with coins and a journal page, what's left in a share is saved with the chunk, quiet sites have no guards.
 */
public final class WildSelfTest {
    private WildSelfTest() {}

    public static String run(ServerLevel level, FakePlayer hero, FakePlayer friend, BlockPos center) {
        List<String> bad = new ArrayList<>();
        WildSettings s = WildSites.settings();
        if (s.surface().size() < 10) bad.add("only " + s.surface().size() + " wild sites loaded");
        if (s.underground().size() < 3) bad.add("only " + s.underground().size() + " underground finds loaded");
        if (s.page(WildSettings.ARRIVAL) == null) bad.add("no arrival page");
        Set<String> pageIds = new HashSet<>();
        for (Page p : s.pages()) {
            if (!pageIds.add(p.id())) bad.add("journal page " + p.id() + " twice");
            if (p.text().length() > 400) bad.add("journal page " + p.id() + " is long (" + p.text().length() + " chars)");
        }
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        if (!level.registryAccess().registryOrThrow(Registries.STRUCTURE_SET)
                .containsKey(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild_sites"))) bad.add("no wild_sites structure set");
        else {
            // the admin search works sites out from noise: it must agree with what world generation really puts there
            var set = level.registryAccess().registryOrThrow(Registries.STRUCTURE_SET)
                    .get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild_sites"));
            var spread = (net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement) set.placement();
            long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
            int checked = 0, sites = 0;
            for (int gx = -3; gx <= 3; gx++) {
                for (int gz = -3; gz <= 3; gz++) {
                    var c = spread.getPotentialStructureChunk(seed, (center.getX() >> 4) + gx * spread.spacing(), (center.getZ() >> 4) + gz * spread.spacing());
                    var chunk = level.getChunk(c.x, c.z, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, true);
                    for (var e : set.structures()) {
                        var real = chunk.getStartForStructure(e.structure().value());
                        boolean has = real != null && real.isValid();
                        var mine = WildSites.startAt(level, set, c, e.structure());
                        if (has != (mine != null)) {
                            bad.add("site search disagrees with world generation at chunk " + c + " for " + e.structure().unwrapKey().map(k -> k.location().getPath()).orElse("?"));
                        } else if (has && !real.getBoundingBox().equals(mine.getBoundingBox())) {
                            bad.add("site search puts " + c + " in another place than world generation");
                        }
                        if (has) sites++;
                    }
                    checked++;
                }
            }
            KingdomCore.LOGGER.info("Wild site search check: {} grid chunks, {} sites, agrees with world generation", checked, sites);
            String old = OldLandSites.selfTest(level, center);
            if (old != null) bad.add("old land: " + old);
            String cleared = com.dominiontrademarketing.kingdomcore.kingdom.KingdomClearing.selfTest(level, center);
            if (cleared != null) bad.add("kingdom clearing: " + cleared);
            String towers = Watchtowers.selfTest(level, center, hero);
            if (towers != null) bad.add("watchtowers: " + towers);
            String roads = WildRoads.selfTest(level, Watchtowers.lastTestPlan);
            if (roads != null) bad.add("wild roads: " + roads);
        }
        for (Site site : s.sites().values()) {
            String id = site.id();
            var template = site.underground() ? java.util.Optional.<net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate>empty()
                    : level.getStructureManager().get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild/" + id));
            if (site.underground()) {
                // built in caves by CaveFinds, not a structure: its layers must be real ones
                for (String layer : site.layers().keySet()) if (CaveFinds.layer(layer) == null) bad.add(id + ": no depth layer " + layer);
            } else if (template.isEmpty()) {
                bad.add(id + ": no structure template");
            } else {
                var caches = template.get().filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), WildBlocks.WILD_CACHE.get());
                if (caches.size() != 1) bad.add(id + ": template has " + caches.size() + " caches");
                else if (caches.get(0).nbt() == null || !id.equals(caches.get(0).nbt().getString("site"))) bad.add(id + ": its cache names another site");
            }
            if (!site.underground()) {
                if (WildSites.structure(level, id) == null) bad.add(id + ": no worldgen structure");
                var tag = biomes.getTag(TagKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "has_wild/" + id)));
                if (tag.isEmpty() || tag.get().size() == 0) bad.add(id + ": no biomes");
            }
            ResourceLocation loot = ResourceLocation.tryParse(site.loot());
            if (loot == null || level.getServer().reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE, loot)) == LootTable.EMPTY) {
                bad.add(id + ": no loot table " + site.loot());
            }
            List<Guard> all = new ArrayList<>(site.guards());
            all.addAll(site.elites());
            for (Guard g : all) {
                var type = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse(g.id())).orElse(null);
                Entity e = type == null ? null : type.create(level);
                if (!(e instanceof Mob) || !(e instanceof Enemy)) bad.add(id + ": guard " + g.id() + " isn't an enemy");
                if (e != null) e.discard();
            }
            if (site.guarded()) {
                for (int tier = 1; tier <= 5; tier++) if (site.guardsAt(tier).isEmpty()) bad.add(id + ": no guards at tier " + tier);
            }
            if (site.pages().isEmpty()) bad.add(id + ": no journal pages");
            for (String pg : site.pages()) if (s.page(pg) == null) bad.add(id + ": page " + pg + " missing");
        }
        if (level.getServer().reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE,
                ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild/tier_bonus"))) == LootTable.EMPTY) bad.add("no tier bonus loot table");
        if (!bad.isEmpty()) return verdict(bad, "");

        // every site generates, with its cache, out in tier 2 ground
        Map<String, WildCacheBlockEntity> placed = new LinkedHashMap<>();
        BlockPos row = EnemySpawns.center(level.getServer()).offset(720, 0, 0);
        int i = 0;
        for (Site site : s.surface()) {
            BlockPos at = row.offset(0, 0, (i++ - 5) * 64);
            // Generate the land around first: with sites every 11 chunks a natural site can stand on this very spot.
            // Step east past it, and ignore any natural cache left nearby; only the copy placed here is under test.
            java.util.Set<BlockPos> before = new java.util.HashSet<>();
            for (int tries = 0; tries < 6; tries++) {
                ChunkPos atChunk = new ChunkPos(at);
                for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) level.getChunk(atChunk.x + dx, atChunk.z + dz);
                before.clear();
                for (WildCacheBlockEntity be : WildSites.cachesNear(level, at, 64)) before.add(be.getBlockPos().immutable());
                BlockPos here = at;
                if (before.stream().noneMatch(c -> Math.abs(c.getX() - here.getX()) + Math.abs(c.getZ() - here.getZ()) < 96)) break;
                at = at.offset(160, 0, 0);
            }
            var bb = WildSites.place(level, site.id(), at);
            if (bb == null) {
                bad.add(site.id() + " didn't generate");
                continue;
            }
            var box = bb.inflatedBy(1);
            List<WildCacheBlockEntity> caches = WildSites.cachesNear(level, bb.getCenter(), 40).stream()
                    .filter(be -> be.site().equals(site.id()) && box.isInside(be.getBlockPos()) && !before.contains(be.getBlockPos())).toList();
            if (caches.size() != 1) bad.add(site.id() + " generated with " + caches.size() + " caches");
            else placed.put(site.id(), caches.get(0));
        }
        WildCacheBlockEntity camp = placed.get("bandit_camp"), shrine = placed.get("wayside_shrine");
        if (camp == null || shrine == null) return verdict(bad, "");

        KingdomData data = KingdomData.get(level.getServer());
        PlayerRecord r = data.player(hero.getUUID()), rf = data.player(friend.getUUID());
        int savedFound = r.sitesFound, savedLooted = r.sitesLooted, fFound = rf.sitesFound, fLooted = rf.sitesLooted;
        Set<String> savedLore = new LinkedHashSet<>(r.lore), fLore = new LinkedHashSet<>(rf.lore);
        Set<String> savedMapped = new LinkedHashSet<>(r.sitesMapped);
        BlockPos heroHome = hero.blockPosition(), friendHome = friend.blockPosition();
        List<Mob> spawned = new ArrayList<>();
        try {
            r.lore.clear();
            rf.lore.clear();
            Site campSite = s.site("bandit_camp");
            BlockPos cp = camp.getBlockPos();
            int tier = EnemySpawns.tierAt(level.getServer(), cp);
            if (tier < 1) bad.add("test camp is in the safe zone (tier " + tier + ")");

            // walking up finds it
            hero.moveTo(cp.getX() + 4.5, cp.getY(), cp.getZ() + 0.5, 0, 0);
            long coins0 = r.coins;
            WildSites.near(hero, camp, s);
            if (!camp.hasFound(hero.getUUID()) || r.sitesFound != savedFound + 1) bad.add("walking up didn't find the camp");
            if (r.coins - coins0 != s.discoverCoins()) bad.add("finding paid " + (r.coins - coins0) + " coins");
            WildSites.near(hero, camp, s);
            if (r.sitesFound != savedFound + 1) bad.add("found the same camp twice");
            // it goes on the finder's map as one site icon (no Xaero's chat waypoint line any more)
            boolean onMap = false;
            for (var e : com.dominiontrademarketing.kingdomcore.travel.Landmarks.forPlayer(hero, null)) {
                var o = e.getAsJsonObject();
                if (o.get("kind").getAsString().equals("site") && o.get("x").getAsInt() == cp.getX() && o.get("z").getAsInt() == cp.getZ()
                        && o.get("name").getAsString().equals(campSite.name())) onMap = true;
            }
            if (!onMap) bad.add("the found camp isn't on the player's map");

            // guards come out and keep it shut
            int n = WildSites.spawnGuards(level, camp, campSite, Math.max(1, tier), List.of(hero));
            if (n != s.guardCount(1)) bad.add(n + " guards came out, expected " + s.guardCount(1));
            for (var id : camp.guards) if (level.getEntity(id) instanceof Mob m) spawned.add(m);
            if (spawned.stream().anyMatch(m -> !m.getTags().contains(WildSites.GUARD_TAG) || !m.isPersistenceRequired())) bad.add("a guard isn't tagged or would despawn");
            if (spawned.stream().noneMatch(m -> m.hasCustomName())) bad.add("no named elite among the guards");
            if (WildSites.guardsAlive(level, camp) != n) bad.add("guards alive " + WildSites.guardsAlive(level, camp) + " of " + n);
            // guards are one band: no picking each other as targets, no hurting each other
            if (spawned.size() >= 2) {
                Mob a = spawned.get(0), b = spawned.get(1);
                a.setTarget(b);
                if (a.getTarget() == b) bad.add("a guard turned on another guard");
                float hp = b.getHealth();
                b.hurt(level.damageSources().mobAttack(a), 4f);
                if (b.getHealth() < hp) bad.add("a guard could hurt another guard");
                a.setTarget(null);
            }
            WildSites.open(hero, cp);
            if (camp.hasLooted(hero.getUUID())) bad.add("opened the cache with guards alive");

            // beat them: it opens, and new guards wait for the cooldown
            for (Mob m : spawned) m.kill();
            if (WildSites.guardsAlive(level, camp) != 0) bad.add("dead guards still count");
            if (camp.guardsReadyAt <= level.getGameTime()) bad.add("no cooldown after the guards fell");
            long coins1 = r.coins;
            WildSites.open(hero, cp);
            hero.closeContainer();
            if (!camp.hasLooted(hero.getUUID())) bad.add("cache didn't open after the guards fell");
            int heroItems = count(camp.share(hero.getUUID()));
            if (heroItems == 0) bad.add("hero's share is empty");
            if (r.coins - coins1 != s.cacheCoins(campSite, Math.max(1, tier))) bad.add("cache paid " + (r.coins - coins1) + " coins");
            if (r.sitesLooted != savedLooted + 1) bad.add("looted count " + r.sitesLooted);
            if (!r.lore.contains("bandit_ledger")) bad.add("no journal page from the camp (" + r.lore + ")");

            // opening again doesn't roll again
            long coins2 = r.coins;
            WildSites.open(hero, cp);
            hero.closeContainer();
            if (r.coins != coins2 || count(camp.share(hero.getUUID())) != heroItems) bad.add("second open rolled again");

            // a friend gets their own share and the next page
            friend.moveTo(cp.getX() + 2.5, cp.getY(), cp.getZ() + 2.5, 0, 0);
            WildSites.open(friend, cp);
            friend.closeContainer();
            if (!camp.hasLooted(friend.getUUID()) || count(camp.share(friend.getUUID())) == 0) bad.add("friend got no share");
            if (count(camp.share(hero.getUUID())) != heroItems) bad.add("friend's open changed the hero's share");
            if (!rf.lore.contains("bandit_ledger")) bad.add("friend got no page");
            if (!camp.hasFound(friend.getUUID())) bad.add("opening didn't count as finding");

            // what's left in a share is saved with the chunk
            CompoundTag saved = camp.saveWithFullMetadata(level.registryAccess());
            WildCacheBlockEntity copy = new WildCacheBlockEntity(cp, camp.getBlockState());
            copy.loadWithComponents(saved, level.registryAccess());
            if (!copy.site().equals("bandit_camp") || !copy.hasLooted(hero.getUUID()) || !copy.hasFound(friend.getUUID())
                    || count(copy.share(hero.getUUID())) != heroItems) bad.add("cache didn't save and load");

            // quiet site: no guards, smaller purse, its own page
            Site shrineSite = s.site("wayside_shrine");
            BlockPos sp = shrine.getBlockPos();
            hero.moveTo(sp.getX() + 2.5, sp.getY(), sp.getZ() + 2.5, 0, 0);
            if (WildSites.spawnGuards(level, shrine, shrineSite, 3, List.of(hero)) != 0) bad.add("guards came out at a shrine");
            long coins3 = r.coins;
            WildSites.open(hero, sp);
            hero.closeContainer();
            int st = EnemySpawns.tierAt(level.getServer(), sp);
            if (r.coins - coins3 != s.discoverCoins() + s.cacheCoins(shrineSite, Math.max(1, st))) bad.add("shrine paid " + (r.coins - coins3));
            if (!r.lore.contains("shrine_prayer")) bad.add("no shrine page");

            // pages run out to the general ones, then nothing
            Set<String> have = new LinkedHashSet<>(shrineSite.pages());
            Page next = s.nextPage(shrineSite, have);
            if (next == null || shrineSite.pages().contains(next.id())) bad.add("after a site's own pages, no general page (" + next + ")");
            Set<String> every = new LinkedHashSet<>();
            s.pages().forEach(p -> every.add(p.id()));
            if (s.nextPage(shrineSite, every) != null) bad.add("a page after every page");

            // a survey marks a site's middle and finding it writes down its cache: the two must match up, or the HUD
            // keeps saying "Explore" for a site already walked through (person 2026-12-19, Fallen Keep)
            r.sitesMapped.add("fallen_keep|1000|70|1020");
            if (!WildSites.visited(r, "fallen_keep", 1018, 1004)) bad.add("a site found at its cache 25 blocks from its middle doesn't count as visited");
            if (WildSites.visited(r, "fallen_keep", 1200, 1200)) bad.add("a far-off site of the same kind counts as visited");
            if (WildSites.visited(r, "bandit_camp", 1018, 1004)) bad.add("another kind of site counts as visited");

            // the journal opens
            WildSites.openJournal(hero);
            if (!r.lore.contains(WildSettings.ARRIVAL)) bad.add("journal didn't give the arrival page");
        } finally {
            for (Mob m : spawned) m.discard();
            r.sitesFound = savedFound;
            r.sitesLooted = savedLooted;
            r.sitesMapped.clear();
            r.sitesMapped.addAll(savedMapped);
            r.lore.clear();
            r.lore.addAll(savedLore);
            rf.sitesFound = fFound;
            rf.sitesLooted = fLooted;
            rf.lore.clear();
            rf.lore.addAll(fLore);
            data.setDirty();
            hero.moveTo(heroHome.getX() + 0.5, heroHome.getY(), heroHome.getZ() + 0.5, 0, 0);
            friend.moveTo(friendHome.getX() + 0.5, friendHome.getY(), friendHome.getZ() + 0.5, 0, 0);
        }
        return verdict(bad, placed.size() + " sites generated");
    }

    static int count(List<ItemStack> items) {
        int n = 0;
        for (ItemStack st : items) if (!st.isEmpty()) n++;
        return n;
    }

    private static String verdict(List<String> bad, String notes) {
        return (bad.isEmpty() ? "OK" : "FAIL " + bad.subList(0, Math.min(25, bad.size())) + (bad.size() > 25 ? " +" + (bad.size() - 25) + " more" : ""))
                + (notes.isEmpty() ? "" : " " + notes);
    }
}
