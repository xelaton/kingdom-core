package com.dominiontrademarketing.kingdomcore.registry;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.item.SecretItems;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.DeferredSpawnEggItem;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Enemy drops (crafting materials for the later gear pass) and a spawn egg for every enemy, for testing. */
public final class ModItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(KingdomCore.MODID);
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(KingdomCore.MODID);

    /** Drop ids. Textures: textures/item/&lt;id&gt;.png (tools/enemies/make_enemies.py). */
    public static final List<String> DROPS = List.of(
            "elven_fletching", "warden_bark", "troll_hide", "troll_tooth", "bog_jelly", "shale_gel", "gloom_gel",
            "tainted_blood", "manor_key", "blood_vial", "nobles_signet", "wolf_pelt", "moonfang", "dusk_silk",
            "crone_brew", "grave_iron", "necrotic_bone", "cursed_wrap", "banshee_veil", "frost_shard", "sand_gel", "goblin_trinket",
            "thorn_hide", "scorpion_stinger", "golem_crystal", "wisp_essence", "harpy_feather", "burrower_fang");

    /**
     * Act 2 gate boss drops: the alloy part for the next gear tier. Textures: tools/enemies/act2_items.py.
     */
    public static final List<String> GATE_PARTS = List.of("tideglass", "emberiron", "heartwood", "stormscale", "echo_silver", "oathsteel");

    /**
     * First-clear trophies of our own gate bosses: the boss's head as a block you can place, like the Twilight
     * Forest trophies, so every boss on the Bosses path has the same kind of icon. Every new gate boss gets one
     * (models: tools/enemies/boss_trophy.py).
     */
    public static final List<String> TROPHIES = List.of("drowned_bishop_trophy", "forge_titan_trophy", "rootmother_trophy",
            "storm_wyrm_trophy", "pale_choir_trophy", "oathbreaker_trophy", "hollow_king_trophy");

    /** Secret items from the rare bosses (not craftable, not in the creative tabs). */
    public static final List<String> SECRETS = List.of("tollbreaker_maul", "gelheart_chestplate", "crimson_kiss", "moonhide_hood",
            "hollowhorn", "veilstep_boots", "wyrmscale_shield");

    /**
     * The enemies' own weapons, only ever held by them (drop chance 0, not craftable, not in the creative tabs). Damage
     * comes from the enemy, not the item. Textures: tools/enemies/make_mob_weapons.py.
     */
    public static final DeferredItem<Item> DUSKBLADE_DAGGER = ITEMS.registerSimpleItem("duskblade_dagger", new Item.Properties().stacksTo(1));
    public static final DeferredItem<Item> WARDEN_GLAIVE = ITEMS.registerSimpleItem("warden_glaive", new Item.Properties().stacksTo(1));

    private static final List<DeferredItem<? extends Item>> DROP_ITEMS = new ArrayList<>();
    private static final List<DeferredItem<DeferredSpawnEggItem>> EGGS = new ArrayList<>();

    static {
        for (String id : DROPS) DROP_ITEMS.add(ITEMS.registerSimpleItem(id));
        egg("greenwood_archer", ModEnemies.GREENWOOD_ARCHER, 0x3f6a2a, 0xe8d070);
        egg("greenwood_warden", ModEnemies.GREENWOOD_WARDEN, 0x6a4a2a, 0xc8a040);
        egg("mossback_troll", ModEnemies.MOSSBACK_TROLL, 0x7a8070, 0x4a7a2a);
        egg("bog_slime", ModEnemies.BOG_SLIME, 0x5a7a2a, 0x22300e);
        egg("gloom_slime", ModEnemies.GLOOM_SLIME, 0x141018, 0xb040f0);
        egg("shale_slime", ModEnemies.SHALE_SLIME, 0x8a8a8a, 0x4a4a4a);
        egg("duskblade", ModEnemies.DUSKBLADE, 0x4a2a5e, 0x7af07a);
        egg("vampire_noble", ModEnemies.VAMPIRE_NOBLE, 0x8a1a22, 0xece4e0);
        egg("bloodthrall", ModEnemies.BLOODTHRALL, 0x7a7a72, 0xd02020);
        egg("werewolf", ModEnemies.WEREWOLF, 0x6a4a2a, 0x7a7a7a);
        egg("road_bandit", ModEnemies.ROAD_BANDIT, 0x6a4a2a, 0xa02020);
        egg("tunnel_goblin", ModEnemies.TUNNEL_GOBLIN, 0x6a9a3a, 0xfff080);
        egg("carrion_ghoul", ModEnemies.CARRION_GHOUL, 0x8a8a86, 0xf8f8f8);
        egg("bog_crone", ModEnemies.BOG_CRONE, 0x4a6a3a, 0x8c3cbe);
        egg("grave_knight", ModEnemies.GRAVE_KNIGHT, 0xd8d4c4, 0x8a6a4a);
        egg("bone_caller", ModEnemies.BONE_CALLER, 0x1a1a1e, 0x60f060);
        egg("sun_cursed", ModEnemies.SUN_CURSED, 0xd8ccaa, 0xf08020);
        egg("wailing_banshee", ModEnemies.WAILING_BANSHEE, 0xe8eef0, 0x202830);
        egg("blizzard_wraith", ModEnemies.BLIZZARD_WRAITH, 0xf0f4f8, 0x60c0f8);
        egg("sand_slime", ModEnemies.SAND_SLIME, 0xd8c078, 0x5a4a2a);
        egg("hill_troll", ModEnemies.HILL_TROLL, 0xc8a070, 0x6a4a2a);
        egg("frost_troll", ModEnemies.FROST_TROLL, 0xa8c8e0, 0xf4faff);
        egg("thornling", ModEnemies.THORNLING, 0x4a8a2e, 0xe02020);
        egg("moss_wolf", ModEnemies.MOSS_WOLF, 0x5e6a58, 0x5a8a2e);
        egg("thorn_boar", ModEnemies.THORN_BOAR, 0x5a3a26, 0xe8e0c8);
        egg("marsh_wisp", ModEnemies.MARSH_WISP, 0xd0fff0, 0x80e0c0);
        egg("mire_grabber", ModEnemies.MIRE_GRABBER, 0x6a5236, 0xf0e040);
        egg("cliff_harpy", ModEnemies.CLIFF_HARPY, 0x7a6a58, 0xd8b090);
        egg("crystal_golem", ModEnemies.CRYSTAL_GOLEM, 0x3a3a44, 0x8ab8f0);
        egg("dune_scorpion", ModEnemies.DUNE_SCORPION, 0xd8b878, 0x5a2a6a);
        egg("dune_burrower", ModEnemies.DUNE_BURROWER, 0xc8a868, 0x5a2a2a);
        egg("night_bat", ModEnemies.NIGHT_BAT, 0x1e1a1e, 0xe02020);
        egg("grimtooth", ModBosses.GRIMTOOTH, 0x5a6a50, 0x8a6a3a);
        egg("mother_gloam", ModBosses.MOTHER_GLOAM, 0x4a6a2a, 0x9ad060);
        egg("crimson_countess", ModBosses.CRIMSON_COUNTESS, 0x6a0a14, 0xf0e8e0);
        egg("pale_alpha", ModBosses.PALE_ALPHA, 0xd8dce0, 0x60d0f8);
        egg("hollow_stag", ModBosses.HOLLOW_STAG, 0xc8d4dc, 0x60b8f8);
        egg("ilvrae", ModBosses.ILVRAE, 0x2a1a3a, 0xb060f0);
        egg("cinderwing", ModBosses.CINDERWING, 0x3a1a14, 0xf08020);
        egg("drowned_bishop", ModGateBosses.DROWNED_BISHOP, 0x28444c, 0xd0aa48);
        egg("forge_titan", ModGateBosses.FORGE_TITAN, 0x2a2c30, 0xff7a1e);
        egg("rootmother", ModGateBosses.ROOTMOTHER, 0x3a2a1c, 0x8a4ab0);
        egg("storm_wyrm", ModGateBosses.STORM_WYRM, 0x1e2838, 0x3aa6e0);
        egg("pale_choir", ModGateBosses.PALE_CHOIR, 0x2e2c3e, 0xc8cad6);
        egg("oathbreaker", ModGateBosses.OATHBREAKER, 0x1a1a1e, 0x9a1e1e);
        egg("hollow_king", ModGateBosses.HOLLOW_KING, 0x5a5650, 0xd4a640);
        for (String id : GATE_PARTS) DROP_ITEMS.add(ITEMS.registerSimpleItem(id));
        for (String id : TROPHIES) {
            var block = BLOCKS.register(id, () -> new com.dominiontrademarketing.kingdomcore.boss.gate.TrophyBlock(
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of().mapColor(net.minecraft.world.level.material.MapColor.STONE)
                            .strength(1.0F).noOcclusion().sound(net.minecraft.world.level.block.SoundType.STONE)));
            DROP_ITEMS.add(ITEMS.registerSimpleBlockItem(id, block, new Item.Properties().rarity(net.minecraft.world.item.Rarity.EPIC)));
        }
        ITEMS.register("tollbreaker_maul", SecretItems.TollbreakerMaul::new);
        ITEMS.register("crimson_kiss", SecretItems.CrimsonKiss::new);
        ITEMS.register("gelheart_chestplate", SecretItems::gelheart);
        ITEMS.register("moonhide_hood", SecretItems::moonhide);
        ITEMS.register("hollowhorn", SecretItems.Hollowhorn::new);
        ITEMS.register("veilstep_boots", SecretItems::veilstep);
        ITEMS.register("wyrmscale_shield", SecretItems.WyrmscaleShield::new);
    }

    private ModItems() {}

    private static void egg(String id, Supplier<? extends EntityType<? extends Mob>> type, int base, int spots) {
        EGGS.add(ITEMS.register(id + "_spawn_egg", () -> new DeferredSpawnEggItem(type, base, spots, new Item.Properties())));
    }

    public static Item drop(String id) {
        return BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, id));
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        SecretItems.register(modBus);
        modBus.addListener(ModItems::onCreativeTabs);
    }

    private static void onCreativeTabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) EGGS.forEach(e -> event.accept(e.get()));
        if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) DROP_ITEMS.forEach(e -> event.accept(e.get()));
    }
}
