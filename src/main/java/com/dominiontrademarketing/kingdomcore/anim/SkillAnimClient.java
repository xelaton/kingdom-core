package com.dominiontrademarketing.kingdomcore.anim;

import java.util.HashSet;
import java.util.Set;

import com.dominiontrademarketing.kingdomcore.KingdomCore;

import dev.kosmx.playerAnim.api.IPlayable;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * Client half of {@link SkillAnims}: one Player Animator layer per player, above Better Combat's (it uses 1-4 and
 * 2000), so a skill animation wins over a weapon swing while it plays and then hands back. Player Animator's classes
 * are only touched through {@link Layer}, and only when the mod is loaded.
 */
public final class SkillAnimClient {
    static final int PRIORITY = 3000;
    static final ResourceLocation LAYER_ID = ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "skill");
    private static final Set<String> WARNED = new HashSet<>();
    /** Animations started on this client (the agent play test reads it). */
    private static int played = 0;

    private SkillAnimClient() {}

    static boolean available() {
        return ModList.get() != null && ModList.get().isLoaded("playeranimator");
    }

    static void init(IEventBus modBus) {
        modBus.addListener(MageHand::register);
        modBus.addListener(WarriorHand::register);
        NeoForge.EVENT_BUS.addListener(MageCastFx::tick);
        NeoForge.EVENT_BUS.addListener(MageCastFx::render);
        ArcherFx.register();
        modBus.addListener(ArcherPose::register);
        modBus.addListener((FMLClientSetupEvent event) -> {
            if (available()) event.enqueueWork(Layer::register);
            else KingdomCore.LOGGER.warn("Player Animator is not loaded: class skill animations are off");
        });
    }

    static void receive(int entityId, String animation) {
        Minecraft mc = Minecraft.getInstance();
        if (!available() || mc.level == null) return;
        if (mc.level.getEntity(entityId) instanceof AbstractClientPlayer player) {
            if (ArcherPose.receive(player, animation)) return;
            if (animation.equals("archer_roll")) ArcherFx.roll(player);
            if (mc.player == player) MageHand.play(mc.player, animation);
            MageCastFx.replace(player, animation);
            WarriorFx.replace(player, animation);
            if (mc.player == player) WarriorHand.play(mc.player, animation);
            if (animation.isEmpty()) Layer.stop(player);
            else if (Layer.play(player, animation)) played++;
        }
    }

    public static int played() {
        return played;
    }

    /** Everything that names a Player Animator class. */
    private static final class Layer {
        static void register() {
            MageMotion.register();
            ArcherMotion.register();
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, PRIORITY, player -> new ModifierLayer<>());
        }

        @SuppressWarnings("unchecked")
        static ModifierLayer<IAnimation> of(AbstractClientPlayer player) {
            return PlayerAnimationAccess.getPlayerAssociatedData(player).get(LAYER_ID) instanceof ModifierLayer<?> layer
                    ? (ModifierLayer<IAnimation>) layer : null;
        }

        static boolean play(AbstractClientPlayer player, String animation) {
            ModifierLayer<IAnimation> layer = of(player);
            IPlayable playable = PlayerAnimationRegistry.getAnimation(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, animation));
            if (layer == null || playable == null) {
                if (WARNED.add(animation)) KingdomCore.LOGGER.warn("Skill animation {} can't play (layer {}, animation {})", animation, layer != null, playable != null);
                return false;
            }
            IAnimation clip = playable.playAnimation();
            int fade = 2;
            if (WarriorHand.supported(animation)) {
                clip = new WarriorMotion(player, animation, clip);
                fade = layer.isActive() ? 3 : 1;
            } else if (animation.startsWith("archer_")) {
                clip = new ArcherMotion(player, animation, clip);
                fade = layer.isActive() ? 2 : 1;
            } else if (animation.startsWith("mage_")) {
                clip = new MageMotion(player, animation, clip);
                fade = layer.isActive() ? 4 : 2;
            }
            layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fade, Ease.OUTSINE), clip);
            return true;
        }

        static void stop(AbstractClientPlayer player) {
            ModifierLayer<IAnimation> layer = of(player);
            if (layer != null && layer.isActive()) layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.INOUTSINE), null);
        }
    }
}
