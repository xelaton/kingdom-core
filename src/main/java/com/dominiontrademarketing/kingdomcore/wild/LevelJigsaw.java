package com.dominiontrademarketing.kingdomcore.wild;

import com.mojang.serialization.MapCodec;
import java.util.Optional;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

/**
 * A wild site's jigsaw structure that only starts on fairly level ground. Plain jigsaw starts anywhere, and on Tectonic's
 * mountains a site came out half sunk into a cliff and half hanging off it (person 2026-12-19 at the Fallen Keep:
 * "awful generation", "hard to navigate"). The JSON is the same as minecraft:jigsaw's, only the type differs.
 */
public final class LevelJigsaw extends Structure {
    /** Most the generator's ground may rise and fall across the site's spot (old land uses 5 on real ground). */
    static final int MAX_SPREAD = 6;
    /** The sampled square around the start corner: sites are up to 23 blocks wide and may be turned any way. */
    static final int REACH = 16, STEP = 16;
    /**
     * Whether a chunk's spot is level, by chunk and generator state. World generation and the tower surveys try each
     * wild site in turn at the same grid chunk (a weighted pick with fallbacks), so the same nine heights would be read
     * ten times over: the survey timed out in the play test.
     */
    private static final java.util.Map<Long, Boolean> LEVEL = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Long, Boolean> e) {
                    return size() > 4096;
                }
            });
    private static volatile Object levelFor;

    public static final MapCodec<LevelJigsaw> CODEC = JigsawStructure.CODEC.xmap(LevelJigsaw::new, l -> l.inner);

    /** Set while an admin command or self test places a site on purpose (WildSites.place): no ground check then. */
    static final ThreadLocal<Boolean> ANYWHERE = ThreadLocal.withInitial(() -> false);

    final JigsawStructure inner;

    LevelJigsaw(JigsawStructure inner) {
        super(new StructureSettings(inner.biomes(), inner.spawnOverrides(), inner.step(), inner.terrainAdaptation()));
        this.inner = inner;
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        if (!ANYWHERE.get() && !level(context)) return Optional.empty();
        return inner.findValidGenerationPoint(context);
    }

    private static boolean level(GenerationContext context) {
        if (levelFor != context.randomState()) {
            LEVEL.clear();
            levelFor = context.randomState();
        }
        long key = context.chunkPos().toLong();
        Boolean known = LEVEL.get(key);
        if (known != null) return known;
        int x0 = context.chunkPos().getMinBlockX(), z0 = context.chunkPos().getMinBlockZ();
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        boolean ok = true;
        for (int dx = -REACH; dx <= REACH && ok; dx += STEP) {
            for (int dz = -REACH; dz <= REACH && ok; dz += STEP) {
                int y = context.chunkGenerator().getFirstOccupiedHeight(x0 + dx, z0 + dz, Heightmap.Types.WORLD_SURFACE_WG,
                        context.heightAccessor(), context.randomState());
                lo = Math.min(lo, y);
                hi = Math.max(hi, y);
                if (hi - lo > MAX_SPREAD) ok = false;
            }
        }
        LEVEL.put(key, ok);
        return ok;
    }

    @Override
    public StructureType<?> type() {
        return WildBlocks.LEVEL_JIGSAW.get();
    }
}
