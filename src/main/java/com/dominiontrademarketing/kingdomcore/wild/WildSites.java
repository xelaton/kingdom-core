package com.dominiontrademarketing.kingdomcore.wild;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import javax.annotation.Nullable;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.economy.Coins;
import com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns;
import com.dominiontrademarketing.kingdomcore.gear.WeaponRolls;
import com.dominiontrademarketing.kingdomcore.network.ClientSync;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Guard;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Page;
import com.dominiontrademarketing.kingdomcore.rules.WildSettings.Site;
import com.dominiontrademarketing.kingdomcore.util.Chat;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * Wild sites (Draft, person 2026-12-17: "more naturally generated buildings"): ruins, camps, towers and shrines that
 * generate in the world (worldgen/structure/wild_*.json, templates from tools/wild/wild.py). Each has one Wild Cache:
 * <ul>
 * <li>Walking near it finds the site: a title card, a few coins and an Xaero waypoint line.</li>
 * <li>Guarded sites send out their guards (by enemy tier, like the rest of the wilds) when someone who hasn't taken
 * their share comes close; the cache stays shut while they live. They come back after a cooldown for the next player.</li>
 * <li>Everyone gets their own share of the loot (nobody can take a friend's), rolled once, plus coins, maybe a rolled
 * weapon and a page of the traveler's journal.</li>
 * </ul>
 * The journal (Journal tab, /kingdom journal) holds the loose lore of the realm.
 */
public final class WildSites {
    public static final String GUARD_TAG = "kingdom_wild_guard";
    private static final ResourceLocation ELITE_HEALTH = ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild_elite");
    private static final ResourceKey<LootTable> TIER_BONUS = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild/tier_bonus"));
    /** Guards farther than this from their cache don't keep it shut. */
    static final int GUARD_LEASH = 40;
    private static final Random RANDOM = new Random();

    private WildSites() {}

    public static WildSettings settings() {
        return Definitions.wild();
    }

    /** A site's display name for maps, or "Wild site" for an id that's gone from the data. */
    public static String siteName(String siteId) {
        Site s = settings().site(siteId);
        return s != null ? s.name() : "Wild site";
    }

    /** The site a cache belongs to; unknown ids fall back to the first site so a cache always works. */
    @Nullable
    static Site siteOf(WildCacheBlockEntity be) {
        Site s = settings().site(be.site());
        if (s == null && !settings().sites().isEmpty()) s = settings().sites().get("travelers_camp");
        return s;
    }

    // ------------------------------------------------------------ every second

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 7) return;
        WildSettings s = settings();
        int reach = Math.max(s.discoverRadius(), s.guardRadius()) + 8;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isSpectator()) continue;
            arrive(p);
            for (WildCacheBlockEntity be : cachesNear(p.serverLevel(), p.blockPosition(), reach)) near(p, be, s);
            if (p.level().dimension() == Level.OVERWORLD) reachMarked(p, s);
        }
    }

    /** How near a site's middle (from a tower survey) a player must come for it to count as found. */
    static final int MARKED_REACH = 16;
    /** How far a site's cache can lie from the site's middle. */
    static final int SITE_SPAN = 64;

    /**
     * A site a tower survey marked counts as found once the player walks into it, even if they never come within
     * discover_radius of its cache: the survey marks the site's middle, and in a big ruin the cache can be far from it
     * (person 2026-12-19 at Fallen Keep: "it's not marking this as explored even though I did"). Found the usual
     * way through its cache when that is loaded, else written down at the middle.
     */
    static void reachMarked(ServerPlayer p, WildSettings s) {
        PlayerRecord r = KingdomData.get(p.server).player(p.getUUID());
        for (String key : List.copyOf(r.sitesRevealed)) {
            String[] f = key.split("\\|");
            if (f.length != 4) continue;
            int x, y, z;
            try {
                x = Integer.parseInt(f[1]);
                y = Integer.parseInt(f[2]);
                z = Integer.parseInt(f[3]);
            } catch (NumberFormatException e) {
                continue;
            }
            if (Math.hypot(x - p.getX(), z - p.getZ()) > MARKED_REACH || visited(r, f[0], x, z)) continue;
            WildCacheBlockEntity cache = cacheOf(p.serverLevel(), f[0], x, z);
            Site site = cache != null ? siteOf(cache) : settings().site(f[0]);
            if (cache != null && site != null && !cache.hasFound(p.getUUID())) {
                discover(p, cache, site);
            } else {
                r.sitesMapped.add(f[0] + "|" + x + "|" + y + "|" + z);
                KingdomData.get(p.server).setDirty();
            }
        }
    }

    /** The loaded cache of a site (by its id) within SITE_SPAN of a spot, nearest first, or null. */
    @Nullable
    public static WildCacheBlockEntity cacheOf(ServerLevel level, String siteId, int x, int z) {
        WildCacheBlockEntity best = null;
        double bd = Double.MAX_VALUE;
        BlockPos at = new BlockPos(x, 64, z);
        for (WildCacheBlockEntity be : cachesNear(level, at, SITE_SPAN)) {
            if (!siteId.equals(be.site()) && settings().site(be.site()) != null) continue;
            double d = horizontal(be.getBlockPos(), at);
            if (d < bd) {
                bd = d;
                best = be;
            }
        }
        return best;
    }

    /**
     * Whether the player has found the site of this id around x z: a found entry of the same site within SITE_SPAN.
     * The two are written at different spots (a survey marks the site's middle, finding it its cache), so an exact
     * match never came (the Explore line kept pointing at a site already walked through).
     */
    public static boolean visited(PlayerRecord r, String siteId, int x, int z) {
        for (String m : r.sitesMapped) {
            String[] f = m.split("\\|");
            if (f.length != 4 || !f[0].equals(siteId)) continue;
            try {
                if (Math.hypot(Integer.parseInt(f[1]) - x, Integer.parseInt(f[3]) - z) <= SITE_SPAN) return true;
            } catch (NumberFormatException ignored) {
                // a bad entry
            }
        }
        return false;
    }

    /** Every Wild Cache in loaded chunks within {@code radius} blocks (horizontally) of {@code pos}. */
    public static List<WildCacheBlockEntity> cachesNear(ServerLevel level, BlockPos pos, int radius) {
        List<WildCacheBlockEntity> out = new ArrayList<>();
        int c = (radius >> 4) + 1;
        ChunkPos center = new ChunkPos(pos);
        for (int dx = -c; dx <= c; dx++) {
            for (int dz = -c; dz <= c; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(center.x + dx, center.z + dz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (be instanceof WildCacheBlockEntity w && !w.isRemoved() && horizontal(w.getBlockPos(), pos) <= radius) out.add(w);
                }
            }
        }
        return out;
    }

    static double horizontal(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    static void near(ServerPlayer p, WildCacheBlockEntity be, WildSettings s) {
        Site site = siteOf(be);
        if (site == null) return;
        double d = Math.sqrt(p.distanceToSqr(Vec3.atCenterOf(be.getBlockPos())));
        if (d <= s.discoverRadius() && !be.hasFound(p.getUUID())) discover(p, be, site);
        if (be.hasLooted(p.getUUID())) return;
        // a gold shimmer only this player sees, while their share is still waiting
        Vec3 c = Vec3.atCenterOf(be.getBlockPos());
        p.serverLevel().sendParticles(p, ParticleTypes.WAX_ON, true, c.x, c.y + 0.4, c.z, 4, 0.35, 0.3, 0.35, 0.02);
        // and a pale light rising over it, the site's goal, seen over the walls of a big ruin (person 2026-12-19:
        // "kinda hard to navigate")
        for (int i = 0; i < 12; i++) {
            p.serverLevel().sendParticles(p, ParticleTypes.END_ROD, true, c.x, c.y + 1.0 + i * 1.2, c.z, 1, 0.05, 0.3, 0.05, 0.0);
        }
        if (site.guarded() && d <= s.guardRadius()) {
            if (guardsAlive(p.serverLevel(), be) == 0) maybeSpawnGuards(p.serverLevel(), be, site);
        }
    }

    // ------------------------------------------------------------ finding a site

    static void discover(ServerPlayer p, WildCacheBlockEntity be, Site site) {
        be.found.add(p.getUUID());
        be.setChanged();
        KingdomData data = KingdomData.get(p.server);
        PlayerRecord r = data.player(p.getUUID());
        r.sitesFound++;
        data.setDirty();
        WildSettings s = settings();
        p.playNotifySound(SoundEvents.UI_TOAST_IN, SoundSource.PLAYERS, 0.8f, 0.9f);
        // one banner with the coins on it, not a title plus two chat lines (play test 2026-12-18)
        java.util.List<String> chips;
        com.dominiontrademarketing.kingdomcore.network.Toasts.begin(p);
        try {
            if (s.discoverCoins() > 0) Coins.give(p, s.discoverCoins(), "found " + site.name());
        } finally {
            chips = com.dominiontrademarketing.kingdomcore.network.Toasts.end(p);
        }
        com.dominiontrademarketing.kingdomcore.network.Toasts.show(p, "found", "Discovered", site.name(), site.text(), chips);
        BlockPos pos = be.getBlockPos();
        if (p.level().dimension() == Level.OVERWORLD) {
            // on the player's map from now on (travel/Landmarks), as one small icon; no chat waypoint line
            r.sitesMapped.add(site.id() + "|" + pos.getX() + "|" + (pos.getY() + 1) + "|" + pos.getZ());
            data.setDirty();
        }
    }

    // ------------------------------------------------------------ guards

    /** Living guards of this cache close enough to it to keep it shut. Forgets guards that are gone. */
    public static int guardsAlive(ServerLevel level, WildCacheBlockEntity be) {
        if (be.guards.isEmpty()) return 0;
        int alive = 0;
        boolean changed = false;
        for (var it = be.guards.iterator(); it.hasNext();) {
            Entity e = level.getEntity(it.next());
            if (e instanceof Mob m && m.isAlive() && m.distanceToSqr(Vec3.atCenterOf(be.getBlockPos())) <= GUARD_LEASH * GUARD_LEASH) {
                alive++;
            } else if (e == null || !e.isAlive()) {
                it.remove();
                changed = true;
            }
        }
        if (changed && be.guards.isEmpty()) {
            // the last one just fell: the site rests for a while before new guards move in
            be.guardsReadyAt = level.getGameTime() + settings().guardCooldownMinutes() * 1200L;
            Site site = siteOf(be);
            for (ServerPlayer p : level.players()) {
                if (!be.hasLooted(p.getUUID()) && horizontal(p.blockPosition(), be.getBlockPos()) <= GUARD_LEASH && site != null) {
                    p.displayClientMessage(Component.literal(site.name() + " is clear. Open the cache!").withStyle(ChatFormatting.GREEN), true);
                }
            }
        }
        if (changed) be.setChanged();
        return alive;
    }

    static boolean isGuard(@Nullable Entity e) {
        return e != null && e.getTags().contains(GUARD_TAG);
    }

    /** A site's guards are one band: they never pick each other as a target (a Duskblade hunts archers elsewhere). */
    static void onChangeTarget(LivingChangeTargetEvent event) {
        if (isGuard(event.getEntity()) && isGuard(event.getNewAboutToBeSetTarget())) event.setCanceled(true);
    }

    /** ...and stray arrows or swings between guards do nothing. */
    static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (isGuard(event.getEntity()) && isGuard(event.getSource().getEntity())) event.setCanceled(true);
    }

    /** Guards that die or vanish before anyone fights them are worth knowing about: logs how. */
    static void onGuardDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (!isGuard(event.getEntity()) || event.getEntity().level().isClientSide()) return;
        var src = event.getSource();
        KingdomCore.LOGGER.info("Wild site guard {} died at {}: {}{}", event.getEntity().getType().builtInRegistryHolder().key().location(),
                event.getEntity().blockPosition().toShortString(), src.getMsgId(),
                src.getEntity() == null ? "" : " by " + src.getEntity().getType().builtInRegistryHolder().key().location());
    }

    static void onGuardLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        var e = event.getEntity();
        if (!isGuard(e) || e.level().isClientSide() || e.getRemovalReason() == null) return;
        if (e.getRemovalReason() != Entity.RemovalReason.KILLED && e.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK) {
            KingdomCore.LOGGER.info("Wild site guard {} removed at {}: {}", e.getType().builtInRegistryHolder().key().location(),
                    e.blockPosition().toShortString(), e.getRemovalReason());
        }
    }

    static void maybeSpawnGuards(ServerLevel level, WildCacheBlockEntity be, Site site) {
        if (level.getGameTime() < be.guardsReadyAt) return;
        BlockPos pos = be.getBlockPos();
        int tier = EnemySpawns.tierAt(level.getServer(), pos);
        if (tier < 1) return; // the town's safe zone: no guards
        // every chunk the guards could stand in must have its entities loaded, or a guard put there is lost from view
        for (int dx : new int[] {-GUARD_SPREAD, GUARD_SPREAD}) {
            for (int dz : new int[] {-GUARD_SPREAD, GUARD_SPREAD}) if (!entitiesReady(level, pos.offset(dx, 0, dz))) return;
        }
        List<ServerPlayer> wanting = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            if (!p.isSpectator() && !be.hasLooted(p.getUUID()) && horizontal(p.blockPosition(), pos) <= settings().guardRadius() + 8) wanting.add(p);
        }
        if (wanting.isEmpty()) return;
        spawnGuards(level, be, site, tier, wanting);
    }

    /** Spawns this site's guards for {@code tier} around the cache. Returns how many came out. */
    static int spawnGuards(ServerLevel level, WildCacheBlockEntity be, Site site, int tier, List<ServerPlayer> wanting) {
        List<Guard> pool = site.guardsAt(tier);
        if (pool.isEmpty()) return 0;
        int count = settings().guardCount(wanting.size());
        Guard elite = site.eliteAt(tier);
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            boolean isElite = i == 0 && elite != null;
            Guard g = isElite ? elite : pool.get(RANDOM.nextInt(pool.size()));
            Mob m = spawnGuard(level, be, g, isElite, nearest(wanting, be.getBlockPos()));
            if (m != null) spawned++;
        }
        if (spawned > 0) {
            be.setChanged();
            for (ServerPlayer p : wanting) {
                p.displayClientMessage(Component.literal("⚔ " + site.name() + ": guards! Beat them to open the cache.")
                        .withStyle(ChatFormatting.RED), true);
            }
        }
        return spawned;
    }

    @Nullable
    private static Mob spawnGuard(ServerLevel level, WildCacheBlockEntity be, Guard g, boolean elite, @Nullable ServerPlayer target) {
        ResourceLocation id = ResourceLocation.tryParse(g.id());
        EntityType<?> type = id == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
        if (type == null) {
            KingdomCore.LOGGER.warn("Wild site guard {} is not an entity", g.id());
            return null;
        }
        Entity e = type.create(level);
        if (!(e instanceof Mob mob)) {
            if (e != null) e.discard();
            return null;
        }
        BlockPos at = guardSpot(level, be.getBlockPos());
        mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, RANDOM.nextFloat() * 360f, 0f);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(at), MobSpawnType.EVENT, null);
        mob.addTag(GUARD_TAG);
        mob.setPersistenceRequired();
        if (mob instanceof PathfinderMob pm) pm.restrictTo(be.getBlockPos(), 14);
        if (elite) {
            AttributeInstance health = mob.getAttribute(Attributes.MAX_HEALTH);
            if (health != null) {
                health.addOrReplacePermanentModifier(new AttributeModifier(ELITE_HEALTH, settings().eliteHealth() - 1,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
            mob.setHealth(mob.getMaxHealth());
            if (!g.name().isEmpty()) {
                mob.setCustomName(Component.literal(g.name()).withStyle(ChatFormatting.GOLD));
                mob.setCustomNameVisible(true);
            }
        }
        if (!level.addFreshEntity(mob)) {
            KingdomCore.LOGGER.warn("Wild site guard {} at {} wasn't let into the world", g.id(), at.toShortString());
            return null;
        }
        be.guards.add(mob.getUUID());
        if (target != null) mob.setTarget(target);
        return mob;
    }

    /** A spot to stand near the cache: floor with two blocks of air, same level as the cache first, else the surface. */
    static BlockPos guardSpot(ServerLevel level, BlockPos cache) {
        for (int i = 0; i < 24; i++) {
            int x = cache.getX() + RANDOM.nextInt(13) - 6, z = cache.getZ() + RANDOM.nextInt(13) - 6;
            if (Math.abs(x - cache.getX()) < 2 && Math.abs(z - cache.getZ()) < 2) continue;
            for (int dy = 0; dy <= 6; dy++) {
                for (int sign : new int[] {1, -1}) {
                    BlockPos p = new BlockPos(x, cache.getY() + dy * sign, z);
                    if (standable(level, p)) return p;
                }
            }
        }
        // an underground find's guards stay in its cave, never on the ground far above it
        if (com.dominiontrademarketing.kingdomcore.world.Depths.underground(level, cache)) return cache.above();
        for (int i = 0; i < 16; i++) {
            int x = cache.getX() + RANDOM.nextInt(17) - 8, z = cache.getZ() + RANDOM.nextInt(17) - 8;
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
            if (standable(level, top)) return top;
        }
        return cache.above();
    }

    /** How far from the cache a guard may be placed. */
    static final int GUARD_SPREAD = 8;

    /** Whether an entity put at {@code p} right now is in a loaded, full chunk (so it can be found again). */
    static boolean entitiesReady(ServerLevel level, BlockPos p) {
        int cx = p.getX() >> 4, cz = p.getZ() >> 4;
        return level.getChunkSource().getChunkNow(cx, cz) != null && level.areEntitiesLoaded(ChunkPos.asLong(cx, cz));
    }

    static boolean standable(ServerLevel level, BlockPos p) {
        return entitiesReady(level, p) && level.getBlockState(p.below()).isSolidRender(level, p.below())
                && level.getBlockState(p).getCollisionShape(level, p).isEmpty() && level.getFluidState(p).isEmpty()
                && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty();
    }

    @Nullable
    private static ServerPlayer nearest(List<ServerPlayer> players, BlockPos pos) {
        ServerPlayer best = null;
        double bd = Double.MAX_VALUE;
        for (ServerPlayer p : players) {
            double d = p.distanceToSqr(Vec3.atCenterOf(pos));
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ opening the cache

    /** Right-click on a cache: your own share, rolled the first time, once the guards are beaten. */
    public static void open(ServerPlayer p, BlockPos pos) {
        if (!(p.level().getBlockEntity(pos) instanceof WildCacheBlockEntity be)) return;
        Site site = siteOf(be);
        if (site == null) {
            p.sendSystemMessage(Chat.error("This cache is empty (no wild sites are set up)."));
            return;
        }
        ServerLevel level = p.serverLevel();
        int alive = site.guarded() ? guardsAlive(level, be) : 0;
        if (alive > 0) {
            p.displayClientMessage(Component.literal("Beat the guards first (" + alive + " left).").withStyle(ChatFormatting.RED), true);
            p.playNotifySound(SoundEvents.CHEST_LOCKED, SoundSource.BLOCKS, 0.8f, 1f);
            return;
        }
        if (!be.hasFound(p.getUUID())) discover(p, be, site);
        if (!be.hasLooted(p.getUUID())) takeShare(p, be, site);
        showShare(p, be, site);
    }

    /** Rolls this player's share into the cache (once) and pays coins, a journal page and the counters. */
    static void takeShare(ServerPlayer p, WildCacheBlockEntity be, Site site) {
        ServerLevel level = p.serverLevel();
        WildSettings s = settings();
        int tier = Math.max(1, EnemySpawns.tierAt(p.server, be.getBlockPos()));
        List<ItemStack> loot = roll(level, p, be.getBlockPos(), site, tier);
        NonNullList<ItemStack> share = be.share(p.getUUID());
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < share.size(); i++) slots.add(i);
        Collections.shuffle(slots, new Random(p.getUUID().getLeastSignificantBits() ^ be.getBlockPos().asLong()));
        int next = 0;
        for (ItemStack st : loot) {
            if (st.isEmpty()) continue;
            if (next < slots.size()) share.set(slots.get(next++), st);
            else com.dominiontrademarketing.kingdomcore.qol.Pouch.give(p, st);
        }
        be.looted.add(p.getUUID());
        be.setChanged();
        KingdomData data = KingdomData.get(p.server);
        PlayerRecord r = data.player(p.getUUID());
        r.sitesLooted++;
        int coins = s.cacheCoins(site, tier);
        if (coins > 0) Coins.give(p, coins, site.name());
        Page page = s.nextPage(site, r.lore);
        if (page != null) {
            r.lore.add(page.id());
            p.sendSystemMessage(Component.literal("📜 New journal page: " + page.title() + "  ").withStyle(ChatFormatting.YELLOW)
                    .append(Chat.button("Read", "/kingdom journal", "Open your journal", ChatFormatting.GOLD)));
        }
        data.setDirty();
        com.dominiontrademarketing.kingdomcore.relic.Relics.onCacheOpened(p);
        level.playSound(null, be.getBlockPos(), SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 0.7f, 0.9f);
        p.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.4f, 1.4f);
        ClientSync.sync(p, true);
    }

    /** What one share holds: the site's loot table, bonus rolls by tier for guarded sites, maybe a rolled weapon. */
    static List<ItemStack> roll(ServerLevel level, ServerPlayer p, BlockPos pos, Site site, int tier) {
        List<ItemStack> out = new ArrayList<>();
        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withParameter(LootContextParams.THIS_ENTITY, p)
                .withLuck(p.getLuck())
                .create(LootContextParamSets.CHEST);
        ResourceLocation tableId = ResourceLocation.tryParse(site.loot());
        if (tableId != null) {
            LootTable table = level.getServer().reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE, tableId));
            out.addAll(table.getRandomItems(params));
        }
        if (site.guarded()) {
            LootTable bonus = level.getServer().reloadableRegistries().getLootTable(TIER_BONUS);
            for (int i = 0; i < tier; i++) out.addAll(bonus.getRandomItems(params));
        }
        if (RANDOM.nextDouble() < settings().weaponChance(site, tier)) {
            boolean good = tier >= 4;
            ItemStack[] weapons = {new ItemStack(good ? Items.DIAMOND_SWORD : Items.IRON_SWORD),
                    new ItemStack(good ? Items.DIAMOND_AXE : Items.IRON_AXE), new ItemStack(Items.BOW)};
            ItemStack w = weapons[RANDOM.nextInt(weapons.length)];
            WeaponRolls.rollIfNew(w, RANDOM, tier >= 4 ? "rare" : tier >= 2 ? "uncommon" : null);
            out.add(w);
        }
        return out;
    }

    private static void showShare(ServerPlayer p, WildCacheBlockEntity be, Site site) {
        NonNullList<ItemStack> share = be.share(p.getUUID());
        BlockPos pos = be.getBlockPos();
        SimpleContainer box = new SimpleContainer(WildCacheBlockEntity.SIZE) {
            @Override
            public boolean stillValid(Player player) {
                return !be.isRemoved() && player.distanceToSqr(Vec3.atCenterOf(pos)) <= 64;
            }
        };
        for (int i = 0; i < share.size(); i++) box.setItem(i, share.get(i).copy());
        box.addListener(c -> {
            for (int i = 0; i < share.size(); i++) share.set(i, box.getItem(i).copy());
            be.setChanged();
        });
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> ChestMenu.threeRows(id, inv, box),
                Component.literal(site.name() + " · your share")));
    }

    // ------------------------------------------------------------ the journal

    /** Every traveler starts with the arrival page. */
    static void arrive(ServerPlayer p) {
        if (settings().page(WildSettings.ARRIVAL) == null) return;
        KingdomData data = KingdomData.get(p.server);
        PlayerRecord r = data.player(p.getUUID());
        if (r.lore.add(WildSettings.ARRIVAL)) data.setDirty();
    }

    /** The Journal tab: the pages found so far, in order, and where to look for the rest. */
    public static Component openJournal(ServerPlayer p) {
        arrive(p);
        WildSettings s = settings();
        PlayerRecord r = KingdomData.get(p.server).player(p.getUUID());
        long have = s.pages().stream().filter(pg -> r.lore.contains(pg.id())).count();
        ClientSync.Dialog d = new ClientSync.Dialog("Traveler's Journal", "minecraft:written_book");
        d.tab("journal");
        d.subtitle("Notes on " + s.realm() + ", in your own hand");
        d.greet(have >= s.pages().size() ? "Every page found. You know this land better than anyone alive."
                : "Ruins, camps and shrines out in the wilds hold more pages.");
        d.chip("Pages " + have + "/" + s.pages().size(), have >= s.pages().size() ? "good" : "info");
        d.chip("Sites found " + r.sitesFound, "info");
        d.chip("Caches opened " + r.sitesLooted, "info");
        int missing = 0;
        for (Page pg : s.pages()) {
            if (r.lore.contains(pg.id())) {
                d.line("§6§l" + pg.title());
                d.line(pg.text());
                d.line("");
            } else {
                missing++;
            }
        }
        if (missing > 0) {
            d.line("§8" + missing + " more page" + (missing == 1 ? "" : "s") + " lost somewhere in the wilds.");
            List<String> hints = new ArrayList<>();
            for (Page pg : s.pages()) {
                if (!r.lore.contains(pg.id()) && !pg.where().isEmpty() && !hints.contains(pg.where())) hints.add(pg.where());
            }
            if (!hints.isEmpty()) d.line("§8Look in: " + String.join(", ", hints) + ".");
        }
        d.button("Legendary relics", "kingdom relics", "Seven relics rest in the world. See your clues.");
        d.close("Close");
        ClientSync.openDialog(p, d);
        return Component.empty();
    }

    // ------------------------------------------------------------ admin

    /** The nearest cache within 48 blocks, or null. */
    @Nullable
    static WildCacheBlockEntity nearestCache(ServerPlayer p) {
        WildCacheBlockEntity best = null;
        double bd = Double.MAX_VALUE;
        for (WildCacheBlockEntity be : cachesNear(p.serverLevel(), p.blockPosition(), 48)) {
            double d = p.distanceToSqr(Vec3.atCenterOf(be.getBlockPos()));
            if (d < bd) {
                bd = d;
                best = be;
            }
        }
        return best;
    }

    /** Forgets who found and looted the nearest cache and its guards, so it can be played again. */
    public static Component adminReset(ServerPlayer p) {
        WildCacheBlockEntity be = nearestCache(p);
        if (be == null) return Chat.error("No Wild Cache within 48 blocks.");
        for (UUID id : be.guards) {
            Entity e = p.serverLevel().getEntity(id);
            if (e != null) e.discard();
        }
        be.guards.clear();
        be.found.clear();
        be.looted.clear();
        be.shares.clear();
        be.guardsReadyAt = 0;
        be.setChanged();
        return Chat.info("Reset the " + be.site() + " cache at " + be.getBlockPos().toShortString() + ".");
    }

    public static Component adminInfo(ServerPlayer p) {
        WildCacheBlockEntity be = nearestCache(p);
        if (be == null) return Chat.error("No Wild Cache within 48 blocks.");
        int tier = EnemySpawns.tierAt(p.server, be.getBlockPos());
        return Chat.info(be.site() + " at " + be.getBlockPos().toShortString() + ", tier " + tier + ", found by " + be.found.size()
                + ", looted by " + be.looted.size() + ", guards alive " + guardsAlive(p.serverLevel(), be));
    }

    /** The worldgen structure for a site id, or null. */
    @Nullable
    static net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> structure(ServerLevel level, String siteId) {
        var reg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var key = ResourceKey.create(Registries.STRUCTURE, ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild_" + siteId));
        return reg.getHolder(key).orElse(null);
    }

    /**
     * Generates a site like world generation does (same as /place structure), at the chunk holding {@code pos}, whatever
     * the biome. Returns its bounds, or null if it couldn't be made.
     */
    @Nullable
    public static net.minecraft.world.level.levelgen.structure.BoundingBox place(ServerLevel level, String siteId, BlockPos pos) {
        var holder = structure(level, siteId);
        if (holder == null) return null;
        var gen = level.getChunkSource().getGenerator();
        net.minecraft.world.level.levelgen.structure.StructureStart start;
        LevelJigsaw.ANYWHERE.set(true);   // placed on purpose: the level ground check is for world generation
        try {
            start = holder.value().generate(level.registryAccess(), gen, gen.getBiomeSource(), level.getChunkSource().randomState(),
                    level.getStructureManager(), level.getSeed(), new ChunkPos(pos), 0, level, b -> true);
        } finally {
            LevelJigsaw.ANYWHERE.set(false);
        }
        if (!start.isValid()) return null;
        var bb = start.getBoundingBox();
        ChunkPos min = new ChunkPos(bb.minX() >> 4, bb.minZ() >> 4), max = new ChunkPos(bb.maxX() >> 4, bb.maxZ() >> 4);
        ChunkPos.rangeClosed(min, max).forEach(cp -> {
            level.getChunk(cp.x, cp.z);
            start.placeInChunk(level, level.structureManager(), gen, level.getRandom(),
                    new net.minecraft.world.level.levelgen.structure.BoundingBox(cp.getMinBlockX(), level.getMinBuildHeight(), cp.getMinBlockZ(),
                            cp.getMaxBlockX(), level.getMaxBuildHeight(), cp.getMaxBlockZ()), cp);
        });
        return bb;
    }

    /** A spot to look at a site from: on the ground about {@code dist} blocks south of its cache (or any side that's free). */
    public static BlockPos viewpoint(ServerLevel level, BlockPos cache, int dist) {
        int[][] dirs = {{0, 1}, {1, 1}, {-1, 1}, {1, 0}, {-1, 0}, {0, -1}};
        for (int[] d : dirs) {
            int x = cache.getX() + d[0] * dist, z = cache.getZ() + d[1] * dist;
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
            if (level.getFluidState(top.below()).isEmpty()) return top;
        }
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cache.south(dist));
    }

    /** Radius of an operator's search for a site, in chunks (1600 blocks). */
    static final int FIND_RADIUS_CHUNKS = 100;
    /** Keeps a found site's chunks loading while the search waits for them (30 s). */
    static final net.minecraft.server.level.TicketType<ChunkPos> FIND_TICKET =
            net.minecraft.server.level.TicketType.create("kingdom_core_wild_find", java.util.Comparator.comparingLong(ChunkPos::toLong), 600);

    /**
     * An operator's search in progress. Candidates are the spread grid's chunks, nearest first. Each is worked out the
     * way world generation picks a structure for a chunk, from noise alone, so the search never waits on chunk
     * generation (a busy server can take many seconds per chunk). Once found, the site's chunks load in the background.
     */
    private static final class Search {
        final UUID player;
        final String siteId;
        final net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> structure;
        final net.minecraft.world.level.levelgen.structure.StructureSet set;
        final List<ChunkPos> candidates;
        volatile int next;
        @Nullable volatile ChunkPos hit;
        @Nullable volatile net.minecraft.world.level.levelgen.structure.BoundingBox box;
        long hitAt;
        /** The candidates are looked through on a thread of their own; see {@link #scan}. */
        volatile boolean scanning, cancelled;
        boolean ticketed;

        /**
         * Looks through the candidates from {@code next} on until one holds the site, off the server thread. Inside the
         * tick (12 ms a tick) a search took 8 s on a quiet server but over two minutes on one busy making chunks,
         * where ticks run long and every generator height is slower (play test 2026-12-18).
         */
        void scan(ServerLevel level) {
            scanning = true;
            Thread t = new Thread(() -> {
                try {
                    while (!cancelled && next < candidates.size()) {
                        ChunkPos c = candidates.get(next++);
                        // cheap biome look first: with sites every 11 chunks a 1600-block search has ~440 grid chunks
                        if (!biomeMayFit(level, structure, c)) continue;
                        var start = startAt(level, set, c, structure);
                        if (start != null) {
                            box = start.getBoundingBox();
                            hit = c;
                            break;
                        }
                    }
                } catch (RuntimeException e) {
                    KingdomCore.LOGGER.error("Wild site search for {} failed", siteId, e);
                    next = candidates.size();
                } finally {
                    scanning = false;
                }
            }, "kingdom-core-wild-find");
            t.setDaemon(true);
            t.start();
        }

        Search(UUID player, String siteId, net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> structure,
                net.minecraft.world.level.levelgen.structure.StructureSet set, List<ChunkPos> candidates) {
            this.player = player;
            this.siteId = siteId;
            this.structure = structure;
            this.set = set;
            this.candidates = candidates;
        }
    }

    private static final List<Search> SEARCHES = new ArrayList<>();

    /**
     * Starts taking an operator to the nearest naturally generated site of this kind. The search walks the wild
     * sites' spread grid a little each tick and replies when it's done, instead of freezing the server.
     */
    public static Component adminFind(ServerPlayer p, String siteId) {
        if (settings().site(siteId) == null) return Chat.error("No wild site " + siteId + ".");
        if (settings().site(siteId).underground()) return Chat.error(settings().site(siteId).name() + " is an underground find: caves get them as players explore. Use place.");
        ServerLevel level = p.serverLevel();
        var holder = structure(level, siteId);
        var set = level.registryAccess().registryOrThrow(Registries.STRUCTURE_SET)
                .get(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "wild_sites"));
        if (holder == null || set == null
                || !(set.placement() instanceof net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement spread)) {
            return Chat.error("The wild sites aren't set up in this world.");
        }
        SEARCHES.removeIf(s -> {
            if (!s.player.equals(p.getUUID())) return false;
            s.cancelled = true;
            return true;
        });
        long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
        ChunkPos at = p.chunkPosition();
        int spacing = spread.spacing(), cells = FIND_RADIUS_CHUNKS / spacing + 1;
        int gx0 = Math.floorDiv(at.x, spacing), gz0 = Math.floorDiv(at.z, spacing);
        List<ChunkPos> candidates = new ArrayList<>();
        for (int gx = gx0 - cells; gx <= gx0 + cells; gx++) {
            for (int gz = gz0 - cells; gz <= gz0 + cells; gz++) {
                ChunkPos c = spread.getPotentialStructureChunk(seed, gx * spacing, gz * spacing);
                if (c.getChessboardDistance(at) <= FIND_RADIUS_CHUNKS) candidates.add(c);
            }
        }
        candidates.sort(java.util.Comparator.comparingLong(c -> (long) (c.x - at.x) * (c.x - at.x) + (long) (c.z - at.z) * (c.z - at.z)));
        SEARCHES.add(new Search(p.getUUID(), siteId, holder, set, candidates));
        return Chat.info("Looking for the nearest " + siteId + "...");
    }

    /**
     * The structure world generation puts at this chunk of the wild sites' grid, worked out like
     * {@code ChunkGenerator.createStructures} does (weighted pick, falling back while a pick doesn't fit), or null.
     */
    @Nullable
    static net.minecraft.world.level.levelgen.structure.StructureStart startAt(ServerLevel level,
            net.minecraft.world.level.levelgen.structure.StructureSet set, ChunkPos c,
            net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> wanted) {
        var source = level.getChunkSource();
        var state = source.getGeneratorState();
        if (!set.placement().isStructureChunk(state, c.x, c.z)) return null;
        var gen = source.getGenerator();
        List<net.minecraft.world.level.levelgen.structure.StructureSet.StructureSelectionEntry> left = new ArrayList<>(set.structures());
        var random = new net.minecraft.world.level.levelgen.WorldgenRandom(new net.minecraft.world.level.levelgen.LegacyRandomSource(0L));
        random.setLargeFeatureSeed(state.getLevelSeed(), c.x, c.z);
        int total = 0;
        for (var e : left) total += e.weight();
        while (!left.isEmpty()) {
            int roll = random.nextInt(total), k = 0;
            for (var e : left) {
                roll -= e.weight();
                if (roll < 0) break;
                k++;
            }
            var pick = left.get(k);
            var start = pick.structure().value().generate(level.registryAccess(), gen, gen.getBiomeSource(), source.randomState(),
                    level.getStructureManager(), state.getLevelSeed(), c, 0, level, pick.structure().value().biomes()::contains);
            if (start.isValid()) return pick.structure().unwrapKey().equals(wanted.unwrapKey()) ? start : null;
            left.remove(k);
            total -= pick.weight();
        }
        return null;
    }

    /**
     * True if the structure's biomes include the biome at the grid chunk's corner or middle, near the surface (a little
     * above and below). Only a quick filter for searches: world generation itself checks one exact spot.
     */
    static boolean biomeMayFit(ServerLevel level, net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure> structure, ChunkPos c) {
        var source = level.getChunkSource();
        var gen = source.getGenerator();
        var sampler = source.randomState().sampler();
        var biomes = structure.value().biomes();
        for (int[] xz : new int[][] {{c.getMinBlockX(), c.getMinBlockZ()}, {c.getMiddleBlockX(), c.getMiddleBlockZ()}}) {
            int y = gen.getBaseHeight(xz[0], xz[1], Heightmap.Types.WORLD_SURFACE_WG, level, source.randomState());
            for (int dy = -12; dy <= 12; dy += 4) {
                var b = gen.getBiomeSource().getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(xz[0]),
                        net.minecraft.core.QuartPos.fromBlock(y + dy), net.minecraft.core.QuartPos.fromBlock(xz[1]), sampler);
                if (biomes.contains(b)) return true;
            }
        }
        return false;
    }

    /** Moves operators' site searches along: the looking happens on the searches' own threads, the rest here. */
    public static void tickSearches(MinecraftServer server) {
        if (SEARCHES.isEmpty()) return;
        for (var it = SEARCHES.iterator(); it.hasNext();) {
            Search s = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(s.player);
            if (p == null) {
                s.cancelled = true;
                it.remove();
                continue;
            }
            ServerLevel level = p.serverLevel();
            if (s.scanning) continue;
            if (s.hit == null) {
                if (s.next < s.candidates.size()) {
                    s.scan(level);
                    continue;
                }
                it.remove();
                p.sendSystemMessage(Chat.error("No " + s.siteId + " within 1600 blocks (it only generates in its own biomes)."));
                continue;
            }
            if (!s.ticketed) {
                s.ticketed = true;
                s.hitAt = level.getGameTime();
                level.getChunkSource().addRegionTicket(FIND_TICKET, s.hit, 3, s.hit);
            }
            // found: wait (without blocking) until its chunks are loaded, then go there
            boolean ready = true;
            for (int dx = -2; dx <= 2 && ready; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (level.getChunkSource().getChunkNow(s.hit.x + dx, s.hit.z + dz) == null) {
                        ready = false;
                        break;
                    }
                }
            }
            // the ticket lives 30 s: renew it while waiting, or land that takes longer to make is dropped half-made
            // and never loads (seen on mountain sites, 2026-12-18)
            if (!ready) level.getChunkSource().addRegionTicket(FIND_TICKET, s.hit, 3, s.hit);
            if (!ready && level.getGameTime() - s.hitAt < 1200) continue;
            WildCacheBlockEntity be = ready ? cacheIn(level, s.siteId, s.box) : null;
            if (be == null) {
                // why a site the generator should have put here has no cache (old land, a broken cache, land that
                // never finished loading): the play test timed out on this twice with no way to tell which
                KingdomCore.LOGGER.info("Wild find {}: site at chunk {} (box {}) has no cache: land {}, caches of other sites within 48: {}, candidate {} of {}",
                        s.siteId, s.hit, s.box, ready ? "loaded" : "not loaded after 60 s", ready ? cachesNear(level, s.box.getCenter(), 48).size() : -1,
                        s.next, s.candidates.size());
            }
            if (be == null && s.next < s.candidates.size()) {
                // land made before the wild sites existed (or a cache someone broke): keep looking
                s.hit = null;
                s.ticketed = false;
                continue;
            }
            it.remove();
            if (be == null) {
                p.sendSystemMessage(Chat.error("No " + s.siteId + " within 1600 blocks (it only generates in its own biomes)."));
            } else {
                p.sendSystemMessage(goTo(p, s.siteId, be));
            }
        }
    }

    /** The site's cache inside a loaded site's bounds, or null. */
    @Nullable
    static WildCacheBlockEntity cacheIn(ServerLevel level, String siteId, net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        BlockPos center = box.getCenter();
        WildCacheBlockEntity best = null;
        double bd = Double.MAX_VALUE;
        for (WildCacheBlockEntity be : cachesNear(level, center, 48)) {
            if (!be.site().equals(siteId)) continue;
            double d = horizontal(be.getBlockPos(), center);
            if (d < bd) {
                bd = d;
                best = be;
            }
        }
        return best;
    }

    /** Teleports an operator to look at a cache and says where it is. */
    static Component goTo(ServerPlayer p, String siteId, WildCacheBlockEntity be) {
        BlockPos c = be.getBlockPos();
        BlockPos v = viewpoint(p.serverLevel(), c, 12);
        double dx = c.getX() - v.getX(), dz = c.getZ() - v.getZ(), dy = c.getY() - (v.getY() + 1.6);
        float yaw = (float) (Math.toDegrees(Math.atan2(-dx, dz)));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        p.teleportTo(p.serverLevel(), v.getX() + 0.5, v.getY(), v.getZ() + 0.5, yaw, pitch);
        return Chat.info("WILD_SITE " + siteId + " cache " + c.getX() + " " + c.getY() + " " + c.getZ()
                + " view " + v.getX() + " " + v.getY() + " " + v.getZ() + " tier " + EnemySpawns.tierAt(p.server, c));
    }

    /** Builds a site in front of an operator (whatever the biome), for testing and showing off. */
    public static Component adminPlace(ServerPlayer p, String siteId) {
        if (settings().site(siteId) == null) return Chat.error("No wild site " + siteId + ".");
        if (settings().site(siteId).underground()) return CaveFinds.adminPlace(p, settings().site(siteId));
        BlockPos at = p.blockPosition().relative(p.getDirection(), 24);
        var bb = place(p.serverLevel(), siteId, at);
        if (bb == null) return Chat.error("Couldn't build " + siteId + " there.");
        return Chat.info("Built " + siteId + " at " + bb.getCenter().toShortString() + ".");
    }

    /** Sets the nearest cache's site (for caches placed by hand). */
    public static Component adminSet(ServerPlayer p, String siteId) {
        if (settings().site(siteId) == null) return Chat.error("No wild site " + siteId + ".");
        WildCacheBlockEntity be = nearestCache(p);
        if (be == null) return Chat.error("No Wild Cache within 48 blocks.");
        be.setSite(siteId);
        return Chat.info("That cache is now a " + settings().site(siteId).name() + ".");
    }
}
