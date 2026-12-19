package com.dominiontrademarketing.kingdomcore.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.dominiontrademarketing.kingdomcore.rules.CombatSettings;
import com.dominiontrademarketing.kingdomcore.skills.Abilities;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;

/**
 * Dodge: every class, tap Left Alt. A quick hop the way you steer (back with no key held), a split second where
 * enemy hits miss, and a short cooldown. No stamina. Dodging a real hit is a perfect dodge: your next hit soon
 * after is a stronger counter. The Archer's Roll skill stays as the bigger, class version.
 */
public final class Dodge {
    private static final Map<UUID, Long> READY_AT = new HashMap<>();
    private static final Map<UUID, Long> SAFE_UNTIL = new HashMap<>();
    private static final Map<UUID, Long> COUNTER_UNTIL = new HashMap<>();

    /** Dodge glide (Draft): blocks on the ground (x combat.json power, 60% in the air), over this many ticks, tiny hop. */
    public static final double DISTANCE = 4.5;
    public static final int TICKS = 6;
    public static final double HOP = 0.12;

    private Dodge() {}

    /** Called when the player taps the dodge key. {@code input} is the movement keys held (KingdomActionPayload bits). */
    public static boolean use(ServerPlayer p, int input) {
        if (p.isSpectator() || !p.isAlive() || p.isPassenger() || p.isFallFlying() || p.getAbilities().flying || p.isSleeping()) return false;
        CombatSettings.Dodge s = Combat.settings().dodge();
        long now = p.server.getTickCount();
        if (now < READY_AT.getOrDefault(p.getUUID(), 0L)) return false;
        READY_AT.put(p.getUUID(), now + Math.round(s.cooldownTicks() * com.dominiontrademarketing.kingdomcore.skills.ClassStatHooks.dodgeScale(p)));
        SAFE_UNTIL.put(p.getUUID(), now + s.safeTicks());

        Vec3 dir = Abilities.moveDirection(p.getYRot(), input, Abilities.flatLook(p).scale(-1));
        boolean ground = p.onGround();
        // A smooth glide on the player's own game (water halves it there), fastest first, then easing into a walk.
        Dash.start(p, dir, DISTANCE * s.power() * (ground ? 1.0 : 0.6), TICKS, ground ? HOP : 0);
        if (Abilities.hasPassive(p, "archer", "wind_step")) p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 40, 0));
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.2, p.getZ(), 6, 0.25, 0.05, 0.25, 0.02);
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.PLAYERS, 0.8f, 1.7f);
        com.dominiontrademarketing.kingdomcore.anim.SkillAnims.stop(p); // a dodge cuts a skill animation (Whirlwind's 3 s spin) short
        return true;
    }

    /** True while a dodge protects the player from this hit. The first hit dodged opens a counter. */
    static boolean avoids(ServerPlayer p, DamageSource source) {
        long now = p.server.getTickCount();
        if (now >= SAFE_UNTIL.getOrDefault(p.getUUID(), 0L) || !Combat.dodgeable(source)) return false;
        if (source.getEntity() == p) return false;
        if (now >= COUNTER_UNTIL.getOrDefault(p.getUUID(), 0L)) {
            COUNTER_UNTIL.put(p.getUUID(), now + Combat.settings().dodge().counterTicks());
            p.serverLevel().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY(1.0), p.getZ(), 10, 0.4, 0.5, 0.4, 0.03);
            p.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.2f, 1.4f);
            CombatFx.self(p, "DODGED!", CombatFx.DODGE);
        }
        return true;
    }

    /** Uses up a waiting counter (a dodged hit just before), if any. */
    static boolean useCounter(ServerPlayer p) {
        long now = p.server.getTickCount();
        Long until = COUNTER_UNTIL.get(p.getUUID());
        if (until == null || now >= until) return false;
        COUNTER_UNTIL.remove(p.getUUID());
        return true;
    }

    /** Ticks until the player can dodge again (0 = ready). */
    public static long cooldown(ServerPlayer p) {
        return Math.max(0, READY_AT.getOrDefault(p.getUUID(), 0L) - p.server.getTickCount());
    }

    static void forget(UUID id) {
        READY_AT.remove(id);
        SAFE_UNTIL.remove(id);
        COUNTER_UNTIL.remove(id);
    }

    static void reset() {
        READY_AT.clear();
        SAFE_UNTIL.clear();
        COUNTER_UNTIL.clear();
    }
}
