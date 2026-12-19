package com.dominiontrademarketing.kingdomcore.skills;

import com.dominiontrademarketing.kingdomcore.anim.ArcherSignal;
import com.dominiontrademarketing.kingdomcore.anim.ArcherSignal.Kind;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Archer: ranged. Skill arrows need no ammo and can't be picked up. Numbers are Draft. */
public final class ArcherSkills {
    static final String EXPLOSIVE = "kingdom_core_explosive";
    /** Tag on Arrow Rain arrows. */
    static final String RAIN = "kingdom_core_rain";

    private ArcherSkills() {}

    static void register() {
        SkillRegistry.register("archer:triple_shot", ArcherSkills::tripleShot);
        SkillRegistry.register("archer:roll", ArcherSkills::roll);
        SkillRegistry.register("archer:snare_arrow", ArcherSkills::snareArrow);
        SkillRegistry.register("archer:explosive_arrow", ArcherSkills::explosiveArrow);
        SkillRegistry.register("archer:arrow_rain", ArcherSkills::arrowRain);
        SkillRegistry.register("archer:piercing_shot", ArcherSkills::piercingShot);
        SkillRegistry.register("archer:barrage", ArcherSkills::barrage);
    }

    /** A skill arrow fired from the player's eyes. */
    static Arrow arrow(ServerPlayer p, float yawOffset, float speed, double damage) {
        Arrow a = new Arrow(p.serverLevel(), p, new ItemStack(Items.ARROW), null);
        a.shootFromRotation(p, p.getXRot(), p.getYRot() + yawOffset, 0f, speed, 1f);
        a.setBaseDamage(damage);
        a.pickup = AbstractArrow.Pickup.DISALLOWED;
        a.addTag(Abilities.SKILL_PROJECTILE);
        return a;
    }

    private static void shootSound(ServerPlayer p, float pitch) {
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1f, pitch);
    }

    /** Roll glide (Draft): blocks, ticks, hop. Matches the somersault's length. */
    static final double ROLL_DISTANCE = 6.0;
    static final int ROLL_TICKS = 8;
    static final double ROLL_HOP = 0.15;

    /**
     * Three arrows in a fan that all curve onto one enemy: the one under the crosshair, else the nearest to it
     * (person 2026-12-19: "the 3 arrows that my bow shoots should all hit the same target"). With nobody in reach
     * they fly out as a plain fan.
     */
    public static boolean tripleShot(ServerPlayer p) {
        LivingEntity focus = com.dominiontrademarketing.kingdomcore.combat.RangedFeel.focusTarget(p);
        float spread = focus != null ? 4f : 8f;
        for (float off : new float[] {-spread, 0f, spread}) {
            Arrow a = ArcherSignal.mark(arrow(p, off, 3f, 2.5), Kind.FAN);
            if (focus != null) com.dominiontrademarketing.kingdomcore.combat.RangedFeel.lockOn(p, a, focus);
            p.serverLevel().addFreshEntity(a);
        }
        shootSound(p, 1.1f);
        return true;
    }

    private static boolean roll(ServerPlayer p) {
        // Rolls the way the player is steering (W A S D, diagonals too); with no key held, rolls backward.
        Vec3 dir = Abilities.moveDirection(p, Abilities.flatLook(p).scale(-1));
        // A smooth low glide that matches the somersault, not a shove into the air (person 2026-12-19: "janky").
        com.dominiontrademarketing.kingdomcore.combat.Dash.start(p, dir, ROLL_DISTANCE * (p.onGround() ? 1 : 0.6), ROLL_TICKS, ROLL_HOP);
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 15, 4, false, false));
        if (Abilities.hasPassive(p, "archer", "wind_step")) p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 60, 1));
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.3, p.getZ(), 10, 0.3, 0.1, 0.3, 0.02);
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.PLAYERS, 1f, 1.5f);
        SpinOffSkills.onRoll(p);
        return true;
    }

    private static boolean snareArrow(ServerPlayer p) {
        Arrow a = ArcherSignal.mark(arrow(p, 0, 3.2f, 3.0), Kind.SNARE);
        a.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 6));
        a.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 0));
        p.serverLevel().addFreshEntity(a);
        shootSound(p, 0.8f);
        return true;
    }

    private static boolean explosiveArrow(ServerPlayer p) {
        Arrow a = ArcherSignal.mark(arrow(p, 0, 3f, 2.0), Kind.BLAST);
        a.addTag(EXPLOSIVE);
        p.serverLevel().addFreshEntity(a);
        shootSound(p, 0.6f);
        return true;
    }

    /** Called by {@link Passives} when an explosive skill arrow lands. */
    static void explode(ServerPlayer p, Vec3 at) {
        ServerLevel level = p.serverLevel();
        for (LivingEntity t : Abilities.enemiesNear(p, at, 3.5)) Abilities.hit(p, t, 7f);
        level.sendParticles(ParticleTypes.EXPLOSION, at.x, at.y, at.z, 3, 0.5, 0.5, 0.5, 0);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.7f, 1.4f);
    }

    /** Arrow Rain (Draft numbers): 6 waves half a second apart on a circle 4 blocks wide. */
    static final int RAIN_WAVES = 6;
    static final int RAIN_ARROWS = 6;
    /** Arrows per wave that fall on enemies standing in the circle; the rest scatter. */
    static final int RAIN_AIMED = 3;
    static final double RAIN_RADIUS = 4;
    /** A falling rain arrow lands for 3 (speed 2 x this, rounded up). */
    static final double RAIN_BASE_DAMAGE = 1.4;
    /** The same hit dealt directly when the ceiling is too low for an arrow to fall. */
    static final float RAIN_DIRECT_DAMAGE = 3f;

    private static boolean arrowRain(ServerPlayer p) {
        Vec3 target = Abilities.groundTarget(p, 30);
        ServerLevel level = p.serverLevel();
        Abilities.repeat(p.server, RAIN_WAVES, 10, () -> rainWave(p, level, target));
        ArcherSignal.point(p, Kind.CANOPY, target);
        Abilities.ring(level, ParticleTypes.CRIT, target, RAIN_RADIUS, 20);
        shootSound(p, 0.5f);
        return true;
    }

    /**
     * One wave of Arrow Rain. Arrows start under the ceiling (or 12 blocks up in the open), never inside or above it,
     * so the skill works in caves, dungeons and houses. Up to {@link #RAIN_AIMED} arrows fall on enemies in the circle.
     */
    static void rainWave(ServerPlayer p, ServerLevel level, Vec3 target) {
        int left = RAIN_ARROWS;
        for (LivingEntity t : Abilities.enemiesNear(p, target, RAIN_RADIUS)) {
            if (left <= RAIN_ARROWS - RAIN_AIMED) break;
            rainOn(p, level, t);
            left--;
        }
        for (; left > 0; left--) {
            double angle = p.getRandom().nextDouble() * Math.PI * 2;
            double dist = Math.sqrt(p.getRandom().nextDouble()) * RAIN_RADIUS;
            Vec3 foot = new Vec3(target.x + Math.cos(angle) * dist, target.y + 0.5, target.z + Math.sin(angle) * dist);
            double room = Abilities.headroom(level, foot, 12);
            if (room >= 1) rainArrow(p, level, foot.x, foot.y + room - 0.3, foot.z);
        }
    }

    /**
     * One arrow onto an enemy, from at most 3 blocks over its head so it lands within 2 ticks and a walking enemy
     * can't step out from under it. With no room overhead the enemy is hit directly.
     */
    private static void rainOn(ServerPlayer p, ServerLevel level, LivingEntity t) {
        double top = t.getY() + t.getBbHeight();
        Vec3 head = new Vec3(t.getX(), top + 0.05, t.getZ());
        double room = Abilities.headroom(level, head, 3.3);
        if (room < 0.9) {
            Abilities.hit(p, t, RAIN_DIRECT_DAMAGE);
            level.sendParticles(ParticleTypes.CRIT, t.getX(), top, t.getZ(), 6, 0.2, 0.2, 0.2, 0.1);
            return;
        }
        rainArrow(p, level, head.x, head.y + room - 0.3, head.z);
    }

    private static void rainArrow(ServerPlayer p, ServerLevel level, double x, double y, double z) {
        Arrow a = new Arrow(level, p, new ItemStack(Items.ARROW), null);
        a.setPos(x, y, z);
        a.setDeltaMovement(0, -2.0, 0);
        a.setBaseDamage(RAIN_BASE_DAMAGE);
        a.pickup = AbstractArrow.Pickup.DISALLOWED;
        a.addTag(Abilities.SKILL_PROJECTILE);
        a.addTag(RAIN);
        level.addFreshEntity(ArcherSignal.mark(a, Kind.RAIN));
        // Spent arrows don't pile up on the floor.
        Abilities.later(p.server, 60, a::discard);
    }

    static boolean piercingShot(ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        // Aim help like the bow: the line snaps onto the enemy nearest the crosshair (person 2026-12-19).
        LivingEntity aimed = Abilities.assistTarget(p, 30);
        Vec3 dir = aimed != null ? aimed.getBoundingBox().getCenter().subtract(eye).normalize() : p.getViewVector(1f).normalize();
        // Stops at the first wall: it goes through enemies, not through stone.
        double reach = Abilities.sightReach(p, dir, 30);
        Vec3 end = eye.add(dir.scale(reach));
        ServerLevel level = p.serverLevel();
        for (LivingEntity t : Abilities.enemiesNear(p, eye.add(dir.scale(15)), 16)) {
            Vec3 mid = t.position().add(0, t.getBbHeight() / 2, 0);
            double along = mid.subtract(eye).dot(dir);
            if (along < 0 || along > reach + t.getBbWidth() / 2) continue;
            Vec3 closest = eye.add(dir.scale(along));
            if (closest.distanceTo(mid) <= t.getBbWidth() / 2 + 0.8 && Abilities.hit(p, t, 9f)) {
                ArcherSignal.point(p, Kind.THROUGH, closest);
            }
        }
        ArcherSignal.point(p, Kind.PIERCE, eye);
        Abilities.line(level, ParticleTypes.CRIT, eye.subtract(0, 0.2, 0), end, 0.7);
        Abilities.line(level, ParticleTypes.END_ROD, eye.subtract(0, 0.2, 0), end, 2.0);
        shootSound(p, 1.6f);
        return true;
    }

    private static boolean barrage(ServerPlayer p) {
        int[] shot = {0};
        Abilities.repeat(p.server, 10, 2, () -> {
            if (!p.isAlive()) return;
            Kind beat = ++shot[0] == 10 ? Kind.FINISH : Kind.VOLLEY;
            p.serverLevel().addFreshEntity(ArcherSignal.mark(
                    arrow(p, (p.getRandom().nextFloat() - 0.5f) * 4f, 3.2f, 2.0), beat));
            shootSound(p, 1.3f);
        });
        return true;
    }
}
