package com.dominiontrademarketing.kingdomcore.network;

import com.dominiontrademarketing.kingdomcore.KingdomCore;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Every Kingdom Core packet. Server to client packets carry JSON so the screens and HUD can grow
 * without changing the packet format.
 */
public final class KingdomPayloads {
    private static final int MAX_JSON = 1 << 18;

    private KingdomPayloads() {}

    /** The player's class, coins, skills, cooldowns, quests and next goal, for the HUD and screens. */
    public record Sync(String json) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "sync"));
        public static final StreamCodec<ByteBuf, Sync> STREAM_CODEC =
                ByteBufCodecs.stringUtf8(MAX_JSON).map(Sync::new, Sync::json);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Opens a screen on the client: "skills" (skill tree) or "dialog" (an NPC talking, with buttons). */
    public record OpenScreen(String screen, String json) implements CustomPacketPayload {
        public static final Type<OpenScreen> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "open_screen"));
        public static final StreamCodec<ByteBuf, OpenScreen> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, OpenScreen::screen,
                ByteBufCodecs.stringUtf8(MAX_JSON), OpenScreen::json,
                OpenScreen::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The ghost box for the blueprint a player holds: {"box":[x0,y0,z0,x1,y1,z1],"door":[x,y,z],"ok":true}, or {} for none. */
    public record Preview(String json) implements CustomPacketPayload {
        public static final Type<Preview> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "preview"));
        public static final StreamCodec<ByteBuf, Preview> STREAM_CODEC =
                ByteBufCodecs.stringUtf8(4096).map(Preview::new, Preview::json);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * A damage number or combat call-out at a spot in the world (combat/CombatFx). {@code amount} below 0 shows no number,
     * only the label. {@code kind} is a CombatFx kind, plus CombatFx.MINE when it was the receiver's own hit.
     */
    public record CombatFx(double x, double y, double z, float amount, int kind, String label) implements CustomPacketPayload {
        public static final Type<CombatFx> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "combat_fx"));
        public static final StreamCodec<ByteBuf, CombatFx> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, CombatFx::x,
                ByteBufCodecs.DOUBLE, CombatFx::y,
                ByteBufCodecs.DOUBLE, CombatFx::z,
                ByteBufCodecs.FLOAT, CombatFx::amount,
                ByteBufCodecs.VAR_INT, CombatFx::kind,
                ByteBufCodecs.stringUtf8(64), CombatFx::label,
                CombatFx::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Where the player's party and clan mates are (party/MatesSync), as a JSON array, twice a second when it changes. */
    public record Mates(String json) implements CustomPacketPayload {
        public static final Type<Mates> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "mates"));
        public static final StreamCodec<ByteBuf, Mates> STREAM_CODEC =
                ByteBufCodecs.stringUtf8(1 << 16).map(Mates::new, Mates::json);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Ore Sense (mining/MiningPerks): ores to light up through walls for a while.
     * {"seconds":10,"ores":[[x,y,z,rgb,rich],...]} ({"ores":[]} clears them).
     */
    public record OreSense(String json) implements CustomPacketPayload {
        public static final Type<OreSense> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "ore_sense"));
        public static final StreamCodec<ByteBuf, OreSense> STREAM_CODEC =
                ByteBufCodecs.stringUtf8(1 << 16).map(OreSense::new, OreSense::json);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * The underground HUD line (world/Depths): {"layer","name","tier","lv","deep","next":[x,y,z],"rest","exitY"},
     * or {} on the surface. Sent when it changes.
     */
    public record Depth(String json) implements CustomPacketPayload {
        public static final Type<Depth> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "depth"));
        public static final StreamCodec<ByteBuf, Depth> STREAM_CODEC =
                ByteBufCodecs.stringUtf8(4096).map(Depth::new, Depth::json);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** A smooth dash for the player's own game to run (combat/Dash): direction, blocks, ticks, hop. */
    public record Dash(float x, float z, float distance, int ticks, float hop) implements CustomPacketPayload {
        public static final Type<Dash> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "dash"));
        public static final StreamCodec<ByteBuf, Dash> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Dash::x,
                ByteBufCodecs.FLOAT, Dash::z,
                ByteBufCodecs.FLOAT, Dash::distance,
                ByteBufCodecs.VAR_INT, Dash::ticks,
                ByteBufCodecs.FLOAT, Dash::hop,
                Dash::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Records what fake players are sent (the CI boot check saves the screens for the client layout check). */
    @javax.annotation.Nullable
    public static java.util.function.Consumer<CustomPacketPayload> recorder;

    /** Sends a Kingdom Core packet to one player. Every screen and sync goes through here. */
    public static void send(net.minecraft.server.level.ServerPlayer player, CustomPacketPayload payload) {
        if (recorder != null && player instanceof net.neoforged.neoforge.common.util.FakePlayer) recorder.accept(payload);
        if (payload instanceof OpenScreen open) StayOpen.sent(player, open.screen());
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("6");
        KingdomActionPayload.register(registrar);
        com.dominiontrademarketing.kingdomcore.update.ClientVersion.registerPayload(registrar);
        // The client classes are only touched when a packet arrives, which only happens on a client.
        registrar.playToClient(Sync.TYPE, Sync.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.ClientState.receive(payload.json());
        }));
        registrar.playToClient(Preview.TYPE, Preview.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.KingdomPreview.receive(payload.json());
        }));
        registrar.playToClient(CombatFx.TYPE, CombatFx.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.CombatFxClient.receive(payload);
        }));
        registrar.playToClient(Dash.TYPE, Dash.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.DashClient.receive(payload);
        }));
        registrar.playToClient(Mates.TYPE, Mates.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.MatesClient.receive(payload.json());
        }));
        registrar.playToClient(OreSense.TYPE, OreSense.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.OreSenseClient.receive(payload.json());
        }));
        registrar.playToClient(Depth.TYPE, Depth.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.DepthHud.receive(payload.json());
        }));
        registrar.playToClient(OpenScreen.TYPE, OpenScreen.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) com.dominiontrademarketing.kingdomcore.client.ClientState.open(payload.screen(), payload.json());
        }));
    }
}
