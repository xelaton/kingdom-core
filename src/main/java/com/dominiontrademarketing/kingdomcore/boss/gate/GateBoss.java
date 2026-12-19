package com.dominiontrademarketing.kingdomcore.boss.gate;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/**
 * What every Act 2 gate boss (the bosses past the Snow Queen) shares. Design rules from the endgame Draft doc and
 * the boss thread: every class can solo it, nobody can kite it from range (each boss has a pull or gap closer),
 * every big move is telegraphed and followed by a punish window, and the dungeon's boss power and party scaling
 * set the final health and damage (so base numbers here only matter without them).
 * <ul>
 * <li>Boss bar for players in the arena (within {@link #BAR_RANGE}).</li>
 * <li>Stays near its home point (the arena center; the dungeon writes it as "HomePos").</li>
 * <li>{@link #stun}: a punish window. The boss stops, plays its dazed loop and takes {@link #STUN_DAMAGE}x damage.</li>
 * <li>{@link #ward}: a phase where it takes only {@link #WARD_DAMAGE} of the damage (its adds are the target).</li>
 * <li>Helpers for telegraphs (rings and lines of particles) and for hitting everyone in an area.</li>
 * </ul>
 */
public abstract class GateBoss extends Monster implements GeoEntity {
    public static final int BAR_RANGE = 48;
    public static final float STUN_DAMAGE = 2.0f, WARD_DAMAGE = 0.3f;
    /** How far from its home it may chase (arenas are 36 to 50 blocks across). */
    public static final int LEASH = 34;
    /** Past this many blocks from its target a gate boss runs (Speed II) instead of walking. */
    public static final double PURSUE_FROM = 7;
    /**
     * Max health on the attribute. Minecraft caps max health at 1024, and party scaling multiplies it by up to 4x for
     * six players, so a gate boss keeps a small bar health and takes only {@link #hitShare} of every hit; its
     * {@link #designHealth} is how much damage it really soaks (same idea as dungeon/PowerScaling's damage share).
     */
    public static final double BAR_HEALTH = 250;

    private static final EntityDataAccessor<Boolean> STUNNED = SynchedEntityData.defineId(GateBoss.class, EntityDataSerializers.BOOLEAN);
    protected static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
    protected static final RawAnimation WALK = RawAnimation.begin().thenLoop("walk");
    protected static final RawAnimation DAZED = RawAnimation.begin().thenLoop("dazed");

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    protected final ServerBossEvent bar;
    private int stunTicks;
    private int wardTicks;
    @Nullable private BlockPos home;

    protected GateBoss(EntityType<? extends Monster> type, Level level, BossEvent.BossBarColor color) {
        super(type, level);
        this.bar = new ServerBossEvent(type.getDescription(), color, BossEvent.BossBarOverlay.NOTCHED_10);
        this.xpReward = 0;
        setPersistenceRequired();
    }

    /** Base numbers for a gate boss (health is {@link #BAR_HEALTH}; see {@link #designHealth}). */
    public static AttributeSupplier.Builder gateAttributes(double damage, double speed) {
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, BAR_HEALTH)
                .add(Attributes.ATTACK_DAMAGE, damage)
                .add(Attributes.MOVEMENT_SPEED, speed)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.ARMOR, 12.0)
                .add(Attributes.ARMOR_TOUGHNESS, 4.0)
                .add(Attributes.FOLLOW_RANGE, 48.0)
                .add(Attributes.STEP_HEIGHT, 1.5);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STUNNED, false);
    }

    // ------------------------------------------------------------------ the fight

    /** Called every server tick while alive and not stunned; the boss runs its moves here. */
    protected abstract void fightTick(ServerLevel level, @Nullable LivingEntity target);

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide || !(level() instanceof ServerLevel level)) return;
        bar.setProgress(getHealth() / getMaxHealth());
        if (tickCount % 10 == 0) updateBar(level);
        if (wardTicks > 0) wardTicks--;
        if (stunTicks > 0) {
            getNavigation().stop();
            setDeltaMovement(0, getDeltaMovement().y, 0);
            if (--stunTicks == 0) {
                entityData.set(STUNNED, false);
                onStunEnd();
            }
            if (tickCount % 5 == 0) level.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT, getX(), getEyeY() + 0.8, getZ(), 6, 0.6, 0.2, 0.6, 0.05);
            return;
        }
        if (home != null && distanceToSqr(Vec3.atCenterOf(home)) > (double) (LEASH + 6) * (LEASH + 6)) {
            teleportTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5); // knocked or lured out: back to the middle
        }
        LivingEntity target = getTarget();
        if (target != null && (!target.isAlive() || target instanceof Player p && (p.isCreative() || p.isSpectator()))) {
            setTarget(null);
            target = null;
        }
        if (target == null && tickCount % 20 == 0) target = nearestPlayer(level);
        // No boss is out-walked: with its target past PURSUE_FROM blocks it breaks into a run.
        if (target != null && tickCount % 10 == 0 && distanceToSqr(target) > PURSUE_FROM * PURSUE_FROM) {
            addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 30, 1, false, false));
        }
        fightTick(level, target);
    }

    @Nullable
    private LivingEntity nearestPlayer(ServerLevel level) {
        Player p = level.getNearestPlayer(getX(), getY(), getZ(), BAR_RANGE, e -> e instanceof Player pl && !pl.isCreative() && !pl.isSpectator());
        if (p != null) setTarget(p);
        return p;
    }

    /** A punish window: no moves, dazed loop, double damage taken. */
    public void stun(int ticks) {
        stunTicks = Math.max(stunTicks, ticks);
        entityData.set(STUNNED, true);
        getNavigation().stop();
    }

    public boolean isStunned() {
        return entityData.get(STUNNED);
    }

    protected void onStunEnd() {}

    /** Takes only {@link #WARD_DAMAGE} of all damage for this long (0 ends it). */
    protected void ward(int ticks) {
        wardTicks = ticks;
    }

    public boolean warded() {
        return wardTicks > 0;
    }

    /** How much damage this boss soaks for one player before party scaling (its real health). */
    protected abstract float designHealth();

    /** The share of each hit that comes off its health bar: {@link #BAR_HEALTH} / {@link #designHealth}. */
    public float hitShare() {
        return (float) (BAR_HEALTH / designHealth());
    }

    /** The damage this boss takes from a hit, after its stun / ward. Plain function for the boot check. */
    public static float takenDamage(float amount, boolean stunned, boolean warded) {
        if (stunned) return amount * STUN_DAMAGE;
        if (warded) return amount * WARD_DAMAGE;
        return amount;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.is(DamageTypes.IN_WALL) || source.is(DamageTypes.DROWN) || source.is(DamageTypes.FALL)) return false;
        float taken = takenDamage(amount, isStunned(), warded());
        // /kill and the void still end it outright.
        if (!source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) taken *= hitShare();
        return super.hurt(source, taken);
    }

    /** Everyone this boss is fighting: players in the arena who can be hit. */
    protected List<ServerPlayer> fighters(ServerLevel level) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            if (p.isAlive() && !p.isSpectator() && !p.isCreative() && p.distanceToSqr(this) < (double) BAR_RANGE * BAR_RANGE) out.add(p);
        }
        return out;
    }

    /** A hit from this boss's own power (attack damage x scale), so party and boss-power scaling apply. */
    protected boolean strike(LivingEntity who, float scale) {
        return who.hurt(damageSources().mobAttack(this), (float) getAttributeValue(Attributes.ATTACK_DAMAGE) * scale);
    }

    /** The farthest fighter in sight beyond this distance (who a pull move goes for), or null. */
    @Nullable
    protected ServerPlayer farthestInSight(ServerLevel level, double beyond) {
        ServerPlayer best = null;
        double bestD = beyond * beyond;
        for (ServerPlayer p : fighters(level)) {
            double d = p.distanceToSqr(this);
            if (d > bestD && hasLineOfSight(p)) {
                best = p;
                bestD = d;
            }
        }
        return best;
    }

    /** Hauls someone in toward this boss (a pull move landing): flies them most of the way back. */
    protected void haulIn(LivingEntity who) {
        haulIn(who, 2.4, 0.12);
    }

    /** {@link #haulIn(LivingEntity)} with its own strength: flat speed {@code perBlock} x distance, at most {@code cap}. */
    protected void haulIn(LivingEntity who, double cap, double perBlock) {
        double d = who.distanceTo(this);
        Vec3 pull = position().subtract(who.position()).multiply(1, 0, 1).normalize().scale(Math.min(cap, d * perBlock));
        who.setDeltaMovement(pull.x, 0.5, pull.z);
        who.hurtMarked = true;
    }

    /** Throws someone away from a point (and a little up). */
    protected static void throwFrom(LivingEntity who, Vec3 from, double strength) {
        Vec3 d = new Vec3(who.getX() - from.x, 0, who.getZ() - from.z);
        if (d.lengthSqr() < 1.0E-4) d = new Vec3(1, 0, 0);
        d = d.normalize().scale(strength);
        who.setDeltaMovement(d.x, 0.45, d.z);
        who.hurtMarked = true;
    }

    /** A flat ring of particles at this height (a telegraph or a shockwave front). */
    protected static void ring(ServerLevel level, ParticleOptions particle, Vec3 center, double radius, double y) {
        int points = Mth.clamp((int) (radius * 7), 12, 160);
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            level.sendParticles(particle, center.x + Math.cos(a) * radius, y, center.z + Math.sin(a) * radius, 1, 0, 0.05, 0, 0);
        }
    }

    /** A line of particles between two points (a telegraph of a pull or a lane). */
    protected static void line(ServerLevel level, ParticleOptions particle, Vec3 from, Vec3 to, double step) {
        Vec3 d = to.subtract(from);
        int n = Math.max(1, (int) (d.length() / step));
        for (int i = 0; i <= n; i++) {
            Vec3 p = from.add(d.scale((double) i / n));
            level.sendParticles(particle, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
    }

    // ------------------------------------------------------------------ boss bar, home, saving

    private void updateBar(ServerLevel level) {
        for (ServerPlayer p : new ArrayList<>(bar.getPlayers())) {
            if (p.level() != level || p.distanceToSqr(this) > (double) BAR_RANGE * BAR_RANGE) bar.removePlayer(p);
        }
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(this) <= (double) BAR_RANGE * BAR_RANGE) bar.addPlayer(p);
        }
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        bar.removePlayer(player);
    }

    @Override
    public void die(DamageSource source) {
        super.die(source);
        bar.removeAllPlayers();
    }

    @Override
    public void remove(RemovalReason reason) {
        super.remove(reason);
        bar.removeAllPlayers();
    }

    @Nullable
    public BlockPos home() {
        return home;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home != null) GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, GlobalPos.of(level().dimension(), home)).result().ifPresent(t -> tag.put("HomePos", t));
        tag.putInt("StunTicks", stunTicks);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("HomePos")) {
            GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("HomePos")).result().ifPresent(g -> {
                home = g.pos();
                restrictTo(home, LEASH);
            });
        }
        stunTicks = tag.getInt("StunTicks");
        entityData.set(STUNNED, stunTicks > 0); // a boss saved mid-stun comes back dazed (and taking double damage)
        if (hasCustomName()) bar.setName(getDisplayName());
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    // ------------------------------------------------------------------ animation

    /** The one-shot moves this boss can play on the "action" controller (attack, plus its own). */
    protected abstract List<String> actions();

    protected void play(String action) {
        triggerAnim("action", action);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "main", 6, state -> {
            if (isStunned()) return state.setAndContinue(DAZED);
            return state.setAndContinue(state.isMoving() ? WALK : IDLE);
        }));
        AnimationController<GateBoss> action = new AnimationController<>(this, "action", 2, state -> PlayState.STOP);
        for (String a : actions()) action.triggerableAnim(a, RawAnimation.begin().thenPlay(a));
        controllers.add(action);
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
