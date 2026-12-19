package com.dominiontrademarketing.kingdomcore.boss.gate;

import java.util.ArrayList;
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
import net.minecraft.world.entity.LightningBolt;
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
 * Act 2 final boss: the Hollow King on the Throne of Ash (ready Lv 60). Valemark's fallen king, who shattered the
 * crown; its six shards were held by the six Act 2 bosses. Three phases (endgame Draft doc), on the Act 2 pacing rule:
 * <ul>
 * <li><b>Phase 1, the duel</b> (100-66%): a sword combo whose last hit is a big overhead on a red mark (dodge, block
 * or brace it and he staggers, like Sir Aldric) and an <b>ash step</b>: anyone far away sees an ash mark appear
 * behind them, then he is there and cleaves.</li>
 * <li><b>Phase 2, the shards</b> (66-25%): the crown flares and every few seconds he uses one move of an Act 2 boss,
 * telegraphed the same way it was there: the Bishop's bell wave (jump it), the Titan's slam (get out of the ring),
 * the Rootmother's roots and the Wyrm's lightning (step off your mark), the Choir's chord (stand in the pale ring)
 * and Sir Aldric's lunge (step out of the line). After every three echoes the shards dim and he kneels, spent
 * (punish window). The combo and ash step go on between echoes.</li>
 * <li><b>Phase 3, crownless</b> (below 25%): the crown shatters. Faster combos, but every overhead he misses leaves
 * a longer stagger, and echoes come faster.</li>
 * </ul>
 */
public class HollowKing extends GateBoss {
    public static final float SHARDS_AT = 0.66f, CROWNLESS_AT = 0.25f;
    public static final int HIT1 = 12, HIT2 = 24, HIT3 = 46, HIT3_CROWNLESS = 38, COMBO_EVERY = 55;
    public static final double COMBO_FROM = 4, CUT_RANGE = 4, SLAM_RANGE = 5, SLAM_COS = 0.4, SLAM_MARK = 3;
    public static final int STAGGER_TICKS = 40, STAGGER_TICKS_CROWNLESS = 60;
    public static final int STEP_WINDUP = 18, STEP_EVERY = 70;
    public static final double STEP_FROM = 9, STEP_BEHIND = 2.2, CLEAVE_RANGE = 4.5;
    public static final int ECHO_EVERY = 100, ECHO_EVERY_CROWNLESS = 70, ECHOES_PER_REST = 3, SPENT_TICKS = 60;
    public static final int RISE_TICKS = 50;
    /** The six echoes, one per Act 2 boss (and its Crown Shard). */
    public static final List<String> ECHOES = List.of("toll", "slam", "roots", "lightning", "chord", "lunge");
    public static final int ECHO_WINDUP = 24;
    public static final double TOLL_MAX = 16, TOLL_SPEED = 0.6, SLAM_RADIUS = 6.5, MARK_RADIUS = 2.4;
    public static final double LUNGE_SPEED = 1.4, LUNGE_HIT = 1.6;
    public static final int LUNGE_MAX_TICKS = 14;

    private static final EntityDataAccessor<Boolean> CROWNLESS = SynchedEntityData.defineId(HollowKing.class, EntityDataSerializers.BOOLEAN);
    private static final RawAnimation IDLE_BARE = RawAnimation.begin().thenLoop("idle_crownless");
    private static final RawAnimation WALK_BARE = RawAnimation.begin().thenLoop("walk_crownless");
    private static final RawAnimation DAZED_BARE = RawAnimation.begin().thenLoop("dazed_crownless");
    private static final DustParticleOptions ASH_MARK = new DustParticleOptions(new Vector3f(0.55f, 0.5f, 0.48f), 1.5f);
    private static final DustParticleOptions RED_MARK = new DustParticleOptions(new Vector3f(0.85f, 0.12f, 0.08f), 1.5f);
    private static final DustParticleOptions SAFE_MARK = new DustParticleOptions(new Vector3f(0.9f, 0.95f, 1.0f), 1.2f);
    private static final DustParticleOptions[] SHARD_MARK = {
            new DustParticleOptions(new Vector3f(0.48f, 1.0f, 0.85f), 1.4f),   // tideglass: the Bishop's toll
            new DustParticleOptions(new Vector3f(1.0f, 0.45f, 0.1f), 1.4f),    // emberiron: the Titan's slam
            new DustParticleOptions(new Vector3f(1.0f, 0.75f, 0.2f), 1.4f),    // heartwood: the Rootmother's roots
            new DustParticleOptions(new Vector3f(0.25f, 0.65f, 0.9f), 1.4f),   // stormscale: the Wyrm's lightning
            new DustParticleOptions(new Vector3f(0.6f, 0.3f, 0.85f), 1.4f),    // echo silver: the Choir's chord
            new DustParticleOptions(new Vector3f(0.85f, 0.12f, 0.08f), 1.4f)}; // oathsteel: Aldric's lunge

    private int comboCooldown = 40;
    private int comboTimer = -1;
    private boolean comboReach;
    private int stepCooldown = 60;
    private int stepTimer = -1;
    @Nullable private UUID stepTarget;
    private Vec3 stepTo = Vec3.ZERO;
    private int riseTimer = -1;
    private boolean shardsAwake;
    private int echoCooldown;
    private int echoTimer = -1;
    private int echoKind;
    private int echoIndex;
    private final List<Integer> echoOrder = new ArrayList<>();
    private int echoesSinceRest;
    private int safeBand;
    private double wave = -1;
    private final Set<UUID> hitOnce = new HashSet<>();
    private final List<Vec3> marks = new ArrayList<>();
    private Vec3 laneFrom = Vec3.ZERO, laneTo = Vec3.ZERO;

    public HollowKing(EntityType<? extends Monster> type, Level level) {
        super(type, level, BossEvent.BossBarColor.YELLOW);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return gateAttributes(17, 0.3);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(CROWNLESS, false);
    }

    @Override
    protected float designHealth() {
        return 4500;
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
        return List.of("attack", "combo", "combo_crownless", "ash_step", "rise", "shatter", "echo_toll", "echo_slam", "echo_roots", "echo_lightning",
                "echo_chord", "echo_lunge");
    }

    // ------------------------------------------------------------------ rules (plain functions for the boot check)

    public boolean crownless() {
        return entityData.get(CROWNLESS);
    }

    public boolean shardsAwake() {
        return shardsAwake;
    }

    /** Which phase a health share is in: 1 the duel, 2 the shards, 3 crownless. */
    public static int phaseAt(float healthShare) {
        return healthShare < CROWNLESS_AT ? 3 : healthShare < SHARDS_AT ? 2 : 1;
    }

    /** How long a missed overhead staggers him in this phase. */
    public static int staggerFor(int phase) {
        return phase >= 3 ? STAGGER_TICKS_CROWNLESS : STAGGER_TICKS;
    }

    /** Where the ash step puts him: past the target, on the far side from where he stood. */
    public static Vec3 stepSpot(Vec3 from, Vec3 target) {
        Vec3 d = target.subtract(from).multiply(1, 0, 1);
        if (d.lengthSqr() < 1.0E-4) d = new Vec3(0, 0, 1);
        return target.add(d.normalize().scale(STEP_BEHIND));
    }

    /** Echo order for one round of six: every Act 2 move once, shuffled, never the same move twice in a row. */
    public static List<Integer> echoRound(java.util.Random random, int last) {
        List<Integer> order = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
        java.util.Collections.shuffle(order, random);
        if (order.get(0) == last) java.util.Collections.swap(order, 0, 5);
        return order;
    }

    // ------------------------------------------------------------------ the fight

    private boolean busy() {
        return comboTimer >= 0 || stepTimer >= 0 || riseTimer >= 0 || echoTimer >= 0;
    }

    private int phase() {
        return phaseAt(getHealth() / getMaxHealth());
    }

    @Override
    protected void fightTick(ServerLevel level, @Nullable LivingEntity target) {
        if (busy() && !(echoTimer >= ECHO_WINDUP && echoKind == 5)) getNavigation().stop();
        if (comboCooldown > 0) comboCooldown--;
        if (stepCooldown > 0) stepCooldown--;
        if (echoCooldown > 0) echoCooldown--;
        tickWave(level);

        if (riseTimer >= 0) {
            riseTick(level);
            return;
        }
        if (!shardsAwake && phase() >= 2) {
            startRise(level, false);
            return;
        }
        if (!crownless() && phase() >= 3) {
            startRise(level, true);
            return;
        }
        if (echoTimer >= 0) {
            echoTick(level);
            return;
        }
        if (stepTimer >= 0) {
            stepTick(level);
            return;
        }
        if (comboTimer >= 0) {
            comboTick(level);
            return;
        }
        if (target == null) return;
        if (shardsAwake && echoCooldown == 0) {
            startEcho(level, target);
            return;
        }
        if (stepCooldown == 0) {
            ServerPlayer far = farthestInSight(level, STEP_FROM);
            if (far != null) {
                startStep(level, far);
                return;
            }
            stepCooldown = 15;
        }
        if (comboCooldown == 0 && distanceToSqr(target) < COMBO_FROM * COMBO_FROM) {
            comboTimer = 0;
            comboReach = false;
            play(crownless() ? "combo_crownless" : "combo");
        }
    }

    // ------------------------------------------------------------------ phase changes

    private void startRise(ServerLevel level, boolean shatter) {
        riseTimer = 0;
        comboTimer = -1;
        stepTimer = -1;
        echoTimer = -1;
        ward(RISE_TICKS);
        if (shatter) {
            entityData.set(CROWNLESS, true);
            play("shatter");
            playSound(SoundEvents.GLASS_BREAK, 3f, 0.4f);
            say(level, "The crown shatters! The Hollow King fights on, crownless and reckless!", ChatFormatting.GOLD);
        } else {
            shardsAwake = true;
            echoCooldown = 30;
            play("rise");
            playSound(SoundEvents.BEACON_ACTIVATE, 3f, 0.5f);
            say(level, "The six shards wake in his crown! He calls on every power you defeated!", ChatFormatting.LIGHT_PURPLE);
        }
    }

    private void riseTick(ServerLevel level) {
        riseTimer++;
        if (riseTimer % 4 == 0) {
            for (int i = 0; i < 6; i++) {
                double a = Math.PI * 2 * i / 6 + riseTimer * 0.1;
                level.sendParticles(SHARD_MARK[i], getX() + Math.cos(a) * 1.5, getY() + 3.6, getZ() + Math.sin(a) * 1.5, 2, 0.05, 0.05, 0.05, 0);
            }
        }
        if (riseTimer < RISE_TICKS) return;
        riseTimer = -1;
        for (ServerPlayer p : fighters(level)) {
            if (p.distanceToSqr(this) < 4 * 4) throwFrom(p, position(), 1.0);
        }
    }

    // ------------------------------------------------------------------ the combo (as Sir Aldric's)

    private int hit3() {
        return crownless() ? HIT3_CROWNLESS : HIT3;
    }

    private void comboTick(ServerLevel level) {
        comboTimer++;
        LivingEntity target = getTarget();
        if (target != null && comboTimer < HIT2 + 4) getLookControl().setLookAt(target, 30f, 30f);
        Vec3 facing = getViewVector(1f).multiply(1, 0, 1);
        if (comboTimer == HIT1 || comboTimer == HIT2) {
            level.playSound(null, getX(), getY(), getZ(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.HOSTILE, 2f, 0.5f);
            for (ServerPlayer p : fighters(level)) {
                if (Math.abs(p.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, p.position(), CUT_RANGE, 0.3)) continue;
                p.invulnerableTime = 0;
                strike(p, 0.6f);
            }
            return;
        }
        if (comboTimer == HIT2 + 1) {
            for (ServerPlayer p : fighters(level)) {
                if (Math.abs(p.getY() - getY()) <= 3 && DrownedBishop.Mth2.flatDistSq(p.position(), position()) <= (SLAM_RANGE + 1) * (SLAM_RANGE + 1)) comboReach = true;
            }
            playSound(SoundEvents.EVOKER_PREPARE_ATTACK, 2f, 0.4f);
            if (comboReach) say(level, "The King raises his sword! Step out or block!", ChatFormatting.RED);
        }
        if (comboTimer > HIT2 && comboTimer < hit3()) {
            if (comboTimer % 3 == 0) {
                Vec3 mark = position().add(facing.normalize().scale(SLAM_MARK));
                ring(level, RED_MARK, mark, 2.2, getY() + 0.15);
                ring(level, RED_MARK, mark, 1.0, getY() + 0.15);
            }
            return;
        }
        if (comboTimer < hit3()) return;
        comboTimer = -1;
        comboCooldown = COMBO_EVERY;
        Vec3 mark = position().add(facing.normalize().scale(SLAM_MARK));
        level.playSound(null, mark.x, mark.y, mark.z, SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 2f, 0.4f);
        level.sendParticles(ParticleTypes.EXPLOSION, mark.x, getY() + 0.3, mark.z, 2, 0.6, 0.1, 0.6, 0);
        int landed = 0;
        boolean blocked = false;
        for (ServerPlayer p : fighters(level)) {
            if (Math.abs(p.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, p.position(), SLAM_RANGE, SLAM_COS)) continue;
            p.invulnerableTime = 0;
            boolean guard = p.isBlocking() || Oathbreaker.braced(p);
            if (guard) blocked = true;
            if (strike(p, 1.3f) && !guard) landed++;
        }
        if (Oathbreaker.staggers(comboReach, landed)) {
            stun(staggerFor(phase()));
            playSound(blocked ? SoundEvents.SHIELD_BLOCK : SoundEvents.IRON_GOLEM_DAMAGE, 3f, 0.6f);
            say(level, blocked ? "Blocked! The King staggers! Strike now!" : "The King overreaches! Strike now!", ChatFormatting.GOLD);
        }
    }

    // ------------------------------------------------------------------ ash step (no kiting)

    private void startStep(ServerLevel level, ServerPlayer p) {
        stepTarget = p.getUUID();
        stepTimer = 0;
        stepTo = stepSpot(position(), p.position());
        play("ash_step");
        playSound(SoundEvents.SOUL_ESCAPE.value(), 2f, 0.5f);
        p.displayClientMessage(Component.literal("Ash gathers behind you! Move!").withStyle(ChatFormatting.RED), true);
    }

    private void stepTick(ServerLevel level) {
        stepTimer++;
        ServerPlayer p = stepTarget == null ? null : level.getServer().getPlayerList().getPlayer(stepTarget);
        if (stepTimer < STEP_WINDUP) {
            if (p != null && p.level() == level && stepTimer < STEP_WINDUP - 6) stepTo = stepSpot(position(), p.position());
            if (stepTimer % 3 == 0) {
                ring(level, ASH_MARK, stepTo, 1.2, stepTo.y + 0.15);
                level.sendParticles(ParticleTypes.ASH, stepTo.x, stepTo.y + 1, stepTo.z, 6, 0.3, 0.8, 0.3, 0.01);
            }
            return;
        }
        stepTimer = -1;
        stepCooldown = STEP_EVERY;
        level.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.5, getZ(), 20, 0.5, 1, 0.5, 0.02);
        teleportTo(stepTo.x, stepTo.y, stepTo.z);
        Vec3 facing = p != null && p.level() == level ? p.position().subtract(position()).multiply(1, 0, 1) : getViewVector(1f).multiply(1, 0, 1);
        if (facing.lengthSqr() < 1.0E-4) facing = getViewVector(1f);
        getLookControl().setLookAt(getX() + facing.x, getEyeY(), getZ() + facing.z, 60f, 60f);
        level.playSound(null, getX(), getY(), getZ(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.HOSTILE, 2f, 0.4f);
        for (ServerPlayer f : fighters(level)) {
            if (Math.abs(f.getY() - getY()) > 3 || !Rootmother.inCone(position(), facing, f.position(), CLEAVE_RANGE, 0.3)) continue;
            f.invulnerableTime = 0;
            if (strike(f, 0.8f)) throwFrom(f, position(), 0.8);
        }
        comboCooldown = Math.min(comboCooldown, 10);
    }

    // ------------------------------------------------------------------ the shards' echoes

    private void startEcho(ServerLevel level, LivingEntity target) {
        if (echoIndex >= echoOrder.size()) {
            int last = echoOrder.isEmpty() ? -1 : echoOrder.get(echoOrder.size() - 1);
            echoOrder.clear();
            echoOrder.addAll(echoRound(new java.util.Random(random.nextLong()), last));
            echoIndex = 0;
        }
        echoKind = echoOrder.get(echoIndex++);
        echoTimer = 0;
        hitOnce.clear();
        marks.clear();
        switch (echoKind) {
            case 0 -> say(level, "The tideglass shard tolls! Jump the wave!", ChatFormatting.AQUA);
            case 1 -> say(level, "The emberiron shard burns! Get out of the ring!", ChatFormatting.RED);
            case 2 -> {
                for (ServerPlayer p : fighters(level)) marks.add(p.position());
                say(level, "The heartwood shard stirs! Roots under your feet!", ChatFormatting.YELLOW);
            }
            case 3 -> {
                for (ServerPlayer p : fighters(level)) marks.add(p.position());
                say(level, "The stormscale shard crackles! Step off your mark!", ChatFormatting.BLUE);
            }
            case 4 -> {
                safeBand = random.nextInt(PaleChoir.BANDS);
                say(level, "The echo silver shard sings! Stand in the pale ring!", ChatFormatting.LIGHT_PURPLE);
            }
            default -> {
                ServerPlayer far = farthestInSight(level, 4);
                Vec3 at = far != null ? far.position() : target.position();
                laneFrom = position();
                laneTo = Oathbreaker.lungeEnd(laneFrom, at);
                say(level, "The oathsteel shard flares! Step out of the line!", ChatFormatting.DARK_RED);
            }
        }
        play("echo_" + ECHOES.get(echoKind));
        playSound(SoundEvents.AMETHYST_BLOCK_RESONATE, 3f, 0.5f);
    }

    private void echoTick(ServerLevel level) {
        echoTimer++;
        DustParticleOptions mark = SHARD_MARK[echoKind];
        if (echoTimer < ECHO_WINDUP) {
            if (echoTimer % 3 != 0) return;
            switch (echoKind) {
                case 0 -> ring(level, mark, position(), 2 + echoTimer * 0.05, getY() + 0.15);
                case 1 -> {
                    ring(level, mark, position(), SLAM_RADIUS, getY() + 0.15);
                    ring(level, mark, position(), SLAM_RADIUS * 0.5, getY() + 0.15);
                }
                case 2, 3 -> {
                    for (Vec3 m : marks) ring(level, mark, m, MARK_RADIUS, m.y + 0.15);
                }
                case 4 -> {
                    for (int b = 0; b < PaleChoir.BANDS; b++) {
                        double mid = PaleChoir.BAND_WIDTH * b + PaleChoir.BAND_WIDTH / 2;
                        ring(level, b == safeBand ? SAFE_MARK : mark, position(), mid, getY() + 0.15);
                    }
                }
                default -> line(level, mark, laneFrom.add(0, 0.15, 0), laneTo.add(0, 0.15, 0), 0.7);
            }
            return;
        }
        boolean done = switch (echoKind) {
            case 0 -> {
                if (echoTimer == ECHO_WINDUP) {
                    wave = 0;
                    level.playSound(null, getX(), getY(), getZ(), SoundEvents.BELL_BLOCK, SoundSource.HOSTILE, 3f, 0.5f);
                }
                yield true;
            }
            case 1 -> {
                level.playSound(null, getX(), getY(), getZ(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 2f, 0.6f);
                level.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.3, getZ(), 5, 2.5, 0.1, 2.5, 0);
                for (ServerPlayer p : fighters(level)) {
                    if (Math.abs(p.getY() - getY()) > 3) continue;
                    if (!ForgeTitan.slamHits(Math.sqrt(DrownedBishop.Mth2.flatDistSq(p.position(), position())), SLAM_RADIUS)) continue;
                    p.invulnerableTime = 0;
                    if (strike(p, 1.1f)) throwFrom(p, position(), 1.2);
                }
                yield true;
            }
            case 2, 3 -> {
                for (Vec3 m : marks) markLands(level, m, echoKind == 3);
                yield true;
            }
            case 4 -> {
                level.playSound(null, getX(), getY(), getZ(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 2f, 1.4f);
                for (ServerPlayer p : fighters(level)) {
                    if (Math.abs(p.getY() - getY()) > 3) continue;
                    if (!PaleChoir.chordHits(Math.sqrt(DrownedBishop.Mth2.flatDistSq(p.position(), position())), safeBand)) continue;
                    p.invulnerableTime = 0;
                    if (strike(p, 1.0f)) p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
                }
                yield true;
            }
            default -> !lungeTick(level);
        };
        if (!done) return;
        echoTimer = -1;
        echoCooldown = crownless() ? ECHO_EVERY_CROWNLESS : ECHO_EVERY;
        if (++echoesSinceRest >= ECHOES_PER_REST && !crownless()) {
            echoesSinceRest = 0;
            stun(SPENT_TICKS);
            say(level, "The shards dim. The King kneels, spent! Strike now!", ChatFormatting.GOLD);
        }
    }

    private void markLands(ServerLevel level, Vec3 at, boolean lightning) {
        if (lightning) {
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
            if (bolt != null) {
                bolt.moveTo(at.x, at.y, at.z);
                bolt.setVisualOnly(true);
                level.addFreshEntity(bolt);
            }
        } else {
            level.playSound(null, at.x, at.y, at.z, SoundEvents.ROOTED_DIRT_BREAK, SoundSource.HOSTILE, 2f, 0.6f);
            level.sendParticles(ParticleTypes.COMPOSTER, at.x, at.y + 0.5, at.z, 20, 1, 0.5, 1, 0.05);
        }
        for (ServerPlayer p : fighters(level)) {
            if (Math.abs(p.getY() - at.y) > 3 || DrownedBishop.Mth2.flatDistSq(p.position(), at) > MARK_RADIUS * MARK_RADIUS) continue;
            p.invulnerableTime = 0;
            if (strike(p, lightning ? 0.9f : 0.8f)) p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, lightning ? 1 : 3));
        }
    }

    /** Aldric's lunge down the lane; true while still going. */
    private boolean lungeTick(ServerLevel level) {
        Vec3 d = laneTo.subtract(position()).multiply(1, 0, 1);
        if (d.length() < LUNGE_SPEED || echoTimer - ECHO_WINDUP > LUNGE_MAX_TICKS) {
            setDeltaMovement(0, getDeltaMovement().y, 0);
            return false;
        }
        Vec3 step = d.normalize().scale(LUNGE_SPEED);
        setDeltaMovement(step.x, getDeltaMovement().y, step.z);
        hurtMarked = true;
        level.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 1, getZ(), 4, 0.5, 0.5, 0.5, 0.02);
        for (ServerPlayer p : fighters(level)) {
            if (hitOnce.contains(p.getUUID()) || Math.abs(p.getY() - getY()) > 3) continue;
            if (DrownedBishop.Mth2.flatDistSq(p.position(), position()) > LUNGE_HIT * LUNGE_HIT) continue;
            hitOnce.add(p.getUUID());
            p.invulnerableTime = 0;
            if (strike(p, 1.0f)) throwFrom(p, position(), 1.0);
        }
        return true;
    }

    /** The Bishop's bell wave rolling out (runs on its own while he moves on). */
    private void tickWave(ServerLevel level) {
        if (wave < 0) return;
        ring(level, SHARD_MARK[0], position(), wave, getY() + 0.15);
        for (ServerPlayer p : fighters(level)) {
            if (hitOnce.contains(p.getUUID()) || Math.abs(p.getY() - getY()) > 2.5) continue;
            double d = Math.sqrt(DrownedBishop.Mth2.flatDistSq(p.position(), position()));
            if (DrownedBishop.onWaveFront(d, wave) && p.onGround()) {
                hitOnce.add(p.getUUID());
                if (strike(p, 0.9f)) throwFrom(p, position(), 1.1);
            }
        }
        wave += TOLL_SPEED;
        if (wave > TOLL_MAX) wave = -1;
    }

    // ------------------------------------------------------------------ boot check hooks

    /** Boot check: wakes the shards now (phase 2 starts, warded while they wake). */
    void testRise() {
        if (level() instanceof ServerLevel level) startRise(level, false);
    }

    /** Boot check: runs echoes until he rests. Returns how many echoes ran before the rest. */
    int testEchoesUntilRest() {
        if (!(level() instanceof ServerLevel level)) return -1;
        riseTimer = -1;
        int ran = 0;
        for (int i = 0; i < ECHOES_PER_REST && !isStunned(); i++) {
            echoCooldown = 0;
            LivingEntity t = getTarget() != null ? getTarget() : this;
            startEcho(level, t);
            echoTimer = ECHO_WINDUP;
            laneTo = position(); // a lunge lane ends where it starts: done at once
            echoTick(level);
            ran++;
        }
        return ran;
    }

    /** Boot check: the crown shatters now. */
    void testShatter() {
        if (level() instanceof ServerLevel level) startRise(level, true);
    }

    // ------------------------------------------------------------------ misc

    private void say(ServerLevel level, String text, ChatFormatting color) {
        for (ServerPlayer p : fighters(level)) p.displayClientMessage(Component.literal(text).withStyle(color, ChatFormatting.BOLD), true);
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        boolean hit = super.doHurtTarget(target);
        if (hit) play("attack");
        return hit;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "main", 6, state -> {
            boolean bare = crownless();
            if (isStunned()) return state.setAndContinue(bare ? DAZED_BARE : DAZED);
            if (state.isMoving()) return state.setAndContinue(bare ? WALK_BARE : WALK);
            return state.setAndContinue(bare ? IDLE_BARE : IDLE);
        }));
        AnimationController<HollowKing> action = new AnimationController<>(this, "action", 2, state -> PlayState.STOP);
        for (String a : actions()) action.triggerableAnim(a, RawAnimation.begin().thenPlay(a));
        controllers.add(action);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("ShardsAwake", shardsAwake);
        tag.putBoolean("Crownless", crownless());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        shardsAwake = tag.getBoolean("ShardsAwake");
        entityData.set(CROWNLESS, tag.getBoolean("Crownless"));
    }

    @Override
    protected SoundEvent getAmbientSound() {
        return SoundEvents.WITHER_AMBIENT;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return SoundEvents.WITHER_SKELETON_HURT;
    }

    @Override
    protected SoundEvent getDeathSound() {
        return SoundEvents.WITHER_DEATH;
    }

    @Override
    public float getVoicePitch() {
        return 0.5f;
    }
}
