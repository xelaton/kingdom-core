package com.dominiontrademarketing.kingdomcore.town;

import com.dominiontrademarketing.kingdomcore.data.KingdomData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * What the wild roads (wild/WildRoads) share with the town's own outskirts roads: where those roads end, and the same
 * quiet block edits, so a road looks and behaves the same on both sides of the hand-over.
 */
public final class RoadKit {
    private RoadKit() {}

    /** A town road's far end in the world: where it stops and which way it was heading (unit steps, may be 0). */
    public record End(int x, int z, int dirX, int dirZ) {}

    /** The outskirts roads' ends, or none before the town is placed. */
    public static List<End> roadEnds(MinecraftServer server) {
        List<End> out = new ArrayList<>();
        BlockPos origin = KingdomData.get(server).townOrigin();
        OutskirtsBuilder.Plan plan = origin == null ? null : OutskirtsBuilder.load(server);
        if (plan == null) return out;
        for (List<int[]> road : plan.roads()) {
            if (road.size() < 2) continue;
            int[] last = road.get(road.size() - 1), prev = road.get(road.size() - 2);
            out.add(new End(origin.getX() + last[0], origin.getZ() + last[1],
                    Integer.signum(last[0] - prev[0]), Integer.signum(last[1] - prev[1])));
        }
        return out;
    }

    /** The middle of the town, or null before it is placed. */
    public static BlockPos townMiddle(MinecraftServer server) {
        BlockPos origin = KingdomData.get(server).townOrigin();
        TownBuilder.Meta meta = origin == null ? null : TownBuilder.loadMeta(server);
        return meta == null ? null : origin.offset(meta.sizeX() / 2, 0, meta.sizeZ() / 2);
    }

    /** The top block of the land at a column: under trees and plants; a water column gives its top water block. */
    public static int naturalTop(ServerLevel level, int x, int z) {
        return TownBuilder.naturalTop(level, x, z);
    }

    public static void set(ServerLevel level, BlockPos pos, BlockState state) {
        TownBuilder.setQuiet(level, pos, state);
    }

    /** Clears from just above {@code y} up {@code up} blocks; a tree that is cut into goes whole. */
    public static void clearAbove(ServerLevel level, int x, int y, int z, int up) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        for (int yy = y + 1; yy <= y + up; yy++) {
            BlockState s = level.getBlockState(m.setY(yy));
            if (s.isAir()) continue;
            if (TownBuilder.isTree(s)) TownBuilder.removeTree(level, m.immutable());
            else TownBuilder.remove(level, m.immutable());
        }
    }

    /** A spruce wall sign on the {@code face} side of the block behind it, with up to four lines. */
    public static void sign(ServerLevel level, BlockPos at, Direction face, List<String> lines) {
        TownLabels.putSign(level, at, new TownBuilder.Sign(at, "minecraft:spruce_wall_sign", face.getSerializedName(), lines));
    }

    // ------------------------------------------------------------------ bridges

    /**
     * Blocks an older road build laid flat on water (plank and gravel causeways, fence rails, cobble edging, piers):
     * taken back out before a bridge goes up. Person's screenshot 2026-12-19: a patchy cobble, gravel and plank
     * causeway laid on the water by the town's east road.
     */
    static boolean oldRoadBlock(BlockState s) {
        return s.is(Blocks.SPRUCE_PLANKS) || s.is(Blocks.GRAVEL) || s.is(Blocks.SPRUCE_FENCE) || s.is(Blocks.COBBLESTONE)
                || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PACKED_MUD) || s.is(Blocks.DIRT_PATH)
                || s.is(Blocks.COBBLESTONE_SLAB) || s.is(Blocks.MOSSY_COBBLESTONE_SLAB) || s.is(Blocks.SPRUCE_LOG);
    }

    /** A road's walkable top: path, bridge planks, or an approach's stair. */
    public static boolean isRoadTop(BlockState s) {
        return s.is(Blocks.DIRT_PATH) || s.is(Blocks.SPRUCE_PLANKS) || s.is(Blocks.SPRUCE_STAIRS);
    }

    /**
     * The water's top block in a column, or MIN_VALUE for dry land. A column an older road paved over (planks,
     * gravel or a rail standing right on the water) still counts as water, at the level the water had.
     */
    public static int waterTop(ServerLevel level, int x, int z) {
        int y = naturalTop(level, x, z);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        for (int i = 0; i < 3; i++) {
            BlockState s = level.getBlockState(m.setY(y - i));
            if (!s.getFluidState().isEmpty()) return i == 0 ? y : y - i + 1;
            if (!oldRoadBlock(s) || s.is(Blocks.DIRT_PATH) || s.is(Blocks.COARSE_DIRT)) return Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /** Puts the water back where an older road paved it over, from {@code w} up to {@code w + 2}. */
    static void restoreWater(ServerLevel level, int x, int z, int w) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, w, z);
        // old piers: spruce logs standing in the water below the surface
        for (int y = w - 1; y > w - 16; y--) {
            BlockState s = level.getBlockState(m.setY(y));
            if (!s.is(Blocks.SPRUCE_LOG)) break;
            boolean wetBeside = false;
            for (Direction d : Direction.Plane.HORIZONTAL) wetBeside |= !level.getFluidState(m.setY(y).relative(d)).isEmpty();
            if (!wetBeside) break;
            set(level, m.set(x, y, z), Blocks.WATER.defaultBlockState());
        }
        if (oldRoadBlock(level.getBlockState(m.set(x, w, z))) && !level.getFluidState(m.setY(w - 1)).isEmpty()) {
            set(level, m.setY(w), Blocks.WATER.defaultBlockState());
        }
        if (level.getFluidState(m.setY(w)).isEmpty()) return;
        for (int y = w + 1; y <= w + 2; y++) {
            if (oldRoadBlock(level.getBlockState(m.setY(y)))) set(level, m, Blocks.AIR.defaultBlockState());
        }
    }

    /**
     * A timber bridge over one stretch of water on a road: a spruce plank deck two blocks over the water (one over a
     * stream of a block or two), spruce log beams with fence rails along both sides, a lantern on the rail every six
     * blocks, cross beams on log piles down to the bed every four, and stair ramps up from the banks. Modelled on
     * the timber trestle bridges of medieval builds: one wood, raised clear of the water, supported where it stands.
     *
     * @param cells     the road's centre line, block by block: x, z, sideways x, sideways z
     * @param a         first water cell of the crossing
     * @param b         last water cell of the crossing
     * @param half      half the paved width (1 for a 3-wide road)
     * @param ok        whether a column may be built in (claims, structures, cave stairways)
     * @return the deck height, or MIN_VALUE when nothing was built
     */
    public static int bridge(ServerLevel level, List<int[]> cells, int a, int b, int half, BiPredicate<Integer, Integer> ok) {
        int w = Integer.MIN_VALUE;
        for (int i = a; i <= b; i++) {
            int[] c = cells.get(i);
            for (int k = -half; k <= half; k++) w = Math.max(w, waterTop(level, c[0] + c[2] * k, c[1] + c[3] * k));
        }
        if (w == Integer.MIN_VALUE) return Integer.MIN_VALUE;
        int len = b - a + 1;
        int bankA = a > 0 ? naturalTop(level, cells.get(a - 1)[0], cells.get(a - 1)[1]) : w;
        int bankB = b + 1 < cells.size() ? naturalTop(level, cells.get(b + 1)[0], cells.get(b + 1)[1]) : w;
        int deck = len <= 2 ? w + 1 : w + 2;
        // steep banks: the deck spans between them at the higher bank's height (never more than ten over the water),
        // and the lower bank's ramp climbs to it. At the lower bank's height the road came down onto the deck in a
        // single 2-block drop where the far bank was higher (play test 2026-12-19, step at 15 76 350).
        deck = Math.max(deck, Math.min(Math.max(bankA, bankB), w + 10));
        boolean big = len >= 3;
        // the old causeway out first, a little wider than the bridge
        // (never the road's own dry paving beside the crossing: on a bend or a diagonal those columns are within reach,
        // and a fresh path laid one over the shore's water was taken up again, a 2-block step, play test 2026-12-19)
        Set<Long> dryRoad = new HashSet<>();
        for (int i = Math.max(0, a - 12); i < Math.min(cells.size(), b + 13); i++) {
            if (i >= a && i <= b) continue;
            int[] c = cells.get(i);
            for (int k = -half; k <= half; k++) dryRoad.add(BlockPos.asLong(c[0] + c[2] * k, 0, c[1] + c[3] * k));
        }
        for (int i = a; i <= b; i++) {
            int[] c = cells.get(i);
            for (int k = -half - 4; k <= half + 4; k++) {
                int x = c[0] + c[2] * k, z = c[1] + c[3] * k;
                if (!dryRoad.contains(BlockPos.asLong(x, 0, z))) restoreWater(level, x, z, w);
            }
        }
        Set<Long> deckCols = new HashSet<>();
        for (int i = a; i <= b; i++) {
            int[] c = cells.get(i);
            for (int k = -half; k <= half; k++) deckCols.add(BlockPos.asLong(c[0] + c[2] * k, 0, c[1] + c[3] * k));
        }
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        Set<Long> rails = new HashSet<>();
        for (int i = a; i <= b; i++) {
            int[] c = cells.get(i);
            // along the road: the sideways step turned a quarter
            Direction.Axis along = c[2] != 0 && c[3] == 0 ? Direction.Axis.Z : c[3] != 0 && c[2] == 0 ? Direction.Axis.X
                    : Direction.Axis.X;
            Direction.Axis across = along == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
            boolean support = big && (i == a || i == b || (i - a) % 4 == 0);
            for (int k = -half; k <= half; k++) {
                int x = c[0] + c[2] * k, z = c[1] + c[3] * k;
                if (!ok.test(x, z)) continue;
                set(level, m.set(x, deck, z), Blocks.SPRUCE_PLANKS.defaultBlockState());
                clearAbove(level, x, deck, z, 4);
                if (support) set(level, m.set(x, deck - 1, z), log(Blocks.STRIPPED_SPRUCE_LOG, across));
            }
            if (!big) continue;
            for (int side : new int[] {-1, 1}) {
                int k = side * (half + 1);
                int x = c[0] + c[2] * k, z = c[1] + c[3] * k;
                if (deckCols.contains(BlockPos.asLong(x, 0, z)) || !ok.test(x, z)) continue;
                clearAbove(level, x, deck, z, 4);
                set(level, m.set(x, deck, z), log(Blocks.SPRUCE_LOG, along));
                set(level, m.set(x, deck + 1, z), Blocks.SPRUCE_FENCE.defaultBlockState());
                rails.add(BlockPos.asLong(x, deck + 1, z));
                boolean lamp = (i - a) % 6 == 3 && ((i - a) / 6 % 2 == 0 ? side == 1 : side == -1);
                if (lamp) set(level, m.set(x, deck + 2, z), Blocks.LANTERN.defaultBlockState());
                if (support) {
                    set(level, m.set(x, deck - 1, z), log(Blocks.STRIPPED_SPRUCE_LOG, across));
                    // a pile down through the water to the bed
                    for (int y = deck - 2; y > deck - 24; y--) {
                        BlockState s = level.getBlockState(m.set(x, y, z));
                        if (!s.isAir() && s.getFluidState().isEmpty() && !s.canBeReplaced()) break;
                        set(level, m, log(Blocks.SPRUCE_LOG, Direction.Axis.Y));
                    }
                }
            }
        }
        // quiet placing leaves every fence a lone post: join the rail along its length
        for (long r : rails) {
            BlockPos p = BlockPos.of(r);
            set(level, p, Blocks.SPRUCE_FENCE.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.FenceBlock.NORTH, rails.contains(p.north().asLong()))
                    .setValue(net.minecraft.world.level.block.FenceBlock.SOUTH, rails.contains(p.south().asLong()))
                    .setValue(net.minecraft.world.level.block.FenceBlock.EAST, rails.contains(p.east().asLong()))
                    .setValue(net.minecraft.world.level.block.FenceBlock.WEST, rails.contains(p.west().asLong())));
        }
        ramp(level, cells, a, -1, deck, half, ok);
        ramp(level, cells, b, 1, deck, half, ok);
        return deck;
    }

    /** Whether an older road paved this crossing flat on the water (a road block at the water's level). */
    public static boolean pavedOver(ServerLevel level, List<int[]> cells, int a, int b, int half) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int i = a; i <= b; i++) {
            int[] c = cells.get(i);
            for (int k = -half; k <= half; k++) {
                int x = c[0] + c[2] * k, z = c[1] + c[3] * k, y = naturalTop(level, x, z);
                if (oldRoadBlock(level.getBlockState(m.set(x, y, z))) && !level.getFluidState(m.setY(y - 1)).isEmpty()) return true;
            }
        }
        return false;
    }

    /** The town's outskirts roads, block by block (x, z, sideways x, sideways z), or none before the town is placed. */
    public static List<List<int[]>> townRoadCells(MinecraftServer server) {
        List<List<int[]>> out = new ArrayList<>();
        BlockPos origin = KingdomData.get(server).townOrigin();
        TownBuilder.Meta meta = origin == null ? null : TownBuilder.loadMeta(server);
        OutskirtsBuilder.Plan plan = meta == null ? null : OutskirtsBuilder.load(server);
        if (plan == null) return out;
        var town = TownBuilder.footprint(meta, origin);
        for (List<int[]> road : plan.roads()) out.add(OutskirtsBuilder.cells(origin, town, road));
        return out;
    }

    /** Half the paved width of the town's outskirts roads (1 when unknown). */
    public static int townRoadHalf(MinecraftServer server) {
        OutskirtsBuilder.Plan plan = OutskirtsBuilder.load(server);
        return plan == null ? 1 : plan.roadWidth() / 2;
    }

    /** The placed town's own footprint, or null before it is placed. */
    public static net.minecraft.world.level.levelgen.structure.BoundingBox townFootprint(MinecraftServer server) {
        BlockPos origin = KingdomData.get(server).townOrigin();
        TownBuilder.Meta meta = origin == null ? null : TownBuilder.loadMeta(server);
        return meta == null ? null : TownBuilder.footprint(meta, origin);
    }

    /** Spruce stairs from the bank up to a bridge's deck, one block a cell, filled underneath. */
    private static void ramp(ServerLevel level, List<int[]> cells, int end, int step, int deck, int half, BiPredicate<Integer, Integer> ok) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        // on down until the stairs meet the road (four were too few where the deck rose to a high bank: the last stair
        // stood two blocks over the road, play test 2026-12-19)
        for (int t = 1; t <= 12; t++) {
            int i = end + step * t;
            if (i < 0 || i >= cells.size()) return;
            int[] c = cells.get(i), toward = cells.get(i - step);
            int ground = naturalTop(level, c[0], c[1]);
            if (!level.getFluidState(m.set(c[0], ground, c[1])).isEmpty()) return;
            int top = deck - t + 1;
            if (top <= ground) return;
            int ux = toward[0] - c[0], uz = toward[1] - c[1];
            Direction up = Math.abs(ux) >= Math.abs(uz) ? (ux >= 0 ? Direction.EAST : Direction.WEST) : (uz >= 0 ? Direction.SOUTH : Direction.NORTH);
            for (int k = -half; k <= half; k++) {
                int x = c[0] + c[2] * k, z = c[1] + c[3] * k;
                if (!ok.test(x, z)) continue;
                int g = naturalTop(level, x, z);
                for (int y = g + 1; y < top; y++) set(level, m.set(x, y, z), Blocks.DIRT.defaultBlockState());
                set(level, m.set(x, top, z), Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, up));
                clearAbove(level, x, top, z, 4);
            }
        }
    }

    private static BlockState log(Block b, Direction.Axis axis) {
        return b.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    /**
     * The water crossings along a road, as [first, last] cell pairs: cells where any column of the paved width is
     * water, with dry gaps of up to two cells (a marsh's tussocks) joined into the crossing around them.
     */
    public static List<int[]> crossings(ServerLevel level, List<int[]> cells, int from, int to, int half) {
        List<int[]> out = new ArrayList<>();
        int runA = -1, runB = -1;
        for (int i = from; i < to; i++) {
            int[] c = cells.get(i);
            boolean wet = false;
            for (int k = -half; k <= half && !wet; k++) wet = waterTop(level, c[0] + c[2] * k, c[1] + c[3] * k) != Integer.MIN_VALUE;
            if (!wet) continue;
            if (runA >= 0 && i - runB <= 3) runB = i;
            else {
                if (runA >= 0) out.add(new int[] {runA, runB});
                runA = runB = i;
            }
        }
        if (runA >= 0) out.add(new int[] {runA, runB});
        return out;
    }
}
