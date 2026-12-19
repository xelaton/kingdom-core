package com.dominiontrademarketing.kingdomcore.wild;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.kingdom.Kingdoms;
import com.dominiontrademarketing.kingdomcore.land.Land;
import com.dominiontrademarketing.kingdomcore.town.RoadKit;
import com.dominiontrademarketing.kingdomcore.travel.FastTravel;
import com.dominiontrademarketing.kingdomcore.util.Chat;
import com.dominiontrademarketing.kingdomcore.world.EntranceBook;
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
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;

/**
 * Roads through the wild (person 2026-12-18: the world "does not encourage exploration at all", "I feel directionless").
 * The town's own roads stop about 300 blocks out (town/OutskirtsBuilder); from those ends a road network carries on to
 * every watchtower and boss gate in reach, the way Skyrim's and Elden Ring's roads lead you from one landmark to the
 * next: follow any road and you arrive somewhere. (RoadWeaver was dropped: it clashes with Tectonic and can't put
 * roads into explored land.)
 * <ul>
 * <li>Plan: the road ends, towers and gates are joined into one tree (each place to the nearest one already on the
 * network, at most {@link #MAX_EDGE} blocks). Each link is routed over the generator's heights to stay off steep slopes
 * and keep water crossings short. Planned once, off the main thread, and saved.</li>
 * <li>Build: in stretches of {@link #SEG} blocks as the land loads, away from players. The same look as the town's
 * roads (3-wide dirt path, edging in the land's look), lantern posts, plank bridges with rails and piers over water
 * (asked by the water thread; now one timber bridge style everywhere, RoadKit.bridge), and a signpost at each end naming where the
 * road goes and how far. Claimed land, structures and player builds are left alone.</li>
 * </ul>
 */
public final class WildRoads {
    /** Routing grid, in blocks. */
    static final int STEP = 8;
    /** Longest single link of the network, as the crow flies. */
    static final int MAX_EDGE = 1500;
    /** Road cells built in one go. */
    static final int SEG = 48;
    static final int LAMP_EVERY = 40;
    /** No routing closer than this to the town's middle: that land and its roads belong to the town. */
    static final int TOWN_KEEP_OUT = 285;
    /** The deepest a road cuts into the land, and the highest bank it is built up on. */
    static final int CUT_MAX = 4, FILL_MAX = 5;
    /** Deepest dig or fill allowed only where the capped grading left a step over one block. */
    static final int CUT_HARD = 8;
    /** How far out from the road's middle the banks are shaped: edge at 2, then CUT_HARD + 1 sloped columns. */
    static final int BANK = 2 + CUT_HARD + 1;
    /** The deepest cut of the stretches built since the last reset (for the report). */
    static int lastCut;
    /** One-wide spikes of ground left beside the stretches built since the last reset (for the report; want 0). */
    static int lastPillars;
    /**
     * Roads stay this far from a marked cave entrance's outside spot: its stairway runs up to 40 blocks on from there,
     * plus 6 blocks clear around it (a road once filled an old stairwell with dirt and put a post in it).
     */
    static final int CAVE_KEEP_OUT = 46;
    /** Outside spots of the marked cave entrances, read on the main thread before each plan. */
    private static volatile List<BlockPos> caveSpots = List.of();
    /** Watchtower middles: a road keeps 12 blocks off them except where it ends, in front of the door. */
    private static volatile List<BlockPos> towerSpots = List.of();
    static final int PLAYER_GAP = 40;
    /**
     * Routes are searched on a coarse grid with a greedy lean: every generator height costs milliseconds, and the
     * first version (8-block grid, 20000 steps a road) was still planning after 20 minutes on the test server.
     */
    static final int ROUTE = 16;
    static final double HEURISTIC = 2.0;
    static final int MAX_EXPANSIONS = 12000;
    /** The steepest a road climbs: one block up in this many along. Steeper land is gone around, or cut and filled. */
    static final int GRADE = 3;
    /** For the admin build's progress line. */
    private static volatile String planProgress = "";
    /** What became of each stretch since the server started ("road:stretch" -> result), for the admin build's report. */
    private static final Map<String, String> RESULTS = new HashMap<>();
    private static String lastSkip = "";
    /** How each road's route was found (road id -> words), for the admin build's report. Planning thread writes it. */
    private static final Map<Integer, String> ROUTES = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String lastRoute = "";
    static final long BUDGET_NANOS = 4_000_000L;

    /** A place the network joins. kind: "end" (a town road's end), "tower", "gate". */
    public record Node(String name, String kind, int x, int z) {}

    /** One road: from a place already on the network to a new one, as a line of points about STEP apart. */
    public record Road(int id, String from, String to, String toKind, int[] xs, int[] zs) {
        int length() {
            double len = 0;
            for (int i = 0; i + 1 < xs.length; i++) len += Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
            return (int) Math.round(len);
        }
    }

    enum Result { BUILT, WAIT, SKIPPED }

    private static final Map<Integer, List<int[]>> CELLS = new HashMap<>();
    private static volatile boolean planning;
    private static int tick;
    private static int retryAt;
    /** What the last built stretch laid, for the boot check: path, bridge, ford cells and lamps. */
    static int lastPath, lastBridge, lastFord, lastLamps, lastSigns;

    private WildRoads() {}

    // ------------------------------------------------------------ plan

    public static List<Road> roads(MinecraftServer server) {
        return Saved.get(server).roads;
    }

    /** The places to join, on the main thread: the town roads' ends, the planned towers, the built gates. */
    static List<Node> nodes(MinecraftServer server) {
        List<Node> out = new ArrayList<>();
        for (RoadKit.End e : RoadKit.roadEnds(server)) out.add(new Node("Town", "end", e.x(), e.z()));
        // a tower's road ends straight out from its door, on the steps up to it (Watchtowers.approach)
        for (Watchtowers.Tower t : Watchtowers.towers(server)) {
            int[] e = Watchtowers.roadEnd(server, t);
            out.add(new Node(t.name(), "tower", e[0], e[1]));
        }
        for (Map.Entry<String, GlobalPos> g : FastTravel.orderedGates(server).entrySet()) {
            out.add(new Node(Kingdoms.bossName(g.getKey()) + " Gate", "gate", g.getValue().pos().getX(), g.getValue().pos().getZ()));
        }
        return out;
    }

    private static void startPlan(MinecraftServer server) {
        planning = true;
        ServerLevel level = server.overworld();
        List<Node> nodes = nodes(server);
        BlockPos town = RoadKit.townMiddle(server);
        caveSpots = EntranceBook.all(server);
        List<BlockPos> tw = new ArrayList<>();
        for (Watchtowers.Tower o : Watchtowers.towers(server)) tw.add(new BlockPos(o.x(), 0, o.z()));
        towerSpots = tw;
        Thread t = new Thread(() -> {
            List<Road> plan;
            try {
                plan = plan(level, nodes, town);
            } catch (RuntimeException e) {
                KingdomCore.LOGGER.error("Wild roads: planning failed", e);
                plan = List.of();
            }
            List<Road> done = plan;
            server.execute(() -> {
                Saved s = Saved.get(server);
                s.roads.clear();
                for (Road r : done) {
                    Watchtowers.Tower leadTower = r.toKind().equals("tower") ? towerNamed(server, r.to()) : null;
                    Road nr = leadTower == null ? null : leadIn(server, r, leadTower);
                    s.roads.add(nr == null ? r : nr);
                }
                // nothing in reach (the town was just moved, no tower built yet): look again later instead of settling on no roads
                s.planned = !done.isEmpty();
                if (done.isEmpty()) retryAt = tick + 20 * 60 * 10;
                s.setDirty();
                CELLS.clear();
                planning = false;
                int total = 0;
                for (Road r : done) total += r.length();
                long ends = nodes.stream().filter(n -> n.kind().equals("end")).count();
                KingdomCore.LOGGER.info("Wild roads planned: {} roads, {} blocks (from {} town road ends to {} towers and gates)",
                        done.size(), total, ends, nodes.size() - ends);
            });
        }, "kingdom-core-wild-roads");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /**
     * Joins the nodes into one tree, starting from the town roads' ends: again and again the nearest place not yet on
     * the network gets a road from the place it is nearest to. Places further than MAX_EDGE from everything stay off.
     */
    static List<Road> plan(ServerLevel level, List<Node> nodes, @Nullable BlockPos town) {
        List<Road> out = new ArrayList<>();
        List<Node> on = new ArrayList<>(), off = new ArrayList<>();
        for (Node n : nodes) (n.kind().equals("end") ? on : off).add(n);
        if (on.isEmpty()) return out;
        Heights heights = new Heights(level);
        while (!off.isEmpty()) {
            Node bestA = null, bestB = null;
            double bd = MAX_EDGE;
            for (Node b : off) {
                for (Node a : on) {
                    double d = Math.hypot(a.x() - b.x(), a.z() - b.z());
                    if (d < bd) {
                        bd = d;
                        bestA = a;
                        bestB = b;
                    }
                }
            }
            if (bestB == null) break;
            off.remove(bestB);
            on.add(bestB);
            if (bd < 40) continue; // already there (a tower beside a gate)
            planProgress = out.size() + " roads so far, " + off.size() + " places to go, " + heights.cache.size() + " heights read";
            List<int[]> line = route(heights, bestA.x(), bestA.z(), bestB.x(), bestB.z(), town);
            // stop short of the place itself: a tower's walls, a gate's arena
            int keep = bestB.kind().equals("gate") ? 19 : 0;   // a tower's node is already its road end
            while (line.size() > 2 && Math.hypot(line.get(line.size() - 1)[0] - bestB.x(), line.get(line.size() - 1)[1] - bestB.z()) < keep) {
                line.remove(line.size() - 1);
            }
            int startKeep = bestA.kind().equals("gate") ? 19 : 0;
            if (bestB.kind().equals("tower")) {
                int[] last = line.get(line.size() - 1);
                if (last[0] != bestB.x() || last[1] != bestB.z()) line.add(new int[] {bestB.x(), bestB.z()});
            }
            while (line.size() > 2 && Math.hypot(line.get(0)[0] - bestA.x(), line.get(0)[1] - bestA.z()) < startKeep) line.remove(0);
            int[] xs = new int[line.size()], zs = new int[line.size()];
            for (int i = 0; i < xs.length; i++) {
                xs[i] = line.get(i)[0];
                zs[i] = line.get(i)[1];
            }
            ROUTES.put(out.size(), lastRoute);
            out.add(new Road(out.size(), bestA.name(), bestB.name(), bestB.kind(), xs, zs));
        }
        return out;
    }

    /** Generator heights on the routing grid: the land's top (first free block) and whether it is under water. */
    static final class Heights {
        final ServerLevel level;
        final int sea;
        final Map<Long, Integer> cache = new HashMap<>();

        Heights(ServerLevel level) {
            this.level = level;
            this.sea = level.getChunkSource().getGenerator().getSeaLevel();
        }

        int floor(int x, int z) {
            return cache.computeIfAbsent(BlockPos.asLong(x, 0, z), k -> level.getChunkSource().getGenerator()
                    .getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, level.getChunkSource().randomState()));
        }

        boolean wet(int x, int z) {
            return floor(x, z) < sea;
        }

        int walk(int x, int z) {
            return Math.max(floor(x, z), sea);
        }
    }

    /**
     * A* over the ROUTE grid from a to b: flat land is cheap, slopes cost more the steeper they are, water costs a lot
     * (so crossings are short and at the narrow spot), the town's own land is closed. A straight line if no way is
     * found within the search limit. Corners are rounded once.
     */
    static List<int[]> route(Heights h, int ax, int az, int bx, int bz, @Nullable BlockPos town) {
        int gx0 = Math.floorDiv(ax, ROUTE), gz0 = Math.floorDiv(az, ROUTE), gx1 = Math.floorDiv(bx, ROUTE), gz1 = Math.floorDiv(bz, ROUTE);
        int margin = 240 / ROUTE;
        int minX = Math.min(gx0, gx1) - margin, maxX = Math.max(gx0, gx1) + margin, minZ = Math.min(gz0, gz1) - margin, maxZ = Math.max(gz0, gz1) + margin;
        record Open(int x, int z, double f) {}
        PriorityQueue<Open> open = new PriorityQueue<>((p, q) -> Double.compare(p.f(), q.f()));
        Map<Long, Double> g = new HashMap<>();
        Map<Long, Long> from = new HashMap<>();
        long start = BlockPos.asLong(gx0, 0, gz0), goal = BlockPos.asLong(gx1, 0, gz1);
        g.put(start, 0.0);
        open.add(new Open(gx0, gz0, 0));
        int expanded = 0;
        boolean found = false;
        while (!open.isEmpty() && expanded < MAX_EXPANSIONS) {
            Open c = open.poll();
            long ck = BlockPos.asLong(c.x(), 0, c.z());
            if (ck == goal) {
                found = true;
                break;
            }
            double cg = g.get(ck);
            if (c.f() > cg + Math.hypot(gx1 - c.x(), gz1 - c.z()) * ROUTE * HEURISTIC + 1e-6) continue; // an older, worse entry
            expanded++;
            int cy = h.walk(c.x() * ROUTE + ROUTE / 2, c.z() * ROUTE + ROUTE / 2);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = c.x() + dx, nz = c.z() + dz;
                    if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) continue;
                    int wx = nx * ROUTE + ROUTE / 2, wz = nz * ROUTE + ROUTE / 2;
                    long nk = BlockPos.asLong(nx, 0, nz);
                    if (town != null && nk != goal && Math.hypot(wx - town.getX(), wz - town.getZ()) < TOWN_KEEP_OUT) continue;
                    if (nk != goal && nearAny(towerSpots, wx, wz, 12)) continue;
                    // around marked cave entrances, except right by the road's own two ends (which must get out somehow)
                    if (nk != goal && nearCave(wx, wz, CAVE_KEEP_OUT) && Math.hypot(wx - ax, wz - az) > CAVE_KEEP_OUT
                            && Math.hypot(wx - bx, wz - bz) > CAVE_KEEP_OUT) continue;
                    double len = ROUTE * (dx != 0 && dz != 0 ? 1.414 : 1.0);
                    // a road climbs one block in GRADE: gentle land is free, steeper costs fast, and land steeper than
                    // the road can climb is only crossed when there is no way around
                    double slope = Math.abs(h.walk(wx, wz) - cy) / len;
                    // (a 300 penalty here made the search flood its whole box and give up: straight roads up cliffs)
                    double cost = len * (1 + 8 * Math.max(0, slope - 0.15)) + (slope > 1.0 / GRADE ? 60 : 0);
                    if (h.wet(wx, wz)) cost += len * 2.5;
                    double ng = cg + cost;
                    Double old = g.get(nk);
                    if (old != null && old <= ng) continue;
                    g.put(nk, ng);
                    from.put(nk, ck);
                    open.add(new Open(nx, nz, ng + Math.hypot(gx1 - nx, gz1 - nz) * ROUTE * HEURISTIC));
                }
            }
        }
        lastRoute = found ? "route found in " + expanded + " steps" : "NO route in " + expanded + " steps: straight line";
        List<int[]> pts = new ArrayList<>();
        if (found) {
            long k = goal;
            while (true) {
                BlockPos p = BlockPos.of(k);
                pts.add(0, new int[] {p.getX() * ROUTE + ROUTE / 2, p.getZ() * ROUTE + ROUTE / 2});
                if (k == start) break;
                k = from.get(k);
            }
        } else {
            double len = Math.hypot(bx - ax, bz - az);
            int n = Math.max(2, (int) (len / ROUTE));
            for (int i = 0; i <= n; i++) pts.add(new int[] {ax + (bx - ax) * i / n, az + (bz - az) * i / n});
        }
        pts.set(0, new int[] {ax, az});
        pts.set(pts.size() - 1, new int[] {bx, bz});
        // round the coarse grid's corners, then put a point every STEP blocks and round once more
        List<int[]> coarse = rounded(pts, 2);
        List<int[]> fine = new ArrayList<>();
        for (int i = 0; i + 1 < coarse.size(); i++) {
            int[] p = coarse.get(i), q = coarse.get(i + 1);
            int n = Math.max(1, (int) Math.ceil(Math.hypot(q[0] - p[0], q[1] - p[1]) / STEP));
            for (int j = 0; j < n; j++) fine.add(new int[] {p[0] + (q[0] - p[0]) * j / n, p[1] + (q[1] - p[1]) * j / n});
        }
        fine.add(coarse.get(coarse.size() - 1));
        return rounded(fine, 2);
    }

    /** Each inner point moves to the middle of its neighbours and itself, {@code passes} times. */
    private static List<int[]> rounded(List<int[]> pts, int passes) {
        List<int[]> smooth = new ArrayList<>(pts);
        for (int pass = 0; pass < passes; pass++) {
            List<int[]> next = new ArrayList<>(smooth);
            for (int i = 1; i + 1 < smooth.size(); i++) {
                next.set(i, new int[] {(smooth.get(i - 1)[0] + 2 * smooth.get(i)[0] + smooth.get(i + 1)[0]) / 4,
                        (smooth.get(i - 1)[1] + 2 * smooth.get(i)[1] + smooth.get(i + 1)[1]) / 4});
            }
            smooth = next;
        }
        return smooth;
    }

    /** A road's cells, one per block along it: x, z, heading x*10, heading z*10. */
    static List<int[]> cells(Road r) {
        return CELLS.computeIfAbsent(r.id(), k -> {
            List<int[]> cells = new ArrayList<>();
            for (int i = 0; i + 1 < r.xs().length; i++) {
                double ax = r.xs()[i], az = r.zs()[i], bx = r.xs()[i + 1], bz = r.zs()[i + 1];
                double len = Math.max(1, Math.hypot(bx - ax, bz - az));
                for (double t = 0; t < len; t += 0.5) {
                    int x = (int) Math.floor(ax + (bx - ax) * t / len), z = (int) Math.floor(az + (bz - az) * t / len);
                    if (!cells.isEmpty() && cells.get(cells.size() - 1)[0] == x && cells.get(cells.size() - 1)[1] == z) continue;
                    cells.add(new int[] {x, z, (int) Math.round((bx - ax) / len * 10), (int) Math.round((bz - az) / len * 10)});
                }
            }
            return cells;
        });
    }

    // ------------------------------------------------------------ build

    static void onTick(ServerTickEvent.Post event) {
        if (++tick % 20 != 0) return;
        MinecraftServer server = event.getServer();
        tickAdminBuilds(server);
        Saved s = Saved.get(server);
        if (!s.planned) {
            // after the town is placed and the towers are planned
            if (!planning && tick >= retryAt && Watchtowers.planned(server) && !RoadKit.roadEnds(server).isEmpty()) startPlan(server);
            return;
        }
        ServerLevel level = server.overworld();
        long end = System.nanoTime() + BUDGET_NANOS;
        if (tick % 1200 == 0 || caveSpots.isEmpty() && tick % 200 == 0) {
            // the plan's snapshot is gone after a restart: building checks these too
            caveSpots = EntranceBook.all(server);
            List<BlockPos> tw = new ArrayList<>();
            for (Watchtowers.Tower o : Watchtowers.towers(server)) tw.add(new BlockPos(o.x(), 0, o.z()));
            towerSpots = tw;
        }
        if (!s.towerLeadIn) fixTowerEnds(server, s);
        if (!s.trenchesChecked) {
            // one time: every stretch built before cuts were capped is laid again when someone comes near
            // (a stretch skipped for someone's build is skipped again by the same check)
            for (String k : new ArrayList<>(s.done)) {
                s.done.remove(k);
                s.rebuild.add(k);
            }
            s.trenchesChecked = true;
            s.setDirty();
        }
        if (!s.bridgesFixed) fixBridges(server, level, s, end);
        for (ServerPlayer p : level.players()) {
            for (Road r : s.roads) {
                List<int[]> cells = cells(r);
                for (int seg = 0; seg * SEG < cells.size(); seg++) {
                    String key = r.id() + ":" + seg;
                    if (s.done.contains(key)) continue;
                    int[] mid = cells.get(Math.min(cells.size() - 1, seg * SEG + SEG / 2));
                    if (Math.hypot(mid[0] - p.getX(), mid[1] - p.getZ()) > 200) continue;
                    Result res = buildSegment(level, s, r, seg, false);
                    if (res == Result.WAIT) continue;
                    s.rebuild.remove(key);
                    RESULTS.put(key, res == Result.BUILT ? "built (" + (lastPath + lastBridge + lastFord) + " blocks)" : "skipped: " + lastSkip);
                    s.done.add(key);
                    s.setDirty();
                    if (System.nanoTime() > end) return;
                }
            }
        }
    }

    /**
     * One time, on the live world: the water crossings that the town's and the wild roads paved flat on the water
     * (a patchwork of planks, gravel and cobbles; person's screenshot 2026-12-19) become timber bridges, a stretch at
     * a time as its land is loaded and nobody stands on it. Only crossings an older road paved over are touched.
     */
    /**
     * One time, on the live world: roads to watchtowers planned before the towers had steps ended 9 blocks off the
     * tower on whatever side the road came from, often below the door on a cliff (person 2026-12-19 at Wrenwood
     * Lookout: "I can't climb it"). Each such road gets carried on, round the tower if it came from behind, to the
     * foot of the door's steps, and its last stretches are built again when someone comes near.
     */
    private static void fixTowerEnds(MinecraftServer server, Saved s) {
        for (int i = 0; i < s.roads.size(); i++) {
            Road r = s.roads.get(i);
            if (!r.toKind().equals("tower")) continue;
            Watchtowers.Tower t = towerNamed(server, r.to());
            if (t == null) continue;
            Road nr = leadIn(server, r, t);
            if (nr == null) continue;
            int oldCells = cells(r).size();
            s.roads.set(i, nr);
            CELLS.remove(r.id());
            // the stretch the old end came near the tower in, and everything after it, are built again
            int firstSeg = Math.max(0, (oldCells - 1) / SEG - 1);
            int newSegs = (cells(nr).size() + SEG - 1) / SEG;
            for (int seg = firstSeg; seg < Math.max(newSegs, (oldCells + SEG - 1) / SEG) + 1; seg++) s.done.remove(r.id() + ":" + seg);
            final int cut = firstSeg * SEG;
            s.heights.keySet().removeIf(k -> k.startsWith(r.id() + ":") && Integer.parseInt(k.substring(k.indexOf(':') + 1)) >= cut);
            KingdomCore.LOGGER.info("Wild road to {} now comes straight in to the foot of the door's steps", t.name());
        }
        s.towerEnds = true;
        s.towerLeadIn = true;
        s.setDirty();
    }

    /** How far out from the tower's middle a road runs straight in toward the door's steps. */
    static final int LEAD = Watchtowers.ROAD_END + 14;

    /**
     * The road with its end redone to come straight in along the door's line: everything within LEAD + 2 of the
     * tower's middle dropped, round the side if it comes from beside or behind, then out at LEAD in front of the door
     * and in to the foot of the steps. Coming in at a slant, its last cells ran alongside the raised steps, a 2-block
     * drop onto them (play test 2026-12-19). Null when it already ends that way.
     */
    @Nullable
    static Road leadIn(MinecraftServer server, Road r, Watchtowers.Tower t) {
        Direction face = Watchtowers.facing(server, t);
        int fx = face.getStepX(), fz = face.getStepZ(), px = -fz, pz = fx;
        int[] f = Watchtowers.roadEnd(server, t);
        int[] lead = {t.x() + fx * LEAD, t.z() + fz * LEAD};
        int n = r.xs().length;
        if (n >= 2 && r.xs()[n - 1] == f[0] && r.zs()[n - 1] == f[1] && r.xs()[n - 2] == lead[0] && r.zs()[n - 2] == lead[1]) return null;
        List<int[]> pts = new ArrayList<>();
        for (int k = 0; k < n; k++) pts.add(new int[] {r.xs()[k], r.zs()[k]});
        while (pts.size() > 1 && Math.hypot(pts.get(pts.size() - 1)[0] - t.x(), pts.get(pts.size() - 1)[1] - t.z()) < LEAD + 2) {
            pts.remove(pts.size() - 1);
        }
        int[] last = pts.get(pts.size() - 1);
        int rx = last[0] - t.x(), rz = last[1] - t.z();
        if (rx * fx + rz * fz < LEAD / 2) {
            // from beside or behind: round the side it is on, then out in front of the door
            int side = rx * px + rz * pz >= 0 ? 1 : -1;
            pts.add(new int[] {t.x() + px * side * LEAD, t.z() + pz * side * LEAD});
            pts.add(new int[] {t.x() + px * side * LEAD + fx * LEAD, t.z() + pz * side * LEAD + fz * LEAD});
        }
        pts.add(lead);
        pts.add(f);
        int[] xs = new int[pts.size()], zs = new int[pts.size()];
        for (int k = 0; k < pts.size(); k++) {
            xs[k] = pts.get(k)[0];
            zs[k] = pts.get(k)[1];
        }
        return new Road(r.id(), r.from(), r.to(), r.toKind(), xs, zs);
    }

    private static List<List<int[]>> fixTown;
    private static int fixTownHalf = 1;
    private static BoundingBox fixTownBox;

    private static void fixBridges(MinecraftServer server, ServerLevel level, Saved s, long end) {
        if (fixTown == null) {
            // read once: the town files are large
            fixTown = RoadKit.townRoadCells(server);
            fixTownHalf = RoadKit.townRoadHalf(server);
            fixTownBox = RoadKit.townFootprint(server);
        }
        var box = fixTownBox;
        List<Object[]> jobs = new ArrayList<>();   // key, cells (sideways form), from, half, wild?
        for (int t = 0; t < fixTown.size(); t++) {
            for (int seg = 0; seg * SEG < fixTown.get(t).size(); seg++) jobs.add(new Object[] {"t" + t + ":" + seg, fixTown.get(t), seg * SEG, fixTownHalf, false});
        }
        for (Road r : s.roads) {
            List<int[]> side = sideways(cells(r));
            for (int seg = 0; seg * SEG < side.size(); seg++) {
                if (s.done.contains(r.id() + ":" + seg)) jobs.add(new Object[] {"w" + r.id() + ":" + seg, side, seg * SEG, 1, true});
            }
        }
        boolean left = false;
        for (Object[] j : jobs) {
            String key = (String) j[0];
            if (s.bridgeFix.contains(key)) continue;
            @SuppressWarnings("unchecked") List<int[]> cells = (List<int[]>) j[1];
            int from = (int) j[2], to = Math.min(cells.size(), from + SEG), half = (int) j[3];
            boolean wild = (boolean) j[4];
            int c0 = Math.max(0, from - 6), c1 = Math.min(cells.size(), to + 6);
            if (!loadedAndClear(level, cells, c0, c1)) {
                left = true;
                continue;
            }
            for (int[] run : RoadKit.crossings(level, cells, c0, c1, half)) {
                if (run[1] < from || run[0] >= to || !RoadKit.pavedOver(level, cells, run[0], run[1], half)) continue;
                int deck = RoadKit.bridge(level, cells, run[0], run[1], half, wild
                        ? (x, z) -> free(level, server, new BlockPos(x, RoadKit.naturalTop(level, x, z), z))
                        : (x, z) -> box == null || x < box.minX() || x > box.maxX() || z < box.minZ() || z > box.maxZ());
                KingdomCore.LOGGER.info("ROAD BRIDGE fixed {} cells at {} {} (deck y {})", run[1] - run[0] + 1,
                        cells.get(run[0])[0], cells.get(run[0])[1], deck);
            }
            s.bridgeFix.add(key);
            s.setDirty();
            if (System.nanoTime() > end) return;
        }
        if (!left) {
            s.bridgesFixed = true;
            s.setDirty();
            KingdomCore.LOGGER.info("ROAD BRIDGE fix done ({} stretches)", jobs.size());
        }
    }

    /**
     * /kingdom admin wild roads bridge: builds a road bridge over water near the player, to look at (play test). A
     * stretch of real water 5 to 14 blocks across in loaded land if there is one, else a pool dug for it on open
     * ground; the player is put beside it, looking at it. Prints "BRIDGE demo ...".
     */
    static Component adminBridge(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        int px = p.getBlockX(), pz = p.getBlockZ();
        int[] found = null;   // x0 (last dry before), x1 (first dry after), z, water top
        for (int r = 0; r <= 96 && found == null; r += 4) {
            for (int sgn : new int[] {1, -1}) {
                int z = pz + sgn * r;
                found = waterAcross(level, px - 96, px + 96, z);
                if (found != null || r == 0) break;
            }
        }
        boolean dug = found == null;
        if (dug) {
            // open ground ahead: a pool ten across and three deep
            int x0 = px + 6, z = pz + 12, g = RoadKit.naturalTop(level, x0, z);
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int x = x0 + 1; x <= x0 + 10; x++) {
                for (int dz = -5; dz <= 5; dz++) {
                    RoadKit.clearAbove(level, x, g - 3, z + dz, 12);
                    for (int y = g - 2; y <= g - 1; y++) RoadKit.set(level, m.set(x, y, z + dz), Blocks.WATER.defaultBlockState());
                    RoadKit.set(level, m.set(x, g - 3, z + dz), Blocks.MUD.defaultBlockState());
                }
            }
            found = new int[] {x0, x0 + 11, z, g - 1};
        }
        List<int[]> cells = new ArrayList<>();
        for (int x = found[0] - 5; x <= found[1] + 5; x++) cells.add(new int[] {x, found[2], 0, 1});
        int a = 6, b = cells.size() - 7;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        // the road up to it on both banks
        for (int i = 0; i < cells.size(); i++) {
            if (i >= a && i <= b) continue;
            int[] c = cells.get(i);
            for (int k = -1; k <= 1; k++) {
                int x = c[0], z = c[1] + k, y = RoadKit.naturalTop(level, x, z);
                if (!level.getFluidState(m.set(x, y, z)).isEmpty()) continue;
                RoadKit.set(level, m, Blocks.DIRT_PATH.defaultBlockState());
                RoadKit.clearAbove(level, x, y, z, 4);
            }
        }
        int deck = RoadKit.bridge(level, cells, a, b, 1, (x, z) -> true);
        int mx = (found[0] + found[1]) / 2, mz = found[2];
        p.teleportTo(level, mx + 0.5, deck + 4, mz + 11.5, 180f, 18f);
        return Chat.info("BRIDGE demo at " + mx + " " + deck + " " + mz + ": " + (b - a + 1) + " cells over "
                + (dug ? "a dug pool" : "real water") + ", deck y " + deck + ", water y " + found[3]);
    }

    /** Along row z from x0 to x1 (loaded land only): dry ground, 5 to 14 blocks of water, dry ground; or null. */
    private static int[] waterAcross(ServerLevel level, int x0, int x1, int z) {
        int dryEnd = Integer.MIN_VALUE, wetFrom = Integer.MIN_VALUE, w = Integer.MIN_VALUE;
        for (int x = x0; x <= x1; x++) {
            if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
                dryEnd = wetFrom = Integer.MIN_VALUE;
                continue;
            }
            int wt = RoadKit.waterTop(level, x, z);
            if (wt != Integer.MIN_VALUE) {
                if (wetFrom == Integer.MIN_VALUE && dryEnd == x - 1) {
                    wetFrom = x;
                    w = wt;
                }
                continue;
            }
            if (wetFrom != Integer.MIN_VALUE) {
                int len = x - wetFrom;
                if (len >= 5 && len <= 14 && Math.abs(RoadKit.naturalTop(level, x, z) - w) <= 3
                        && Math.abs(RoadKit.naturalTop(level, wetFrom - 1, z) - w) <= 3) return new int[] {wetFrom - 1, x, z, w};
                wetFrom = Integer.MIN_VALUE;
            }
            dryEnd = x;
        }
        return null;
    }


    // ------------------------------------------------------------ reach check

    /** Operators waiting for /kingdom admin wild roads reach. */
    private static final Set<UUID> ADMIN_REACH = new HashSet<>();
    /** How many of the far end's chunks each waiting operator's reach check has loaded so far. */
    private static final Map<UUID, Integer> REACH_LOADED = new HashMap<>();

    /**
     * /kingdom admin wild roads reach: builds the far end of the road to the watchtower nearest the player's road
     * start (the tower too, if it isn't up yet), then walks it the way a player would, from 60 blocks down the road
     * up the tower's steps to its door: no step over one block, room to stand all the way. Prints "REACH ...".
     */
    public static Component adminReach(ServerPlayer p) {
        if (!Saved.get(p.server).planned) return Chat.error("No wild roads planned yet: run /kingdom admin wild roads build first.");
        ADMIN_REACH.add(p.getUUID());
        REACH_LOADED.remove(p.getUUID());
        return Chat.info("Loading the far end of the road and its tower...");
    }

    private static void tickReach(MinecraftServer server) {
        if (ADMIN_REACH.isEmpty()) return;
        ServerLevel level = server.overworld();
        Saved s = Saved.get(server);
        boolean say = tick % 100 == 0;
        for (var it = ADMIN_REACH.iterator(); it.hasNext();) {
            ServerPlayer p = server.getPlayerList().getPlayer(it.next());
            if (p == null) {
                it.remove();
                continue;
            }
            Road best = null;
            double bd = Double.MAX_VALUE;
            for (Road r : s.roads) {
                if (!r.toKind().equals("tower")) continue;
                Watchtowers.Tower t = towerNamed(server, r.to());
                if (t == null || Watchtowers.isSkipped(server, t)) continue;
                double d = Math.hypot(r.xs()[0] - p.getX(), r.zs()[0] - p.getZ());
                if (d < bd) {
                    bd = d;
                    best = r;
                }
            }
            if (best == null) {
                it.remove();
                p.sendSystemMessage(Chat.error("REACH: no road leads to a watchtower."));
                continue;
            }
            Watchtowers.Tower t = towerNamed(server, best.to());
            List<int[]> cells = cells(best);
            int n = cells.size(), lastSeg = (n - 1) / SEG, firstSeg = Math.max(0, lastSeg - 1);
            Set<Long> need = new HashSet<>();
            for (int i = Math.max(0, firstSeg * SEG - 8); i < n; i++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) need.add(ChunkPos.asLong((cells.get(i)[0] >> 4) + dx, (cells.get(i)[1] >> 4) + dz));
            }
            ChunkPos tc = new ChunkPos(new BlockPos(t.x(), 0, t.z()));
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) need.add(ChunkPos.asLong(tc.x + dx, tc.z + dz));
            int have = 0;
            for (long c : need) {
                ChunkPos cp = new ChunkPos(c);
                level.getChunkSource().addRegionTicket(TicketType.POST_TELEPORT, cp, 1, p.getId());
                if (level.getChunkSource().getChunkNow(cp.x, cp.z) != null) have++;
            }
            // the tickets alone never got this far land loaded in the play test (0 of 42 for four minutes, even with
            // chunks loaded by hand counted by getChunkNow): load them by hand, three a tick, and count them ourselves
            List<Long> order = new ArrayList<>(need);
            order.sort(null);
            int done = REACH_LOADED.getOrDefault(p.getUUID(), 0);
            for (int k = 0; k < 3 && done < order.size(); k++, done++) {
                ChunkPos cp = new ChunkPos(order.get(done));
                level.getChunk(cp.x, cp.z);
            }
            REACH_LOADED.put(p.getUUID(), done);
            if (done < order.size()) {
                if (say) p.sendSystemMessage(Chat.info("Loading the road's far end at " + t.name() + ": " + done + " of " + order.size() + " chunks (" + have + " ready)"));
                continue;
            }
            REACH_LOADED.remove(p.getUUID());
            it.remove();
            BlockPos door = Watchtowers.buildNow(level, t);
            if (door == null) {
                p.sendSystemMessage(Chat.error("REACH " + t.name() + ": the tower can't stand on its hilltop."));
                continue;
            }
            for (int seg = firstSeg; seg <= lastSeg; seg++) {
                s.done.remove(best.id() + ":" + seg);
                Result res = buildSegment(level, s, best, seg, true);
                RESULTS.put(best.id() + ":" + seg, res == Result.BUILT ? "built" : "skipped: " + lastSkip);
                s.done.add(best.id() + ":" + seg);
            }
            s.setDirty();
            p.sendSystemMessage(walkToDoor(p, level, t, door, cells));
        }
    }

    /**
     * Walks from 60 cells down the road to the tower's door: each block's standing height (in half blocks, a slab
     * counts half) may differ from the last by at most one block, with two blocks of room above.
     */
    private static Component walkToDoor(ServerPlayer p, ServerLevel level, Watchtowers.Tower t, BlockPos door, List<int[]> cells) {
        MinecraftServer server = level.getServer();
        Direction face = Watchtowers.facing(server, t);
        List<int[]> walk = new ArrayList<>();
        for (int i = Math.max(0, cells.size() - 60); i < cells.size(); i++) walk.add(new int[] {cells.get(i)[0], cells.get(i)[1]});
        for (int r = Watchtowers.ROAD_END; r >= 3; r--) walk.add(new int[] {t.x() + face.getStepX() * r, t.z() + face.getStepZ() * r});
        int prev = Integer.MIN_VALUE, step = 0;
        String bad = null;
        for (int[] c : walk) {
            // the first spot from just over its own ground (from the door's height it met treetops and gave up)
            int hint = prev == Integer.MIN_VALUE ? RoadKit.naturalTop(level, c[0], c[1]) + 3 : prev / 2 + 3;
            int st = standAt(level, c[0], c[1], hint);
            if (st == Integer.MIN_VALUE) {
                bad = "no room to stand at " + c[0] + " " + c[1];
                break;
            }
            if (prev != Integer.MIN_VALUE) {
                int d = Math.abs(st - prev);
                step = Math.max(step, d);
                if (d > 2) {
                    bad = "a step of " + (d / 2.0) + " blocks at " + c[0] + " " + (st / 2) + " " + c[1] + " (" + column(level, c)
                            + " | before " + column(level, walk.get(walk.indexOf(c) - 1)) + ")";
                    break;
                }
            }
            prev = st;
        }
        int[] e = cells.get(cells.size() - 1);
        float yaw = (float) Math.toDegrees(Math.atan2(-(t.x() - e[0]), t.z() - e[1]));
        int ey = RoadKit.naturalTop(level, e[0], e[1]) + 1;
        p.teleportTo(level, e[0] + 0.5 + face.getStepX() * 6, ey + 3, e[1] + 0.5 + face.getStepZ() * 6, yaw, 20f);
        if (bad == null && door.getY() * 2 - prev > 2) bad = "the steps end " + ((door.getY() * 2 - prev) / 2.0) + " blocks below the door";
        return Chat.info("REACH " + t.name() + ": " + (bad == null ? "walkable from the road to the door, " + walk.size() + " blocks, biggest step " + (step / 2.0)
                : "BLOCKED, " + bad) + " (door " + door.getX() + " " + door.getY() + " " + door.getZ() + "; " + RESULTS + ")");
    }

    /**
     * Twice the height a player stands at in this column, searching down from {@code fromY}: on the first block
     * with a top to stand on and two clear blocks above it (a bottom slab counts half), or MIN_VALUE.
     */
    private static int standAt(ServerLevel level, int x, int z, int fromY) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = fromY; y > fromY - 48; y--) {
            BlockState b = level.getBlockState(m.set(x, y, z));
            if (b.getCollisionShape(level, m).isEmpty()) continue;
            // no room over it (a doorway's lintel above the hint): keep looking lower
            if (!level.getBlockState(m.set(x, y + 1, z)).getCollisionShape(level, m).isEmpty()
                    || !level.getBlockState(m.set(x, y + 2, z)).getCollisionShape(level, m).isEmpty()) continue;
            boolean half = b.getBlock() instanceof net.minecraft.world.level.block.SlabBlock
                    && b.getValue(BlockStateProperties.SLAB_TYPE) == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM;
            return 2 * y + (half ? 1 : 2);
        }
        return Integer.MIN_VALUE;
    }

    /** The land of cells c0..c1 (plus a margin) is loaded, and no player stands within 24 blocks of it. */
    private static boolean loadedAndClear(ServerLevel level, List<int[]> cells, int c0, int c1) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = c0; i < c1; i++) {
            minX = Math.min(minX, cells.get(i)[0]);
            maxX = Math.max(maxX, cells.get(i)[0]);
            minZ = Math.min(minZ, cells.get(i)[1]);
            maxZ = Math.max(maxZ, cells.get(i)[1]);
        }
        for (int cx = (minX - 8) >> 4; cx <= (maxX + 8) >> 4; cx++) {
            for (int cz = (minZ - 8) >> 4; cz <= (maxZ + 8) >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
            }
        }
        for (ServerPlayer p : level.players()) {
            if (p.getX() > minX - 24 && p.getX() < maxX + 24 && p.getZ() > minZ - 24 && p.getZ() < maxZ + 24) return false;
        }
        return true;
    }

    /** Builds one stretch of a road if its land is loaded and no player stands close. {@code test} skips the player check. */
    static Result buildSegment(ServerLevel level, Saved saved, Road r, int seg, boolean test) {
        List<int[]> cells = cells(r);
        int n = cells.size();
        int from = seg * SEG, to = Math.min(n, from + SEG);
        if (from >= n) {
            lastSkip = "past the road's end";
            return Result.SKIPPED;
        }
        // a few cells of the neighbours on both sides, so the height runs on smoothly
        int c0 = Math.max(0, from - 8), c1 = Math.min(n, to + 8);
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = c0; i < c1; i++) {
            minX = Math.min(minX, cells.get(i)[0]);
            maxX = Math.max(maxX, cells.get(i)[0]);
            minZ = Math.min(minZ, cells.get(i)[1]);
            maxZ = Math.max(maxZ, cells.get(i)[1]);
        }
        for (int cx = (minX - 8) >> 4; cx <= (maxX + 8) >> 4; cx++) {
            for (int cz = (minZ - 8) >> 4; cz <= (maxZ + 8) >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) != null) continue;
                // an admin build or reach check loads what it needs (getChunkNow stayed null for land the reach check
                // had just loaded by hand, and the stretch was left unbuilt)
                if (!test) {
                    lastSkip = "land not loaded";
                    return Result.WAIT;
                }
                level.getChunk(cx, cz);
            }
        }
        if (!test) {
            for (ServerPlayer p : level.players()) {
                if (p.getX() > minX - PLAYER_GAP && p.getX() < maxX + PLAYER_GAP && p.getZ() > minZ - PLAYER_GAP && p.getZ() < maxZ + PLAYER_GAP) {
                    return Result.WAIT;
                }
            }
        }
        int m = c1 - c0;
        int[] nat = new int[m];
        boolean[] wet = new boolean[m];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int i = 0; i < m; i++) {
            int[] c = cells.get(c0 + i);
            nat[i] = RoadKit.naturalTop(level, c[0], c[1]);
            // a road laid before: the land it was cut into is the land beside the cut (an older build cut trenches
            // twenty deep through ridges, person 2026-12-19: "random holes I keep falling in")
            if (roadMade(level.getBlockState(new BlockPos(c[0], nat[i], c[1])))) {
                int sx = -Integer.signum(c[3]), sz = Integer.signum(c[2]);
                if (sx == 0 && sz == 0) sx = 1;
                int side = Math.min(RoadKit.naturalTop(level, c[0] + sx * 7, c[1] + sz * 7), RoadKit.naturalTop(level, c[0] - sx * 7, c[1] - sz * 7));
                if (side > nat[i] + CUT_MAX) nat[i] = side;
            }
            // water anywhere across the paved width (the centre alone let marsh pools through as a patchwork causeway)
            int px = -Integer.signum(c[3]), pz = Integer.signum(c[2]);
            if (px == 0 && pz == 0) px = 1;
            for (int k = -1; k <= 1 && !wet[i]; k++) wet[i] = RoadKit.waterTop(level, c[0] + px * k, c[1] + pz * k) != Integer.MIN_VALUE;
            lo = Math.min(lo, nat[i]);
            hi = Math.max(hi, nat[i]);
        }
        // someone's camp or build in the way: leave this stretch out. Not within 32 blocks of a town road's end, where
        // the town's own signpost and lantern posts stand (boot check 2026-12-18: the first stretch was skipped for them).
        // looked at close to the road only (4 blocks either side): a box around the whole stretch took in every
        // village, camp and outskirts place a diagonal road merely passes
        boolean fromTown = r.from().equals("Town");
        for (int i = from; i < to; i += 3) {
            int[] c = cells.get(i);
            if (fromTown && Math.hypot(c[0] - r.xs()[0], c[1] - r.zs()[0]) < 32) continue;
            // the far end's own signpost, and a tower and its steps, are ours
            if (Math.hypot(c[0] - r.xs()[r.xs().length - 1], c[1] - r.zs()[r.zs().length - 1]) < 20) continue;
            int y = nat[i - c0];
            if (OldLandSites.playerMade(level, new BoundingBox(c[0] - 4, y, c[1] - 4, c[0] + 4, y, c[1] + 4), y, y)) {
                lastSkip = "someone's build beside the road at " + c[0] + " " + y + " " + c[1];
                return Result.SKIPPED;
            }
        }
        // the height along the road follows the land like a village path: lightly smoothed, never more than two
        // blocks off the ground, one block at most from cell to cell. A gentle grade forced onto a steep hill dug a
        // trench ten blocks deep, and a step every block is a staircase (play test pictures 2026-12-18): steep land
        // is the route's job to avoid, and single steps get a stone slab so nobody has to jump.
        int[] h = new int[m];
        for (int i = 0; i < m; i++) {
            int sum = 0, cnt = 0;
            for (int k = Math.max(0, i - 2); k <= Math.min(m - 1, i + 2); k++) {
                sum += nat[k];
                cnt++;
            }
            int smooth = Math.max(nat[i] - 2, Math.min(nat[i] + 2, Math.round(sum / (float) cnt)));
            h[i] = wet[i] ? nat[i] : Math.max(smooth, level.getSeaLevel() - 1);
        }
        // meet the stretches already built before and after at the height they ended on
        Integer before = saved.heights.get(r.id() + ":" + (from - 1)), after = saved.heights.get(r.id() + ":" + to);
        if (before != null && from - 1 >= c0) h[from - 1 - c0] = before;
        if (after != null && to < c1) h[to - c0] = after;
        int pinA = before != null ? from - 1 - c0 : -1, pinB = after != null ? to - c0 : -1;
        // a road to a watchtower ends on the tower's steps, at their height (they lead on up to the door)
        boolean towerEnd = r.toKind().equals("tower") && to == n;
        if (towerEnd) {
            Watchtowers.Tower tw = towerNamed(level.getServer(), r.to());
            if (tw != null && !Watchtowers.isSkipped(level.getServer(), tw)) {
                if (!Watchtowers.isBuilt(level.getServer(), tw)) {
                    lastSkip = "waiting for " + tw.name() + " to be built";
                    return Result.WAIT;
                }
                int[] e = cells.get(n - 1);
                if (towerStone(level, e[0], e[1])) {
                    h[n - 1 - c0] = RoadKit.naturalTop(level, e[0], e[1]);
                    pinB = n - 1 - c0;
                }
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 1; i < m; i++) if (i != pinA && i != pinB) h[i] = Math.max(h[i - 1] - 1, Math.min(h[i - 1] + 1, h[i]));
            for (int i = m - 2; i >= 0; i--) if (i != pinA && i != pinB) h[i] = Math.max(h[i + 1] - 1, Math.min(h[i + 1] + 1, h[i]));
        }
        // never a deep cut or a tall bank: where the land climbs faster than a block a block for long, the passes
        // above dragged the road far under it and cut a trench as deep as the hill (holes players fell into). The
        // land wins there: a step bigger than a block is better than a pit (the route keeps such places rare).
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < m; i++) {
                if (i == pinA || i == pinB || wet[i]) continue;
                if (i > 0) h[i] = Math.max(h[i - 1] - 1, Math.min(h[i - 1] + 1, h[i]));
                h[i] = Math.max(nat[i] - CUT_MAX, Math.min(nat[i] + FILL_MAX, h[i]));
            }
        }
        // a step bigger than a block left (a short steep rise): dig and fill deeper there, up to CUT_HARD, so it is
        // walkable; the banks slope every cut back to the land one block a block, so even that is a dip, not a pit
        boolean stepLeft = false;
        for (int i = 1; i < m; i++) if (!wet[i] && !wet[i - 1] && Math.abs(h[i] - h[i - 1]) > 1) stepLeft = true;
        if (stepLeft) {
            for (int pass = 0; pass < 3; pass++) {
                for (int i = 1; i < m; i++) if (i != pinA && i != pinB && !wet[i]) h[i] = Math.max(h[i - 1] - 1, Math.min(h[i - 1] + 1, h[i]));
                for (int i = m - 2; i >= 0; i--) if (i != pinA && i != pinB && !wet[i]) h[i] = Math.max(h[i + 1] - 1, Math.min(h[i + 1] + 1, h[i]));
                for (int i = 0; i < m; i++) if (i != pinA && i != pinB && !wet[i]) h[i] = Math.max(nat[i] - CUT_HARD, Math.min(nat[i] + CUT_HARD, h[i]));
            }
        }
        for (int i = 0; i < m; i++) if (!wet[i]) lastCut = Math.max(lastCut, nat[i] - h[i]);
        // a half step: the cell below a one-block step gets a slab when the cell before it is level with it
        boolean[] half = new boolean[m];
        for (int i = 0; i < m; i++) {
            if (wet[i]) continue;
            boolean upNext = i + 1 < m && h[i + 1] == h[i] + 1 && !wet[i + 1], upPrev = i > 0 && h[i - 1] == h[i] + 1 && !wet[i - 1];
            boolean flatPrev = i == 0 || h[i - 1] == h[i], flatNext = i + 1 >= m || h[i + 1] == h[i];
            half[i] = (upNext && flatPrev && i > 0) || (upPrev && flatNext && i + 1 < m);
        }
        // steeper than that (a step every cell): the upper cell of each step is a stone stair facing up the slope
        Direction[] stair = new Direction[m];
        for (int i = 0; i + 1 < m; i++) {
            if (Math.abs(h[i + 1] - h[i]) != 1 || wet[i] || wet[i + 1]) continue;
            int low = h[i] < h[i + 1] ? i : i + 1, high = low == i ? i + 1 : i;
            if (half[low]) continue;
            int dx = cells.get(c0 + high)[0] - cells.get(c0 + low)[0], dz = cells.get(c0 + high)[1] - cells.get(c0 + low)[1];
            if (dx != 0 && dz != 0) {
                // a diagonal step: face the way the road as a whole is heading
                int[] dir = cells.get(c0 + high);
                int sx = high > low ? dir[2] : -dir[2], sz = high > low ? dir[3] : -dir[3];
                if (Math.abs(sx) >= Math.abs(sz)) dz = 0;
                else dx = 0;
            }
            stair[high] = dx > 0 ? Direction.EAST : dx < 0 ? Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        saved.heights.put(r.id() + ":" + from, h[from - c0]);
        saved.heights.put(r.id() + ":" + (to - 1), h[to - 1 - c0]);

        MinecraftServer server = level.getServer();
        // the paved width of the whole road, not only this stretch: banks and edges never cut into or pile onto road
        // already laid (the stretch before, or the same road where it bends back), which left steps at the joins
        Set<Long> core = new HashSet<>();
        for (int i = 0; i < n; i++) {
            int[] c = cells.get(i);
            int px = -Integer.signum(c[3]), pz = Integer.signum(c[2]);
            if (px == 0 && pz == 0) px = 1;
            for (int k = -1; k <= 1; k++) core.add(BlockPos.asLong(c[0] + px * k, 0, c[1] + pz * k));
        }
        lastPath = lastBridge = lastFord = lastLamps = lastSigns = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        // the banks beside the road, gathered first: column -> {road height, blocks out}. A diagonal road's sideways
        // steps skip every other column, which left one-wide pillars standing between the cut ones (person
        // 2026-12-19 by the Fallen Keep: "awful generation"), so the columns between two steps count too.
        Map<Long, int[]> banks = new HashMap<>();
        for (int i = from; i < to; i++) {
            int[] c = cells.get(i);
            int y = h[i - c0];
            boolean water = wet[i - c0];
            int px = -Integer.signum(c[3]), pz = Integer.signum(c[2]);
            if (px == 0 && pz == 0) px = 1;
            if (water) continue;   // the bridges go up after the dry road, below
            for (int k = -BANK; k <= BANK; k++) {
                int x = c[0] + px * k, z = c[1] + pz * k;
                int a = Math.abs(k);
                if (a >= 3) {
                    bank(banks, x, z, y, a - 2);
                    if (px != 0 && pz != 0) {
                        int back = k > 0 ? 1 : -1;
                        bank(banks, x - px * back, z, y, a - 2);
                        bank(banks, x, z - pz * back, y, a - 2);
                    }
                    continue;
                }
                if (a >= 2 && core.contains(BlockPos.asLong(x, 0, z))) continue;
                if (!free(level, server, p.set(x, y, z))) continue;
                if (towerStone(level, x, z)) continue;   // a tower's own steps stay (the stretch before the last reaches them too)
                if (a <= 1) lay(level, x, z, y, false, false, half[i - c0], stair[i - c0]);
                else edge(level, x, z, y, false);
            }
            if (i > 0 && i % LAMP_EVERY == 0 && !water) {
                int side = (i / LAMP_EVERY) % 2 == 0 ? 1 : -1;
                lamp(level, server, c[0] + px * side * 3, c[1] + pz * side * 3);
            }
        }
        // the banks: sloped one block per block out (BANK reaches past CUT_MAX, so no cut leaves a wall)
        for (Map.Entry<Long, int[]> e : banks.entrySet()) {
            long key = e.getKey();
            int x = BlockPos.getX(key), z = BlockPos.getZ(key), y = e.getValue()[0], d = e.getValue()[1];
            if (core.contains(BlockPos.asLong(x, 0, z))) continue;
            if (!free(level, server, p.set(x, y, z))) continue;
            if (towerStone(level, x, z)) continue;
            shoulder(level, x, z, y, d);
        }
        // what is left: a column 3+ above three of its four neighbours is a spike the road's work made or missed
        for (long key : banks.keySet()) {
            int x = BlockPos.getX(key), z = BlockPos.getZ(key);
            if (core.contains(BlockPos.asLong(x, 0, z))) continue;
            int top = RoadKit.naturalTop(level, x, z), lower = 0;
            if (top - RoadKit.naturalTop(level, x + 1, z) >= 3) lower++;
            if (top - RoadKit.naturalTop(level, x - 1, z) >= 3) lower++;
            if (top - RoadKit.naturalTop(level, x, z + 1) >= 3) lower++;
            if (top - RoadKit.naturalTop(level, x, z - 1) >= 3) lower++;
            if (lower >= 3) lastPillars++;
        }
        // timber bridges over the water crossings, with stair ramps up from the banks (RoadKit.bridge)
        List<int[]> side = sideways(cells);
        for (int[] run : RoadKit.crossings(level, side, c0, c1, 1)) {
            if (run[1] < from || run[0] >= to) continue;
            if (RoadKit.bridge(level, side, run[0], run[1], 1, (x, z) -> free(level, server, new BlockPos(x, RoadKit.naturalTop(level, x, z), z)))
                    != Integer.MIN_VALUE) lastBridge += run[1] - run[0] + 1;
        }
        // last, what is really there: wherever two paved cells in a row still differ by two blocks or more (the
        // road crossing its own earlier cells, a neighbour's work), the lower one is built up to a block below
        evenSteps(level, server, cells, from, to);
        // a signpost near each end of the road: where it goes and how far
        int len = r.length();
        if (from <= 6 && 6 < to && n > 40) signpost(level, server, cells.get(6), true, r.to(), len);
        if (from <= n - 7 && n - 7 < to && n > 40) signpost(level, server, cells.get(n - 7), false, r.from(), len);
        return Result.BUILT;
    }

    /** The road's cells as x, z and the sideways step across it (what RoadKit's bridges take). */
    static List<int[]> sideways(List<int[]> cells) {
        List<int[]> out = new ArrayList<>(cells.size());
        for (int[] c : cells) {
            int px = -Integer.signum(c[3]), pz = Integer.signum(c[2]);
            if (px == 0 && pz == 0) px = 1;
            out.add(new int[] {c[0], c[1], px, pz});
        }
        return out;
    }

    /** A block a road lays on top: path, stone steps and slabs. */
    static boolean roadMade(BlockState s) {
        return s.is(Blocks.DIRT_PATH) || s.is(Blocks.COBBLESTONE_STAIRS) || s.is(Blocks.MOSSY_COBBLESTONE_STAIRS)
                || s.is(Blocks.COBBLESTONE_SLAB) || s.is(Blocks.MOSSY_COBBLESTONE_SLAB);
    }

    /** The top of a column is a watchtower's stone steps (Watchtowers.approach). */
    static boolean towerStone(ServerLevel level, int x, int z) {
        BlockState s = level.getBlockState(new BlockPos(x, RoadKit.naturalTop(level, x, z), z));
        return s.is(Blocks.STONE_BRICKS) || s.is(Blocks.MOSSY_STONE_BRICKS) || s.is(Blocks.STONE_BRICK_STAIRS);
    }

    @Nullable
    static Watchtowers.Tower towerNamed(MinecraftServer server, String name) {
        for (Watchtowers.Tower t : Watchtowers.towers(server)) if (t.name().equals(name)) return t;
        return null;
    }

    static boolean nearAny(List<BlockPos> spots, int x, int z, int r) {
        for (BlockPos c : spots) {
            if (Math.abs(c.getX() - x) <= r && Math.abs(c.getZ() - z) <= r && Math.hypot(c.getX() - x, c.getZ() - z) <= r) return true;
        }
        return false;
    }

    static boolean nearCave(int x, int z, int r) {
        for (BlockPos c : caveSpots) {
            if (Math.abs(c.getX() - x) <= r && Math.abs(c.getZ() - z) <= r && Math.hypot(c.getX() - x, c.getZ() - z) <= r) return true;
        }
        return false;
    }

    /** A cave entrance's own stonework (its stairway, walls and steps): never filled, paved over or built on. */
    private static boolean caveWork(BlockState s) {
        return s.is(Blocks.STONE_BRICK_STAIRS) || s.is(Blocks.MOSSY_STONE_BRICK_STAIRS) || s.is(Blocks.STONE_BRICKS)
                || s.is(Blocks.MOSSY_STONE_BRICKS) || s.is(Blocks.CRACKED_STONE_BRICKS) || s.is(Blocks.DEEPSLATE_BRICKS)
                || s.is(Blocks.DEEPSLATE_TILES) || s.is(Blocks.CRACKED_DEEPSLATE_BRICKS);
    }

    /** Cave stonework in the column at x z from 6 below y to 2 above it, or one block to any side of it. */
    private static boolean nearCaveWork(ServerLevel level, BlockPos pos) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -6; dy <= 2; dy++) {
                    if (caveWork(level.getBlockState(m.set(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz)))) return true;
                }
            }
        }
        return false;
    }

    /**
     * Not claimed by a clan, the town or a protected zone, not inside a piece of a generated structure (a village
     * house, a wild site), and not on or beside a cave entrance's stairway.
     */
    private static boolean free(ServerLevel level, MinecraftServer server, BlockPos pos) {
        if (Land.ownerAt(server, level.dimension(), pos) != null) return false;
        if (nearCave(pos.getX(), pos.getZ(), CAVE_KEEP_OUT) && nearCaveWork(level, pos)) return false;
        // inside a piece of a structure, not merely in a chunk some structure touches: hasAnyStructureAt is true for
        // every chunk over a mineshaft, which left 56 cells of the first test road unbuilt
        var sm = level.structureManager();
        for (var s : sm.getAllStructuresAt(pos).keySet()) {
            if (sm.getStructureWithPieceAt(pos, s).isValid()) return false;
        }
        return true;
    }

    /** One road column at height y: the land cut or filled to it and paved; planks over water, gravel in a ford. */
    private static void lay(ServerLevel level, int x, int z, int y, boolean bridge, boolean ford, boolean half, @Nullable Direction stair) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        int nat = RoadKit.naturalTop(level, x, z);
        boolean water = !level.getFluidState(m.setY(nat)).isEmpty();
        if (bridge || water) {
            int top = Math.max(y, nat);
            boolean shallow = ford || (water && level.getFluidState(m.setY(nat - 1)).isEmpty());
            RoadKit.set(level, m.setY(top), shallow ? Blocks.GRAVEL.defaultBlockState() : Blocks.SPRUCE_PLANKS.defaultBlockState());
            RoadKit.clearAbove(level, x, top, z, 4);
            if (shallow) lastFord++;
            else lastBridge++;
            return;
        }
        for (int yy = nat + 1; yy < y; yy++) RoadKit.set(level, m.setY(yy), Blocks.DIRT.defaultBlockState());
        if (nat < y) RoadKit.set(level, m.setY(y - 1), Blocks.DIRT.defaultBlockState());
        if (stair != null) {
            RoadKit.set(level, m.setY(y), ((hash(x, z) & 3) == 0 ? Blocks.MOSSY_COBBLESTONE_STAIRS : Blocks.COBBLESTONE_STAIRS).defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, stair));
            RoadKit.clearAbove(level, x, y, z, Math.max(4, nat - y + 4));
            lastPath++;
            return;
        }
        if (half) {
            // a worn stone half step up to the next cell (a path block under a slab would turn to dirt anyway)
            RoadKit.set(level, m.setY(y), Blocks.COARSE_DIRT.defaultBlockState());
            RoadKit.clearAbove(level, x, y, z, Math.max(4, nat - y + 4));
            RoadKit.set(level, m.setY(y + 1), ((hash(x, z) & 3) == 0 ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.COBBLESTONE_SLAB).defaultBlockState());
            lastPath++;
            return;
        }
        RoadKit.set(level, m.setY(y), Blocks.DIRT_PATH.defaultBlockState());
        RoadKit.clearAbove(level, x, y, z, Math.max(4, nat - y + 4));
        lastPath++;
    }

    /** The road's ragged edge in the land's own look (half the columns), or a bridge's rail. */
    private static void edge(ServerLevel level, int x, int z, int y, boolean rail) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        int nat = RoadKit.naturalTop(level, x, z);
        boolean water = !level.getFluidState(m.setY(nat)).isEmpty();
        if (rail || water) {
            if (!rail) return;
            int top = Math.max(y, nat);
            RoadKit.set(level, m.setY(top), Blocks.SPRUCE_PLANKS.defaultBlockState());
            RoadKit.set(level, m.setY(top + 1), Blocks.SPRUCE_FENCE.defaultBlockState());
            return;
        }
        int hash = hash(x, z);
        if ((hash & 1) == 0) {
            shoulder(level, x, z, y, 0);
            return;
        }
        for (int yy = nat + 1; yy < y; yy++) RoadKit.set(level, m.setY(yy), Blocks.DIRT.defaultBlockState());
        int r = (hash >>> 1) % 4;
        BlockState s;
        if (level.getBiome(m.setY(y)).is(BiomeTags.IS_FOREST)) {
            s = (r < 2 ? Blocks.COBBLESTONE : r == 2 ? Blocks.MOSSY_COBBLESTONE : Blocks.COARSE_DIRT).defaultBlockState();
        } else {
            s = (r < 2 ? Blocks.COARSE_DIRT : r == 2 ? Blocks.GRAVEL : Blocks.PACKED_MUD).defaultBlockState();
        }
        RoadKit.set(level, m.setY(y), s);
        RoadKit.clearAbove(level, x, y, z, Math.max(4, nat - y + 4));
    }

    /** Notes a bank column, keeping the one nearest the road when several cells reach it. */
    private static void bank(Map<Long, int[]> banks, int x, int z, int y, int d) {
        long key = BlockPos.asLong(x, 0, z);
        int[] was = banks.get(key);
        if (was == null || d < was[1]) banks.put(key, new int[] {y, d});
    }

    /** A column d blocks out from the road's edge: cut down to at most y + d or filled to at least y - d, grass on top. */
    private static void shoulder(ServerLevel level, int x, int z, int y, int d) {
        int nat = RoadKit.naturalTop(level, x, z);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, nat, z);
        if (!level.getFluidState(m).isEmpty()) return;
        int target = nat > y + d ? y + d : nat < y - d ? y - d : nat;
        if (target == nat) return;
        for (int yy = nat; yy < target; yy++) RoadKit.set(level, m.setY(yy), Blocks.DIRT.defaultBlockState());
        RoadKit.set(level, m.setY(target), Blocks.GRASS_BLOCK.defaultBlockState());
        RoadKit.clearAbove(level, x, target, z, Math.max(nat - target, 0) + 8);
    }

    /** A lantern on a dark oak post beside the road. */
    private static void lamp(ServerLevel level, MinecraftServer server, int x, int z) {
        int y = RoadKit.naturalTop(level, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.getFluidState(base).isEmpty() || !free(level, server, base)) return;
        RoadKit.clearAbove(level, x, y, z, 5);
        for (int i = 1; i <= 3; i++) RoadKit.set(level, base.above(i), Blocks.DARK_OAK_FENCE.defaultBlockState());
        RoadKit.set(level, base.above(4), Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, false));
        lastLamps++;
    }

    /**
     * A signpost beside the road: a log post with a lantern and one sign, read by someone walking the road toward
     * {@code name} ({@code forward}: along the road's heading, else against it).
     */
    private static void signpost(ServerLevel level, MinecraftServer server, int[] cell, boolean forward, String name, int blocks) {
        int px = -Integer.signum(cell[3]), pz = Integer.signum(cell[2]);
        if (px == 0 && pz == 0) px = 1;
        int x = cell[0] + px * 3, z = cell[1] + pz * 3;
        int y = RoadKit.naturalTop(level, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.getFluidState(base).isEmpty() || !free(level, server, base)) return;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) RoadKit.clearAbove(level, x + dx, y, z + dz, 5);
        for (int i = 1; i <= 3; i++) RoadKit.set(level, base.above(i), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
        RoadKit.set(level, base.above(4), Blocks.LANTERN.defaultBlockState());
        // the walker heads along (or against) the road: the sign hangs on the side of the post that faces them
        int hx = forward ? cell[2] : -cell[2], hz = forward ? cell[3] : -cell[3];
        Direction heading = Math.abs(hx) >= Math.abs(hz) ? (hx >= 0 ? Direction.EAST : Direction.WEST) : (hz >= 0 ? Direction.SOUTH : Direction.NORTH);
        Direction face = heading.getOpposite();
        String shortName = name.length() > 15 ? name.substring(0, 15) : name;
        RoadKit.sign(level, base.above(2).relative(face), face, List.of("This road leads to", shortName, blocks + " blocks", ""));
        lastSigns++;
    }

    private static int hash(int x, int z) {
        int h = x * 73428767 ^ z * 912931;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        return (h ^ (h >>> 15)) & 0x7fffffff;
    }

    // ------------------------------------------------------------ admin, boot check

    public static Component adminInfo(ServerPlayer p) {
        Saved s = Saved.get(p.server);
        if (!s.planned) return Chat.info("Wild roads: not planned yet (needs the town placed and the watchtowers planned).");
        int total = 0;
        for (Road r : s.roads) total += r.length();
        return Chat.info("Wild roads: " + s.roads.size() + " roads, " + total + " blocks, " + s.done.size() + " stretches built or skipped.");
    }

    /** Plans if needed, builds the start of the road nearest the operator and puts them on it. Prints "ROAD ...". */
    public static Component adminBuild(ServerPlayer p) {
        // the plan and the land are made in the background and the road built when both are there: doing it inside
        // the command can freeze the server long enough to time the player out (as the tower build did)
        MinecraftServer server = p.server;
        if (!Saved.get(server).planned && RoadKit.roadEnds(server).isEmpty()) return Chat.error("No town roads to start from: place the town first.");
        ADMIN_BUILDS.put(p.getUUID(), new int[] {0});
        return Chat.info("Planning the roads and loading the land...");
    }

    /** Operators waiting for /kingdom admin wild roads build: player -> {1 once this request started a plan}. */
    private static final Map<UUID, int[]> ADMIN_BUILDS = new HashMap<>();

    private static void tickAdminBuilds(MinecraftServer server) {
        tickReach(server);
        if (ADMIN_BUILDS.isEmpty()) return;
        ServerLevel level = server.overworld();
        Saved s = Saved.get(server);
        boolean say = tick % 100 == 0;
        for (var it = ADMIN_BUILDS.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            if (!s.planned) {
                if (planning) {
                    if (say) p.sendSystemMessage(Chat.info("Still planning the roads (" + planProgress + ")..."));
                } else if (!Watchtowers.planned(server)) {
                    Watchtowers.towers(server);
                    if (say) p.sendSystemMessage(Chat.info("Waiting for the watchtower plan (roads lead to the towers)..."));
                } else if (e.getValue()[0] == 0) {
                    e.getValue()[0] = 1;
                    startPlan(server);
                } else {
                    it.remove();
                    p.sendSystemMessage(Chat.error("No wild roads were planned (no tower or gate within " + MAX_EDGE + " blocks of a town road)."));
                }
                continue;
            }
            Road best = null;
            double bd = Double.MAX_VALUE;
            for (Road r : s.roads) {
                double d = Math.hypot(r.xs()[0] - p.getX(), r.zs()[0] - p.getZ());
                if (d < bd) {
                    bd = d;
                    best = r;
                }
            }
            if (best == null) {
                it.remove();
                p.sendSystemMessage(Chat.error("No wild roads were planned (no tower or gate within " + MAX_EDGE + " blocks of a town road)."));
                continue;
            }
            List<int[]> cells = cells(best);
            int segs = Math.min(3, (cells.size() + SEG - 1) / SEG);
            Set<Long> need = new HashSet<>();
            for (int i = 0; i < Math.min(cells.size(), segs * SEG + 8); i++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) need.add(ChunkPos.asLong((cells.get(i)[0] >> 4) + dx, (cells.get(i)[1] >> 4) + dz));
            }
            int have = 0;
            for (long c : need) {
                ChunkPos cp = new ChunkPos(c);
                level.getChunkSource().addRegionTicket(TicketType.POST_TELEPORT, cp, 1, p.getId());
                if (level.getChunkSource().getChunkNow(cp.x, cp.z) != null) have++;
            }
            if (have < need.size()) {
                if (say) p.sendSystemMessage(Chat.info("Loading the land along the road to " + best.to() + ": " + have + " of " + need.size() + " chunks"));
                continue;
            }
            it.remove();
            p.sendSystemMessage(finishAdminBuild(p, level, s, best, cells, segs));
        }
    }

    private static Component finishAdminBuild(ServerPlayer p, ServerLevel level, Saved s, Road best, List<int[]> cells, int segs) {
        StringBuilder what = new StringBuilder();
        lastCut = lastPillars = 0;
        for (int seg = 0; seg < segs; seg++) {
            String key = best.id() + ":" + seg;
            if (!s.done.contains(key)) {
                Result res = buildSegment(level, s, best, seg, true);
                RESULTS.put(key, res == Result.BUILT ? "built (" + (lastPath + lastBridge + lastFord) + " blocks)" : "skipped: " + lastSkip);
                s.done.add(key);
            }
            what.append(seg == 0 ? "" : "; ").append("stretch ").append(seg + 1).append(' ').append(RESULTS.getOrDefault(key, "done before this start"));
        }
        s.setDirty();
        // what is really there: the paved cells of these stretches and the biggest step between two of them
        // heights are counted in half blocks (a slab is a half step)
        int n = Math.min(cells.size(), segs * SEG), paved = 0, step = 0, jumps = 0, halves = 0, prev = Integer.MIN_VALUE, first = -1;
        int[] ys = new int[n];
        int blocked = 0;
        String blocker = "", stepAt = "";
        for (int i = 0; i < n; i++) {
            ys[i] = pavedTop(level, cells.get(i)[0], cells.get(i)[1]);
            if (ys[i] == Integer.MIN_VALUE) {
                prev = Integer.MIN_VALUE;
                // land the road may not touch: someone's, the town's, or a generated structure
                BlockPos at0 = new BlockPos(cells.get(i)[0], RoadKit.naturalTop(level, cells.get(i)[0], cells.get(i)[1]), cells.get(i)[1]);
                if (!free(level, p.server, at0)) {
                    blocked++;
                    if (blocker.isEmpty()) {
                        Land.Owner o = Land.ownerAt(p.server, level.dimension(), at0);
                        blocker = (o != null ? o.label() : "a generated structure") + " at " + at0.getX() + " " + at0.getZ();
                    }
                }
                continue;
            }
            paved++;
            if (first < 0 && i >= 2 && ys[i] % 2 == 0) first = i;
            if (prev != Integer.MIN_VALUE) {
                int d = Math.abs(ys[i] - prev);
                if (d > step) stepAt = cells.get(i)[0] + " " + ys[i] / 2 + " " + cells.get(i)[1] + " (cell " + i + ": "
                        + column(level, cells.get(i)) + " | before " + column(level, cells.get(i - 1)) + ")";
                step = Math.max(step, d);
                // a stair block as the upper cell is a ramp, not a jump
                int[] up = cells.get(ys[i] > prev ? i : i - 1);
                BlockState top = level.getBlockState(new BlockPos(up[0], Math.max(ys[i], prev) / 2 - 1, up[1]));
                boolean ramp = top.is(Blocks.COBBLESTONE_STAIRS) || top.is(Blocks.MOSSY_COBBLESTONE_STAIRS) || top.is(Blocks.SPRUCE_STAIRS);
                if (d >= 2 && !ramp) jumps++;
                else if (d >= 1) halves++;
            }
            prev = ys[i];
        }
        int at = first < 0 ? Math.min(n - 1, 2) : first;
        int[] c = cells.get(at), ahead = cells.get(Math.min(cells.size() - 1, at + 28));
        int y = first < 0 ? RoadKit.naturalTop(level, c[0], c[1]) + 1 : ys[at] / 2;
        float yaw = (float) Math.toDegrees(Math.atan2(-(ahead[0] - c[0]), ahead[1] - c[1]));
        p.teleportTo(level, c[0] + 0.5, y, c[1] + 0.5, yaw, 12f);
        return Chat.info("ROAD " + best.from() + " to " + best.to() + ", " + best.length() + " blocks, start " + c[0] + " " + y + " " + c[1]
                + ", paved " + paved + " of " + (n - blocked) + " cells, blocked " + blocked + (blocked > 0 ? " by " + blocker : "")  + ", biggest step " + (step / 2.0) + ", jumps " + jumps + ", half steps and stairs " + halves
                + ", deepest cut " + lastCut + ", pillars " + lastPillars + (step > 2 ? ", step at " + stepAt : "") + " (" + ROUTES.getOrDefault(best.id(), "route planned before this start") + "; " + what + ")");
    }

    /**
     * Twice the height of the top of the road surface in this column (path, bridge planks, ford gravel, or a slab half
     * step), or Integer.MIN_VALUE where there is no road.
     */
    /** Raises the lower of two neighbouring paved cells to one block under the other, until no 2-block step is left. */
    private static void evenSteps(ServerLevel level, MinecraftServer server, List<int[]> cells, int from, int to) {
        for (int pass = 0; pass < 4; pass++) {
            boolean changed = false;
            for (int i = Math.max(1, from); i < Math.min(cells.size(), to); i++) {
                int[] a = cells.get(i - 1), b = cells.get(i);
                int ya = pavedTop(level, a[0], a[1]), yb = pavedTop(level, b[0], b[1]);
                if (ya == Integer.MIN_VALUE || yb == Integer.MIN_VALUE || Math.abs(ya - yb) < 4) continue;
                int[] low = ya < yb ? a : b;
                int target = (Math.max(ya, yb) - 4) / 2;   // half blocks: the path block that stands a block under the other
                int px = -Integer.signum(low[3]), pz = Integer.signum(low[2]);
                if (px == 0 && pz == 0) px = 1;
                for (int k = -1; k <= 1; k++) {
                    int x = low[0] + px * k, z = low[1] + pz * k;
                    BlockPos at = new BlockPos(x, target, z);
                    if (!free(level, server, at) || towerStone(level, x, z)) continue;
                    int nat = RoadKit.naturalTop(level, x, z);
                    for (int y = nat + 1; y < target; y++) RoadKit.set(level, new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState());
                    RoadKit.set(level, at, Blocks.DIRT_PATH.defaultBlockState());
                    RoadKit.clearAbove(level, x, target, z, 4);
                }
                changed = true;
            }
            if (!changed) return;
        }
    }

    /** The top few blocks of a road cell's column, for a report: "y name, ..." from the surface down. */
    private static String column(ServerLevel level, int[] c) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, c[0], c[1]);
        StringBuilder b = new StringBuilder(c[0] + " " + c[1] + ":");
        for (int y = top, k = 0; y > top - 12 && k < 4; y--) {
            BlockState st = level.getBlockState(m.set(c[0], y, c[1]));
            if (st.isAir()) continue;
            b.append(' ').append(y).append(' ').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath());
            k++;
        }
        return b.toString();
    }

    private static int pavedTop(ServerLevel level, int x, int z) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        for (int y = top; y > top - 24; y--) {
            BlockState b = level.getBlockState(m.set(x, y, z));
            if (b.is(Blocks.COBBLESTONE_SLAB) || b.is(Blocks.MOSSY_COBBLESTONE_SLAB)) return 2 * y + 1;
            if (b.is(Blocks.DIRT_PATH) || b.is(Blocks.SPRUCE_PLANKS) || b.is(Blocks.GRAVEL) || b.is(Blocks.COBBLESTONE_STAIRS)
                    || b.is(Blocks.MOSSY_COBBLESTONE_STAIRS) || b.is(Blocks.SPRUCE_STAIRS)) return 2 * y + 2;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * Boot check: from the town's road ends a network is planned (every road's points close together, none through the
     * town); the first road's first stretch builds as a path you can walk: one block up or down at most from cell to
     * cell, a signpost at its start. Null when fine (also when the town has no roads to start from).
     */
    @Nullable
    static String selfTest(ServerLevel level, List<Watchtowers.Tower> towers) {
        MinecraftServer server = level.getServer();
        List<Node> nodes = new ArrayList<>();
        for (RoadKit.End e : RoadKit.roadEnds(server)) nodes.add(new Node("Town", "end", e.x(), e.z()));
        if (nodes.isEmpty()) {
            KingdomCore.LOGGER.info("Wild roads check skipped: no town roads in this world");
            return null;
        }
        for (Watchtowers.Tower t : towers) nodes.add(new Node(t.name(), "tower", t.x(), t.z()));
        BlockPos town = RoadKit.townMiddle(server);
        List<Road> plan = plan(level, nodes, town);
        if (plan.isEmpty()) return "no road planned from " + (nodes.size() - towers.size()) + " town road ends to " + towers.size() + " towers";
        for (Road r : plan) {
            if (r.xs().length < 2) return "road to " + r.to() + " has no length";
            for (int i = 0; i + 1 < r.xs().length; i++) {
                double d = Math.hypot(r.xs()[i + 1] - r.xs()[i], r.zs()[i + 1] - r.zs()[i]);
                if (d > STEP * 3) return "road to " + r.to() + " jumps " + (int) d + " blocks between two points";
                if (town != null && i > 1 && Math.hypot(r.xs()[i] - town.getX(), r.zs()[i] - town.getZ()) < TOWN_KEEP_OUT - STEP * 2) {
                    return "road to " + r.to() + " runs through the town's land at " + r.xs()[i] + " " + r.zs()[i];
                }
            }
        }
        Saved s = Saved.get(server);
        List<Road> savedRoads = new ArrayList<>(s.roads);
        boolean savedPlanned = s.planned;
        Set<String> savedDone = new HashSet<>(s.done);
        Map<String, Integer> savedHeights = new HashMap<>(s.heights);
        try {
            s.roads.clear();
            for (Road pr : plan) {
                Watchtowers.Tower pt = pr.toKind().equals("tower") ? towerNamed(server, pr.to()) : null;
                Road nr = pt == null ? null : leadIn(server, pr, pt);
                s.roads.add(nr == null ? pr : nr);
            }
            CELLS.clear();
            Road r = s.roads.get(0);
            List<int[]> cells = cells(r);
            int to = Math.min(cells.size(), SEG);
            for (int i = 0; i < Math.min(cells.size(), to + 8); i++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.getChunk((cells.get(i)[0] >> 4) + dx, (cells.get(i)[1] >> 4) + dz);
            }
            Result res = buildSegment(level, s, r, 0, true);
            if (res != Result.BUILT) return "the first stretch of the road to " + r.to() + " didn't build (" + res + ")";
            int laid = lastPath + lastBridge + lastFord;
            if (laid < to * 2) return "the first stretch laid only " + laid + " road blocks for " + to + " cells";
            if (cells.size() > 40 && lastSigns < 1) return "no signpost at the start of the road to " + r.to();
            int prev = Integer.MIN_VALUE, walked = 0;
            for (int i = 0; i < to; i++) {
                int[] c = cells.get(i);
                int y = RoadKit.naturalTop(level, c[0], c[1]);
                if (!free(level, server, new BlockPos(c[0], y, c[1]))) {
                    prev = Integer.MIN_VALUE;
                    continue;
                }
                BlockState top = level.getBlockState(new BlockPos(c[0], y, c[1]));
                if (!(RoadKit.isRoadTop(top) || top.is(Blocks.COBBLESTONE_STAIRS) || top.is(Blocks.MOSSY_COBBLESTONE_STAIRS)
                        || top.is(Blocks.COBBLESTONE_SLAB) || top.is(Blocks.MOSSY_COBBLESTONE_SLAB))) {
                    return "road cell " + i + " at " + c[0] + " " + y + " " + c[1] + " is " + top.getBlock().getName().getString() + ", not road";
                }
                if (prev != Integer.MIN_VALUE && Math.abs(y - prev) > 1) return "the road steps " + Math.abs(y - prev) + " blocks at " + c[0] + " " + y + " " + c[1];
                prev = y;
                walked++;
            }
            KingdomCore.LOGGER.info("Wild roads check: {} roads planned, first stretch {} cells walked ({} path, {} bridge, {} ford, {} lamps)",
                    plan.size(), walked, lastPath, lastBridge, lastFord, lastLamps);
        } finally {
            s.roads.clear();
            s.roads.addAll(savedRoads);
            s.planned = savedPlanned;
            s.done.clear();
            s.done.addAll(savedDone);
            s.heights.clear();
            s.heights.putAll(savedHeights);
            CELLS.clear();
        }
        return null;
    }

    // ------------------------------------------------------------ saved

    static final class Saved extends SavedData {
        static final String FILE = "kingdom_core_wild_roads";
        final List<Road> roads = new ArrayList<>();
        /** Stretches built or skipped: "roadId:stretch". */
        final Set<String> done = new HashSet<>();
        /** The road height at the first and last cell of each built stretch: "roadId:cell". */
        final Map<String, Integer> heights = new HashMap<>();
        boolean planned;
        /** One-time fix of the roads' flat water crossings into bridges: stretches done ("t0:3" town, "w12:1" wild). */
        final Set<String> bridgeFix = new HashSet<>();
        boolean bridgesFixed;
        /** Roads to towers carried on to the foot of the door's steps (fixTowerEnds). */
        boolean towerEnds;
        /** Roads to towers come straight in along the door's line (fixTowerEnds, second version). */
        boolean towerLeadIn;
        /** Stretches being laid again once (trench fix), until they are. */
        final Set<String> rebuild = new HashSet<>();
        boolean trenchesChecked;

        static Saved get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Saved::new, Saved::load, null), FILE);
        }

        static Saved load(CompoundTag tag, HolderLookup.Provider lookup) {
            Saved s = new Saved();
            s.planned = tag.getBoolean("planned");
            ListTag roads = tag.getList("roads", Tag.TAG_COMPOUND);
            for (int i = 0; i < roads.size(); i++) {
                CompoundTag r = roads.getCompound(i);
                s.roads.add(new Road(r.getInt("id"), r.getString("from"), r.getString("to"), r.getString("toKind"),
                        r.getIntArray("xs"), r.getIntArray("zs")));
            }
            ListTag done = tag.getList("done", Tag.TAG_STRING);
            for (int i = 0; i < done.size(); i++) s.done.add(done.getString(i));
            CompoundTag heights = tag.getCompound("heights");
            for (String k : heights.getAllKeys()) s.heights.put(k, heights.getInt(k));
            s.bridgesFixed = tag.getBoolean("bridgesFixed");
            s.towerEnds = tag.getBoolean("towerEnds");
            s.towerLeadIn = tag.getBoolean("towerLeadIn");
            s.trenchesChecked = tag.getBoolean("trenchesChecked");
            ListTag rb = tag.getList("rebuild", Tag.TAG_STRING);
            for (int i = 0; i < rb.size(); i++) s.rebuild.add(rb.getString(i));
            ListTag fix = tag.getList("bridgeFix", Tag.TAG_STRING);
            for (int i = 0; i < fix.size(); i++) s.bridgeFix.add(fix.getString(i));
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
            tag.putBoolean("planned", planned);
            ListTag list = new ListTag();
            for (Road r : roads) {
                CompoundTag t = new CompoundTag();
                t.putInt("id", r.id());
                t.putString("from", r.from());
                t.putString("to", r.to());
                t.putString("toKind", r.toKind());
                t.putIntArray("xs", r.xs());
                t.putIntArray("zs", r.zs());
                list.add(t);
            }
            tag.put("roads", list);
            ListTag d = new ListTag();
            for (String k : done) d.add(net.minecraft.nbt.StringTag.valueOf(k));
            tag.put("done", d);
            CompoundTag h = new CompoundTag();
            for (Map.Entry<String, Integer> e : heights.entrySet()) h.putInt(e.getKey(), e.getValue());
            tag.put("heights", h);
            tag.putBoolean("bridgesFixed", bridgesFixed);
            tag.putBoolean("towerEnds", towerEnds);
            tag.putBoolean("towerLeadIn", towerLeadIn);
            tag.putBoolean("trenchesChecked", trenchesChecked);
            ListTag rb = new ListTag();
            for (String k : rebuild) rb.add(net.minecraft.nbt.StringTag.valueOf(k));
            tag.put("rebuild", rb);
            ListTag fix = new ListTag();
            for (String k : bridgeFix) fix.add(net.minecraft.nbt.StringTag.valueOf(k));
            tag.put("bridgeFix", fix);
            return tag;
        }
    }
}
