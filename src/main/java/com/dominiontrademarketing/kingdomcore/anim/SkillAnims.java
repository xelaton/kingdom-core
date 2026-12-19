package com.dominiontrademarketing.kingdomcore.anim;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import javax.annotation.Nullable;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.skills.SkillRegistry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Class skill animations. When a skill is cast the server tells the caster and everyone who can see them to play
 * the skill's animation (assets/kingdom_core/player_animations/&lt;class&gt;_&lt;skill&gt;.json, made by
 * tools/anim/make_*_anims.py). Player Animator (shipped with Better Combat) plays it on the client, above
 * Better Combat's swings, then hands back. A dodge cuts it short.
 */
public final class SkillAnims {
    /** Classes whose active skills all have animations. The boot check holds every one of them to that. */
    public static final Set<String> ANIMATED_CLASSES = Set.of("warrior", "mage", "archer");

    private SkillAnims() {}

    public static void register(IEventBus modBus) {
        ArcherSync.register();
        ArcherSignal.register(modBus);
        modBus.addListener(SkillAnims::registerPayload);
        modBus.addListener(MageEffect::register);
        modBus.addListener(WarriorEffect::register);
        if (FMLEnvironment.dist.isClient()) SkillAnimClient.init(modBus);
    }

    /** The animation for a class skill ("warrior_cleave"), or null when that class has none. */
    @Nullable
    public static String animationFor(String classId, String skillId) {
        return ANIMATED_CLASSES.contains(classId) ? classId + "_" + skillId : null;
    }

    /** Called once a skill was cast successfully. */
    public static void play(ServerPlayer player, String classId, String skillId) {
        String animation = animationFor(classId, skillId);
        if (animation != null) send(player, animation);
    }

    /** Ends the player's skill animation early (a dodge). */
    public static void stop(ServerPlayer player) {
        send(player, "");
    }

    static void send(ServerPlayer player, String animation) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new Payload(player.getId(), animation));
    }

    /** Play {@code animation} on the player with {@code entityId}; an empty animation stops it. */
    public record Payload(int entityId, String animation) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "skill_anim"));
        public static final StreamCodec<ByteBuf, Payload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Payload::entityId,
                ByteBufCodecs.stringUtf8(64), Payload::animation,
                Payload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void registerPayload(RegisterPayloadHandlersEvent event) {
        // The client class is only touched when a packet arrives, which only happens on a client.
        event.registrar("1").playToClient(Payload.TYPE, Payload.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) SkillAnimClient.receive(payload.entityId(), payload.animation());
        }));
    }

    /**
     * Boot check: every active skill of an animated class has an animation file that Player Animator can read
     * (named after the file, a positive length, keyframes). Returns "OK ..." or "FAIL ...".
     */
    public static String selfTest() {
        List<String> bad = new ArrayList<>();
        if (!WarriorEffect.roundTrips()) bad.add("Warrior effect packet round trip");
        Set<String> checked = new TreeSet<>();
        for (String key : SkillRegistry.activeKeys()) {
            int colon = key.indexOf(':');
            if (colon < 0) continue;
            String animation = animationFor(key.substring(0, colon), key.substring(colon + 1));
            if (animation == null) continue;
            String path = "/assets/" + KingdomCore.MODID + "/player_animations/" + animation + ".json";
            try (InputStream in = SkillAnims.class.getResourceAsStream(path)) {
                if (in == null) {
                    bad.add(key + " has no " + animation + ".json");
                    continue;
                }
                JsonObject json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonObject emote = json.getAsJsonObject("emote");
                if (!animation.equals(json.get("name").getAsString())) bad.add(animation + " is named " + json.get("name"));
                else if (emote == null || emote.get("endTick").getAsInt() <= 0 || emote.getAsJsonArray("moves").isEmpty()) bad.add(animation + " is empty");
                else if (emote.get("stopTick").getAsInt() <= emote.get("endTick").getAsInt()) bad.add(animation + " never hands back");
                else checked.add(animation);
            } catch (Exception e) {
                bad.add(animation + " unreadable: " + e.getMessage());
            }
        }
        for (String cls : ANIMATED_CLASSES) {
            if (checked.stream().noneMatch(a -> a.startsWith(cls + "_")) && bad.stream().noneMatch(b -> b.startsWith(cls))) {
                bad.add(cls + " has no active skills registered");
            }
        }
        return bad.isEmpty() ? "OK " + checked.size() + " skill animations " + checked : "FAIL " + bad;
    }
}
