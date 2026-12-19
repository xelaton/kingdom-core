package com.dominiontrademarketing.kingdomcore.client;

import com.dominiontrademarketing.kingdomcore.combat.Dash;
import com.dominiontrademarketing.kingdomcore.network.KingdomPayloads;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Runs a dash the server asked for ({@link Dash}) on the player's own game, a little each tick before the player
 * moves, so the glide is smooth: fast at the start, easing out into a normal walk. A wall ends it.
 */
public final class DashClient {
    private static Vec3 dir;
    private static float distance, hop;
    private static int ticks, index = -1;
    /** For the play test: speed each dash tick, newest dash only. */
    static final java.util.List<Double> speeds = new java.util.ArrayList<>();

    private DashClient() {}

    static void init() {
        NeoForge.EVENT_BUS.addListener(DashClient::onClientTick);
    }

    public static void receive(KingdomPayloads.Dash d) {
        dir = new Vec3(d.x(), 0, d.z());
        distance = d.distance();
        ticks = d.ticks();
        hop = d.hop();
        index = 0;
        speeds.clear();
    }

    /** True while a dash is moving the player. */
    static boolean active() {
        return index >= 0;
    }

    private static void onClientTick(ClientTickEvent.Pre event) {
        if (index < 0) return;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !p.isAlive() || p.isPassenger() || p.getAbilities().flying || p.isFallFlying() || index >= ticks
                || index > 0 && p.horizontalCollision) {
            index = -1;
            return;
        }
        double s = Dash.speed(distance, ticks, index) * (p.isInWater() ? 0.5 : 1);
        Vec3 v = p.getDeltaMovement();
        double y = index == 0 && p.onGround() && hop > 0 ? hop : v.y;
        p.setDeltaMovement(dir.x * s, y, dir.z * s);
        p.resetFallDistance();
        speeds.add(s);
        index++;
    }
}
