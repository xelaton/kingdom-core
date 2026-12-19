package com.dominiontrademarketing.kingdomcore.dungeon;

import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The look of each boss arena, and of its gate shrine in the overworld. Every arena has the same shape
 * (floor, center plaza, ring path, pillar circle, broken walls, an edge wall and scenery beyond);
 * the theme picks the blocks. Twilight Forest blocks are used when installed, with vanilla stand-ins otherwise.
 * Repeating a block in a list makes it more common.
 */
public final class ArenaTheme {
    /** What grows outside the edge wall. */
    public enum Scenery { FOREST, MUSHROOMS, DEAD_TREES, ICE_SPIKES, NONE }

    public final String id;
    /** Short name used in the gate prompt ("The Naga's lair"). */
    public final String lairName;
    public BlockState[] top;
    public BlockState under = Blocks.DIRT.defaultBlockState();
    public BlockState base = Blocks.STONE.defaultBlockState();
    public BlockState[] plaza;
    public BlockState plazaEdge;
    public BlockState[] path;
    public BlockState pillar;
    public BlockState pillarAlt;
    public BlockState pillarBroken;
    @Nullable public BlockState pillarHead;
    public BlockState pillarBase;
    public BlockState[] pillarSlabs;
    public BlockState light = lantern(Blocks.LANTERN);
    @Nullable public BlockState wallLight;
    public BlockState[] wall;
    public BlockState wallSlab;
    @Nullable public BlockState wallCarpet;
    @Nullable public BlockState bush;
    @Nullable public BlockState smallTreeLog;
    @Nullable public BlockState smallTreeLeaves;
    public BlockState edge;
    @Nullable public BlockState edgeTop;
    public int edgeHeight = 4;
    public Scenery scenery = Scenery.FOREST;
    public BlockState[] sceneryLogs;
    /** Same length as sceneryLogs; a null entry makes a bare tree or a spike. */
    public BlockState[] sceneryLeaves;
    public BlockState[] plants;
    /** How high the invisible wall goes. Flying bosses need more. */
    public int barrierHeight = 24;
    /** The floor ends just past the edge wall, like the top of a tower in the sky. */
    public boolean floating;
    /** Twilight Forest ghast traps on the ring path (the Ur-Ghast's weakness). */
    public boolean ghastTraps;
    /** Patches of magma in the scenery (the Hydra's fire swamp). */
    public boolean magmaPools;

    private ArenaTheme(String id, String lairName) {
        this.id = id;
        this.lairName = lairName;
    }

    public static final List<String> IDS = List.of("naga", "lich", "minoshroom", "hydra", "knight_phantom", "ur_ghast", "alpha_yeti", "snow_queen",
            "drowned_bishop", "forge_titan", "rootmother", "storm_wyrm", "pale_choir", "oathbreaker", "hollow_king");

    /** The theme with this id, or the Naga's courtyard if unknown. Built fresh each time so blocks resolve after mods load. */
    public static ArenaTheme get(String id) {
        return switch (id.toLowerCase(Locale.ROOT)) {
            case "lich" -> lich();
            case "minoshroom" -> minoshroom();
            case "hydra" -> hydra();
            case "knight_phantom" -> knightPhantom();
            case "ur_ghast" -> urGhast();
            case "alpha_yeti" -> alphaYeti();
            case "snow_queen" -> snowQueen();
            case "drowned_bishop" -> drownedBishop();
            case "forge_titan" -> forgeTitan();
            case "rootmother" -> rootmother();
            case "storm_wyrm" -> stormWyrm();
            case "pale_choir" -> paleChoir();
            case "oathbreaker" -> oathbreaker();
            case "hollow_king" -> hollowKing();
            default -> naga();
        };
    }

    // ------------------------------------------------------------ helpers

    /** A Twilight Forest block if installed, otherwise the vanilla fallback. */
    public static BlockState tf(String name, Block fallback) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("twilightforest", name);
        Block block = BuiltInRegistries.BLOCK.containsKey(id) ? BuiltInRegistries.BLOCK.get(id) : fallback;
        BlockState state = block.defaultBlockState();
        if (state.hasProperty(LeavesBlock.PERSISTENT)) state = state.setValue(LeavesBlock.PERSISTENT, true);
        return state;
    }

    static BlockState b(Block block) {
        BlockState state = block.defaultBlockState();
        if (state.hasProperty(LeavesBlock.PERSISTENT)) state = state.setValue(LeavesBlock.PERSISTENT, true);
        return state;
    }

    static BlockState lantern(Block block) {
        BlockState s = block.defaultBlockState();
        return s.hasProperty(LanternBlock.HANGING) ? s.setValue(LanternBlock.HANGING, false) : s;
    }

    static BlockState[] of(BlockState... states) {
        return states;
    }

    // ------------------------------------------------------------ themes

    /** The Naga's overgrown courtyard (the original arena). */
    private static ArenaTheme naga() {
        ArenaTheme t = new ArenaTheme("naga", "Naga's lair");
        BlockState grass = b(Blocks.GRASS_BLOCK);
        // 6% podzol, 4% coarse dirt, 3% moss, the rest grass.
        BlockState[] top = new BlockState[100];
        for (int i = 0; i < 100; i++) top[i] = i < 6 ? b(Blocks.PODZOL) : i < 10 ? b(Blocks.COARSE_DIRT) : i < 13 ? b(Blocks.MOSS_BLOCK) : grass;
        t.top = top;
        t.plaza = of(tf("etched_nagastone", Blocks.CHISELED_STONE_BRICKS), tf("mossy_etched_nagastone", Blocks.MOSSY_STONE_BRICKS),
                tf("cracked_etched_nagastone", Blocks.CRACKED_STONE_BRICKS), b(Blocks.MOSSY_STONE_BRICKS), b(Blocks.STONE_BRICKS));
        t.plazaEdge = tf("nagastone", Blocks.POLISHED_ANDESITE);
        t.path = of(b(Blocks.MOSSY_COBBLESTONE), b(Blocks.MOSSY_STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.STONE_BRICKS), b(Blocks.GRAVEL));
        t.pillar = tf("nagastone_pillar", Blocks.STONE_BRICK_WALL);
        t.pillarAlt = tf("mossy_nagastone_pillar", Blocks.MOSSY_STONE_BRICK_WALL);
        t.pillarBroken = tf("cracked_nagastone_pillar", Blocks.STONE_BRICK_WALL);
        t.pillarHead = tf("nagastone_head", Blocks.CARVED_PUMPKIN);
        t.pillarBase = b(Blocks.MOSSY_STONE_BRICKS);
        t.pillarSlabs = of(b(Blocks.MOSSY_STONE_BRICK_SLAB), b(Blocks.STONE_BRICK_SLAB));
        t.wallLight = tf("firefly", Blocks.GLOW_LICHEN);
        t.wall = of(b(Blocks.MOSSY_STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.STONE_BRICKS), tf("mossy_underbrick", Blocks.MOSSY_COBBLESTONE));
        t.wallSlab = b(Blocks.MOSSY_STONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.MOSS_CARPET);
        t.bush = tf("twilight_oak_leaves", Blocks.OAK_LEAVES);
        t.smallTreeLog = tf("twilight_oak_log", Blocks.OAK_LOG);
        t.smallTreeLeaves = t.bush;
        BlockState hedge = tf("hedge", Blocks.OAK_LEAVES);
        t.edge = hedge;
        t.edgeTop = b(Blocks.AZALEA_LEAVES);
        t.sceneryLogs = of(tf("twilight_oak_log", Blocks.OAK_LOG), tf("canopy_log", Blocks.SPRUCE_LOG), b(Blocks.DARK_OAK_LOG));
        t.sceneryLeaves = of(tf("twilight_oak_leaves", Blocks.OAK_LEAVES), tf("canopy_leaves", Blocks.SPRUCE_LEAVES), b(Blocks.DARK_OAK_LEAVES));
        t.plants = of(b(Blocks.SHORT_GRASS), b(Blocks.SHORT_GRASS), b(Blocks.SHORT_GRASS), b(Blocks.FERN),
                tf("moss_patch", Blocks.MOSS_CARPET), tf("clover_patch", Blocks.SHORT_GRASS), tf("fiddlehead", Blocks.FERN),
                tf("mayapple", Blocks.DANDELION), b(Blocks.POPPY), b(Blocks.AZURE_BLUET), b(Blocks.BROWN_MUSHROOM));
        return t;
    }

    /** The Lich's graveyard yard: cold stone, skulls, soul lanterns and a dark wood around it. */
    private static ArenaTheme lich() {
        ArenaTheme t = new ArenaTheme("lich", "Lich's tower yard");
        t.top = of(b(Blocks.GRASS_BLOCK), b(Blocks.GRASS_BLOCK), b(Blocks.GRASS_BLOCK), b(Blocks.GRASS_BLOCK), b(Blocks.GRASS_BLOCK),
                b(Blocks.PODZOL), b(Blocks.PODZOL), b(Blocks.COARSE_DIRT), b(Blocks.COARSE_DIRT), b(Blocks.GRAVEL));
        t.plaza = of(b(Blocks.CHISELED_STONE_BRICKS), b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.MOSSY_STONE_BRICKS),
                tf("twisted_stone", Blocks.POLISHED_ANDESITE));
        t.plazaEdge = b(Blocks.OBSIDIAN);
        t.path = of(b(Blocks.COBBLESTONE), b(Blocks.MOSSY_COBBLESTONE), b(Blocks.GRAVEL), b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS));
        t.pillar = tf("twisted_stone_pillar", Blocks.STONE_BRICK_WALL);
        t.pillarAlt = b(Blocks.STONE_BRICK_WALL);
        t.pillarBroken = b(Blocks.COBBLESTONE_WALL);
        t.pillarHead = b(Blocks.SKELETON_SKULL);
        t.pillarBase = b(Blocks.STONE_BRICKS);
        t.pillarSlabs = of(b(Blocks.STONE_BRICK_SLAB), b(Blocks.COBBLESTONE_SLAB));
        t.light = lantern(Blocks.SOUL_LANTERN);
        t.wall = of(b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.MOSSY_STONE_BRICKS), b(Blocks.COBBLESTONE));
        t.wallSlab = b(Blocks.STONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.COBWEB);
        t.smallTreeLog = b(Blocks.DARK_OAK_LOG);
        t.edge = b(Blocks.STONE_BRICKS);
        t.edgeTop = b(Blocks.STONE_BRICK_WALL);
        t.edgeHeight = 5;
        t.sceneryLogs = of(b(Blocks.SPRUCE_LOG), b(Blocks.DARK_OAK_LOG), tf("dark_log", Blocks.DARK_OAK_LOG));
        t.sceneryLeaves = of(b(Blocks.SPRUCE_LEAVES), b(Blocks.DARK_OAK_LEAVES), tf("dark_leaves", Blocks.DARK_OAK_LEAVES));
        t.plants = of(b(Blocks.FERN), b(Blocks.SHORT_GRASS), b(Blocks.SHORT_GRASS), b(Blocks.DEAD_BUSH), b(Blocks.COBWEB), tf("moss_patch", Blocks.MOSS_CARPET));
        return t;
    }

    /** The Minoshroom's labyrinth hall: mazestone floor and walls, giant mushrooms beyond. */
    private static ArenaTheme minoshroom() {
        ArenaTheme t = new ArenaTheme("minoshroom", "Minoshroom's labyrinth");
        BlockState brick = tf("mazestone_brick", Blocks.STONE_BRICKS);
        BlockState mossy = tf("mossy_mazestone", Blocks.MOSSY_STONE_BRICKS);
        BlockState cracked = tf("cracked_mazestone", Blocks.CRACKED_STONE_BRICKS);
        BlockState plain = tf("mazestone", Blocks.SMOOTH_STONE);
        t.top = of(brick, brick, brick, brick, mossy, mossy, cracked, cracked, plain, b(Blocks.MYCELIUM));
        t.plaza = of(tf("decorative_mazestone", Blocks.CHISELED_STONE_BRICKS), tf("mazestone_mosaic", Blocks.POLISHED_ANDESITE), tf("cut_mazestone", Blocks.SMOOTH_STONE));
        t.plazaEdge = tf("mazestone_border", Blocks.POLISHED_DIORITE);
        t.path = of(tf("mazestone_mosaic", Blocks.POLISHED_ANDESITE), tf("cut_mazestone", Blocks.SMOOTH_STONE));
        t.pillar = tf("decorative_mazestone", Blocks.CHISELED_STONE_BRICKS);
        t.pillarAlt = mossy;
        t.pillarBroken = cracked;
        t.pillarHead = b(Blocks.SHROOMLIGHT);
        t.pillarBase = tf("mazestone_border", Blocks.POLISHED_DIORITE);
        t.pillarSlabs = of(b(Blocks.STONE_BRICK_SLAB), b(Blocks.SMOOTH_STONE_SLAB));
        t.wall = of(brick, mossy, cracked);
        t.wallSlab = b(Blocks.STONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.MOSS_CARPET);
        t.smallTreeLog = b(Blocks.MUSHROOM_STEM);
        t.smallTreeLeaves = b(Blocks.RED_MUSHROOM_BLOCK);
        t.edge = brick;
        t.edgeTop = tf("mazestone_border", Blocks.POLISHED_DIORITE);
        t.edgeHeight = 7;
        t.scenery = Scenery.MUSHROOMS;
        t.sceneryLogs = of(b(Blocks.MUSHROOM_STEM), b(Blocks.MUSHROOM_STEM), tf("huge_mushgloom_stem", Blocks.MUSHROOM_STEM));
        t.sceneryLeaves = of(b(Blocks.RED_MUSHROOM_BLOCK), b(Blocks.BROWN_MUSHROOM_BLOCK), tf("huge_mushgloom", Blocks.BROWN_MUSHROOM_BLOCK));
        t.plants = of(b(Blocks.RED_MUSHROOM), b(Blocks.BROWN_MUSHROOM), tf("mushgloom", Blocks.BROWN_MUSHROOM));
        return t;
    }

    /** The Hydra's burning swamp: mud, blackstone and basalt, dead mangroves and magma pools. */
    private static ArenaTheme hydra() {
        ArenaTheme t = new ArenaTheme("hydra", "Hydra's fire swamp");
        t.top = of(b(Blocks.MUD), b(Blocks.MUD), b(Blocks.MUD), b(Blocks.MUD), b(Blocks.COARSE_DIRT), b(Blocks.COARSE_DIRT),
                b(Blocks.COARSE_DIRT), b(Blocks.PODZOL), b(Blocks.PODZOL), b(Blocks.PACKED_MUD));
        t.under = b(Blocks.MUD);
        t.base = b(Blocks.BLACKSTONE);
        t.plaza = of(b(Blocks.POLISHED_BLACKSTONE_BRICKS), b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), b(Blocks.BLACKSTONE), b(Blocks.POLISHED_BLACKSTONE));
        t.plazaEdge = b(Blocks.POLISHED_BASALT);
        t.path = of(b(Blocks.BLACKSTONE), b(Blocks.COARSE_DIRT), b(Blocks.PACKED_MUD), b(Blocks.MUD_BRICKS));
        t.pillar = b(Blocks.BASALT);
        t.pillarAlt = b(Blocks.POLISHED_BASALT);
        t.pillarBroken = b(Blocks.BLACKSTONE_WALL);
        t.pillarHead = tf("smoker", Blocks.MAGMA_BLOCK);
        t.pillarBase = b(Blocks.POLISHED_BLACKSTONE);
        t.pillarSlabs = of(b(Blocks.BLACKSTONE_SLAB), b(Blocks.POLISHED_BLACKSTONE_SLAB));
        t.wall = of(b(Blocks.BLACKSTONE), b(Blocks.BASALT), b(Blocks.COBBLED_DEEPSLATE));
        t.wallSlab = b(Blocks.BLACKSTONE_SLAB);
        t.smallTreeLog = tf("mangrove_log", Blocks.MANGROVE_LOG);
        t.edge = b(Blocks.BLACKSTONE);
        t.edgeTop = b(Blocks.BASALT);
        t.edgeHeight = 5;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(tf("mangrove_log", Blocks.MANGROVE_LOG), b(Blocks.MANGROVE_LOG), b(Blocks.DARK_OAK_LOG));
        t.sceneryLeaves = new BlockState[] {null, b(Blocks.MANGROVE_LEAVES), null};
        t.plants = of(b(Blocks.DEAD_BUSH), b(Blocks.DEAD_BUSH), b(Blocks.SHORT_GRASS), b(Blocks.BROWN_MUSHROOM));
        t.magmaPools = true;
        return t;
    }

    /** The Knight Phantoms' sunken stronghold: underbrick, knightmetal and a dark forest. */
    private static ArenaTheme knightPhantom() {
        ArenaTheme t = new ArenaTheme("knight_phantom", "Knight Phantoms' stronghold");
        BlockState under = tf("underbrick", Blocks.STONE_BRICKS);
        BlockState mossy = tf("mossy_underbrick", Blocks.MOSSY_STONE_BRICKS);
        BlockState cracked = tf("cracked_underbrick", Blocks.CRACKED_STONE_BRICKS);
        BlockState floor = tf("underbrick_floor", Blocks.POLISHED_ANDESITE);
        t.top = of(under, under, under, under, mossy, mossy, cracked, cracked, floor, b(Blocks.PODZOL));
        t.plaza = of(floor, b(Blocks.POLISHED_DEEPSLATE), b(Blocks.DEEPSLATE_TILES));
        t.plazaEdge = tf("knightmetal_block", Blocks.IRON_BLOCK);
        t.path = of(b(Blocks.DEEPSLATE_BRICKS), b(Blocks.CRACKED_DEEPSLATE_BRICKS), mossy);
        t.pillar = under;
        t.pillarAlt = mossy;
        t.pillarBroken = cracked;
        t.pillarHead = lantern(Blocks.LANTERN);
        t.pillarBase = b(Blocks.DEEPSLATE_TILES);
        t.pillarSlabs = of(b(Blocks.DEEPSLATE_TILE_SLAB), b(Blocks.DEEPSLATE_BRICK_SLAB));
        t.wall = of(under, mossy, cracked);
        t.wallSlab = b(Blocks.DEEPSLATE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.MOSS_CARPET);
        t.bush = tf("dark_leaves", Blocks.DARK_OAK_LEAVES);
        t.smallTreeLog = tf("dark_log", Blocks.DARK_OAK_LOG);
        t.smallTreeLeaves = t.bush;
        t.edge = under;
        t.edgeTop = b(Blocks.DEEPSLATE_BRICK_WALL);
        t.edgeHeight = 6;
        t.sceneryLogs = of(tf("dark_log", Blocks.DARK_OAK_LOG), b(Blocks.DARK_OAK_LOG));
        t.sceneryLeaves = of(tf("dark_leaves", Blocks.DARK_OAK_LEAVES), b(Blocks.DARK_OAK_LEAVES));
        t.plants = of(b(Blocks.FERN), b(Blocks.SHORT_GRASS), tf("moss_patch", Blocks.MOSS_CARPET), b(Blocks.BROWN_MUSHROOM));
        t.barrierHeight = 32;
        return t;
    }

    /** The top of the Ur-Ghast's dark tower, floating in the sky, with ghast traps on the ring. */
    private static ArenaTheme urGhast() {
        ArenaTheme t = new ArenaTheme("ur_ghast", "Ur-Ghast's dark tower");
        BlockState wood = tf("towerwood", Blocks.DARK_OAK_PLANKS);
        BlockState mossy = tf("mossy_towerwood", Blocks.DARK_OAK_PLANKS);
        BlockState cracked = tf("cracked_towerwood", Blocks.STRIPPED_DARK_OAK_WOOD);
        BlockState encased = tf("encased_towerwood", Blocks.DARK_OAK_WOOD);
        t.top = of(wood, wood, wood, wood, mossy, mossy, cracked, cracked, encased);
        t.under = wood;
        t.base = encased;
        t.plaza = of(encased, wood, tf("carminite_block", Blocks.RED_NETHER_BRICKS));
        t.plazaEdge = tf("carminite_block", Blocks.RED_NETHER_BRICKS);
        t.path = of(cracked, mossy);
        t.pillar = encased;
        t.pillarAlt = wood;
        t.pillarBroken = cracked;
        t.pillarHead = tf("carminite_block", Blocks.RED_NETHER_BRICKS);
        t.pillarBase = encased;
        t.pillarSlabs = of(b(Blocks.DARK_OAK_SLAB));
        t.wall = of(wood, mossy, cracked);
        t.wallSlab = b(Blocks.DARK_OAK_SLAB);
        t.edge = encased;
        t.edgeTop = wood;
        t.edgeHeight = 2;
        t.scenery = Scenery.NONE;
        t.sceneryLogs = of(wood);
        t.sceneryLeaves = new BlockState[] {null};
        t.plants = of();
        t.barrierHeight = 64;
        t.floating = true;
        t.ghastTraps = true;
        return t;
    }

    /** The Alpha Yeti's snowy clearing: snow, packed ice and stone, ringed by spruce. */
    private static ArenaTheme alphaYeti() {
        ArenaTheme t = new ArenaTheme("alpha_yeti", "Alpha Yeti's lair");
        t.top = of(b(Blocks.SNOW_BLOCK), b(Blocks.SNOW_BLOCK), b(Blocks.SNOW_BLOCK), b(Blocks.SNOW_BLOCK), b(Blocks.SNOW_BLOCK),
                b(Blocks.SNOW_BLOCK), b(Blocks.PACKED_ICE), b(Blocks.STONE), b(Blocks.GRAVEL));
        t.plaza = of(b(Blocks.PACKED_ICE), b(Blocks.BLUE_ICE), b(Blocks.SNOW_BLOCK));
        t.plazaEdge = b(Blocks.BLUE_ICE);
        t.path = of(b(Blocks.PACKED_ICE), b(Blocks.SNOW_BLOCK), b(Blocks.STONE));
        t.pillar = b(Blocks.PACKED_ICE);
        t.pillarAlt = b(Blocks.BLUE_ICE);
        t.pillarBroken = b(Blocks.PACKED_ICE);
        t.pillarHead = null;
        t.pillarBase = b(Blocks.STONE);
        t.pillarSlabs = of(b(Blocks.STONE_SLAB), b(Blocks.COBBLESTONE_SLAB));
        t.wall = of(b(Blocks.STONE), b(Blocks.COBBLESTONE), b(Blocks.PACKED_ICE));
        t.wallSlab = b(Blocks.COBBLESTONE_SLAB);
        t.bush = b(Blocks.SPRUCE_LEAVES);
        t.smallTreeLog = b(Blocks.SPRUCE_LOG);
        t.smallTreeLeaves = b(Blocks.SPRUCE_LEAVES);
        t.edge = b(Blocks.PACKED_ICE);
        t.edgeTop = b(Blocks.SNOW_BLOCK);
        t.edgeHeight = 6;
        t.sceneryLogs = of(b(Blocks.SPRUCE_LOG), b(Blocks.SPRUCE_LOG), b(Blocks.PACKED_ICE));
        t.sceneryLeaves = new BlockState[] {b(Blocks.SPRUCE_LEAVES), b(Blocks.SPRUCE_LEAVES), null};
        t.plants = of(b(Blocks.SNOW), b(Blocks.SNOW), b(Blocks.SNOW));
        return t;
    }

    /** The Snow Queen's aurora palace: aurora stone, blue ice and tall ice spikes. */
    private static ArenaTheme snowQueen() {
        ArenaTheme t = new ArenaTheme("snow_queen", "Snow Queen's aurora palace");
        BlockState aurora = tf("aurora_block", Blocks.LIGHT_BLUE_STAINED_GLASS);
        t.top = of(b(Blocks.PACKED_ICE), b(Blocks.PACKED_ICE), b(Blocks.PACKED_ICE), b(Blocks.SNOW_BLOCK), b(Blocks.SNOW_BLOCK), aurora);
        t.plaza = of(aurora, b(Blocks.BLUE_ICE), b(Blocks.PACKED_ICE));
        t.plazaEdge = tf("aurora_pillar", Blocks.QUARTZ_PILLAR);
        t.path = of(b(Blocks.PACKED_ICE), b(Blocks.BLUE_ICE));
        t.pillar = tf("aurora_pillar", Blocks.QUARTZ_PILLAR);
        t.pillarAlt = b(Blocks.PACKED_ICE);
        t.pillarBroken = b(Blocks.BLUE_ICE);
        t.pillarHead = b(Blocks.SEA_LANTERN);
        t.pillarBase = b(Blocks.PACKED_ICE);
        t.pillarSlabs = of(tf("aurora_slab", Blocks.QUARTZ_SLAB));
        t.light = b(Blocks.SEA_LANTERN);
        t.wall = of(b(Blocks.PACKED_ICE), b(Blocks.BLUE_ICE), aurora);
        t.wallSlab = tf("aurora_slab", Blocks.QUARTZ_SLAB);
        t.edge = b(Blocks.PACKED_ICE);
        t.edgeTop = b(Blocks.BLUE_ICE);
        t.edgeHeight = 7;
        t.scenery = Scenery.ICE_SPIKES;
        t.sceneryLogs = of(b(Blocks.PACKED_ICE), b(Blocks.BLUE_ICE));
        t.sceneryLeaves = new BlockState[] {null, null};
        t.plants = of(b(Blocks.SNOW));
        t.barrierHeight = 40;
        return t;
    }

    // ------------------------------------------------------------ Act 2 (bosses past the Snow Queen)

    /** The Drowned Bishop's sunken cathedral: silted mud and prismarine, verdigris copper, mangroves outside. */
    private static ArenaTheme drownedBishop() {
        ArenaTheme t = new ArenaTheme("drowned_bishop", "Drowned Bishop's sunken cathedral");
        BlockState mud = b(Blocks.MUD), packed = b(Blocks.PACKED_MUD), bricks = b(Blocks.PRISMARINE_BRICKS), dark = b(Blocks.DARK_PRISMARINE);
        t.top = of(mud, mud, mud, packed, packed, b(Blocks.CLAY), bricks, dark, b(Blocks.MUDDY_MANGROVE_ROOTS));
        t.under = mud;
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(dark, dark, bricks, b(Blocks.PRISMARINE));
        t.plazaEdge = b(Blocks.WAXED_OXIDIZED_CUT_COPPER);
        t.path = of(bricks, b(Blocks.MUD_BRICKS), b(Blocks.MOSSY_COBBLESTONE), packed);
        t.pillar = b(Blocks.PRISMARINE_WALL);
        t.pillarAlt = b(Blocks.MOSSY_STONE_BRICK_WALL);
        t.pillarBroken = b(Blocks.COBBLED_DEEPSLATE_WALL);
        t.pillarHead = b(Blocks.SEA_LANTERN);
        t.pillarBase = dark;
        t.pillarSlabs = of(b(Blocks.PRISMARINE_BRICK_SLAB), b(Blocks.DARK_PRISMARINE_SLAB));
        t.light = b(Blocks.SEA_LANTERN);
        t.wallLight = b(Blocks.GLOW_LICHEN);
        t.wall = of(bricks, dark, b(Blocks.CRACKED_DEEPSLATE_BRICKS), b(Blocks.MOSSY_STONE_BRICKS));
        t.wallSlab = b(Blocks.DARK_PRISMARINE_SLAB);
        t.wallCarpet = b(Blocks.MOSS_CARPET);
        t.bush = b(Blocks.MANGROVE_LEAVES);
        t.smallTreeLog = b(Blocks.MANGROVE_LOG);
        t.smallTreeLeaves = t.bush;
        t.edge = b(Blocks.DEEPSLATE_BRICKS);
        t.edgeTop = b(Blocks.PRISMARINE_WALL);
        t.edgeHeight = 6;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.MANGROVE_LOG), b(Blocks.MANGROVE_LOG), b(Blocks.DARK_OAK_LOG));
        t.sceneryLeaves = new BlockState[] {b(Blocks.MANGROVE_LEAVES), null, null};
        t.plants = of(b(Blocks.SEA_PICKLE), b(Blocks.SEA_PICKLE), b(Blocks.BROWN_MUSHROOM), b(Blocks.MOSS_CARPET));
        return t;
    }

    /** Kharzul's molten foundry: basalt and blackstone floors, iron and copper trim, lava glow, red badlands outside. */
    private static ArenaTheme forgeTitan() {
        ArenaTheme t = new ArenaTheme("forge_titan", "Forge Titan's molten foundry");
        BlockState basalt = b(Blocks.SMOOTH_BASALT), black = b(Blocks.POLISHED_BLACKSTONE), bricks = b(Blocks.POLISHED_BLACKSTONE_BRICKS);
        t.top = of(b(Blocks.RED_SAND), b(Blocks.RED_SAND), b(Blocks.TERRACOTTA), b(Blocks.ORANGE_TERRACOTTA), b(Blocks.RED_TERRACOTTA),
                b(Blocks.COARSE_DIRT), basalt);
        t.under = b(Blocks.TERRACOTTA);
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(black, black, bricks, basalt, b(Blocks.DEEPSLATE_TILES));
        t.plazaEdge = b(Blocks.WAXED_CUT_COPPER);
        t.path = of(bricks, b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), basalt, b(Blocks.COBBLED_DEEPSLATE));
        t.pillar = b(Blocks.POLISHED_BLACKSTONE_WALL);
        t.pillarAlt = b(Blocks.DEEPSLATE_BRICK_WALL);
        t.pillarBroken = b(Blocks.BLACKSTONE_WALL);
        t.pillarHead = b(Blocks.SHROOMLIGHT);
        t.pillarBase = b(Blocks.CHISELED_POLISHED_BLACKSTONE);
        t.pillarSlabs = of(b(Blocks.POLISHED_BLACKSTONE_SLAB), b(Blocks.DEEPSLATE_TILE_SLAB));
        t.light = b(Blocks.LANTERN);
        t.wallLight = b(Blocks.LANTERN);
        t.wall = of(bricks, b(Blocks.BLACKSTONE), b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), b(Blocks.IRON_BLOCK), b(Blocks.DEEPSLATE_BRICKS));
        t.wallSlab = b(Blocks.POLISHED_BLACKSTONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.BLACK_CARPET);
        t.bush = null; // a foundry floor: no shrubs
        t.smallTreeLog = null;
        t.edge = b(Blocks.POLISHED_BLACKSTONE_BRICKS);
        t.edgeTop = b(Blocks.IRON_BARS);
        t.edgeHeight = 6;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.DARK_OAK_LOG), b(Blocks.BASALT), b(Blocks.BLACKSTONE));
        t.sceneryLeaves = new BlockState[] {null, null, null};
        t.plants = of(b(Blocks.CHAIN), b(Blocks.LANTERN), b(Blocks.CHAIN));
        t.magmaPools = true;
        return t;
    }

    /** Vorath's blighted grove: podzol and rooted dirt, mossy old stone, dark oak and mangrove roots, amber froglights. */
    private static ArenaTheme rootmother() {
        ArenaTheme t = new ArenaTheme("rootmother", "Rootmother's blighted grove");
        BlockState mossy = b(Blocks.MOSSY_STONE_BRICKS), cobble = b(Blocks.MOSSY_COBBLESTONE), mud = b(Blocks.MUD_BRICKS);
        t.top = of(b(Blocks.PODZOL), b(Blocks.PODZOL), b(Blocks.ROOTED_DIRT), b(Blocks.COARSE_DIRT), b(Blocks.MOSS_BLOCK), b(Blocks.MYCELIUM));
        t.under = b(Blocks.ROOTED_DIRT);
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(b(Blocks.MOSS_BLOCK), b(Blocks.MOSS_BLOCK), mud, cobble, b(Blocks.ROOTED_DIRT));
        t.plazaEdge = b(Blocks.MUDDY_MANGROVE_ROOTS);
        t.path = of(mud, cobble, b(Blocks.PACKED_MUD), b(Blocks.COARSE_DIRT));
        t.pillar = b(Blocks.MOSSY_STONE_BRICK_WALL);
        t.pillarAlt = b(Blocks.MUD_BRICK_WALL);
        t.pillarBroken = b(Blocks.MOSSY_COBBLESTONE_WALL);
        t.pillarHead = b(Blocks.OCHRE_FROGLIGHT);
        t.pillarBase = b(Blocks.CHISELED_STONE_BRICKS);
        t.pillarSlabs = of(b(Blocks.MOSSY_STONE_BRICK_SLAB), b(Blocks.MUD_BRICK_SLAB));
        t.wall = of(mossy, cobble, mud, b(Blocks.DARK_OAK_WOOD), b(Blocks.CRACKED_STONE_BRICKS));
        t.wallSlab = b(Blocks.MOSSY_STONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.MOSS_CARPET);
        t.bush = b(Blocks.AZALEA_LEAVES);
        t.smallTreeLog = b(Blocks.DARK_OAK_LOG);
        t.smallTreeLeaves = b(Blocks.DARK_OAK_LEAVES);
        t.edge = cobble;
        t.edgeTop = b(Blocks.MOSSY_COBBLESTONE_WALL);
        t.edgeHeight = 6;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.DARK_OAK_LOG), b(Blocks.DARK_OAK_LOG), b(Blocks.MANGROVE_ROOTS));
        t.sceneryLeaves = new BlockState[] {b(Blocks.DARK_OAK_LEAVES), null, null};
        t.plants = of(b(Blocks.FERN), b(Blocks.BROWN_MUSHROOM), b(Blocks.MOSS_CARPET), b(Blocks.SHORT_GRASS));
        return t;
    }

    /** Sereth's thunder peak: bare stone, tuff and calcite, copper lightning rods, sea lanterns, snow on the slopes. */
    private static ArenaTheme stormWyrm() {
        ArenaTheme t = new ArenaTheme("storm_wyrm", "Storm Wyrm's thunder peak");
        BlockState stone = b(Blocks.STONE), tuff = b(Blocks.POLISHED_TUFF), calcite = b(Blocks.CALCITE);
        t.top = of(stone, stone, b(Blocks.ANDESITE), b(Blocks.TUFF), b(Blocks.GRAVEL), b(Blocks.SNOW_BLOCK), calcite);
        t.under = b(Blocks.STONE);
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(tuff, tuff, b(Blocks.TUFF_BRICKS), b(Blocks.POLISHED_ANDESITE), calcite);
        t.plazaEdge = b(Blocks.WAXED_OXIDIZED_CUT_COPPER);
        t.path = of(b(Blocks.TUFF_BRICKS), b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.ANDESITE));
        t.pillar = b(Blocks.TUFF_BRICK_WALL);
        t.pillarAlt = b(Blocks.STONE_BRICK_WALL);
        t.pillarBroken = b(Blocks.COBBLESTONE_WALL);
        t.pillarHead = b(Blocks.SEA_LANTERN);
        t.pillarBase = b(Blocks.CHISELED_TUFF_BRICKS);
        t.pillarSlabs = of(b(Blocks.TUFF_BRICK_SLAB), b(Blocks.STONE_BRICK_SLAB));
        t.wall = of(b(Blocks.TUFF_BRICKS), b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.POLISHED_TUFF), b(Blocks.ANDESITE));
        t.wallSlab = b(Blocks.TUFF_BRICK_SLAB);
        t.wallCarpet = b(Blocks.LIGHT_GRAY_CARPET);
        t.bush = null; // a bare peak: no shrubs
        t.smallTreeLog = null;
        t.edge = b(Blocks.TUFF_BRICKS);
        t.edgeTop = b(Blocks.TUFF_BRICK_WALL);
        t.edgeHeight = 6;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.SPRUCE_LOG), b(Blocks.STONE), b(Blocks.TUFF));
        t.sceneryLeaves = new BlockState[] {null, null, null};
        t.plants = of(b(Blocks.LIGHTNING_ROD), b(Blocks.SNOW), b(Blocks.SNOW));
        return t;
    }

    /** The Pale Choir's hall of echoes: pale quartz and calcite, deepslate tiles, soul lanterns, amethyst. */
    private static ArenaTheme paleChoir() {
        ArenaTheme t = new ArenaTheme("pale_choir", "Pale Choir's hall of echoes");
        BlockState quartz = b(Blocks.SMOOTH_QUARTZ), calcite = b(Blocks.CALCITE), tiles = b(Blocks.DEEPSLATE_TILES);
        t.top = of(b(Blocks.GRASS_BLOCK), b(Blocks.GRASS_BLOCK), b(Blocks.COARSE_DIRT), b(Blocks.PODZOL), calcite, b(Blocks.GRAVEL));
        t.under = b(Blocks.DIRT);
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(quartz, quartz, b(Blocks.QUARTZ_BRICKS), calcite, tiles);
        t.plazaEdge = b(Blocks.POLISHED_DEEPSLATE);
        t.path = of(b(Blocks.QUARTZ_BRICKS), tiles, b(Blocks.CRACKED_DEEPSLATE_TILES), calcite);
        t.pillar = b(Blocks.QUARTZ_PILLAR);
        t.pillarAlt = b(Blocks.DEEPSLATE_TILE_WALL);
        t.pillarBroken = b(Blocks.POLISHED_DEEPSLATE_WALL);
        t.pillarHead = b(Blocks.SOUL_LANTERN);
        t.pillarBase = b(Blocks.CHISELED_QUARTZ_BLOCK);
        t.pillarSlabs = of(b(Blocks.QUARTZ_SLAB), b(Blocks.DEEPSLATE_TILE_SLAB));
        t.light = b(Blocks.SOUL_LANTERN);
        t.wallLight = b(Blocks.SOUL_LANTERN);
        t.wall = of(b(Blocks.QUARTZ_BRICKS), tiles, b(Blocks.CRACKED_DEEPSLATE_TILES), calcite, b(Blocks.POLISHED_DEEPSLATE));
        t.wallSlab = b(Blocks.QUARTZ_SLAB);
        t.wallCarpet = b(Blocks.PURPLE_CARPET);
        t.bush = b(Blocks.SPRUCE_LEAVES);
        t.smallTreeLog = b(Blocks.STRIPPED_BIRCH_LOG);
        t.smallTreeLeaves = null;
        t.edge = b(Blocks.QUARTZ_BRICKS);
        t.edgeTop = b(Blocks.DEEPSLATE_TILE_WALL);
        t.edgeHeight = 6;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.STRIPPED_BIRCH_LOG), b(Blocks.BIRCH_LOG), b(Blocks.CALCITE));
        t.sceneryLeaves = new BlockState[] {null, null, null};
        t.plants = of(b(Blocks.SMALL_AMETHYST_BUD), b(Blocks.SHORT_GRASS), b(Blocks.FERN), b(Blocks.SHORT_GRASS));
        return t;
    }

    /** Sir Aldric's black citadel: blackstone and basalt, red banners, crimson nylium cracks, soul fire braziers. */
    private static ArenaTheme oathbreaker() {
        ArenaTheme t = new ArenaTheme("oathbreaker", "Oathbreaker's black citadel");
        BlockState black = b(Blocks.POLISHED_BLACKSTONE_BRICKS), basalt = b(Blocks.POLISHED_BASALT), gilded = b(Blocks.GILDED_BLACKSTONE);
        t.top = of(b(Blocks.COARSE_DIRT), b(Blocks.COARSE_DIRT), b(Blocks.PODZOL), b(Blocks.GRAVEL), b(Blocks.BLACKSTONE), b(Blocks.TUFF));
        t.under = b(Blocks.DIRT);
        t.base = b(Blocks.BLACKSTONE);
        t.plaza = of(black, black, b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), b(Blocks.POLISHED_BLACKSTONE), b(Blocks.CHISELED_POLISHED_BLACKSTONE));
        t.plazaEdge = b(Blocks.POLISHED_BLACKSTONE);
        t.path = of(black, b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), b(Blocks.POLISHED_BLACKSTONE), b(Blocks.BLACKSTONE));
        t.pillar = basalt;
        t.pillarAlt = b(Blocks.POLISHED_BLACKSTONE_BRICK_WALL);
        t.pillarBroken = b(Blocks.BLACKSTONE_WALL);
        t.pillarHead = b(Blocks.SOUL_LANTERN);
        t.pillarBase = gilded;
        t.pillarSlabs = of(b(Blocks.POLISHED_BLACKSTONE_BRICK_SLAB), b(Blocks.BLACKSTONE_SLAB));
        t.light = b(Blocks.SOUL_LANTERN);
        t.wallLight = b(Blocks.LANTERN);
        t.wall = of(black, b(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS), b(Blocks.POLISHED_BLACKSTONE), basalt, gilded);
        t.wallSlab = b(Blocks.POLISHED_BLACKSTONE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.RED_CARPET);
        t.bush = b(Blocks.DARK_OAK_LEAVES);
        t.smallTreeLog = b(Blocks.DARK_OAK_LOG);
        t.smallTreeLeaves = null;
        t.edge = black;
        t.edgeTop = b(Blocks.POLISHED_BLACKSTONE_BRICK_WALL);
        t.edgeHeight = 7;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.DARK_OAK_LOG), b(Blocks.STRIPPED_DARK_OAK_LOG), b(Blocks.BASALT));
        t.sceneryLeaves = new BlockState[] {null, null, null};
        t.plants = of(b(Blocks.DEAD_BUSH), b(Blocks.SHORT_GRASS), b(Blocks.FERN), b(Blocks.SHORT_GRASS));
        return t;
    }

    /** The Hollow King's Throne of Ash: grey ash and tuff, gold-trimmed deepslate, cold soul fire, burnt trees. */
    private static ArenaTheme hollowKing() {
        ArenaTheme t = new ArenaTheme("hollow_king", "Throne of Ash");
        BlockState tiles = b(Blocks.DEEPSLATE_TILES), bricks = b(Blocks.POLISHED_DEEPSLATE), gold = b(Blocks.GILDED_BLACKSTONE);
        t.top = of(b(Blocks.GRAVEL), b(Blocks.TUFF), b(Blocks.COARSE_DIRT), b(Blocks.GRAVEL), b(Blocks.SMOOTH_BASALT), b(Blocks.TUFF));
        t.under = b(Blocks.DIRT);
        t.base = b(Blocks.DEEPSLATE);
        t.plaza = of(tiles, tiles, b(Blocks.CRACKED_DEEPSLATE_TILES), bricks, b(Blocks.CHISELED_DEEPSLATE));
        t.plazaEdge = b(Blocks.POLISHED_TUFF);
        t.path = of(tiles, b(Blocks.CRACKED_DEEPSLATE_TILES), b(Blocks.TUFF_BRICKS), b(Blocks.POLISHED_TUFF));
        t.pillar = b(Blocks.DEEPSLATE_BRICKS);
        t.pillarAlt = b(Blocks.DEEPSLATE_TILE_WALL);
        t.pillarBroken = b(Blocks.COBBLED_DEEPSLATE_WALL);
        t.pillarHead = b(Blocks.SOUL_LANTERN);
        t.pillarBase = gold;
        t.pillarSlabs = of(b(Blocks.DEEPSLATE_TILE_SLAB), b(Blocks.TUFF_BRICK_SLAB));
        t.light = b(Blocks.SOUL_LANTERN);
        t.wallLight = b(Blocks.SOUL_LANTERN);
        t.wall = of(b(Blocks.DEEPSLATE_BRICKS), b(Blocks.CRACKED_DEEPSLATE_BRICKS), tiles, b(Blocks.TUFF_BRICKS), gold);
        t.wallSlab = b(Blocks.DEEPSLATE_BRICK_SLAB);
        t.wallCarpet = b(Blocks.YELLOW_CARPET);
        t.bush = b(Blocks.DARK_OAK_LEAVES);
        t.smallTreeLog = b(Blocks.STRIPPED_DARK_OAK_LOG);
        t.smallTreeLeaves = null;
        t.edge = b(Blocks.DEEPSLATE_BRICKS);
        t.edgeTop = b(Blocks.DEEPSLATE_BRICK_WALL);
        t.edgeHeight = 8;
        t.scenery = Scenery.DEAD_TREES;
        t.sceneryLogs = of(b(Blocks.STRIPPED_DARK_OAK_LOG), b(Blocks.STRIPPED_SPRUCE_LOG), b(Blocks.BASALT));
        t.sceneryLeaves = new BlockState[] {null, null, null};
        t.plants = of(b(Blocks.DEAD_BUSH), b(Blocks.DEAD_BUSH), b(Blocks.SHORT_GRASS), b(Blocks.FERN));
        return t;
    }
}
