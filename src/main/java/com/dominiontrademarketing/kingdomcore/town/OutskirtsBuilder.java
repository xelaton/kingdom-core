package com.dominiontrademarketing.kingdomcore.town;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.data.Definitions;
import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import com.dominiontrademarketing.kingdomcore.rules.Area;
import com.dominiontrademarketing.kingdomcore.rules.DungeonDefinition;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;

/**
 * The land around the town (town life plan item 5): three roads out of the gates to about 150 blocks past the
 * walls with lantern posts along them, signposts that point to the town and the boss gates, and three working
 * places beside the roads (a farmstead with a windmill, a lumber camp, a quarry yard), each set down on a levelled
 * pad and protected like the town. Everything comes from town.json "outskirts" (made by tools/town/town.py); the
 * places are their own structure templates (town/outskirts_*.nbt). It runs as the last step of every town
 * build, so re-placing the town (autodeploy) lays it all again over the real land. The wild roads past
 * "road_ends" belong to the world thread. Nothing drops while building: trees are removed whole, containers
 * emptied, and blocks set without drops.
 */
public final class OutskirtsBuilder {
    /** Extra tag on the place names (they are put up with the town's names but kept out of the town's count). */
    public static final String TAG = "kingdom_core_outskirts_label";
    private static final ResourceLocation META = ResourceLocation.fromNamespaceAndPath(TownBuilder.NAMESPACE, "structure/town/town.json");
    /** Land ring around a place pad that slopes from the pad to the natural ground. */
    private static final int PAD_RING = 4;
    /** Furthest a road's cut or fill slopes back out to the land on each side (one block up or down per block). */
    private static final int SHOULDER = 24;
    /** The last blocks of a road, where it thins from full width to a single trail. */
    private static final int END_TAPER = 3;
    /**
     * Columns (BlockPos.asLong(x, 0, z)) holding a lamp post, signpost or one of the places' buildings: built, not
     * land, so the town's edge check doesn't take them for a pillar left in the slope.
     */
    static final Set<Long> POSTS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Pad search: offsets tried (in blocks) when the spot from town.json is wet or rough. */
    private static final int[][] NUDGE = {{0, 0}, {8, 0}, {-8, 0}, {0, 8}, {0, -8}, {16, 0}, {-16, 0}, {0, 16}, {0, -16},
            {8, 8}, {-8, 8}, {8, -8}, {-8, -8}, {24, 0}, {-24, 0}, {0, 24}, {0, -24}, {16, 16}, {-16, 16}, {16, -16}, {-16, -16}};

    public record Place(String name, String template, String label, int x, int z, int w, int d, int groundY, int[] labelAt) {}

    public record Plan(int roadWidth, int lampEvery, List<List<int[]>> roads, List<int[]> signposts, List<Place> places) {}

    /** What one build did, for the log and the boot check. */
    public record Built(int roadCells, int bridges, int lamps, int signs, List<String> places) {}

    private OutskirtsBuilder() {}

    /** The outskirts plan from town.json, or null when the town files have none. */
    public static Plan load(MinecraftServer server) {
        Optional<Resource> res = server.getResourceManager().getResource(META);
        if (res.isEmpty()) return null;
        try (Reader reader = res.get().openAsReader()) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            if (!root.has("outskirts")) return null;
            JsonObject o = root.getAsJsonObject("outskirts");
            List<List<int[]>> roads = new ArrayList<>();
            for (JsonElement r : o.getAsJsonArray("roads")) {
                List<int[]> pts = new ArrayList<>();
                for (JsonElement p : r.getAsJsonObject().getAsJsonArray("points")) pts.add(xz(p.getAsJsonArray()));
                roads.add(pts);
            }
            List<int[]> posts = new ArrayList<>();
            for (JsonElement p : o.getAsJsonArray("signposts")) {
                JsonObject s = p.getAsJsonObject();
                posts.add(new int[] {s.get("x").getAsInt(), s.get("z").getAsInt()});
            }
            List<Place> places = new ArrayList<>();
            for (JsonElement p : o.getAsJsonArray("places")) {
                JsonObject s = p.getAsJsonObject();
                JsonArray size = s.getAsJsonArray("size"), at = s.getAsJsonArray("label_at");
                places.add(new Place(s.get("name").getAsString(), s.get("template").getAsString(), s.get("label").getAsString(),
                        s.get("x").getAsInt(), s.get("z").getAsInt(), size.get(0).getAsInt(), size.get(1).getAsInt(),
                        s.get("ground_y").getAsInt(), new int[] {at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt()}));
            }
            return new Plan(o.get("road_width").getAsInt(), o.get("lamp_every").getAsInt(), roads, posts, places);
        } catch (Exception e) {
            KingdomCore.LOGGER.error("Could not read town.json outskirts", e);
            return null;
        }
    }

    private static int[] xz(JsonArray a) {
        return new int[] {a.get(0).getAsInt(), a.get(1).getAsInt()};
    }

    /**
     * The build as separate steps (one road, one place, the signposts), so the town job can run one per tick and
     * the server keeps answering players. {@code done} collects what was built.
     */
    public static List<Runnable> steps(ServerLevel level, TownBuilder.Meta meta, BlockPos origin, Plan plan, List<Built> done) {
        List<Runnable> out = new ArrayList<>();
        if (plan == null) return out;
        Work w = new Work(level, meta, origin, plan);
        out.add(w::clearOldLabels);
        out.add(w::clearOldPlaces);
        for (List<int[]> road : plan.roads()) out.add(() -> w.road(road));
        for (Place p : plan.places()) out.add(() -> w.place(p));
        out.add(w::signposts);
        // tree tops left hanging by the pads and slopes near the walls (the town's own pass ran before these)
        out.add(() -> TownLand.floatingTrees(level, origin.getX() - TownBuilder.BLEND - 8, origin.getZ() - TownBuilder.BLEND - 8,
                origin.getX() + meta.sizeX() + TownBuilder.BLEND + 8, origin.getZ() + meta.sizeZ() + TownBuilder.BLEND + 8,
                TownBuilder.footprint(meta, origin), true, new ArrayList<>()));
        out.add(() -> {
            // the land the town itself sloped is no ravine either
            com.dominiontrademarketing.kingdomcore.world.RavineFill.leaveAlone(level, origin.getX() - TownBuilder.BLEND - 2,
                    origin.getZ() - TownBuilder.BLEND - 2, origin.getX() + meta.sizeX() + TownBuilder.BLEND + 2,
                    origin.getZ() + meta.sizeZ() + TownBuilder.BLEND + 2);
            List<String> blocked = walk(level, origin, w.town, plan);
            if (blocked.isEmpty()) KingdomCore.LOGGER.info("OUTSKIRTS roads walk clear from gate to end");
            else KingdomCore.LOGGER.warn("OUTSKIRTS roads NOT walkable: {}", blocked);
        });
        out.add(() -> {
            done.add(new Built(w.roadCells, w.bridges, w.lamps, w.signs, w.placed));
            KingdomCore.LOGGER.info("OUTSKIRTS built: road cells {} bridges {} lamps {} signs {} places {}",
                    w.roadCells, w.bridges, w.lamps, w.signs, w.placed);
        });
        return out;
    }

    /** Builds everything right now (admin command). */
    public static Built buildNow(ServerLevel level, TownBuilder.Meta meta, BlockPos origin, Plan plan) {
        List<Built> done = new ArrayList<>();
        for (Runnable r : steps(level, meta, origin, plan, done)) r.run();
        return done.isEmpty() ? new Built(0, 0, 0, 0, List.of()) : done.get(0);
    }

    /** /kingdom admin town outskirts: lays the roads, places and signposts around the placed town again. */
    public static net.minecraft.network.chat.Component rebuild(MinecraftServer server) {
        TownBuilder.Meta meta = TownBuilder.loadMeta(server);
        BlockPos origin = KingdomData.get(server).townOrigin();
        Plan plan = load(server);
        if (meta == null || plan == null) return com.dominiontrademarketing.kingdomcore.util.Chat.error("Town files are missing from the mod.");
        if (origin == null) return com.dominiontrademarketing.kingdomcore.util.Chat.error("The town isn't placed yet.");
        if (TownBuilder.building()) return com.dominiontrademarketing.kingdomcore.util.Chat.error("The town is being built right now.");
        Built b = buildNow(server.overworld(), meta, origin, plan);
        return com.dominiontrademarketing.kingdomcore.util.Chat.info("Outskirts laid: " + b.roadCells() + " road blocks, "
                + b.lamps() + " lamps, " + b.signs() + " signs, places " + b.places() + ".");
    }

    private static final class Work {
        final ServerLevel level;
        final TownBuilder.Meta meta;
        final BlockPos origin;
        final Plan plan;
        final BoundingBox town;
        /** Road columns already laid (BlockPos.asLong(x, 0, z)), so a bend never repaves its own core with edging. */
        final Set<Long> core = new HashSet<>();
        /** Where each place stood in the build before this one (place name -> x, z of its corner). */
        final Map<String, int[]> stood = new java.util.HashMap<>();
        int roadCells, bridges, lamps, signs;
        final List<String> placed = new ArrayList<>();

        Work(ServerLevel level, TownBuilder.Meta meta, BlockPos origin, Plan plan) {
            this.level = level;
            this.meta = meta;
            this.origin = origin;
            this.plan = plan;
            this.town = TownBuilder.footprint(meta, origin);
            POSTS.clear();
        }

        boolean inTown(int x, int z) {
            return x >= town.minX() && x <= town.maxX() && z >= town.minZ() && z <= town.maxZ();
        }

        /** The place names from an earlier build (their chunks are loaded now; unloaded ones go when they load). */
        void clearOldLabels() {
            AABB box = new AABB(origin.getX() - 400, level.getMinBuildHeight(), origin.getZ() - 400,
                    origin.getX() + meta.sizeX() + 400, level.getMaxBuildHeight(), origin.getZ() + meta.sizeZ() + 400);
            new ArrayList<>(level.getEntities((Entity) null, box, e -> e.getTags().contains(TAG))).forEach(Entity::discard);
        }

        /**
         * Loads the land of a box. Heights read from land that isn't loaded come back as the bottom of the world:
         * play test 2026-12-18, the far end of the south road was laid from such heights and dived into a pit.
         */
        void load(int minX, int minZ, int maxX, int maxZ) {
            loadLand(level, minX, minZ, maxX, maxZ);
        }

        /**
         * Takes down the places of an earlier build (their protected zones say where), back to bare land. A place can
         * move when the land or the road beside it changed; the old one must not stay behind, least of all on a road.
         */
        void clearOldPlaces() {
            if (!level.dimension().equals(Level.OVERWORLD)) return;
            KingdomData data = KingdomData.get(level.getServer());
            for (Place p : plan.places()) {
                Area old = data.zones().remove("the " + p.label());
                if (old == null) continue;
                data.setDirty();
                stood.put(p.name(), new int[] {old.minX() + 2, old.minZ() + 2});
                load(old.minX() - 8, old.minZ() - 8, old.maxX() + 8, old.maxZ() + 8);
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                for (int x = old.minX(); x <= old.maxX(); x++) {
                    for (int z = old.minZ(); z <= old.maxZ(); z++) {
                        if (inTown(x, z)) continue;
                        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                        for (int y = top; y > top - 48 && y > level.getMinBuildHeight(); y--) {
                            BlockState st = level.getBlockState(m.set(x, y, z));
                            if (st.isAir()) continue;
                            if (!st.getFluidState().isEmpty()) break;
                            if (st.is(Blocks.FARMLAND) || st.is(Blocks.DIRT_PATH)) {
                                TownBuilder.setQuiet(level, m, Blocks.GRASS_BLOCK.defaultBlockState());
                                break;
                            }
                            if (st.is(net.minecraft.tags.BlockTags.DIRT) || st.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)
                                    || st.is(net.minecraft.tags.BlockTags.SAND) || st.is(Blocks.GRAVEL) || st.is(Blocks.CLAY)) {
                                if (st.is(Blocks.DIRT)) TownBuilder.setQuiet(level, m, Blocks.GRASS_BLOCK.defaultBlockState());
                                break;
                            }
                            if (TownBuilder.isTree(st)) TownBuilder.removeTree(level, m.immutable());
                            else TownBuilder.remove(level, m.immutable());
                        }
                    }
                }
                // no stump of a wall left standing in the cleared ground
                for (int pass = 0; pass < 2; pass++) {
                    for (int x = old.minX() - 2; x <= old.maxX() + 2; x++) {
                        for (int z = old.minZ() - 2; z <= old.maxZ() + 2; z++) {
                            if (inTown(x, z)) continue;
                            int top = TownBuilder.naturalTop(level, x, z);
                            int fit = TownBuilder.bumpFit(level, x, z, top);
                            if (fit != top) reshape(x, z, top, fit);
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- roads

        /** Lays one road: a smooth 3-wide dirt path over the real land, edged by the land's own look, lamps along it. */
        void road(List<int[]> points) {
            List<int[]> cells = cells(origin, town, points);      // x, z, sideways x, sideways z
            if (cells.isEmpty()) return;
            int n = cells.size();
            int loX = Integer.MAX_VALUE, loZ = Integer.MAX_VALUE, hiX = Integer.MIN_VALUE, hiZ = Integer.MIN_VALUE;
            for (int[] c : cells) {
                loX = Math.min(loX, c[0]);
                hiX = Math.max(hiX, c[0]);
                loZ = Math.min(loZ, c[1]);
                hiZ = Math.max(hiZ, c[1]);
            }
            load(loX - SHOULDER - 24, loZ - SHOULDER - 24, hiX + SHOULDER + 24, hiZ + SHOULDER + 24);
            int[] natural = new int[n];
            boolean[] wet = new boolean[n];
            for (int i = 0; i < n; i++) {
                natural[i] = TownBuilder.naturalTop(level, cells.get(i)[0], cells.get(i)[1]);
                // water anywhere across the paved width: the centre alone let marsh pools through as a patchwork
                // causeway of planks, gravel and cobbles laid on the water (person's screenshot 2026-12-19)
                int[] c = cells.get(i);
                for (int k = -plan.roadWidth() / 2; k <= plan.roadWidth() / 2 && !wet[i]; k++) {
                    wet[i] = RoadKit.waterTop(level, c[0] + c[2] * k, c[1] + c[3] * k) != Integer.MIN_VALUE;
                }
            }
            // smooth the height along the road (moving average), then no more than 1 up or down per block
            int[] h = new int[n];
            for (int i = 0; i < n; i++) {
                int sum = 0, c = 0;
                for (int k = Math.max(0, i - 4); k <= Math.min(n - 1, i + 4); k++) {
                    sum += natural[k];
                    c++;
                }
                h[i] = Math.max(Math.round(sum / (float) c), level.getSeaLevel() - 1);
                if (wet[i]) h[i] = natural[i];
            }
            // both ends sit on the land as it is: the gate's apron at one, open country at the other (play test
            // 2026-12-18: the averaged height left the far end of the south road in a pit with a wall across it).
            // The gate wins where a mountain leaves no room for both: the road then ends in a cut that the slopes
            // below open up, rather than starting on a bank above the town.
            h[n - 1] = natural[n - 1];
            for (int i = n - 2; i >= 0; i--) h[i] = Math.max(h[i + 1] - 1, Math.min(h[i + 1] + 1, h[i]));
            h[0] = natural[0];
            for (int i = 1; i < n; i++) h[i] = Math.max(h[i - 1] - 1, Math.min(h[i - 1] + 1, h[i]));
            int half = plan.roadWidth() / 2;
            List<int[]> lampsHere = new ArrayList<>();
            java.util.Map<Long, Integer> roadH = new java.util.HashMap<>();   // this road's dry core columns -> height
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (int i = 0; i < n; i++) {
                int[] c = cells.get(i);
                int px = c[2], pz = c[3];   // sideways from the road's heading
                int wide = halfAt(i, n, half);
                for (int k = -wide - 1; k <= wide + 1 && !wet[i]; k++) {   // water: a bridge, after the dry road
                    int x = c[0] + px * k, z = c[1] + pz * k;
                    if (inTown(x, z)) continue;
                    boolean edge = Math.abs(k) > wide;
                    // (where the road thins out at its end, both sides are edged: the trail fades into the land)
                    if (edge && (core.contains(BlockPos.asLong(x, 0, z)) || (wide == half && (hash(x, z) & 1) == 0))) continue;
                    lay(x, z, h[i], edge, wet[i]);
                    if (!edge) core.add(BlockPos.asLong(x, 0, z));
                    if (!edge && !wet[i]) roadH.put(BlockPos.asLong(x, 0, z), h[i]);
                }
                if (i > 0 && i % plan.lampEvery() == 0 && !wet[i]) {
                    int side = (i / plan.lampEvery()) % 2 == 0 ? 1 : -1;
                    lampsHere.add(new int[] {c[0] + px * side * (half + 2), c[1] + pz * side * (half + 2), -px * side, -pz * side});
                }
                minX = Math.min(minX, c[0]);
                maxX = Math.max(maxX, c[0]);
                minZ = Math.min(minZ, c[1]);
                maxZ = Math.max(maxZ, c[1]);
            }
            // cuts and fills slope back out to the land, so a road never runs in a walled trench or on a wall
            // (boot check 2026-12-18: notches, pits and lone pillars along the west road where it climbs the hill).
            // Spreads out from the road's core one ring at a time, so every column on the slope gets shaped.
            java.util.ArrayDeque<long[]> queue = new java.util.ArrayDeque<>();   // x, z, road height, distance
            Set<Long> seen = new HashSet<>(roadH.keySet());
            for (Map.Entry<Long, Integer> e : roadH.entrySet()) {
                BlockPos c = BlockPos.of(e.getKey());
                queue.add(new long[] {c.getX(), c.getZ(), e.getValue(), 0});
            }
            List<long[]> shaped = new ArrayList<>();
            while (!queue.isEmpty()) {
                long[] q = queue.poll();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int x = (int) q[0] + dx, z = (int) q[1] + dz;
                        int d = (int) q[3] + 1;
                        if (d > SHOULDER || !seen.add(BlockPos.asLong(x, 0, z))) continue;
                        if (inTown(x, z) || core.contains(BlockPos.asLong(x, 0, z))) continue;
                        if (shoulder(x, z, (int) q[2], d) || d <= 2) queue.add(new long[] {x, z, q[2], d});
                        shaped.add(new long[] {x, z});
                    }
                }
            }
            // then no lone pillar or pit left on the slope
            for (int pass = 0; pass < 2; pass++) {
                for (long[] c : shaped) {
                    int x = (int) c[0], z = (int) c[1];
                    int top = TownBuilder.naturalTop(level, x, z);
                    int fit = TownBuilder.bumpFit(level, x, z, top);
                    if (fit != top) reshape(x, z, top, fit);
                }
            }
            for (int[] l : lampsHere) lamp(l[0], l[1], l[2], l[3]);
            // timber bridges over the water, the same as the wild roads' (RoadKit.bridge)
            for (int[] run : RoadKit.crossings(level, cells, 0, n, half)) {
                if (RoadKit.bridge(level, cells, run[0], run[1], half, (x, z) -> !inTown(x, z)) != Integer.MIN_VALUE) {
                    bridges += run[1] - run[0] + 1;
                    roadCells += run[1] - run[0] + 1;
                }
            }
            // tree tops whose trunks the road cut away
            TownLand.floatingTrees(level, minX - SHOULDER - 8, minZ - SHOULDER - 8, maxX + SHOULDER + 8, maxZ + SHOULDER + 8,
                    town, true, new ArrayList<>());
            // a cut through a hill is not a ravine: the old-land ravine filler must not put the hill back
            com.dominiontrademarketing.kingdomcore.world.RavineFill.leaveAlone(level, minX - SHOULDER - 2, minZ - SHOULDER - 2,
                    maxX + SHOULDER + 2, maxZ + SHOULDER + 2);
        }

        /**
         * One slope column {@code d} blocks out from a road's core at road height {@code y}: cut down to at most
         * {@code y + d - 1} or filled up to at least {@code y - d + 1}. True if the land had to change (keep going outward).
         */
        boolean shoulder(int x, int z, int y, int d) {
            int nat = TownBuilder.naturalTop(level, x, z);
            if (!level.getBlockState(new BlockPos(x, nat, z)).getFluidState().isEmpty()) return false;
            // the verge right beside the road is level with it (no trench walls, no causeway), then 1 per block
            int slack = d - 1;
            if (nat > y + slack) {
                reshape(x, z, nat, y + slack);
                return true;
            }
            if (nat < y - slack) {
                reshape(x, z, nat, y - slack);
                return true;
            }
            return false;
        }

        /** Cuts or fills one column of land from {@code nat} to {@code target}, grass on top, nothing left above. */
        void reshape(int x, int z, int nat, int target) {
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, target, z);
            if (!level.getBlockState(m.setY(nat)).getFluidState().isEmpty()) return;
            for (int yy = nat; yy < target; yy++) TownBuilder.setQuiet(level, m.setY(yy), Blocks.DIRT.defaultBlockState());
            TownBuilder.setQuiet(level, m.setY(target), Blocks.GRASS_BLOCK.defaultBlockState());
            clearAbove(x, target, z, Math.max(nat - target, 0) + 12);
        }

        /** One road column at height {@code y}: fill or cut the land to it, pave it, and clear the air above. */
        void lay(int x, int z, int y, boolean edge, boolean bridge) {
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
            int nat = TownBuilder.naturalTop(level, x, z);
            boolean water = !level.getBlockState(m.setY(nat)).getFluidState().isEmpty();
            if (bridge || water) {
                if (edge) return;
                TownBuilder.setQuiet(level, m.setY(Math.max(y, nat)), Blocks.SPRUCE_PLANKS.defaultBlockState());
                clearAbove(x, Math.max(y, nat), z, 4);
                bridges++;
                roadCells++;
                return;
            }
            for (int yy = nat + 1; yy < y; yy++) TownBuilder.setQuiet(level, m.setY(yy), Blocks.DIRT.defaultBlockState());
            if (nat < y) TownBuilder.setQuiet(level, m.setY(y - 1), Blocks.DIRT.defaultBlockState());
            TownBuilder.setQuiet(level, m.setY(y), edge ? edging(x, z) : Blocks.DIRT_PATH.defaultBlockState());
            clearAbove(x, y, z, Math.max(4, nat - y + 4));
            if (!edge) roadCells++;
        }

        /** Road edging in the land's own look: cobbles in forests, gravel and coarse dirt elsewhere. */
        BlockState edging(int x, int z) {
            int r = (hash(x, z) >>> 1) % 4;
            if (level.getBiome(new BlockPos(x, 64, z)).is(BiomeTags.IS_FOREST)) {
                return r < 2 ? Blocks.COBBLESTONE.defaultBlockState() : r == 2 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                        : Blocks.COARSE_DIRT.defaultBlockState();
            }
            return r < 2 ? Blocks.COARSE_DIRT.defaultBlockState() : r == 2 ? Blocks.GRAVEL.defaultBlockState()
                    : Blocks.PACKED_MUD.defaultBlockState();
        }

        /** Removes everything (whole trees too) from just above {@code y} up {@code up} blocks. */
        void clearAbove(int x, int y, int z, int up) {
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
            for (int yy = y + 1; yy <= y + up; yy++) {
                BlockState s = level.getBlockState(m.setY(yy));
                if (s.isAir()) continue;
                if (TownBuilder.isTree(s)) TownBuilder.removeTree(level, m.immutable());
                else TownBuilder.remove(level, m.immutable());
            }
        }

        /** A lantern post like the town's: three fence posts, an arm over the road and a hanging lantern. */
        void lamp(int x, int z, int ax, int az) {
            int y = TownBuilder.naturalTop(level, x, z);
            BlockPos base = new BlockPos(x, y, z);
            if (!level.getBlockState(base).getFluidState().isEmpty() || inTown(x, z) || core.contains(BlockPos.asLong(x, 0, z))) return;
            clearAbove(x, y, z, 5);
            clearAbove(x + ax, y, z + az, 5);
            for (int i = 1; i <= 4; i++) TownBuilder.setQuiet(level, base.above(i), Blocks.DARK_OAK_FENCE.defaultBlockState());
            BlockPos arm = base.above(4).offset(ax, 0, az);
            POSTS.add(BlockPos.asLong(x, 0, z));
            POSTS.add(BlockPos.asLong(x + ax, 0, z + az));
            TownBuilder.setQuiet(level, arm, Blocks.DARK_OAK_FENCE.defaultBlockState());
            TownBuilder.setQuiet(level, arm.below(), Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true));
            // fence connections (placed without shape updates)
            for (int i = 1; i <= 4; i++) {
                BlockPos p = base.above(i);
                level.setBlock(p, level.getBlockState(p).updateShape(Direction.UP, level.getBlockState(p.above()), level, p, p.above()),
                        TownBuilder.FLAGS);
            }
            fixFence(base.above(4));
            fixFence(arm);
            lamps++;
        }

        void fixFence(BlockPos p) {
            BlockState s = level.getBlockState(p);
            for (Direction d : Direction.Plane.HORIZONTAL) s = s.updateShape(d, level.getBlockState(p.relative(d)), level, p, p.relative(d));
            level.setBlock(p, s, TownBuilder.FLAGS);
        }

        // ---------------------------------------------------------------- places

        /** Sets one place down on a levelled pad beside its road, protects it and puts its name over it. */
        void place(Place p) {
            Optional<StructureTemplate> tpl = level.getStructureManager().get(ResourceLocation.fromNamespaceAndPath(TownBuilder.NAMESPACE, p.template()));
            if (tpl.isEmpty()) {
                KingdomCore.LOGGER.error("Outskirts template {} is missing", p.template());
                return;
            }
            // the town.json spot, or the nearest nudge that is dry and fairly flat
            int bestScore = Integer.MAX_VALUE, bx = 0, bz = 0, ground = 0;
            load(origin.getX() + p.x() - 48, origin.getZ() + p.z() - 48, origin.getX() + p.x() + p.w() + 48, origin.getZ() + p.z() + p.d() + 48);
            // where it stood before, if that is still clear of the roads: a place doesn't wander from build to build
            int[] was = stood.get(p.name());
            List<int[]> tries = new ArrayList<>();
            if (was != null) tries.add(new int[] {was[0] - origin.getX() - p.x(), was[1] - origin.getZ() - p.z(), 1});
            for (int[] nudge : NUDGE) tries.add(nudge);
            for (int[] nudge : tries) {
                int x0 = origin.getX() + p.x() + nudge[0], z0 = origin.getZ() + p.z() + nudge[1];
                if (overlapsTown(x0, z0, p)) continue;
                // never on a road: play test 2026-12-18, a re-placed town set the farmstead down across the south road
                if (onRoad(x0 - 2, z0 - 2, x0 + p.w() + 1, z0 + p.d() + 1)) continue;
                List<Integer> hs = new ArrayList<>();
                int wet = 0, roadHits = 0;
                for (int x = x0; x < x0 + p.w(); x += 3) {
                    for (int z = z0; z < z0 + p.d(); z += 3) {
                        int t = TownBuilder.naturalTop(level, x, z);
                        if (!level.getBlockState(new BlockPos(x, t, z)).getFluidState().isEmpty()) wet++;
                        if (core.contains(BlockPos.asLong(x, 0, z))) roadHits++;
                        hs.add(t);
                    }
                }
                hs.sort(Integer::compare);
                int spread = hs.get(hs.size() * 9 / 10) - hs.get(hs.size() / 10);
                int score = wet * 20 + roadHits * 30 + spread * 4 + Math.abs(nudge[0]) + Math.abs(nudge[1]);
                if (score < bestScore) {
                    bestScore = score;
                    bx = x0;
                    bz = z0;
                    ground = Math.max(hs.get(hs.size() / 2), level.getSeaLevel());
                }
                if (nudge.length > 2 && wet == 0) break;   // its old spot, already levelled
                if (wet == 0 && roadHits == 0 && spread <= 4) break;
            }
            if (bestScore == Integer.MAX_VALUE) {
                KingdomCore.LOGGER.warn("Outskirts place {} has no spot clear of the town and the roads", p.name());
                return;
            }
            pad(bx, bz, p.w(), p.d(), ground);
            // built, not land: the windmill tower is no pillar left in the slope
            for (int x = bx; x < bx + p.w(); x++) for (int z = bz; z < bz + p.d(); z++) POSTS.add(BlockPos.asLong(x, 0, z));
            BlockPos at = new BlockPos(bx, ground - p.groundY(), bz);
            StructurePlaceSettings settings = new StructurePlaceSettings().setIgnoreEntities(true).setKnownShape(true);
            tpl.get().placeInWorld(level, at, at, settings, RandomSource.create(1216), TownBuilder.FLAGS);
            // protected like the town: nobody can break the farmhouse or the windmill
            if (level.dimension().equals(Level.OVERWORLD)) {
                KingdomData data = KingdomData.get(level.getServer());
                data.zones().put("the " + p.label(), new Area(Area.OVERWORLD, bx - 2, bz - 2, bx + p.w() + 1, bz + p.d() + 1));
                data.setDirty();
            }
            BlockPos labelAt = at.offset(p.labelAt()[0], p.labelAt()[1], p.labelAt()[2]);
            level.getChunk(labelAt);
            Entity e = EntityType.loadEntityRecursive(TownLabels.display(level, p.label(), labelAt), level, v -> v);
            if (e != null) {
                int gen = KingdomData.get(level.getServer()).labelGen();
                e.addTag(TownLabels.TAG);
                e.addTag(TownLabels.TAG + "_" + gen);
                e.addTag(TAG);
                level.addFreshEntity(e);
            }
            placed.add(p.name() + "@" + (bx - origin.getX()) + "," + (bz - origin.getZ()) + " y" + ground);
        }

        /** True if any paved road column lies in the box. */
        boolean onRoad(int minX, int minZ, int maxX, int maxZ) {
            for (long c : core) {
                int x = BlockPos.getX(c), z = BlockPos.getZ(c);
                if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) return true;
            }
            return false;
        }

        boolean overlapsTown(int x0, int z0, Place p) {
            // well clear of the walls: a pad's slope must not reach the strip that meets the town's ground
            int keep = PAD_RING + 12;
            return x0 + p.w() + keep >= town.minX() && x0 - keep <= town.maxX()
                    && z0 + p.d() + keep >= town.minZ() && z0 - keep <= town.maxZ();
        }

        /** Levels the pad to {@code ground} (cleared above), sloping the ring around it back to the natural land. */
        void pad(int x0, int z0, int w, int d, int ground) {
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int x = x0 - PAD_RING; x < x0 + w + PAD_RING; x++) {
                for (int z = z0 - PAD_RING; z < z0 + d + PAD_RING; z++) {
                    if (inTown(x, z) || core.contains(BlockPos.asLong(x, 0, z))) continue;
                    int out = Math.max(Math.max(x0 - x, x - (x0 + w - 1)), Math.max(z0 - z, z - (z0 + d - 1)));
                    int nat = TownBuilder.naturalTop(level, x, z);
                    boolean water = !level.getBlockState(m.set(x, nat, z)).getFluidState().isEmpty();
                    int target = out <= 0 ? ground : Math.round(ground + (nat - ground) * out / (float) (PAD_RING + 1));
                    if (out > 0 && water) continue;
                    for (int y = Math.min(nat, target) - (out <= 0 ? 4 : 0); y < target; y++) {
                        if (y > nat || !level.getBlockState(m.set(x, y, z)).getFluidState().isEmpty() || out <= 0) {
                            TownBuilder.setQuiet(level, m.set(x, y, z), Blocks.DIRT.defaultBlockState());
                        }
                    }
                    TownBuilder.setQuiet(level, m.set(x, target, z), Blocks.GRASS_BLOCK.defaultBlockState());
                    clearAbove(x, target, z, out <= 0 ? 32 : Math.max(6, nat - target + 6));
                }
            }
            com.dominiontrademarketing.kingdomcore.world.RavineFill.leaveAlone(level, x0 - PAD_RING - 2, z0 - PAD_RING - 2,
                    x0 + w + PAD_RING + 2, z0 + d + PAD_RING + 2);
            // no lone pillar or pit left where the ring meets steep land
            for (int pass = 0; pass < 2; pass++) {
                for (int x = x0 - PAD_RING - 2; x < x0 + w + PAD_RING + 2; x++) {
                    for (int z = z0 - PAD_RING - 2; z < z0 + d + PAD_RING + 2; z++) {
                        int out = Math.max(Math.max(x0 - x, x - (x0 + w - 1)), Math.max(z0 - z, z - (z0 + d - 1)));
                        if (out <= 0 || inTown(x, z) || core.contains(BlockPos.asLong(x, 0, z))) continue;
                        int top = TownBuilder.naturalTop(level, x, z);
                        int fit = TownBuilder.bumpFit(level, x, z, top);
                        if (fit != top) reshape(x, z, top, fit);
                    }
                }
            }
        }

        // ---------------------------------------------------------------- signposts

        /** Each signpost: a post with a lantern on top and a sign on each side naming what lies that way. */
        void signposts() {
            List<Object[]> dest = new ArrayList<>();   // name, x, z
            dest.add(new Object[] {"Town", origin.getX() + meta.sizeX() / 2, origin.getZ() + meta.sizeZ() / 2});
            for (Map.Entry<String, GlobalPos> g : KingdomData.get(level.getServer()).gates().entrySet()) {
                if (!g.getValue().dimension().equals(Level.OVERWORLD)) continue;
                dest.add(new Object[] {gateName(g.getKey()), g.getValue().pos().getX(), g.getValue().pos().getZ()});
            }
            for (int[] sp : plan.signposts()) {
                int x = origin.getX() + sp[0], z = origin.getZ() + sp[1];
                load(x - 2, z - 2, x + 2, z + 2);
                if (inTown(x, z) || core.contains(BlockPos.asLong(x, 0, z))) continue;
                int y = TownBuilder.naturalTop(level, x, z);
                BlockPos base = new BlockPos(x, y, z);
                if (!level.getBlockState(base).getFluidState().isEmpty()) continue;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) clearAbove(x + dx, y, z + dz, 5);
                for (int i = 1; i <= 3; i++) TownBuilder.setQuiet(level, base.above(i), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
                TownBuilder.setQuiet(level, base.above(4), Blocks.LANTERN.defaultBlockState());
                POSTS.add(BlockPos.asLong(x, 0, z));
                // the sign you read while facing a direction lists what lies that way
                for (Direction face : Direction.Plane.HORIZONTAL) {
                    Direction toward = face.getOpposite();
                    List<Object[]> these = new ArrayList<>();
                    for (Object[] d : dest) {
                        int ddx = (int) d[1] - x, ddz = (int) d[2] - z;
                        if (ddx * ddx + ddz * ddz < 24 * 24) continue;
                        if (dirOf(ddx, ddz) == toward) these.add(new Object[] {d[0], (int) Math.round(Math.hypot(ddx, ddz))});
                    }
                    if (these.isEmpty()) continue;
                    these.sort(Comparator.comparingInt(o -> (int) o[1]));
                    List<String> lines = new ArrayList<>();
                    lines.add(compass(toward));
                    for (Object[] t : these.subList(0, Math.min(3, these.size()))) lines.add(line((String) t[0], (int) t[1]));
                    BlockPos at = base.above(2).relative(face);
                    TownLabels.putSign(level, at, new TownBuilder.Sign(at, "minecraft:spruce_wall_sign", face.getSerializedName(), lines));
                    signs++;
                }
            }
        }
    }

    /**
     * A road's centre line, block by block, outside the town: x, z, and the sideways step across it (straight
     * along one axis; a slanted cross-section left core columns unpaved where the heading's slant changed sign).
     */
    static List<int[]> cells(BlockPos origin, BoundingBox town, List<int[]> points) {
        List<int[]> cells = new ArrayList<>();
        for (int i = 0; i + 1 < points.size(); i++) {
            double ax = origin.getX() + points.get(i)[0], az = origin.getZ() + points.get(i)[1];
            double bx = origin.getX() + points.get(i + 1)[0], bz = origin.getZ() + points.get(i + 1)[1];
            double len = Math.max(1, Math.hypot(bx - ax, bz - az));
            boolean alongZ = Math.abs(bz - az) >= Math.abs(bx - ax);
            for (double t = 0; t < len; t += 0.5) {
                int x = (int) Math.floor(ax + (bx - ax) * t / len), z = (int) Math.floor(az + (bz - az) * t / len);
                // one cell for each block along the road: two in the same row would pave it at two heights
                if (!cells.isEmpty() && (alongZ ? cells.get(cells.size() - 1)[1] == z : cells.get(cells.size() - 1)[0] == x)) continue;
                if (x >= town.minX() && x <= town.maxX() && z >= town.minZ() && z <= town.maxZ()) continue;
                cells.add(new int[] {x, z, alongZ ? 1 : 0, alongZ ? 0 : 1});
            }
        }
        return cells;
    }

    static void loadLand(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) level.getChunk(cx, cz);
    }

    /** Half the paved width at cell {@code i} of {@code n}: the last blocks thin to a single trail that fades out. */
    static int halfAt(int i, int n, int half) {
        return i >= n - END_TAPER ? 0 : half;
    }

    /** The road surface (path or bridge planks with room to walk) in a column near height {@code hint}, or MIN_VALUE. */
    private static int surface(ServerLevel level, int x, int z, int hint) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int from = hint == Integer.MIN_VALUE ? level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1 : hint + 2;
        int to = hint == Integer.MIN_VALUE ? from - 8 : hint - 2;
        for (int y = from; y >= to; y--) {
            BlockState s = level.getBlockState(m.set(x, y, z));
            if (!RoadKit.isRoadTop(s)) continue;
            if (level.getBlockState(m.set(x, y + 1, z)).getCollisionShape(level, m).isEmpty()
                    && level.getBlockState(m.set(x, y + 2, z)).getCollisionShape(level, m).isEmpty()) return y;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * Walks every road from its gate to its end, the way a player does: each block of the centre line is road with
     * room to stand, never more than one block up or down from the last, the full width is paved beside it, and
     * past the last block the land carries on at the same level (no pit, no wall). Returns what blocks the way,
     * as "what at x,z" with x z counted from the town's corner; empty when every road is clear.
     */
    public static List<String> walk(ServerLevel level, BlockPos origin, BoundingBox town, Plan plan) {
        List<String> bad = new ArrayList<>();
        int half = plan.roadWidth() / 2;
        for (List<int[]> road : plan.roads()) {
            List<int[]> cells = cells(origin, town, road);
            int n = cells.size(), last = Integer.MIN_VALUE;
            for (int[] c : cells) loadLand(level, c[0] - 8, c[1] - 8, c[0] + 8, c[1] + 8);
            for (int i = 0; i < n; i++) {
                int[] c = cells.get(i);
                String at = " at " + (c[0] - origin.getX()) + "," + (c[1] - origin.getZ());
                int y = surface(level, c[0], c[1], last);
                if (y == Integer.MIN_VALUE) {
                    int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c[0], c[1]) - 1;
                    bad.add((last == Integer.MIN_VALUE ? "no road" : "road blocked (was y" + last + ")") + at + " top y" + top + " "
                            + BuiltInRegistries.BLOCK.getKey(level.getBlockState(new BlockPos(c[0], top, c[1])).getBlock()).getPath());
                    last = Integer.MIN_VALUE;
                    if (bad.size() >= 8) return bad;
                    continue;
                }
                if (last != Integer.MIN_VALUE && Math.abs(y - last) > 1) bad.add("step of " + (y - last) + at);
                int wide = halfAt(i, n, half);
                for (int k = -wide; k <= wide; k++) {
                    if (k == 0) continue;
                    int x = c[0] + c[2] * k, z = c[1] + c[3] * k;
                    if (x >= town.minX() && x <= town.maxX() && z >= town.minZ() && z <= town.maxZ()) continue;
                    if (surface(level, x, z, y) == Integer.MIN_VALUE) bad.add("road not full width at " + (x - origin.getX()) + "," + (z - origin.getZ()));
                }
                last = y;
                if (bad.size() >= 8) return bad;
            }
            // past the end: open land at the road's level for a few blocks, not a pit or a wall
            if (n >= 2 && last != Integer.MIN_VALUE) {
                int[] e = cells.get(n - 1);
                int dx = e[3], dz = e[2];   // along the road (sideways turned a quarter)
                if (e[0] - cells.get(0)[0] < 0) dx = -dx;
                if (e[1] - cells.get(0)[1] < 0) dz = -dz;
                int prev = last;
                for (int s = 1; s <= 3; s++) {
                    int x = e[0] + dx * s, z = e[1] + dz * s;
                    int top = TownBuilder.naturalTop(level, x, z);
                    if (!level.getBlockState(new BlockPos(x, top, z)).getFluidState().isEmpty()) break;
                    if (Math.abs(top - prev) > 1) {
                        bad.add("road end doesn't meet the land at " + (x - origin.getX()) + "," + (z - origin.getZ()) + " (" + (top - prev) + ")");
                        break;
                    }
                    prev = top;
                }
            }
        }
        return bad;
    }

    /** Which way a spot lies, by its larger offset. */
    static Direction dirOf(int dx, int dz) {
        return Math.abs(dx) >= Math.abs(dz) ? (dx >= 0 ? Direction.EAST : Direction.WEST) : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
    }

    static String compass(Direction d) {
        return switch (d) {
            case NORTH -> "North \u2191";
            case SOUTH -> "South \u2191";
            case EAST -> "East \u2191";
            default -> "West \u2191";
        };
    }

    /** "Naga 420" or "Snow Queen 2.4k", kept to a sign's 15 characters. */
    static String line(String name, int blocks) {
        String dist = blocks >= 1000 ? String.format(Locale.ROOT, "%.1fk", blocks / 1000.0) : String.valueOf(blocks / 10 * 10);
        String s = name + " " + dist;
        return s.length() <= 15 ? s : name.length() <= 15 ? name : name.substring(0, 15);
    }

    static String gateName(String id) {
        if (id.equals("knight_phantom")) return "Knights";
        if (id.equals("lich")) return "Lich";
        DungeonDefinition def = Definitions.dungeon(id);
        if (def != null && def.name() != null && !def.name().isBlank()) return def.name();
        String s = id.replace('_', ' ');
        return s.isEmpty() ? id : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static int hash(int x, int z) {
        int h = x * 73856093 ^ z * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        return h ^ (h >>> 15);
    }

    /**
     * Boot check: roads paved with clear headroom, every place's template blocks in the world, its name up, and
     * every signpost with words on it. Returns "OK ..." or "FAIL ...".
     */
    public static String selfTest(ServerLevel level, TownBuilder.Meta meta, BlockPos origin, Plan plan) {
        if (plan == null) return "FAIL no outskirts in town.json";
        BoundingBox town = TownBuilder.footprint(meta, origin);
        List<String> problems = new ArrayList<>();
        int checked = 0, paved = 0;
        for (List<int[]> road : plan.roads()) {
            for (int[] pt : road) loadLand(level, origin.getX() + pt[0] - 8, origin.getZ() + pt[1] - 8, origin.getX() + pt[0] + 8, origin.getZ() + pt[1] + 8);
            for (int i = 0; i + 1 < road.size(); i++) {
                int ax = origin.getX() + road.get(i)[0], az = origin.getZ() + road.get(i)[1];
                int bx = origin.getX() + road.get(i + 1)[0], bz = origin.getZ() + road.get(i + 1)[1];
                for (int t = 0; t <= 8; t += 2) {
                    int x = ax + (bx - ax) * t / 8, z = az + (bz - az) * t / 8;
                    if (town.isInside(x, town.minY() + 1, z)) continue;
                    checked++;
                    int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                    BlockState top = level.getBlockState(new BlockPos(x, y, z));
                    boolean ok = false;
                    for (int dx = -1; dx <= 1 && !ok; dx++) {
                        for (int dz = -1; dz <= 1 && !ok; dz++) {
                            int yy = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + dx, z + dz) - 1;
                            BlockState s = level.getBlockState(new BlockPos(x + dx, yy, z + dz));
                            ok = RoadKit.isRoadTop(s)
                                    && level.getBlockState(new BlockPos(x + dx, yy + 1, z + dz)).isAir()
                                    && level.getBlockState(new BlockPos(x + dx, yy + 2, z + dz)).isAir();
                        }
                    }
                    if (ok) paved++;
                    else if (problems.size() < 6) problems.add("road not paved at " + (x - origin.getX()) + "," + (z - origin.getZ())
                            + " top " + BuiltInRegistries.BLOCK.getKey(top.getBlock()).getPath());
                }
            }
        }
        // a sample can land on a lamp post or rail; nearly all must be clear road
        boolean roadsOk = checked > 0 && paved >= checked * 9 / 10;
        // every road walked block by block from its gate to its end
        List<String> blocked = walk(level, origin, town, plan);
        // and the old-land ravine filler would leave every road as built, even on land it never checked
        int refill = 0;
        Set<Long> chunksSeen = new HashSet<>();
        for (List<int[]> road : plan.roads()) {
            for (int[] c : cells(origin, town, road)) {
                if (!chunksSeen.add(net.minecraft.world.level.ChunkPos.asLong(c[0] >> 4, c[1] >> 4))) continue;
                for (int[] col : com.dominiontrademarketing.kingdomcore.world.RavineFill.wouldFill(level, level.getChunk(c[0] >> 4, c[1] >> 4))) {
                    BlockState s = level.getBlockState(new BlockPos(col[0], col[2], col[1]));
                    if (s.is(Blocks.DIRT_PATH)) refill++;
                }
            }
        }
        roadsOk = roadsOk && blocked.isEmpty() && refill == 0;
        int labels = level.getEntities((Entity) null, new AABB(origin).inflate(meta.sizeX() + 400, 400, meta.sizeZ() + 400),
                e -> e.getTags().contains(TAG)).size();
        int zones = 0;
        for (Place p : plan.places()) if (KingdomData.get(level.getServer()).zones().containsKey("the " + p.label())) zones++;
        int signed = 0;
        for (int[] sp : plan.signposts()) {
            int x = origin.getX() + sp[0], z = origin.getZ() + sp[1];
            int nat = TownBuilder.naturalTop(level, x, z);
            boolean any = false;
            for (int y = nat - 3; y <= nat + 4 && !any; y++) {
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    if (!TownLabels.allSignText(level, new BlockPos(x, y, z).relative(d)).replace("|", "").isBlank()) any = true;
                }
            }
            if (any) signed++;
        }
        // nothing dropped while clearing trees and land out here
        int items = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new AABB(origin).inflate(meta.sizeX() + 200, 200, meta.sizeZ() + 200)).size();
        boolean ok = roadsOk && labels == plan.places().size() && zones == plan.places().size() && signed >= plan.signposts().size() - 1 && items == 0;
        return (ok ? "OK" : "FAIL") + " roadSamples=" + paved + "/" + checked + " walk=" + (blocked.isEmpty() ? "clear" : blocked.toString())
                + " ravineRefill=" + refill + " placeNames=" + labels + "/" + plan.places().size()
                + " droppedItems=" + items + " protected=" + zones + "/" + plan.places().size() + " signposts=" + signed + "/" + plan.signposts().size()
                + (problems.isEmpty() ? "" : " " + problems);
    }
}
