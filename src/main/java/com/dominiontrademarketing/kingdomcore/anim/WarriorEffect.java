package com.dominiontrademarketing.kingdomcore.anim;

import java.util.List;
import com.dominiontrademarketing.kingdomcore.KingdomCore;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Only server-selected anchors travel over the wire. Spin pulses carry confirmed hits. */
public record WarriorEffect(Kind kind, int actor, Vec3 origin, Vec3 direction, List<Vec3> points)
        implements CustomPacketPayload {
    public enum Kind {
        CUT(14), CRY(31), SLAM(24), RAGE(160), SPIN(60), FRACTURE(34), CONTACT(8);
        final int ticks;
        Kind(int ticks) { this.ticks = ticks; }
    }

    public WarriorEffect { points = List.copyOf(points); }

    private static final Type<WarriorEffect> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "warrior_effect"));
    private static final StreamCodec<ByteBuf,Vec3> POINT = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);
    private static final StreamCodec<ByteBuf,WarriorEffect> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> Kind.values()[i], Kind::ordinal), WarriorEffect::kind,
            ByteBufCodecs.VAR_INT, WarriorEffect::actor, POINT, WarriorEffect::origin, POINT, WarriorEffect::direction,
            POINT.apply(ByteBufCodecs.list(12)), WarriorEffect::points, WarriorEffect::new);

    @Override public Type<WarriorEffect> type() { return TYPE; }

    /** The smoke server has the game codecs that the plain JUnit classpath lacks. */
    static boolean roundTrips() {
        var buffer = io.netty.buffer.Unpooled.buffer();
        try {
            for (Kind kind : Kind.values()) {
                var p = new Vec3(-27123456.875,64.5,852.25);
                var cue = new WarriorEffect(kind,3500,p,new Vec3(0,0,1),
                        java.util.Collections.nCopies(kind==Kind.FRACTURE ? 12 : 0,p));
                CODEC.encode(buffer,cue);
                if (!cue.equals(CODEC.decode(buffer)) || buffer.isReadable()) return false;
            }
            return true;
        } finally {
            buffer.release();
        }
    }

    static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").playToClient(TYPE, CODEC, (msg,ctx) -> ctx.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) WarriorFx.receive(msg);
        }));
    }

    public static void send(ServerPlayer p, Kind kind, List<Vec3> anchors) {
        var cue = new WarriorEffect(kind,p.getId(),p.position(),
                com.dominiontrademarketing.kingdomcore.skills.Abilities.flatLook(p),anchors);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(p,cue);
    }
}
