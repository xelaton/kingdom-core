package com.dominiontrademarketing.kingdomcore.registry;

import java.util.List;
import java.util.function.Supplier;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.boss.gate.DrownedBishop;
import com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan;
import com.dominiontrademarketing.kingdomcore.boss.gate.HollowKing;
import com.dominiontrademarketing.kingdomcore.boss.gate.Rootmother;
import com.dominiontrademarketing.kingdomcore.boss.gate.Oathbreaker;
import com.dominiontrademarketing.kingdomcore.boss.gate.PaleChoir;
import com.dominiontrademarketing.kingdomcore.boss.gate.StormWyrm;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Act 2 gate bosses: our own bosses past the Snow Queen (see boss/gate/GateBoss). */
public final class ModGateBosses {
    private static final DeferredRegister<EntityType<?>> TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, KingdomCore.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<DrownedBishop>> DROWNED_BISHOP =
            TYPES.register("drowned_bishop", () -> EntityType.Builder.of(DrownedBishop::new, MobCategory.MONSTER)
                    .sized(1.6f, 3.4f).eyeHeight(2.6f).clientTrackingRange(10).build("drowned_bishop"));
    public static final DeferredHolder<EntityType<?>, EntityType<ForgeTitan>> FORGE_TITAN =
            TYPES.register("forge_titan", () -> EntityType.Builder.of(ForgeTitan::new, MobCategory.MONSTER)
                    .sized(2.2f, 4.2f).eyeHeight(3.4f).fireImmune().clientTrackingRange(10).build("forge_titan"));
    public static final DeferredHolder<EntityType<?>, EntityType<Rootmother>> ROOTMOTHER =
            TYPES.register("rootmother", () -> EntityType.Builder.of(Rootmother::new, MobCategory.MONSTER)
                    .sized(2.4f, 3.8f).eyeHeight(3.0f).clientTrackingRange(10).build("rootmother"));
    public static final DeferredHolder<EntityType<?>, EntityType<StormWyrm>> STORM_WYRM =
            TYPES.register("storm_wyrm", () -> EntityType.Builder.of(StormWyrm::new, MobCategory.MONSTER)
                    .sized(2.6f, 2.8f).eyeHeight(2.4f).clientTrackingRange(10).build("storm_wyrm"));
    public static final DeferredHolder<EntityType<?>, EntityType<PaleChoir>> PALE_CHOIR =
            TYPES.register("pale_choir", () -> EntityType.Builder.of(PaleChoir::new, MobCategory.MONSTER)
                    .sized(1.4f, 3.6f).eyeHeight(3.0f).clientTrackingRange(10).build("pale_choir"));
    public static final DeferredHolder<EntityType<?>, EntityType<Oathbreaker>> OATHBREAKER =
            TYPES.register("oathbreaker", () -> EntityType.Builder.of(Oathbreaker::new, MobCategory.MONSTER)
                    .sized(1.2f, 3.2f).eyeHeight(2.8f).clientTrackingRange(10).build("oathbreaker"));
    public static final DeferredHolder<EntityType<?>, EntityType<HollowKing>> HOLLOW_KING =
            TYPES.register("hollow_king", () -> EntityType.Builder.of(HollowKing::new, MobCategory.MONSTER)
                    .sized(1.2f, 3.4f).eyeHeight(3.0f).fireImmune().clientTrackingRange(10).build("hollow_king"));

    /** Every gate boss, for spawn eggs and the boot check. */
    public static List<Supplier<? extends EntityType<? extends Mob>>> all() {
        return List.of(DROWNED_BISHOP, FORGE_TITAN, ROOTMOTHER, STORM_WYRM, PALE_CHOIR, OATHBREAKER, HOLLOW_KING);
    }

    private ModGateBosses() {}

    public static void register(IEventBus modBus) {
        TYPES.register(modBus);
        modBus.addListener(ModGateBosses::onAttributes);
    }

    private static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(DROWNED_BISHOP.get(), DrownedBishop.createAttributes().build());
        event.put(FORGE_TITAN.get(), ForgeTitan.createAttributes().build());
        event.put(ROOTMOTHER.get(), Rootmother.createAttributes().build());
        event.put(STORM_WYRM.get(), StormWyrm.createAttributes().build());
        event.put(PALE_CHOIR.get(), PaleChoir.createAttributes().build());
        event.put(OATHBREAKER.get(), Oathbreaker.createAttributes().build());
        event.put(HOLLOW_KING.get(), HollowKing.createAttributes().build());
    }
}
