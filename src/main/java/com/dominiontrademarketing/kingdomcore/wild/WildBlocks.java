package com.dominiontrademarketing.kingdomcore.wild;

import com.dominiontrademarketing.kingdomcore.KingdomCore;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** The Wild Cache: the loot strongbox in every wild site (see {@link WildSites}). */
public final class WildBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(KingdomCore.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(KingdomCore.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, KingdomCore.MODID);

    /** Can't be broken, pushed or blown up in survival: everyone gets their own share from it. */
    public static final DeferredBlock<WildCacheBlock> WILD_CACHE = BLOCKS.register("wild_cache", () -> new WildCacheBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(-1.0F, 3_600_000.0F).noLootTable().noOcclusion()
                    .lightLevel(s -> 3).sound(SoundType.WOOD).pushReaction(PushReaction.BLOCK)));

    /** For operators placing caches by hand (creative); a placed one is a "travelers_camp" cache until set. */
    public static final DeferredItem<BlockItem> WILD_CACHE_ITEM = ITEMS.register("wild_cache",
            () -> new BlockItem(WILD_CACHE.get(), new Item.Properties().rarity(Rarity.UNCOMMON)));

    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WildCacheBlockEntity>> WILD_CACHE_ENTITY =
            BLOCK_ENTITIES.register("wild_cache", () -> BlockEntityType.Builder.of(WildCacheBlockEntity::new, WILD_CACHE.get()).build(null));

    private static final DeferredRegister<net.minecraft.world.level.levelgen.structure.StructureType<?>> STRUCTURE_TYPES =
            DeferredRegister.create(Registries.STRUCTURE_TYPE, KingdomCore.MODID);

    /** Wild sites' jigsaw that only starts on fairly level ground ({@link LevelJigsaw}). */
    public static final DeferredHolder<net.minecraft.world.level.levelgen.structure.StructureType<?>,
            net.minecraft.world.level.levelgen.structure.StructureType<LevelJigsaw>> LEVEL_JIGSAW =
            STRUCTURE_TYPES.register("level_jigsaw", () -> () -> LevelJigsaw.CODEC);

    private WildBlocks() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        STRUCTURE_TYPES.register(modBus);
    }
}
