package com.dominiontrademarketing.kingdomcore.boss.gate;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import org.joml.Vector3f;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;

/**
 * Act 2 boss 14: Sir Aldric the Oathbreaker of the black citadel (ready Lv 58). The old king's champion, in black
 * plate with a greatsword and a defaced shield: a Souls-style duel (endgame Draft doc), on the Act 2 pacing rule
 * (walks about 0.3, answers a player at range every few seconds).
 * <ul>
 * <li><b>Combo</b>: two quick cuts, then a big glowing overhead with a red mark where it lands. <b>Dodge or block
 * the overhead</b> (step out of the mark, or hold a shield) and he overreaches: staggered for 2 s (punish window).
 * Taking it just hurts.</li>
 * <li><b>Shield bash</b> up close: shield raised for half a second, then a shove and a slow. Back off.</li>
 * <li><b>Lunge</b> (no kiting): anyone far away gets a red line drawn to them, then he thrusts down it and past them.
 * Step aside. A combo can follow straight away.</li>
 * <li><b>Nightmare steed</b> below 50%: he calls his horse (warded while it comes) and rides. Mounted he charges
 * along red lanes (marked 1.2 s ahead, locked once drawn). After the third charge the steed throws him: dazed for
 * 4 s. He fights on foot for 20 s, then calls it again.</li>
 * <li>Below 25%: faster overhead and charges, lunges more often.</li>
 * </ul>
 */
public class Oathbreaker extends GateBoss {
    public static final int HIT1 = 12, HIT2 = 24, HIT3 = 46, HIT3_ENRAGED = 40, COMBO_EVERY = 50;
    public static final double COMBO_FROM = 4, CUT_RANGE = 4, SLAM_RANGE = 5, SLAM_COS = 0.4, SLAM_MARK = 3;
    public static final int STAGGER_TICKS = 40;
    public static final int BASH_WINDUP = 10, BASH_EVERY = 120;
    public static final double BASH_FROM = 3, BASH_RANGE = 3.2;
    public static final int LUNGE_WINDUP = 16, LUNGE_EVERY = 60, LUNGE_EVERY_ENRAGED = 45, LUNGE_MAX_TICKS = 14;
    public static final double LUNGE_FROM = 8, LUNGE_SPEED = 1.4, LUNGE_HIT = 1.6, LUNGE_OVERSHOOT = 2;
    public static final float MOUNT_AT = 0.5f;
    public static final int SUMMON_TICKS = 36, CHARGES = 3, CHARGE_WINDUP = 24, CHARGE_WINDUP_ENRAGED = 18, CHARGE_GAP = 30;
    public static final int CHARGE_MAX_TICKS = 16, THROWN_TICKS = 80, REMOUNT_AFTER = 400;
    public static final double CHARGE_LENGTH = 20, CHARGE_SPEED = 1.6, CHARGE_HIT = 1.8, LANE_HALF = 1.2;

    private static final EntityDataAccessor<Boolean> MOUNTED = SynchedEntityData.defineId(Oathbreaker.class, EntityDataSerializers.BOOLEAN);
    private static final RawAnimation RIDE = RawAnimation.begin().thenLoop("ride");
    private static final RawAnimation RIDE_IDLE = RawAnimation.begin().thenLoop("ride_idle");
    private static final DustParticleOptions OATH_MARK = new DustParticleOptions(new Vector3f(0.85f, 0.1f, 0.08f), 1.5f);
    private static final DustParticleOptions LANE_MARK = new DustParticleOptions(new Vector3f(0.95f, 0.2f, 0.1f), 1.3f);

    private int comboCooldown = 40;
    private int comboTimer = -1;
    private boolean comboReach;
    private int bashCooldown = 60;
    private int bashTimer = -1;
    private int lungeCooldown = 50;
    private int lungeTimer = -1;
    @Nullable private UUID lungeTarget;
    private Vec3 dashFrom = Vec3.ZERO, dashTo = Vec3.ZERO;
    private final Set<UUID> dashHits = new HashSet<>();
    private int summonTimer = -1;
    private int mountCooldown;
    private int chargesLeft;
    private int chargeCooldown;
    private int chargeTimer = -1;

    public Oathbreaker(EntityType<? extends Monster> type, Level level) {
        super(type, level, BossEvent.BossBarColor.RED);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return gateAttributes(16, 0.3);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(MOUNTED, false);
    }

    @Override
    protected float designHealth() {
        return 3800;
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.0, true));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 16f));
        targetSelector.addGoal(1, new HurtByTargetGoal(this));
        targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Player.class, true));
    }

    @Override
    protected List<String> actions() {
        return List.of("attack", "combo", "bash", "lunge", "summon", "charge");
    }

    // ------------------------------------------------------------------ rules (plain functions for the boot check)

    public boolean enraged() {
        return getHealth() < getMaxHealth() * 0.25f;
    }

    public boolean mounted() {
        return entityData.get(MOUNTED);
    }

    /**
     * Whether the overhead leaves him staggered: someone was in reach when he raised it, and it landed on nobody
     * (they stepped out of it, blocked it with a shield or braced with Shield Wall).
     */
    public static boolean staggers(boolean someoneInReach, int hitsLanded) {
        return someoneInReach && hitsLanded == 0;
    }

    /** Where a lunge ends: past the target by {@link #LUNGE_OVERSHOOT}, so a fighter who stays put is run through. */
    public static Vec3 lungeEnd(Vec3 from, Vec3 target) {
        Vec3 d = target.subtract(from).multiply(1, 0, 1);
        if (d.lengthSqr() < 1.0E-4) return target;
        return target.add(d.normalize().scale(LUNGE_OVERSHOOT));
    }

    /** Where a charge lane ends: {@link #CHARGE_LENGTH} blocks from the start, through the target. */
    public static Vec3 laneEnd(Vec3 from, Vec3 target) {
        Vec3 d = target.subtract(from).multiply(1, 0, 1);
        if (d.lengthSqr() < 1.0E-4) d = new Vec3(0, 0, 1);
        return from.add(d.normalize().scale(CHARGE_LENGTH));
    }

    /** Whether a spot is inside a lane (within {@link #LANE_HALF} blocks of the line between its ends, flat). */
    public static boolean inLane(Vec3 from, Vec3 to, Vec3 spot) {
        Vec3 d = to.subtract(from).multiply(1, 0, 1);
        Vec3 s = spot.subtract(from).multiply(1, 0, 1);
        double len2 = d.lengthSqr();
        if (len2 < 1.0E-6) return s.lengthSqr() <= LANE_HALF * LANE_HALF;
        double t = s.dot(d) / len2;
        if (t < 0 || t > 1) return false;
        return s.subtract(d.scale(t)).lengthSqr() <= LANE_HALF * LANE_HALF;
    }

    // ------------------------------------------------------------------ the fight

    private boolean busy() {
        return comboTimer >= 0 || bashTimer >= 0 || lungeTimer >= 0 || summonTimer >= 0 || chargeTimer >= 0;
    }

    @Override
    protected void fightTick(ServerLevel level, @Nullable LivingEntity target) {
        if (busy() && lungeTimer < LUNGE_WINDUP && chargeTimer < chargeWindup()) getNavigation().stop();
        if (comboCooldown > 0) comboCooldown--;
        if (bashCooldown > 0) bashCooldown--;
        if (lungeCooldown > 0) lungeCooldown--;
        if (mountCooldown > 0) mountCooldown--;
        if (chargeCooldown > 0) chargeCooldown--;

        if (summonTimer >= 0) {
            summonTick(level);
            return;
        }
        if (chargeTimer >= 0) {
            chargeTick(level);
            return;
        }
        if (lungeTimer >= 0) {
            lungeTick(level);
            return;
        }
        if (comboTimer >= 0) {
            comboTick(level);
            return;
        }
        if (bashTimer >= 0) {
            bashTick(level);
            return;
        }
        if (!mounted() && mountCooldown == 0 && getHealth() < getMaxHealth() * MOUNT_AT) {
            startSummon(level);
            return;
        }
        if (target == null) return;
        if (mounted()) {
            if (chargeCooldown == 0) startCharge(level, target);
            return;
        }
        if (lungeCooldown == 0) {
            ServerPlayer far = farthestInSight(level, LUNGE_FROM);
            if (far != null) {
                startLunge(level, far);
                return;
            }
            lungeCooldown = 15;
        }
        double d2 = distanceToSqr(target);
        if (comboCooldown == 0 && d2 < COMBO_FROM * COMBO_FROM) {
            comboTimer = 0;
            comboReach = false;
            play("combo");
            return;
        }
        if (bashCooldown == 0 && d2 < BASH_FROM * BASH_FROM) {
            bashTimer = 0;
            play("bash");
            playSound(SoundEvents.ARMOR_EQUIP_IRON.value(), 2f, 0.6f);
        }
    }

    // ------------------------------------------------------------------ combo

    private int hit3() {
        return enraged() ? HIT3_ENRAGED : HIT3;
    }

    private void comboTick(ServerLevel level) {
        comboTimer++;
        LivingEntity target = getTarget();
        if (target != null && comboTimer < HIT2 + 4) getLookControl().setLookAt(target, 30f, 30f);
        Vec3 facing = getViewVector(1f).multiply(1, 0, 1);
        if (comboTimer == HIT1 || comboTimer == HIT2) {
            step(facing, 0.35);
            level.playSound(null, getX(), getY(), getZ(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.HOSTILE, 2f, 0.6f);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, getX() + facing.normalize().x * 2, getY() + 1.4, getZ() + facing.normalize().z * 2, 1, 0, 0, 0, 0);
            for (ServerPlayer p : fighters(level)) {
                if (Math.abs(p.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, p.position(), CUT_RANGE, 0.3)) continue;
                p.invulnerableTime = 0;
                strike(p, 0.6f);
            }
            return;
        }
        if (comboTimer == HIT2 + 1) {
            // He raises the overhead: whoever is close now is the one who has to dodge or block it.
            for (ServerPlayer p : fighters(level)) {
                if (Math.abs(p.getY() - getY()) <= 3 && DrownedBishop.Mth2.flatDistSq(p.position(), position()) <= (SLAM_RANGE + 1) * (SLAM_RANGE + 1)) comboReach = true;
            }
            playSound(SoundEvents.EVOKER_PREPARE_ATTACK, 2f, 0.5f);
            if (comboReach) say(level, "Aldric raises his sword high! Step out or block!", ChatFormatting.RED);
        }
        if (comboTimer > HIT2 && comboTimer < hit3()) {
            if (comboTimer % 3 == 0) {
                Vec3 mark = position().add(facing.normalize().scale(SLAM_MARK));
                ring(level, OATH_MARK, mark, 2.2, getY() + 0.15);
                ring(level, OATH_MARK, mark, 1.0, getY() + 0.15);
                level.sendParticles(ParticleTypes.FLAME, getX(), getY() + 4.2, getZ(), 2, 0.2, 0.3, 0.2, 0.01);
            }
            return;
        }
        if (comboTimer < hit3()) return;
        comboTimer = -1;
        comboCooldown = COMBO_EVERY;
        step(facing, 0.5);
        Vec3 mark = position().add(facing.normalize().scale(SLAM_MARK));
        level.playSound(null, mark.x, mark.y, mark.z, SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 2f, 0.5f);
        level.sendParticles(ParticleTypes.EXPLOSION, mark.x, getY() + 0.3, mark.z, 2, 0.6, 0.1, 0.6, 0);
        int landed = 0;
        boolean blocked = false;
        for (ServerPlayer p : fighters(level)) {
            if (Math.abs(p.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, p.position(), SLAM_RANGE, SLAM_COS)) continue;
            p.invulnerableTime = 0;
            // A shield up, or the Bastion's Shield Wall brace, counts as a block: it still staggers him.
            boolean guard = p.isBlocking() || braced(p);
            if (guard) blocked = true;
            if (strike(p, 1.3f) && !guard) landed++;
        }
        if (staggers(comboReach, landed)) {
            stun(STAGGER_TICKS);
            playSound(blocked ? SoundEvents.SHIELD_BLOCK : SoundEvents.IRON_GOLEM_DAMAGE, 3f, 0.6f);
            say(level, blocked ? "Blocked! Aldric staggers! Strike now!" : "Aldric overreaches! Strike now!", ChatFormatting.GOLD);
        }
    }

    /** Bracing behind a big damage cut (Shield Wall gives Resistance III) counts as blocking the overhead. */
    static boolean braced(LivingEntity who) {
        MobEffectInstance r = who.getEffect(MobEffects.DAMAGE_RESISTANCE);
        return r != null && r.getAmplifier() >= 2;
    }

    private void step(Vec3 facing, double by) {
        if (facing.lengthSqr() < 1.0E-4) return;
        Vec3 s = facing.normalize().scale(by);
        setDeltaMovement(s.x, getDeltaMovement().y, s.z);
        hurtMarked = true;
    }

    // ------------------------------------------------------------------ shield bash

    private void bashTick(ServerLevel level) {
        bashTimer++;
        LivingEntity target = getTarget();
        if (target != null) getLookControl().setLookAt(target, 30f, 30f);
        if (bashTimer < BASH_WINDUP) return;
        bashTimer = -1;
        bashCooldown = BASH_EVERY;
        comboCooldown = Math.max(comboCooldown, 20);
        Vec3 facing = getViewVector(1f).multiply(1, 0, 1);
        level.playSound(null, getX(), getY(), getZ(), SoundEvents.SHIELD_BLOCK, SoundSource.HOSTILE, 2f, 0.5f);
        for (ServerPlayer p : fighters(level)) {
            if (Math.abs(p.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, p.position(), BASH_RANGE, 0.5)) continue;
            p.invulnerableTime = 0;
            if (strike(p, 0.5f)) {
                throwFrom(p, position(), 1.4);
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 1));
            }
        }
    }

    // ------------------------------------------------------------------ lunge

    private void startLunge(ServerLevel level, ServerPlayer p) {
        lungeTarget = p.getUUID();
        lungeTimer = 0;
        dashHits.clear();
        dashTo = Vec3.ZERO;
        play("lunge");
        playSound(SoundEvents.EVOKER_PREPARE_ATTACK, 2f, 0.7f);
        p.displayClientMessage(Component.literal("Aldric is lunging at you! Step aside!").withStyle(ChatFormatting.RED), true);
    }

    private void lungeTick(ServerLevel level) {
        lungeTimer++;
        if (lungeTimer < LUNGE_WINDUP) {
            ServerPlayer p = lungeTarget == null ? null : level.getServer().getPlayerList().getPlayer(lungeTarget);
            // Follows the target until the last few ticks, then the line is locked: a late sidestep works.
            if (p != null && p.level() == level && lungeTimer < LUNGE_WINDUP - 6) {
                dashFrom = position();
                dashTo = lungeEnd(dashFrom, p.position());
                getLookControl().setLookAt(p, 30f, 30f);
            }
            if (lungeTimer % 3 == 0 && dashTo != Vec3.ZERO) line(level, OATH_MARK, dashFrom.add(0, 0.15, 0), dashTo.add(0, 0.15, 0), 0.7);
            return;
        }
        if (dashTo == Vec3.ZERO) dashTo = lungeEnd(position(), position().add(getViewVector(1f).scale(8)));
        if (lungeTimer == LUNGE_WINDUP) level.playSound(null, getX(), getY(), getZ(), SoundEvents.TRIDENT_RIPTIDE_1.value(), SoundSource.HOSTILE, 2f, 0.7f);
        if (dash(level, LUNGE_SPEED, LUNGE_HIT, 1.0f, 1.0, lungeTimer - LUNGE_WINDUP > LUNGE_MAX_TICKS)) return;
        lungeTimer = -1;
        lungeCooldown = enraged() ? LUNGE_EVERY_ENRAGED : LUNGE_EVERY;
        comboCooldown = Math.min(comboCooldown, 6); // close enough now: the combo follows
    }

    /** One tick of a dash toward {@link #dashTo}; true while still going. Hits each fighter on the way once. */
    private boolean dash(ServerLevel level, double speed, double hitRadius, float scale, double throwStrength, boolean timedOut) {
        Vec3 d = dashTo.subtract(position()).multiply(1, 0, 1);
        if (d.length() < speed || timedOut) {
            setDeltaMovement(0, getDeltaMovement().y, 0);
            return false;
        }
        Vec3 step = d.normalize().scale(speed);
        setDeltaMovement(step.x, getDeltaMovement().y, step.z);
        hurtMarked = true;
        level.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 1, getZ(), 4, 0.5, 0.5, 0.5, 0.02);
        for (ServerPlayer p : fighters(level)) {
            if (dashHits.contains(p.getUUID()) || Math.abs(p.getY() - getY()) > 3) continue;
            if (DrownedBishop.Mth2.flatDistSq(p.position(), position()) > hitRadius * hitRadius) continue;
            dashHits.add(p.getUUID());
            p.invulnerableTime = 0;
            if (strike(p, scale)) throwFrom(p, position(), throwStrength);
        }
        return true;
    }

    // ------------------------------------------------------------------ nightmare steed

    private void startSummon(ServerLevel level) {
        summonTimer = 0;
        ward(SUMMON_TICKS);
        play("summon");
        playSound(SoundEvents.EVOKER_PREPARE_SUMMON, 3f, 0.5f);
        say(level, "Aldric calls his nightmare steed! Watch for the red lanes!", ChatFormatting.DARK_RED);
    }

    private void summonTick(ServerLevel level) {
        summonTimer++;
        getNavigation().stop();
        if (summonTimer % 4 == 0) level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, getX(), getY() + 0.5, getZ(), 8, 1.2, 0.4, 1.2, 0.02);
        if (summonTimer < SUMMON_TICKS) return;
        summonTimer = -1;
        mount();
        level.playSound(null, getX(), getY(), getZ(), SoundEvents.SKELETON_HORSE_AMBIENT, SoundSource.HOSTILE, 3f, 0.5f);
    }

    private void mount() {
        entityData.set(MOUNTED, true);
        chargesLeft = CHARGES;
        chargeCooldown = 20;
    }

    private int chargeWindup() {
        return enraged() ? CHARGE_WINDUP_ENRAGED : CHARGE_WINDUP;
    }

    private void startCharge(ServerLevel level, LivingEntity target) {
        chargeTimer = 0;
        dashHits.clear();
        dashFrom = position();
        dashTo = laneEnd(dashFrom, target.position());
        if (home() != null) {
            // Keep the lane inside the arena: shorten it until its end is well within the leash.
            Vec3 h = Vec3.atBottomCenterOf(home());
            for (int i = 0; i < 6 && DrownedBishop.Mth2.flatDistSq(dashTo, h) > (LEASH - 4.0) * (LEASH - 4.0); i++) {
                dashTo = dashFrom.add(dashTo.subtract(dashFrom).scale(0.75));
            }
        }
        play("charge");
        level.playSound(null, getX(), getY(), getZ(), SoundEvents.ZOMBIE_HORSE_AMBIENT, SoundSource.HOSTILE, 3f, 0.6f);
    }

    private void chargeTick(ServerLevel level) {
        chargeTimer++;
        if (chargeTimer < chargeWindup()) {
            getLookControl().setLookAt(dashTo.x, getEyeY(), dashTo.z, 30f, 30f);
            if (chargeTimer % 3 == 0) laneMarks(level);
            return;
        }
        if (chargeTimer % 4 == 0) level.playSound(null, getX(), getY(), getZ(), SoundEvents.HORSE_GALLOP, SoundSource.HOSTILE, 2f, 0.6f);
        if (dash(level, CHARGE_SPEED, CHARGE_HIT, 1.2f, 1.4, chargeTimer - chargeWindup() > CHARGE_MAX_TICKS)) return;
        chargeTimer = -1;
        chargeCooldown = CHARGE_GAP;
        if (--chargesLeft <= 0) thrown(level);
    }

    private void laneMarks(ServerLevel level) {
        Vec3 d = dashTo.subtract(dashFrom).multiply(1, 0, 1);
        if (d.lengthSqr() < 1.0E-4) return;
        Vec3 side = new Vec3(-d.z, 0, d.x).normalize().scale(LANE_HALF);
        Vec3 a = dashFrom.add(0, 0.15, 0), b = dashTo.add(0, 0.15, 0);
        line(level, LANE_MARK, a.add(side), b.add(side), 0.8);
        line(level, LANE_MARK, a.subtract(side), b.subtract(side), 0.8);
        line(level, OATH_MARK, a, b, 1.6);
    }

    /** After the last charge the steed throws him: on foot, dazed, and it comes back later. */
    private void thrown(ServerLevel level) {
        entityData.set(MOUNTED, false);
        mountCooldown = REMOUNT_AFTER;
        stun(THROWN_TICKS);
        level.playSound(null, getX(), getY(), getZ(), SoundEvents.ZOMBIE_HORSE_DEATH, SoundSource.HOSTILE, 3f, 0.6f);
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, getX(), getY() + 1, getZ(), 24, 1.2, 0.8, 1.2, 0.04);
        say(level, "The steed throws Aldric! Strike now!", ChatFormatting.GOLD);
    }

    // ------------------------------------------------------------------ boot check hooks

    /** Boot check: calls the steed now (warded while it comes). */
    void testSummon() {
        if (level() instanceof ServerLevel level) startSummon(level);
    }

    /** Boot check: the steed arrives (end of the summon). */
    void testMount() {
        summonTimer = -1;
        mount();
    }

    /** Boot check: the last charge ends. */
    void testLastCharge() {
        chargesLeft = 1;
        chargeTimer = -1;
        if (level() instanceof ServerLevel level && --chargesLeft <= 0) thrown(level);
    }

    int chargesLeft() {
        return chargesLeft;
    }

    // ------------------------------------------------------------------ misc

    private void say(ServerLevel level, String text, ChatFormatting color) {
        for (ServerPlayer p : fighters(level)) p.displayClientMessage(Component.literal(text).withStyle(color, ChatFormatting.BOLD), true);
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        boolean hit = super.doHurtTarget(target);
        if (hit && !mounted()) play("attack");
        return hit;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "main", 6, state -> {
            if (isStunned()) return state.setAndContinue(DAZED);
            if (mounted()) return state.setAndContinue(state.isMoving() ? RIDE : RIDE_IDLE);
            return state.setAndContinue(state.isMoving() ? WALK : IDLE);
        }));
        AnimationController<Oathbreaker> action = new AnimationController<>(this, "action", 2, state -> PlayState.STOP);
        for (String a : actions()) action.triggerableAnim(a, RawAnimation.begin().thenPlay(a));
        controllers.add(action);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("Mounted", mounted());
        tag.putInt("ChargesLeft", chargesLeft);
        tag.putInt("MountCooldown", mountCooldown);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(MOUNTED, tag.getBoolean("Mounted"));
        chargesLeft = tag.getInt("ChargesLeft");
        mountCooldown = tag.getInt("MountCooldown");
    }

    @Override
    protected SoundEvent getAmbientSound() {
        return SoundEvents.WITHER_SKELETON_AMBIENT;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return SoundEvents.WITHER_SKELETON_HURT;
    }

    @Override
    protected SoundEvent getDeathSound() {
        return SoundEvents.WITHER_SKELETON_DEATH;
    }

    @Override
    public float getVoicePitch() {
        return 0.6f;
    }
}
