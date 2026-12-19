package com.dominiontrademarketing.kingdomcore.client;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.enemy.MossbackTroll;
import com.dominiontrademarketing.kingdomcore.enemy.Werewolf;
import com.dominiontrademarketing.kingdomcore.registry.ModBosses;
import com.dominiontrademarketing.kingdomcore.registry.ModEnemies;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.SlimeRenderer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Slime;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

/** Client only: how each world enemy is drawn. */
public final class EnemyRenderers {
    private EnemyRenderers() {}

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, path);
    }

    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEnemies.GREENWOOD_ARCHER.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.GREENWOOD_WARDEN.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.DUSKBLADE.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.VAMPIRE_NOBLE.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.BLOODTHRALL.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.BOG_SLIME.get(), KingdomSlimeRenderer::new);
        event.registerEntityRenderer(ModEnemies.GLOOM_SLIME.get(), KingdomSlimeRenderer::new);
        event.registerEntityRenderer(ModEnemies.SHALE_SLIME.get(), KingdomSlimeRenderer::new);
        event.registerEntityRenderer(ModEnemies.MOSSBACK_TROLL.get(), TrollRenderer::new);
        event.registerEntityRenderer(ModEnemies.WEREWOLF.get(), WerewolfRenderer::new);
        // Batch 2
        event.registerEntityRenderer(ModEnemies.ROAD_BANDIT.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.TUNNEL_GOBLIN.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.CARRION_GHOUL.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.BOG_CRONE.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.GRAVE_KNIGHT.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.BONE_CALLER.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.SUN_CURSED.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.WAILING_BANSHEE.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.BLIZZARD_WRAITH.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModEnemies.SAND_SLIME.get(), KingdomSlimeRenderer::new);
        event.registerEntityRenderer(ModEnemies.HILL_TROLL.get(), c -> scaledGeo(c, "hill_troll", 1.1f, 1.0f));
        event.registerEntityRenderer(ModEnemies.FROST_TROLL.get(), c -> scaledGeo(c, "frost_troll", 1.2f, 1.1f));
        event.registerEntityRenderer(ModEnemies.THORNLING.get(), c -> scaledGeo(c, "thornling", 1.0f, 0.42f));
        event.registerEntityRenderer(ModEnemies.MOSS_WOLF.get(), c -> scaledGeo(c, "moss_wolf", 1.0f, 0.54f));
        event.registerEntityRenderer(ModEnemies.THORN_BOAR.get(), c -> scaledGeo(c, "thorn_boar", 1.0f, 0.66f));
        event.registerEntityRenderer(ModEnemies.MARSH_WISP.get(), c -> new GlowGeoRenderer<>(c, "marsh_wisp"));
        event.registerEntityRenderer(ModEnemies.MIRE_GRABBER.get(), c -> scaledGeo(c, "mire_grabber", 1.0f, 0.60f));
        event.registerEntityRenderer(ModEnemies.CLIFF_HARPY.get(), c -> scaledGeo(c, "cliff_harpy", 1.0f, 0.42f));
        event.registerEntityRenderer(ModEnemies.CRYSTAL_GOLEM.get(), c -> scaledGeo(c, "crystal_golem", 1.1f, 0.96f));
        event.registerEntityRenderer(ModEnemies.DUNE_SCORPION.get(), c -> scaledGeo(c, "dune_scorpion", 1.0f, 0.78f));
        event.registerEntityRenderer(ModEnemies.DUNE_BURROWER.get(), c -> scaledGeo(c, "dune_burrower", 1.0f, 0.60f));
        event.registerEntityRenderer(ModEnemies.NIGHT_BAT.get(), c -> scaledGeo(c, "night_bat", 1.0f, 0.30f));
        event.registerEntityRenderer(ModEnemies.BOULDER.get(), c -> new net.minecraft.client.renderer.entity.ThrownItemRenderer<>(c, 2.0f, false));
        // Rare bosses
        event.registerEntityRenderer(ModBosses.GRIMTOOTH.get(), c -> new BossGeoRenderer<>(c, "grimtooth", 1.6f, 1.7f));
        event.registerEntityRenderer(ModBosses.PALE_ALPHA.get(), c -> new BossGeoRenderer<>(c, "pale_alpha", 1.5f, 1.1f));
        event.registerEntityRenderer(ModBosses.MOTHER_GLOAM.get(), KingdomSlimeRenderer::new);
        event.registerEntityRenderer(ModBosses.CRIMSON_COUNTESS.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModBosses.COUNTESS_MIRROR.get(), MirrorRenderer::new);
        event.registerEntityRenderer(ModBosses.HOLLOW_STAG.get(), c -> new GlowGeoRenderer<>(c, "hollow_stag", 1.2f, 1.1f));
        event.registerEntityRenderer(ModBosses.SPIRIT_WOLF.get(), c -> new GlowGeoRenderer<>(c, "spirit_wolf"));
        event.registerEntityRenderer(ModBosses.ILVRAE.get(), SkinnedHumanoidRenderer::new);
        event.registerEntityRenderer(ModBosses.ILVRAE_SHADE.get(), MirrorRenderer::new);
        event.registerEntityRenderer(ModBosses.CINDERWING.get(), c -> new BossGeoRenderer<>(c, "cinderwing", 1.6f, 1.6f));
        // Act 2 gate bosses
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.DROWNED_BISHOP.get(), c -> scaledGeo(c, "drowned_bishop", 1.0f, 1.4f));
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.FORGE_TITAN.get(), ForgeTitanRenderer::new);
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.ROOTMOTHER.get(), c -> scaledGeo(c, "rootmother", 1.0f, 1.8f));
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.STORM_WYRM.get(), c -> scaledGeo(c, "storm_wyrm", 1.4f, 2.0f));
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.PALE_CHOIR.get(), c -> scaledGeo(c, "pale_choir", 1.4f, 1.2f));
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.OATHBREAKER.get(), c -> scaledGeo(c, "oathbreaker", 1.6f, 1.2f));
        event.registerEntityRenderer(com.dominiontrademarketing.kingdomcore.registry.ModGateBosses.HOLLOW_KING.get(), c -> scaledGeo(c, "hollow_king", 1.7f, 1.2f));
    }

    static <T extends net.minecraft.world.entity.Entity & software.bernie.geckolib.animatable.GeoAnimatable> ScaledGeoRenderer<T> scaledGeo(
            EntityRendererProvider.Context context, String name, float scale, float shadow) {
        return new ScaledGeoRenderer<>(context, name, scale, shadow);
    }

    /** A GeckoLib model (geo/entity/&lt;name&gt;.geo.json) drawn bigger than it was modelled. */
    static class ScaledGeoRenderer<T extends net.minecraft.world.entity.Entity & software.bernie.geckolib.animatable.GeoAnimatable>
            extends GeoEntityRenderer<T> {
        ScaledGeoRenderer(EntityRendererProvider.Context context, String name, float scale, float shadow) {
            super(context, new LookingGeoModel<>(id(name)));
            withScale(scale);
            this.shadowRadius = shadow;
        }
    }

    /** Rare boss model with glowing parts: textures/entity/&lt;name&gt;_glowmask.png drawn full-bright over it (eyes,
     * embers, molten seams), written by tools/enemies/remodel.py. */
    static class BossGeoRenderer<T extends net.minecraft.world.entity.Entity & software.bernie.geckolib.animatable.GeoAnimatable>
            extends ScaledGeoRenderer<T> {
        BossGeoRenderer(EntityRendererProvider.Context context, String name, float scale, float shadow) {
            super(context, name, scale, shadow);
            addRenderLayer(new software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer<>(this));
        }
    }

    /** Kharzul the Forge Titan: his armor plates disappear as they break. */
    static class ForgeTitanRenderer extends GeoEntityRenderer<com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan> {
        ForgeTitanRenderer(EntityRendererProvider.Context context) {
            super(context, new LookingGeoModel<com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan>(id("forge_titan")) {
                @Override
                public void setCustomAnimations(com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan titan, long instanceId,
                                                software.bernie.geckolib.animation.AnimationState<com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan> state) {
                    super.setCustomAnimations(titan, instanceId, state);
                    for (int i = 0; i < com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan.PLATES; i++) {
                        boolean gone = titan.plateBroken(i);
                        getBone(com.dominiontrademarketing.kingdomcore.boss.gate.ForgeTitan.PLATE_BONES.get(i)).ifPresent(b -> b.setHidden(gone));
                    }
                }
            });
            this.shadowRadius = 1.8f;
        }
    }

    /** Always drawn at full brightness (the marsh wisp glows). */
    static class GlowGeoRenderer<T extends net.minecraft.world.entity.Entity & software.bernie.geckolib.animatable.GeoAnimatable>
            extends ScaledGeoRenderer<T> {
        GlowGeoRenderer(EntityRendererProvider.Context context, String name) {
            this(context, name, 1.0f, 0.0f);
        }

        GlowGeoRenderer(EntityRendererProvider.Context context, String name, float scale, float shadow) {
            super(context, name, scale, shadow);
        }

        @Override
        protected int getBlockLightLevel(T entity, net.minecraft.core.BlockPos pos) {
            return 15;
        }

        /** See-through where the texture is (the wisp's soft shell and fading tail). */
        @Override
        public net.minecraft.client.renderer.RenderType getRenderType(T animatable, ResourceLocation texture, MultiBufferSource buffers,
                                                                      float partialTick) {
            return net.minecraft.client.renderer.RenderType.entityTranslucent(texture);
        }
    }

    /** The countess's mirror copies and Ilvrae's shades: no shadow (that's the tell). */
    static class MirrorRenderer<T extends net.minecraft.world.entity.Mob & com.dominiontrademarketing.kingdomcore.util.Skinned>
            extends SkinnedHumanoidRenderer<T> {
        MirrorRenderer(EntityRendererProvider.Context context) {
            super(context);
            this.shadowRadius = 0;
        }
    }

    /** Vanilla slime model with our own skin per slime type. */
    static class KingdomSlimeRenderer extends SlimeRenderer {
        KingdomSlimeRenderer(EntityRendererProvider.Context context) {
            super(context);
            addLayer(new SlimeDecor(this));
        }

        @Override
        public ResourceLocation getTextureLocation(Slime entity) {
            return id("textures/entity/enemy/" + BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath() + ".png");
        }
    }

    /** GeckoLib model: geo/entity/mossback_troll.geo.json + its animations and texture. */
    static class TrollRenderer extends GeoEntityRenderer<MossbackTroll> {
        TrollRenderer(EntityRendererProvider.Context context) {
            super(context, new LookingGeoModel<>(id("mossback_troll")));
            this.shadowRadius = 1.0f;
        }
    }

    /** Player model and skin by day, GeckoLib wolf-beast at night. */
    static class WerewolfRenderer extends EntityRenderer<Werewolf> {
        private final SkinnedHumanoidRenderer<Werewolf> human;
        private final GeoEntityRenderer<Werewolf> beast;

        WerewolfRenderer(EntityRendererProvider.Context context) {
            super(context);
            this.human = new SkinnedHumanoidRenderer<>(context);
            this.beast = new GeoEntityRenderer<>(context, new LookingGeoModel<>(id("werewolf_beast")));
            this.shadowRadius = 0.6f;
        }

        @Override
        public void render(Werewolf entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
            if (entity.isBeast()) beast.render(entity, yaw, partialTicks, pose, buffers, light);
            else human.render(entity, yaw, partialTicks, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(Werewolf entity) {
            return entity.isBeast() ? beast.getTextureLocation(entity) : human.getTextureLocation(entity);
        }
    }
}
