package com.dominiontrademarketing.kingdomcore.wild;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.data.PlayerRecord;
import com.dominiontrademarketing.kingdomcore.enemy.EnemySpawns;
import com.dominiontrademarketing.kingdomcore.land.Land;
import com.dominiontrademarketing.kingdomcore.level.Levels;
import com.dominiontrademarketing.kingdomcore.travel.FastTravel;
import com.dominiontrademarketing.kingdomcore.util.Chat;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Watchtowers (thread "Make the world feel alive", 2026-12-18; BotW's towers + its "triangle rule"): stone towers on
 * real hilltops around town with a signal fire on the roof you can see from far. Climb one and ring its bell to
 * survey the land: the wild sites within {@link #REVEAL} blocks go on your map, the tower becomes a fast-travel point
 * and you get discovery XP once.
 *
 * <p>The spots are planned once per world from the generator's own ground heights (no chunks made), so they are the
 * same hilltops the terrain pictures (tools/worldgen/relief.py) count, and work in land explored long ago. A tower is
 * built when its chunks are loaded and nobody stands right there, like the old-land wild sites.
 */
public final class Watchtowers {
    private Watchtowers() {}

    public static final String TRAVEL_PREFIX = "tower_";
    /** Search this far from the town for hilltops. */
    static final int RADIUS = 3200;
    /** Height samples every GRID blocks. */
    static final int GRID = 32;
    /** The first, coarse pass of the plan samples every this many blocks. */
    static final int COARSE = 96;
    /** A hilltop is the highest point within WINDOW/2 blocks... */
    static final int WINDOW = 384;
    /** ...and stands this many blocks over the lowest ground in that window. */
    static final int PROMINENCE = 30;
    /** Towers at least this far apart. */
    static final int SPACING = 700;
    /** No tower this close to town (the town thread owns that ring). */
    static final int TOWN_GAP = 400;
    static final int MAX_TOWERS = 30;
    /** Wild sites this close to a tower go on the map when you ring its bell. */
    public static final int REVEAL = 500;
    /** Shaft height from the door floor to the lookout floor. */
    static final int HEIGHT = 20;
    static final int PLAYER_GAP = 40;
    /** Blocks needed above the ground for the whole tower: shaft, lookout, roof, signal fire and smoke room. */
    static final int ROOM_ABOVE = HEIGHT + 12;
    static final long BUDGET_NANOS = 3_000_000L;

    static final String[] NAMES = {
            "Greyhollow Watch", "Ashfall Tower", "Wrenwood Lookout", "Stormcrest Watch", "Brackenmoor Tower", "Highcairn Lookout",
            "Thornfield Watch", "Emberveil Tower", "Mistmere Lookout", "Ravenhold Watch", "Saltmarsh Tower", "Frostfang Lookout",
            "Oakhaven Watch", "Duskridge Tower", "Larkspire Lookout", "Coldwater Watch", "Bramblecrown Tower", "Windmere Lookout",
            "Stonebridge Watch", "Hollowpeak Tower", "Fernhill Lookout", "Ironbark Watch", "Glimmerfall Tower", "Redcliff Lookout",
            "Wolfsbane Watch", "Silverbirch Tower", "Kestrel Lookout", "Cinderfen Watch", "Moonwell Tower", "Eastwold Lookout"};

    public record Tower(int id, String name, int x, int z) {
        public String travelId() {
            return TRAVEL_PREFIX + id;
        }
    }

    /** A survey still finding the sites around a tower (spread over ticks, like the admin site search). */
    private record Reveal(UUID player, Tower tower, Deque<ChunkPos> cells, List<String> found) {}

    private static final List<Reveal> REVEALS = new ArrayList<>();
    private static final Map<UUID, Integer> HINTED = new HashMap<>();
    private static volatile boolean planning;
    private static int tick;

    // ------------------------------------------------------------ plan

    /** The planned towers, or empty while planning (first start of a world: a few seconds, off the main thread). */
    /** True once the towers' spots are worked out (the wild roads wait for it). */
    public static boolean planned(MinecraftServer server) {
        return Saved.get(server).planned;
    }

    /** The plan the boot check made, for the checks that build on it (wild roads). */
    static List<Tower> lastTestPlan = List.of();

    public static List<Tower> towers(MinecraftServer server) {
        Saved s = Saved.get(server);
        if (!s.planned && !planning) startPlan(server);
        return s.towers;
    }

    private static void startPlan(MinecraftServer server) {
        planning = true;
        ServerLevel level = server.overworld();
        BlockPos center = EnemySpawns.center(server);
        List<BlockPos> gates = gates(server);
        Thread t = new Thread(() -> {
            List<Tower> plan;
            try {
                plan = plan(level, center.getX(), center.getZ(), RADIUS, gates);
            } catch (RuntimeException e) {
                KingdomCore.LOGGER.error("Watchtowers: planning failed", e);
                plan = List.of();
            }
            List<Tower> done = plan;
            server.execute(() -> {
                Saved s = Saved.get(server);
                if (!s.planned) {
                    s.towers.clear();
                    s.towers.addAll(done);
                    s.planned = true;
                    s.setDirty();
                    KingdomCore.LOGGER.info("Watchtowers: planned {} towers on hilltops around town", done.size());
                }
                planning = false;
            });
        }, "kingdom_core watchtower plan");
        t.setDaemon(true);
        t.start();
    }

    /** Hilltops around (cx, cz) from the generator's ground heights, highest-standing first, spaced apart. */
    static List<BlockPos> gates(MinecraftServer server) {
        List<BlockPos> out = new ArrayList<>();
        for (GlobalPos g : FastTravel.orderedGates(server).values()) out.add(g.pos());
        return out;
    }

    static List<Tower> plan(ServerLevel level, int cx, int cz, int radius, List<BlockPos> gates) {
        var gen = level.getChunkSource().getGenerator();
        var random = level.getChunkSource().randomState();
        int sea = gen.getSeaLevel();
        // A coarse pass over the whole circle, then a close look around each hilltop it finds. Every height is a full
        // column of the generator's noise, and 40,000 of them (one every 32 blocks) kept a thread busy for minutes
        // (play test 2026-12-18: "Still working out the hilltops" for over 3 minutes).
        int n = 2 * radius / COARSE + 1;
        int[][] h = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int x = cx - radius + j * COARSE, z = cz - radius + i * COARSE;
                h[i][j] = Math.hypot(x - cx, z - cz) > radius + WINDOW / 2.0 ? sea
                        : gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
            }
        }
        int w = WINDOW / COARSE / 2;
        record Top(int x, int z, int prominence, int height) {}
        List<Top> tops = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int x = cx - radius + j * COARSE, z = cz - radius + i * COARSE;
                double d = Math.hypot(x - cx, z - cz);
                if (d < TOWN_GAP || d > radius || h[i][j] < sea + 6) continue;
                int max = Integer.MIN_VALUE, min = Integer.MAX_VALUE;
                for (int a = Math.max(0, i - w); a <= Math.min(n - 1, i + w); a++) {
                    for (int b = Math.max(0, j - w); b <= Math.min(n - 1, j + w); b++) {
                        max = Math.max(max, h[a][b]);
                        min = Math.min(min, Math.max(h[a][b], sea));
                    }
                }
                if (h[i][j] < max || h[i][j] - min < PROMINENCE - 6) continue;
                // the very top is somewhere within a coarse step: look every GRID blocks around
                int bx = x, bz = z, bh = h[i][j];
                for (int ox = -COARSE + GRID; ox < COARSE; ox += GRID) {
                    for (int oz = -COARSE + GRID; oz < COARSE; oz += GRID) {
                        if (ox == 0 && oz == 0) continue;
                        int hh = gen.getBaseHeight(x + ox, z + oz, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
                        if (hh > bh) {
                            bh = hh;
                            bx = x + ox;
                            bz = z + oz;
                        }
                    }
                }
                double bd = Math.hypot(bx - cx, bz - cz);
                if (bd < TOWN_GAP || bd > radius || bh - min < PROMINENCE) continue;
                // the tower, its bell and signal fire must fit under the build limit (boot check 2026-12-18: a tower on
                // a peak at y 300 lost its bell and fire above y 320); 16 spare, the real ground on a peak can stand
                // well above the generator's base height
                if (bh + ROOM_ABOVE + 16 > level.getMaxBuildHeight()) continue;
                tops.add(new Top(bx, bz, bh - min, bh));
            }
        }
        tops.sort((a, b) -> b.prominence() != a.prominence() ? Integer.compare(b.prominence(), a.prominence()) : Integer.compare(b.height(), a.height()));
        List<Tower> out = new ArrayList<>();
        for (Top t : tops) {
            if (out.size() >= MAX_TOWERS) break;
            boolean clear = true;
            for (Tower o : out) {
                if (Math.hypot(o.x() - t.x(), o.z() - t.z()) < SPACING) {
                    clear = false;
                    break;
                }
            }
            if (!clear) continue;
            for (BlockPos g : gates) {
                if (Math.hypot(g.getX() - t.x(), g.getZ() - t.z()) < 200) {
                    clear = false;
                    break;
                }
            }
            if (clear) out.add(new Tower(out.size(), NAMES[out.size() % NAMES.length], t.x(), t.z()));
        }
        return out;
    }

    // ------------------------------------------------------------ build

    static void onTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        tickReveals(server);
        tickAdminBuilds(server);
        if (++tick % 20 != 0) return;
        ServerLevel level = server.overworld();
        Saved s = Saved.get(server);
        List<Tower> all = towers(server);
        long end = System.nanoTime() + BUDGET_NANOS;
        for (Tower t : all) {
            if (s.built.containsKey(t.id())) continue;
            if (System.nanoTime() > end) break;
            Result r = tryBuild(level, t, false);
            if (r == Result.WAIT) continue;
            s.built.put(t.id(), r == Result.BUILT ? s.lastDoor : null);
            if (r == Result.BUILT) s.approached.add(t.id());
            s.setDirty();
        }
        // towers built before they had a way up to the door (person 2026-12-19: "I can't climb it"): give them one
        // once their land is loaded and nobody is standing there
        for (Tower t : all) {
            BlockPos door = s.built.get(t.id());
            if (door == null || s.approached.contains(t.id()) || System.nanoTime() > end) continue;
            ChunkPos c = new ChunkPos(new BlockPos(t.x(), 0, t.z()));
            boolean loaded = true;
            for (int dx = -2; dx <= 2 && loaded; dx++) for (int dz = -2; dz <= 2 && loaded; dz++) loaded = level.getChunkSource().getChunkNow(c.x + dx, c.z + dz) != null;
            if (!loaded) continue;
            boolean near = false;
            for (ServerPlayer p : level.players()) near |= Math.hypot(p.getX() - t.x(), p.getZ() - t.z()) < 20;
            if (near) continue;
            int n = approach(level, t.x(), door.getY(), t.z(), facing(server, t));
            KingdomCore.LOGGER.info("Watchtower {}: steps down from the door, {} blocks", t.name(), n);
            s.approached.add(t.id());
            s.setDirty();
        }
        // a one-time nudge when someone first comes near a tower they haven't surveyed
        if (tick % 100 == 0) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!p.level().dimension().equals(Level.OVERWORLD)) continue;
                Tower near = nearestBuilt(server, p.blockPosition(), 24);
                if (near == null || HINTED.getOrDefault(p.getUUID(), -1) == near.id()) continue;
                HINTED.put(p.getUUID(), near.id());
                PlayerRecord rec = KingdomData.get(server).player(p.getUUID());
                if (rec.travelSpots.contains(near.travelId())) continue;
                p.displayClientMessage(Component.literal(near.name() + ": climb it and ring the bell to survey the land")
                        .withStyle(ChatFormatting.AQUA), true);
            }
        }
    }

    enum Result { BUILT, SKIPPED, WAIT }

    /** Where the last built tower's door is (outside, on the ground), for fast travel. */
    @Nullable
    public static BlockPos door(MinecraftServer server, Tower t) {
        return Saved.get(server).built.get(t.id());
    }

    /** How far the HUD's "Explore" line looks for a tower the player hasn't surveyed, and for a marked site. */
    static final int POINTER_TOWER = 1500, POINTER_SITE = 700;

    /**
     * The HUD's "Explore" line (person 2026-12-18: "I feel directionless... exploring is bad"): the nearest place out
     * in the wild worth walking to, like the next undiscovered map marker in BotW or Elden Ring. A site a tower survey
     * marked and the player hasn't been to yet comes first when it is the nearer one, else the nearest tower they
     * haven't rung the bell on. {@code {text, x, y, z}}, or null when nothing is near or outside the overworld.
     */
    @Nullable
    public static com.google.gson.JsonObject explorePointer(ServerPlayer player, PlayerRecord r) {
        if (!player.level().dimension().equals(Level.OVERWORLD)) return null;
        BlockPos me = player.blockPosition();
        String text = null;
        int bx = 0, by = 0, bz = 0;
        double best = Double.MAX_VALUE;
        // marked but not visited sites (survey reveals); found ones are in sitesMapped near them (WildSites.visited)
        String siteId = null;
        for (String key : r.sitesRevealed) {
            String[] f = key.split("\\|");
            if (f.length != 4) continue;
            try {
                int x = Integer.parseInt(f[1]), y = Integer.parseInt(f[2]), z = Integer.parseInt(f[3]);
                if (WildSites.visited(r, f[0], x, z)) continue;
                double d = Math.hypot(x - me.getX(), z - me.getZ());
                if (d > POINTER_SITE || d >= best) continue;
                best = d;
                siteId = f[0];
                text = "Explore: " + WildSites.siteName(f[0]);
                bx = x; by = y; bz = z;
            } catch (NumberFormatException ignored) {
                // a bad entry: skip it
            }
        }
        Saved saved = Saved.get(player.server);
        for (Tower t : towers(player.server)) {
            if (r.travelSpots.contains(t.travelId())) continue;
            if (saved.built.containsKey(t.id()) && saved.built.get(t.id()) == null) continue; // skipped spot
            double d = Math.hypot(t.x() - me.getX(), t.z() - me.getZ());
            if (d > POINTER_TOWER || d >= best) continue;
            best = d;
            BlockPos door = saved.built.get(t.id());
            text = "Explore: " + t.name() + ", ring its bell";
            bx = t.x(); by = door != null ? door.getY() : me.getY(); bz = t.z();
        }
        if (text == null) return null;
        // close to a marked site: point at its cache, the site's goal, not at the middle of its walls
        if (siteId != null && best < WildSites.SITE_SPAN + 32) {
            WildCacheBlockEntity cache = WildSites.cacheOf(player.serverLevel(), siteId, bx, bz);
            if (cache != null) {
                bx = cache.getBlockPos().getX();
                by = cache.getBlockPos().getY();
                bz = cache.getBlockPos().getZ();
                text = "Explore: " + WildSites.siteName(siteId) + ", find its cache";
            }
        }
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("text", text);
        o.addProperty("x", bx + 0.5);
        o.addProperty("y", by);
        o.addProperty("z", bz + 0.5);
        return o;
    }

    @Nullable
    static Tower nearestBuilt(MinecraftServer server, BlockPos pos, int within) {
        Saved s = Saved.get(server);
        Tower best = null;
        double bd = within;
        for (Tower t : s.towers) {
            if (s.built.get(t.id()) == null) continue;
            double d = Math.hypot(t.x() - pos.getX(), t.z() - pos.getZ());
            if (d <= bd) {
                bd = d;
                best = t;
            }
        }
        return best;
    }

    /** Builds a tower if its land is loaded and free. {@code test} skips the player checks (boot check). */
    /** True if a spot or anything within about {@code r} blocks of it belongs to a kingdom, the town or a protected zone. */
    static boolean nearClaim(MinecraftServer server, ServerLevel level, int x, int z, int r) {
        for (int dx = -r; dx <= r; dx += r / 2) {
            for (int dz = -r; dz <= r; dz += r / 2) {
                if (Land.ownerAt(server, level.dimension(), new BlockPos(x + dx, 64, z + dz)) != null) return true;
            }
        }
        return false;
    }

    static Result tryBuild(ServerLevel level, Tower t, boolean test) {
        ChunkPos c = new ChunkPos(new BlockPos(t.x(), 0, t.z()));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (level.getChunkSource().getChunkNow(c.x + dx, c.z + dz) != null) continue;
                if (!test) return Result.WAIT;
                level.getChunk(c.x + dx, c.z + dz);   // an admin build or reach check loads its own land
            }
        }
        MinecraftServer server = level.getServer();
        BlockPos mid = new BlockPos(t.x(), 64, t.z());
        // not on or within 32 blocks of a kingdom, the town or a protected place (person 2026-12-18: a wild structure
        // stood inside their kingdom)
        if (nearClaim(server, level, t.x(), t.z(), 32)) return Result.SKIPPED;
        if (!test) {
            for (ServerPlayer p : level.players()) {
                if (Math.hypot(p.getX() - t.x(), p.getZ() - t.z()) < PLAYER_GAP) return Result.WAIT;
            }
        }
        // the base: highest ground under the footprint, so no wall is buried in the hill
        int base = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int g = OldLandSites.groundAt(level, t.x() + dx, t.z() + dz);
                base = Math.max(base, g);
                low = Math.min(low, g);
            }
        }
        if (!level.getFluidState(new BlockPos(t.x(), base - 1, t.z())).isEmpty()) return Result.SKIPPED;
        if (base + ROOM_ABOVE > level.getMaxBuildHeight()) return Result.SKIPPED; // planned before the height check: too high to fit
        BoundingBox box = new BoundingBox(t.x() - 5, low, t.z() - 5, t.x() + 5, base + HEIGHT + 8, t.z() + 5);
        if (OldLandSites.playerMade(level, box, low, base + 4)) return Result.SKIPPED;
        Direction face = facing(server, t);
        build(level, t.x(), base, t.z(), face, t.id());
        approach(level, t.x(), base, t.z(), face);
        // fast travel lands just inside the door
        Saved.get(server).lastDoor = new BlockPos(t.x() + face.getStepX() * 2, base, t.z() + face.getStepZ() * 2);
        KingdomCore.LOGGER.info("Watchtower built: {} at {} {} {}", t.name(), t.x(), base, t.z());
        return Result.BUILT;
    }

    /**
     * A way up to the door: a 3-wide stone path straight out from the door, a level landing first, then following the
     * land one block at most per block (stone brick stairs on each step, built up on a cobblestone bank where the
     * hill drops away, cut in where it rises) until it meets the ground. Without it the door hung over the hillside
     * (person 2026-12-19 at Wrenwood Lookout: "I can't climb it"). Returns how many blocks long it is.
     *
     * @param y0 the door's floor level (where a player stands in the doorway)
     */
    /** How far out from a tower's middle, straight out from the door, its road ends (on the steps). */
    public static final int ROAD_END = 10;

    /** Where a tower's road ends: straight out from the door, on its steps. */
    public static int[] roadEnd(MinecraftServer server, Tower t) {
        Direction f = facing(server, t);
        return new int[] {t.x() + f.getStepX() * ROAD_END, t.z() + f.getStepZ() * ROAD_END};
    }

    /** Builds a tower now if it isn't (play test): its door, or null when its hilltop can't take one. */
    @Nullable
    static BlockPos buildNow(ServerLevel level, Tower t) {
        Saved s = Saved.get(level.getServer());
        if (s.built.containsKey(t.id())) return s.built.get(t.id());
        Result r = tryBuild(level, t, true);
        if (r == Result.WAIT) return null;   // not yet: don't mark it as never
        s.built.put(t.id(), r == Result.BUILT ? s.lastDoor : null);
        if (r == Result.BUILT) s.approached.add(t.id());
        s.setDirty();
        return s.built.get(t.id());
    }

    /** Whether the tower is built (false: not yet, or never). */
    static boolean isBuilt(MinecraftServer server, Tower t) {
        return Saved.get(server).built.get(t.id()) != null;
    }

    /** Whether the tower's spot was given up (it will never be built). */
    static boolean isSkipped(MinecraftServer server, Tower t) {
        Saved s = Saved.get(server);
        return s.built.containsKey(t.id()) && s.built.get(t.id()) == null;
    }

    static int approach(ServerLevel level, int cx, int y0, int cz, Direction face) {
        int fx = face.getStepX(), fz = face.getStepZ(), px = -fz, pz = fx;
        int[] stand = new int[48];
        int n = 0;
        int sNow = y0;
        for (int t = 4; t < 4 + stand.length; t++) {
            int x = cx + fx * t, z = cz + fz * t;
            int g = Integer.MIN_VALUE;
            for (int k = -1; k <= 1; k++) g = Math.max(g, OldLandSites.groundAt(level, x + px * k, z + pz * k));
            int next = t <= 5 ? y0 : Math.max(sNow - 1, Math.min(sNow + 1, g));
            if (!level.getFluidState(new BlockPos(x, g - 1, z)).isEmpty()) next = Math.max(next, g);
            stand[n++] = next;
            if (t >= ROAD_END && next == g) break;   // at least out to where the road comes in
            sNow = next;
        }
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        Direction toward = face.getOpposite();
        for (int i = 0; i < n; i++) {
            int t = 4 + i, sY = stand[i];
            // the upper cell of a step gets a stair that climbs toward the higher side
            Direction stair = null;
            if (i + 1 < n && stand[i + 1] == sY - 1) stair = toward;           // lower further out: climb toward the door
            else if (i + 1 < n && stand[i + 1] == sY + 1) stair = null;        // the next cell is the upper one
            if (i > 0 && stand[i - 1] == sY - 1) stair = face;                 // lower toward the door: climb outward
            for (int k = -1; k <= 1; k++) {
                int x = cx + fx * t + px * k, z = cz + fz * t + pz * k;
                int g = OldLandSites.groundAt(level, x, z);
                // a bank under the path where the land falls away
                for (int y = Math.min(g, sY - 1); y < sY - 1; y++) {
                    if (level.getBlockState(m.set(x, y, z)).canBeReplaced() || level.getBlockState(m).isAir()) {
                        level.setBlock(m, Blocks.COBBLESTONE.defaultBlockState(), 2 | 16);
                    }
                }
                BlockState top = stair != null
                        ? Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.StairBlock.FACING, stair)
                        : ((x * 31 + z * 17) & 3) == 0 ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState();
                level.setBlock(m.set(x, sY - 1, z), top, 2 | 16);
                // room to walk: nothing in the way above
                for (int y = sY; y < sY + 4; y++) {
                    if (!level.getBlockState(m.set(x, y, z)).isAir()) level.setBlock(m, Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
        return n;
    }

    /** The door faces town. */
    static Direction facing(MinecraftServer server, Tower t) {
        BlockPos town = EnemySpawns.center(server);
        int dx = town.getX() - t.x(), dz = town.getZ() - t.z();
        return Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    /** Inside the octagon of half-width r (corners cut). */
    private static boolean in(int dx, int dz, int r) {
        return Math.abs(dx) <= r && Math.abs(dz) <= r && Math.abs(dx) + Math.abs(dz) <= r + r / 2 + 1;
    }

    private static boolean edge(int dx, int dz, int r) {
        return in(dx, dz, r) && !in(dx, dz, r - 1);
    }

    /** Rotates an offset given for a door facing south (+z) to the real door side. */
    private static int[] rot(int dx, int dz, Direction face) {
        return switch (face) {
            case SOUTH -> new int[] {dx, dz};
            case NORTH -> new int[] {-dx, -dz};
            case EAST -> new int[] {dz, -dx};
            default -> new int[] {-dz, dx}; // WEST
        };
    }

    /**
     * The tower: an octagonal stone shaft (weathered bricks), a ladder up the inside wall, arrow slits, a timber
     * lookout with a parapet and corner lanterns, a bell in the middle, a slab roof, and a signal fire on a hay bale
     * on top (tall smoke by day, firelight by night) so it can be seen from the next hill.
     */
    static void build(ServerLevel level, int cx, int y0, int cz, Direction face, int seed) {
        RandomSource rnd = RandomSource.create(cx * 341873128712L + cz * 132897987541L + seed);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int top = y0 + HEIGHT;
        int flags = 2 | 16;
        // clear trees and plants around, and the air the tower stands in
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                for (int y = y0; y <= top + 8; y++) {
                    BlockState s = level.getBlockState(p.set(cx + dx, y, cz + dz));
                    boolean plant = s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.canBeReplaced() || s.is(Blocks.SNOW)
                            || s.is(BlockTags.FLOWERS) || s.is(Blocks.VINE) || s.is(Blocks.BAMBOO);
                    boolean inside = in(dx, dz, 4);
                    if (!s.isAir() && (plant || inside && y > y0 - 1)) level.setBlock(p, Blocks.AIR.defaultBlockState(), flags);
                }
            }
        }
        // foundation down to the ground under every column, then a floor
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (!in(dx, dz, 3)) continue;
                for (int y = y0 - 1; y > y0 - 24; y--) {
                    BlockState s = level.getBlockState(p.set(cx + dx, y, cz + dz));
                    if (y < y0 - 1 && !s.isAir() && s.getFluidState().isEmpty() && !s.canBeReplaced() && !s.is(BlockTags.LEAVES)) break;
                    level.setBlock(p, y == y0 - 1 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState(), flags);
                }
            }
        }
        // the shaft
        for (int y = y0; y < top; y++) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (!edge(dx, dz, 3)) continue;
                    float r = rnd.nextFloat();
                    BlockState b = r < 0.18f ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState()
                            : r < 0.30f ? Blocks.CRACKED_STONE_BRICKS.defaultBlockState()
                            : y == y0 || y == top - 1 ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                            : Blocks.STONE_BRICKS.defaultBlockState();
                    level.setBlock(p.set(cx + dx, y, cz + dz), b, flags);
                }
            }
        }
        // the door (2 high) on the town side, a lantern over it; arrow slits on the other sides
        int[] d = rot(0, 3, face);
        level.setBlock(p.set(cx + d[0], y0, cz + d[1]), Blocks.AIR.defaultBlockState(), flags);
        level.setBlock(p.set(cx + d[0], y0 + 1, cz + d[1]), Blocks.AIR.defaultBlockState(), flags);
        int[] l = rot(0, 4, face);
        level.setBlock(p.set(cx + l[0], y0 + 2, cz + l[1]), Blocks.STONE_BRICK_WALL.defaultBlockState(), flags);
        level.setBlock(p.set(cx + l[0], y0 + 1, cz + l[1]), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true), flags);
        for (int y = y0 + 5; y < top - 1; y += 5) {
            for (int[] o : new int[][] {{3, 0}, {-3, 0}}) {
                int[] q = rot(o[0], o[1], face);
                level.setBlock(p.set(cx + q[0], y, cz + q[1]), Blocks.AIR.defaultBlockState(), flags);
            }
        }
        // ladder on the back wall (opposite the door), from the floor up through the lookout floor
        int[] back = rot(0, -2, face);
        Direction ladderFace = face; // a ladder on the back wall faces the door
        BlockState ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, ladderFace);
        for (int y = y0; y <= top; y++) level.setBlock(p.set(cx + back[0], y, cz + back[1]), ladder, flags);
        // lookout floor, one wider than the shaft, with the ladder hole
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (!in(dx, dz, 4) || dx == back[0] && dz == back[1]) continue;
                level.setBlock(p.set(cx + dx, top, cz + dz), edge(dx, dz, 4) ? Blocks.STONE_BRICKS.defaultBlockState()
                        : Blocks.SPRUCE_PLANKS.defaultBlockState(), flags);
            }
        }
        // parapet with gaps, corner posts with lanterns, roof
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (!edge(dx, dz, 4)) continue;
                boolean corner = (Math.abs(dx) == 4 || Math.abs(dz) == 4) && Math.abs(dx) + Math.abs(dz) >= 6;
                if (corner) {
                    for (int y = top + 1; y <= top + 3; y++) level.setBlock(p.set(cx + dx, y, cz + dz), Blocks.SPRUCE_FENCE.defaultBlockState(), flags);
                } else {
                    level.setBlock(p.set(cx + dx, top + 1, cz + dz), Blocks.STONE_BRICK_WALL.defaultBlockState(), flags);
                }
            }
        }
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (!in(dx, dz, 4)) continue;
                boolean corner = (Math.abs(dx) == 4 || Math.abs(dz) == 4) && Math.abs(dx) + Math.abs(dz) >= 6;
                if (corner) level.setBlock(p.set(cx + dx, top + 4, cz + dz), Blocks.SPRUCE_PLANKS.defaultBlockState(), flags);
                else level.setBlock(p.set(cx + dx, top + 4, cz + dz), Blocks.DARK_OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP), flags);
            }
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (in(dx, dz, 2)) level.setBlock(p.set(cx + dx, top + 5, cz + dz), Blocks.DARK_OAK_SLAB.defaultBlockState(), flags);
            }
        }
        // corner lanterns under the roof
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                boolean corner = in(dx, dz, 4) && (Math.abs(dx) == 4 || Math.abs(dz) == 4) && Math.abs(dx) + Math.abs(dz) >= 6;
                int ix = dx - Integer.signum(dx), iz = dz - Integer.signum(dz);
                if (corner && in(ix, iz, 3)) {
                    level.setBlock(p.set(cx + ix, top + 3, cz + iz), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true), flags);
                }
            }
        }
        // the bell, standing in the middle
        level.setBlock(p.set(cx, top + 1, cz), Blocks.BELL.defaultBlockState()
                .setValue(BellBlock.ATTACHMENT, BellAttachType.FLOOR).setValue(BellBlock.FACING, face), 3);
        // signal fire on the roof
        level.setBlock(p.set(cx, top + 5, cz), Blocks.STONE_BRICKS.defaultBlockState(), flags);
        level.setBlock(p.set(cx, top + 6, cz), Blocks.HAY_BLOCK.defaultBlockState(), flags);
        level.setBlock(p.set(cx, top + 7, cz), Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.SIGNAL_FIRE, true)
                .setValue(CampfireBlock.LIT, true), 3);
    }

    // ------------------------------------------------------------ survey

    static void onUseBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player) || !(player.level() instanceof ServerLevel level)) return;
        if (!level.dimension().equals(Level.OVERWORLD) || !level.getBlockState(event.getPos()).is(Blocks.BELL)) return;
        Tower t = nearestBuilt(level.getServer(), event.getPos(), 3);
        if (t == null) return;
        survey(player, t);
    }

    /** Rings in a survey: fast travel + XP the first time, and the wild sites around go on the map. */
    public static void survey(ServerPlayer player, Tower t) {
        MinecraftServer server = player.server;
        KingdomData data = KingdomData.get(server);
        PlayerRecord r = data.player(player.getUUID());
        boolean first = r.travelSpots.add(t.travelId());
        data.setDirty();
        if (first) {
            Levels.onTowerSurveyed(player, t.name());
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.6f, 1.2f);
        }
        REVEALS.removeIf(v -> v.player().equals(player.getUUID()));
        REVEALS.add(new Reveal(player.getUUID(), t, cells(player.serverLevel(), t), new ArrayList<>()));
        player.sendSystemMessage(Component.literal((first ? "Surveyed " : "You look out from ") + t.name() + ". Marking what you can see...")
                .withStyle(ChatFormatting.AQUA));
    }

    /** The wild sites' grid chunks within REVEAL of a tower, nearest first. */
    static Deque<ChunkPos> cells(ServerLevel level, Tower t) {
        Deque<ChunkPos> out = new ArrayDeque<>();
        var spread = OldLandSites.spread(level);
        if (spread == null) return out;
        long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
        int spacing = spread.spacing();
        ChunkPos at = new ChunkPos(new BlockPos(t.x(), 0, t.z()));
        int cells = (REVEAL >> 4) / spacing + 1;
        int gx0 = Math.floorDiv(at.x, spacing), gz0 = Math.floorDiv(at.z, spacing);
        List<ChunkPos> list = new ArrayList<>();
        for (int gx = gx0 - cells; gx <= gx0 + cells; gx++) {
            for (int gz = gz0 - cells; gz <= gz0 + cells; gz++) {
                ChunkPos c = spread.getPotentialStructureChunk(seed, gx * spacing, gz * spacing);
                if (Math.hypot(c.getMiddleBlockX() - t.x(), c.getMiddleBlockZ() - t.z()) <= REVEAL) list.add(c);
            }
        }
        list.sort(java.util.Comparator.comparingDouble(c -> Math.hypot(c.getMiddleBlockX() - t.x(), c.getMiddleBlockZ() - t.z())));
        out.addAll(list);
        return out;
    }

    private static void tickReveals(MinecraftServer server) {
        if (REVEALS.isEmpty()) return;
        long end = System.nanoTime() + BUDGET_NANOS;
        for (var it = REVEALS.iterator(); it.hasNext();) {
            Reveal v = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(v.player());
            if (p == null) {
                it.remove();
                continue;
            }
            while (!v.cells().isEmpty() && System.nanoTime() < end) revealCell(server.overworld(), p, v.cells().poll(), v.found());
            if (!v.cells().isEmpty()) return; // out of time this tick
            it.remove();
            finish(p, v.tower(), v.found());
        }
    }

    /** Works out which site (if any) world generation puts at a grid chunk and marks it for the player. */
    static void revealCell(ServerLevel level, ServerPlayer p, ChunkPos c, List<String> found) {
        var set = OldLandSites.set(level);
        if (set == null) return;
        for (var e : set.structures()) {
            var start = WildSites.startAt(level, set, c, e.structure());
            if (start == null) continue;
            String id = e.structure().unwrapKey().map(k -> k.location().getPath()).orElse("?");
            if (id.startsWith("wild_")) id = id.substring(5);
            BlockPos m = start.getBoundingBox().getCenter();
            String key = id + "|" + m.getX() + "|" + m.getY() + "|" + m.getZ();
            PlayerRecord r = KingdomData.get(level.getServer()).player(p.getUUID());
            if (r.sitesRevealed.add(key)) {
                KingdomData.get(level.getServer()).setDirty();
                found.add(id);
            }
            return;
        }
    }

    private static void finish(ServerPlayer p, Tower t, List<String> found) {
        String what = found.isEmpty() ? "No new places in sight." : found.size() + (found.size() == 1 ? " new place" : " new places")
                + " marked on your map.";
        p.sendSystemMessage(Component.literal(t.name() + ": " + what + " Fast travel here is unlocked. ").withStyle(ChatFormatting.AQUA)
                .append(Chat.button("Open map", "/kingdom travel", "Open the Fast Travel map (Alt+M)", ChatFormatting.GOLD)));
    }

    /** For the boot check: runs a survey's reveal to the end right away. Returns the sites it marked. */
    static List<String> revealNow(ServerPlayer p, Tower t) {
        List<String> found = new ArrayList<>();
        Deque<ChunkPos> cells = cells(p.serverLevel(), t);
        while (!cells.isEmpty()) revealCell(p.serverLevel(), p, cells.poll(), found);
        REVEALS.removeIf(v -> v.player().equals(p.getUUID()));
        return found;
    }

    // ------------------------------------------------------------ admin

    public static Component adminInfo(ServerPlayer p) {
        MinecraftServer server = p.server;
        Saved s = Saved.get(server);
        List<Tower> all = towers(server);
        if (!s.planned) return Chat.info("Watchtowers are still being planned.");
        Tower near = null;
        double bd = Double.MAX_VALUE;
        for (Tower t : all) {
            double d = Math.hypot(t.x() - p.getX(), t.z() - p.getZ());
            if (d < bd) {
                bd = d;
                near = t;
            }
        }
        long built = s.built.values().stream().filter(java.util.Objects::nonNull).count();
        long skipped = s.built.values().stream().filter(java.util.Objects::isNull).count();
        return Chat.info(all.size() + " watchtowers planned, " + built + " built, " + skipped + " skipped (claimed or player-built land)."
                + (near == null ? "" : " Nearest: " + near.name() + " at " + near.x() + " " + near.z() + " (" + Math.round(bd) + " blocks)."));
    }

    /** Builds the planned tower nearest to an operator (planning first if needed) and shows it from down the hill. */
    public static Component adminBuild(ServerPlayer p) {
        // the plan and the land are made in the background and the tower built when both are there: doing it inside
        // the command froze the server for half a minute and timed the player out (play test 2026-12-18)
        towers(p.server);
        ADMIN_BUILDS.put(p.getUUID(), -1);
        return Chat.info("Finding the nearest hilltop and loading its land...");
    }

    /** Operators waiting for /kingdom admin wild towers build: player -> tower id. */
    private static final Map<UUID, Integer> ADMIN_BUILDS = new HashMap<>();

    private static void tickAdminBuilds(MinecraftServer server) {
        if (ADMIN_BUILDS.isEmpty()) return;
        ServerLevel level = server.overworld();
        Saved s = Saved.get(server);
        List<Map.Entry<ServerPlayer, Tower>> ready = new ArrayList<>();
        for (var it = ADMIN_BUILDS.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            boolean say = server.getTickCount() % 100 == 0;
            if (!s.planned) {
                towers(server);
                if (say) p.sendSystemMessage(Chat.info("Still working out the hilltops" + (planning ? "..." : " (not started)")));
                continue;
            }
            if (e.getValue() < 0) {
                Tower near = null;
                double bd = Double.MAX_VALUE;
                for (Tower o : s.towers) {
                    if (s.built.containsKey(o.id()) && s.built.get(o.id()) == null) continue; // a skipped spot
                    double d = Math.hypot(o.x() - p.getX(), o.z() - p.getZ());
                    if (d < bd) {
                        bd = d;
                        near = o;
                    }
                }
                if (near == null) {
                    it.remove();
                    p.sendSystemMessage(Chat.error("No hilltops for watchtowers around town."));
                    continue;
                }
                e.setValue(near.id());
            }
            int id = e.getValue();
            Tower t = s.towers.stream().filter(o -> o.id() == id).findFirst().orElse(null);
            if (t == null) {
                it.remove();
                continue;
            }
            ChunkPos c = new ChunkPos(new BlockPos(t.x(), 0, t.z()));
            level.getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.POST_TELEPORT, c, 4, p.getId());
            int have = 0;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (level.getChunkSource().getChunkNow(c.x + dx, c.z + dz) != null) have++;
                }
            }
            if (have < 49) {
                if (say) p.sendSystemMessage(Chat.info("Loading the land at " + t.name() + " (" + t.x() + " " + t.z() + "): " + have + " of 49 chunks"));
                continue;
            }
            it.remove();
            ready.add(Map.entry(p, t));
        }
        // after the loop: a spot that can't take a tower puts the player back in the list for the next one
        for (var r : ready) r.getKey().sendSystemMessage(finishAdminBuild(r.getKey(), level, s, r.getValue()));
    }

    private static Component finishAdminBuild(ServerPlayer p, ServerLevel level, Saved s, Tower t) {
        MinecraftServer server = p.server;
        if (s.built.get(t.id()) == null) {
            Result r = tryBuild(level, t, true);
            if (r != Result.BUILT) {
                // too high, in water or on someone's build: remember it and take the next nearest
                s.built.put(t.id(), null);
                s.setDirty();
                ADMIN_BUILDS.put(p.getUUID(), -1);
                return Chat.info(t.name() + " can't stand on its hilltop (" + r + "), trying the next one...");
            }
            s.built.put(t.id(), s.lastDoor);
            s.approached.add(t.id());
            s.setDirty();
        }
        BlockPos door = s.built.get(t.id());
        Direction face = facing(server, t);
        int vx = t.x() + face.getStepX() * 26 + face.getClockWise().getStepX() * 10, vz = t.z() + face.getStepZ() * 26 + face.getClockWise().getStepZ() * 10;
        level.getChunk(vx >> 4, vz >> 4);
        int vy = OldLandSites.groundAt(level, vx, vz);
        double dx = t.x() - vx, dz = t.z() - vz, dy = door.getY() + HEIGHT / 2.0 - (vy + 1.6);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        p.teleportTo(level, vx + 0.5, vy, vz + 0.5, yaw, pitch);
        return Chat.info("TOWER " + t.name() + " bell " + t.x() + " " + (door.getY() + HEIGHT + 1) + " " + t.z());
    }

    /** Puts an operator on the lookout of the nearest built tower, beside the bell, looking out over the land. */
    public static Component adminTop(ServerPlayer p) {
        Tower t = nearestBuilt(p.server, p.blockPosition(), 200);
        if (t == null) return Chat.error("No built watchtower within 200 blocks.");
        BlockPos door = Saved.get(p.server).built.get(t.id());
        Direction face = facing(p.server, t);
        int y = door.getY() + HEIGHT + 1;
        double x = t.x() + 0.5 + face.getStepX() * 2, z = t.z() + 0.5 + face.getStepZ() * 2;
        p.teleportTo(p.serverLevel(), x, y, z, face.toYRot(), 8f);
        return Chat.info("TOWER_TOP " + t.name());
    }

    // ------------------------------------------------------------ boot check

    /**
     * Boot check: the plan finds spaced hilltops away from town; the nearest one builds with its bell, ladder and lit
     * signal fire; ringing in a survey unlocks fast travel there, gives XP once and marks the wild sites around on the
     * map. Null when fine.
     */
    @Nullable
    static String selfTest(ServerLevel level, BlockPos center, ServerPlayer hero) {
        List<Tower> plan = plan(level, center.getX(), center.getZ(), 2000, gates(level.getServer()));
        if (plan.size() < 2) return "only " + plan.size() + " hilltops found within 2000 blocks";
        lastTestPlan = plan;
        for (Tower a : plan) {
            if (Math.hypot(a.x() - center.getX(), a.z() - center.getZ()) < TOWN_GAP) return a.name() + " is too close to town";
            for (Tower b : plan) {
                if (a != b && Math.hypot(a.x() - b.x(), a.z() - b.z()) < SPACING) return a.name() + " and " + b.name() + " are too close";
            }
        }
        // the first planned spot that takes a tower: one in water, on a build or too high for the build limit is
        // skipped in the game too
        Saved s = Saved.get(level.getServer());
        Tower pick = null;
        Result r = Result.SKIPPED;
        String skipped = "";
        for (int i = 0; i < Math.min(4, plan.size()) && r != Result.BUILT; i++) {
            pick = plan.get(i);
            ChunkPos c = new ChunkPos(new BlockPos(pick.x(), 0, pick.z()));
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.getChunk(c.x + dx, c.z + dz);
            r = tryBuild(level, pick, true);
            if (r != Result.BUILT) skipped += " " + pick.name() + " at " + pick.x() + " " + pick.z() + " (" + r + ")";
        }
        if (r != Result.BUILT) return "none of the first planned towers built:" + skipped;
        if (!skipped.isEmpty()) KingdomCore.LOGGER.info("Watchtower check: skipped spots before one built:{}", skipped);
        final Tower t = pick;
        BlockPos door = s.lastDoor;
        int bells = 0, ladders = 0, fires = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int y = door.getY(); y <= door.getY() + HEIGHT + 8; y++) {
                    BlockState b = level.getBlockState(p.set(t.x() + dx, y, t.z() + dz));
                    if (b.is(Blocks.BELL)) bells++;
                    if (b.is(Blocks.LADDER)) ladders++;
                    if (b.is(Blocks.CAMPFIRE) && b.getValue(CampfireBlock.LIT) && b.getValue(CampfireBlock.SIGNAL_FIRE)) fires++;
                }
            }
        }
        if (bells != 1 || ladders < HEIGHT || fires != 1) return t.name() + " built wrong: bells=" + bells + " ladders=" + ladders + " fires=" + fires;
        if (!level.getBlockState(door).isAir() || !level.getBlockState(door.above()).isAir() || !level.getBlockState(door.below()).isSolid()) {
            return t.name() + " landing spot inside the door isn't clear floor";
        }
        // survey with the boot check's player: the tower is registered as built so the bell finds it
        List<Tower> saved = new ArrayList<>(s.towers);
        var savedBuilt = new HashMap<>(s.built);
        boolean savedPlanned = s.planned;
        s.towers.clear();
        s.towers.add(t);
        s.built.put(t.id(), door);
        s.planned = true;
        PlayerRecord rec = KingdomData.get(level.getServer()).player(hero.getUUID());
        var savedSpots = new java.util.LinkedHashSet<>(rec.travelSpots);
        var savedRevealed = new java.util.LinkedHashSet<>(rec.sitesRevealed);
        try {
            if (nearestBuilt(level.getServer(), new BlockPos(t.x(), door.getY() + HEIGHT + 1, t.z()), 3) != t) return "the bell doesn't find its tower";
            boolean inReach = Math.hypot(t.x() - hero.getX(), t.z() - hero.getZ()) <= POINTER_TOWER;
            var before = explorePointer(hero, rec);
            if (inReach && rec.sitesRevealed.isEmpty() && (before == null || !before.get("text").getAsString().contains(t.name()))) {
                return "the HUD's Explore line doesn't point at the unsurveyed " + t.name() + " (" + before + ")";
            }
            survey(hero, t);
            List<String> found = revealNow(hero, t);
            var after = explorePointer(hero, rec);
            if (after != null && after.get("text").getAsString().contains("climb " + t.name())) {
                return "the HUD's Explore line still points at " + t.name() + " after its survey";
            }
            if (!rec.travelSpots.contains(t.travelId())) return "survey didn't unlock fast travel";
            if (FastTravel.points(hero).stream().noneMatch(pt -> pt.id().equals(t.travelId()) && pt.unlocked())) return "the tower isn't a fast-travel point";
            var marks = com.dominiontrademarketing.kingdomcore.travel.Landmarks.forPlayer(hero, null);
            boolean towerMark = false;
            int siteMarks = 0;
            for (var e : marks) {
                String id = e.getAsJsonObject().get("id").getAsString();
                if (id.equals(t.travelId())) towerMark = true;
                if (id.startsWith("site_")) siteMarks++;
            }
            if (!towerMark) return "the tower isn't on the map after the survey";
            if (siteMarks < found.size()) return "the survey found " + found.size() + " sites but the map shows " + siteMarks;
            KingdomCore.LOGGER.info("Watchtower check: {} at {} {}, {} sites marked within {} blocks", t.name(), t.x(), t.z(), found.size(), REVEAL);
        } finally {
            s.towers.clear();
            s.towers.addAll(saved);
            s.built.clear();
            s.built.putAll(savedBuilt);
            s.planned = savedPlanned;
            rec.travelSpots.clear();
            rec.travelSpots.addAll(savedSpots);
            rec.sitesRevealed.clear();
            rec.sitesRevealed.addAll(savedRevealed);
        }
        return null;
    }

    // ------------------------------------------------------------ save

    static final class Saved extends SavedData {
        static final String FILE = "kingdom_core_watchtowers";
        final List<Tower> towers = new ArrayList<>();
        /** Tower id -> door spot when built, or null when skipped for good. */
        final Map<Integer, BlockPos> built = new HashMap<>();
        boolean planned;
        @Nullable BlockPos lastDoor;
        /** Towers that have their way up to the door (built with it, or given one later). */
        final java.util.Set<Integer> approached = new java.util.HashSet<>();

        static Saved get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Saved::new, Saved::load, null), FILE);
        }

        static Saved load(CompoundTag tag, HolderLookup.Provider registries) {
            Saved s = new Saved();
            s.planned = tag.getBoolean("planned");
            for (Tag e : tag.getList("towers", Tag.TAG_COMPOUND)) {
                CompoundTag o = (CompoundTag) e;
                Tower t = new Tower(o.getInt("id"), o.getString("name"), o.getInt("x"), o.getInt("z"));
                s.towers.add(t);
                if (o.contains("door")) s.built.put(t.id(), BlockPos.of(o.getLong("door")));
                else if (o.getBoolean("skipped")) s.built.put(t.id(), null);
                if (o.getBoolean("approached")) s.approached.add(t.id());
            }
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("planned", planned);
            ListTag list = new ListTag();
            for (Tower t : towers) {
                CompoundTag o = new CompoundTag();
                o.putInt("id", t.id());
                o.putString("name", t.name());
                o.putInt("x", t.x());
                o.putInt("z", t.z());
                if (built.containsKey(t.id())) {
                    BlockPos d = built.get(t.id());
                    if (d != null) o.putLong("door", d.asLong());
                    else o.putBoolean("skipped", true);
                }
                if (approached.contains(t.id())) o.putBoolean("approached", true);
                list.add(o);
            }
            tag.put("towers", list);
            return tag;
        }
    }
}
