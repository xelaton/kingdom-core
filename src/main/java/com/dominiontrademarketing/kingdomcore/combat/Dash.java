package com.dominiontrademarketing.kingdomcore.combat;

import com.dominiontrademarketing.kingdomcore.network.KingdomPayloads;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * A smooth dash for the dodge (Left Alt) and the Archer's Roll. Player movement is decided on the client, so the
 * server tells the player's own game to glide a set distance over a few ticks, fastest at the start and easing out
 * (client/DashClient). That replaces one big shove from the server, which arrived a moment late, lurched the player
 * and then stopped dead (person 2026-12-19: "the dodge skill animation is kinda janky").
 */
public final class Dash {
    /** How sharply the speed eases out over the dash: higher = more of the distance early. Draft. */
    public static final double EASE = 1.2;

    private Dash() {}

    /** Dashes {@code distance} blocks along the flat {@code dir} over {@code ticks} ticks, with a small {@code hop} off the ground. */
    public static void start(ServerPlayer p, Vec3 dir, double distance, int ticks, double hop) {
        Vec3 flat = new Vec3(dir.x, 0, dir.z);
        if (flat.lengthSqr() < 1.0E-6 || distance <= 0 || ticks <= 0) return;
        flat = flat.normalize();
        p.fallDistance = 0;
        if (p instanceof FakePlayer || p.connection == null) {
            // Boot checks have no client: move the server copy the way the first dash tick would.
            double first = speed(distance, ticks, 0);
            p.setDeltaMovement(flat.x * first, p.onGround() ? hop : p.getDeltaMovement().y, flat.z * first);
            p.hurtMarked = true;
            return;
        }
        KingdomPayloads.send(p, new KingdomPayloads.Dash((float) flat.x, (float) flat.z, (float) distance, ticks, (float) hop));
    }

    /** Speed (blocks per tick) for tick {@code i} of a dash, so the ticks add up to {@code distance}. */
    public static double speed(double distance, int ticks, int i) {
        if (i < 0 || i >= ticks) return 0;
        double sum = 0;
        for (int k = 0; k < ticks; k++) sum += weight(ticks, k);
        return distance * weight(ticks, i) / sum;
    }

    private static double weight(int ticks, int i) {
        return Math.pow(1 - (double) i / ticks, EASE);
    }
}
