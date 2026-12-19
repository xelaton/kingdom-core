package com.dominiontrademarketing.kingdomcore.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.dominiontrademarketing.kingdomcore.skills.Abilities;
import com.dominiontrademarketing.kingdomcore.skills.ArcherAmmo;
import com.dominiontrademarketing.kingdomcore.skills.Passives;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Makes Archer and Mage fighting feel good (person 2026-12-18: "it's not weak, it does damage, it just feels like it's
 * easy to get rushed since you have to load up the bow and it is clunky to aim"). References: action RPG and shooter
 * bows let you move while drawing and use aim assist/bullet magnetism near the crosshair (Destiny, Horizon, Skyrim's
 * faster arrows); ranged classes get breathing room (Diablo's knockback shots, WoW's disengage); a skill-shot reward
 * (headshots) and a primary that builds to a bigger hit (Diablo). Multi-projectile skills must land every projectile.
 * Damage per shot is never raised. Numbers are Draft.
 * <ul>
 * <li><b>Walk while drawing:</b> Archers keep 60% of their speed while drawing a bow (vanilla: 20%). Client side,
 * see {@code client.RangedFeelClient}.</li>
 * <li><b>Quick shot:</b> one click looses a full arrow at once; the bow then rests for what is left of a draw.</li>
 * <li><b>Hit sounds:</b> the shooter hears a soft tick on every hit (bolts too), a ding on a headshot.</li>
 * <li><b>Fast draw, hold to fire:</b> a full-power Archer shot takes 0.5 s instead of 1 s, and holding the button keeps
 * shooting (client). Each shot does 85% of the old damage.</li>
 * <li><b>Flatter arrows with aim help:</b> Archer arrows fly 30% faster (same damage, less drop) and gently curve
 * (up to 6 degrees a tick) toward the enemy closest to where they were aimed (within 12 degrees). Skill arrows
 * curve too.</li>
 * <li><b>Point blank:</b> an arrow from 5 blocks or closer knocks the enemy back hard.</li>
 * <li><b>Every skill projectile lands.</b> Minecraft ignores a second hit within half a second, so Triple Shot, Barrage,
 * Ricochet and skill combos mostly did nothing on one target. Skill hits on enemies now skip that wait.</li>
 * <li><b>Headshots:</b> an arrow hitting the top part of a tall enemy does +50% with a "HEADSHOT!" number and a ding.</li>
 * <li><b>Arcane Burst:</b> every 4th staff bolt that hits bursts on the target and everything within 2.5 blocks
 * (see {@code GearWeapons.Staff}).</li>
 * </ul>
 */
public final class RangedFeel {
    /**
     * Archer bow draw speed (2 = full power after 10 ticks instead of 20). 1.3 "still too tedious" (person 2026-12-18
     * 20:23 UTC). References: hold-to-fire bows in action RPGs (Diablo's Hungering Arrow, Hades' bow, Terraria autofire)
     * and quick-draw bow mods: shots come fast and each is a little lighter. Draft.
     */
    public static final float ARCHER_DRAW_SPEED = 2.0f;
    /** Ticks of drawing for a full-power Archer shot; holding the button fires and draws again (client). */
    public static final int FULL_DRAW_TICKS = (int) Math.ceil(20 / ARCHER_DRAW_SPEED);
    /** Each Archer bow shot does this share of its old damage, so twice the shots isn't twice the damage. Draft. */
    public static final double SHOT_DAMAGE = 0.85;
    /** Move input kept while an Archer draws, as a multiple of vanilla's 20% (3 = 60%). Draft. */
    public static final float DRAW_MOVE_FACTOR = 3.0f;
    /** Archer arrow speed multiplier; base damage is divided by it, so hits do the same damage. Draft. */
    public static final double ARROW_SPEED = 1.3;
    /** Aim help: enemies within this angle of the shot (12 degrees; was 7, "make the aiming easier") are homed on. Draft. */
    static final double AIM_CONE_COS = Math.cos(Math.toRadians(12));
    static final double AIM_RANGE = 48;
    /**
     * How far an aimed arrow may turn toward its target each tick, in degrees, and for how many ticks. A share of the
     * angle per tick was too weak: a fast arrow covers 12 blocks in 3 ticks and only just clipped the target. Draft.
     */
    static final double AIM_TURN_DEGREES = 6;
    static final int AIM_TICKS = 40;
    /** Point-blank knockback: range in blocks and strength (vanilla sword knockback is 0.4). Draft. */
    public static final double POINT_BLANK_RANGE = 5;
    static final double POINT_BLANK_KNOCKBACK = 1.0;
    public static final String AIMED = "kingdom_core_aimed";
    /** Set on an arrow that scored a headshot, so it doesn't also play the plain hit tick. */
    static final String HEADSHOT_TAG = "kingdom_core_headshot";
    private static final String AIM_TARGET = "kingdom_core_aim_target";
    /** Extra damage for an arrow headshot. Draft. */
    public static final double HEADSHOT_BONUS = 0.5;
    /** Top share of an enemy's height that counts as its head. */
    static final double HEAD_SHARE = 0.25;
    /** Enemies shorter than this (spiders, slimes, wolves) have no headshot. */
    static final double HEAD_MIN_HEIGHT = 1.2;
    /** Every Nth staff bolt hit bursts. Draft. */
    public static final int BURST_EVERY = 4;
    /** Charge fades after this many ticks without a bolt hit. */
    static final int CHARGE_FADE_TICKS = 200;

    /** Per player: bolt hits since the last burst, and the tick of the last hit. */
    private static final Map<UUID, long[]> CHARGE = new HashMap<>();

    private RangedFeel() {}

    public static void register(IEventBus bus) {
        bus.addListener(EventPriority.HIGHEST, RangedFeel::onIncomingDamage);
        bus.addListener(RangedFeel::onArrowLoose);
        bus.addListener(RangedFeel::onArrowJoin);
        bus.addListener(RangedFeel::onEntityTick);
        bus.addListener(RangedFeel::onDamageDealt);
        bus.addListener(RangedFeel::onLogout);
    }

    // ------------------------------------------------------------ skill hits always land

    /** True for a player's skill damage: inside a skill, a skill arrow, or a Ricochet bounce. */
    public static boolean isSkillDamage(Entity direct) {
        return Abilities.isSkillHit() || direct != null
                && (direct.getTags().contains(Abilities.SKILL_PROJECTILE) || direct.getTags().contains(Passives.RICOCHET));
    }

    static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) return;
        if (!(event.getSource().getEntity() instanceof ServerPlayer p) || !Abilities.isEnemy(victim, p)) return;
        // Runs before Minecraft's "hit again too soon" check, so clearing it here lets this hit count.
        if (isSkillDamage(event.getSource().getDirectEntity()) || hollowhornVolley(event.getSource().getDirectEntity())) victim.invulnerableTime = 0;
    }

    /**
     * The Hollowhorn's shot: its arrow and the 2 ghost arrows it looses with it. Without this the ghosts hit the same
     * target a few ticks after the arrow and Minecraft dropped them (person 2026-12-19: Hollow Stag drop).
     */
    static boolean hollowhornVolley(Entity direct) {
        if (!(direct instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow)) return false;
        if (arrow.getTags().contains(com.dominiontrademarketing.kingdomcore.item.SecretItems.Hollowhorn.GHOST_TAG)) return true;
        net.minecraft.world.item.ItemStack bow = arrow.getWeaponItem();
        return bow != null && bow.getItem() instanceof com.dominiontrademarketing.kingdomcore.item.SecretItems.Hollowhorn;
    }

    // ------------------------------------------------------------ archer draw speed

    /**
     * Quick shot (person 2026-12-19: "let it fire instantly through single click"): an Archer's bow always looses a
     * full-power arrow, even from a tap. A tap then rests the bow for the rest of a full draw, so clicking fast is never
     * quicker than holding (damage over time unchanged); a held, fully drawn shot has no rest. Runs on both sides, so
     * the client's bow agrees about the rest.
     */
    static void onArrowLoose(ArrowLooseEvent event) {
        if (event.getCharge() <= 0 || !ArcherAmmo.isArcher(event.getEntity())) return;
        int drawn = event.getCharge();
        event.setCharge(Math.max(drawCharge(drawn), 20));
        int rest = quickShotRest(drawn);
        if (rest > 0) event.getEntity().getCooldowns().addCooldown(event.getBow().getItem(), rest);
    }

    /** Ticks a bow rests after an Archer lets go after {@code drawn} ticks: what is left of a full draw. */
    public static int quickShotRest(int drawn) {
        return Math.max(0, FULL_DRAW_TICKS - drawn);
    }

    /** The charge an Archer's bow counts for after {@code ticks} of drawing. */
    public static int drawCharge(int ticks) {
        // One tick of grace: the server often counts a tick less than the client that let go at full draw.
        return Math.round((ticks + 1) * ARCHER_DRAW_SPEED);
    }

    // ------------------------------------------------------------ flatter arrows, aim help

    static void onArrowJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || event.loadedFromDisk()) return;
        if (event.getEntity() instanceof AbstractArrow arrow && arrow.getOwner() instanceof ServerPlayer p
                && arrow.tickCount == 0 && ArcherAmmo.isArcher(p)) {
            if (!isSkillDamage(arrow)) {
                aim(p, arrow);
                shootFx(p);
            } else if (arrow.getTags().contains(Abilities.SKILL_PROJECTILE)) {
                lockOn(p, arrow); // skill arrows (Snare, Explosive, Barrage...) get the aim help too, same speed and damage
            }
        }
    }

    /** Locks a skill arrow onto the enemy nearest its line (aim help only, nothing else changes). */
    public static void lockOn(ServerPlayer p, AbstractArrow arrow) {
        if (arrow.getTags().contains(AIMED)) return;
        arrow.addTag(AIMED);
        LivingEntity target = aimTarget(p, arrow.position(), arrow.getDeltaMovement());
        if (target != null) {
            arrow.getPersistentData().putInt(AIM_TARGET, target.getId());
            steer(arrow);
        }
    }

    /** Locks a skill arrow onto a chosen enemy (a volley that should all land on one target). */
    public static void lockOn(ServerPlayer p, AbstractArrow arrow, LivingEntity target) {
        arrow.addTag(AIMED);
        arrow.getPersistentData().putInt(AIM_TARGET, target.getId());
        steer(arrow);
    }

    /** The enemy a volley should land on: the one under the crosshair, else the one nearest it in the aim cone. */
    @javax.annotation.Nullable
    public static LivingEntity focusTarget(ServerPlayer p) {
        LivingEntity t = Abilities.lookTarget(p, AIM_RANGE);
        return t != null ? t : aimTarget(p, p.getEyePosition(), p.getViewVector(1f));
    }

    /** The enemy an aimed arrow is curving onto, or -1. */
    public static int aimTargetId(AbstractArrow arrow) {
        var data = arrow.getPersistentData();
        return data.contains(AIM_TARGET) ? data.getInt(AIM_TARGET) : -1;
    }

    /** A crisp layer on the bow twang for the shooter, so a quick shot feels like a shot. */
    static void shootFx(ServerPlayer p) {
        p.playNotifySound(SoundEvents.CROSSBOW_SHOOT, SoundSource.PLAYERS, 0.35f, 1.6f + p.getRandom().nextFloat() * 0.2f);
    }

    /** The shooter hears a soft tick when an arrow or bolt lands (louder and higher for a burst). */
    public static void hitConfirm(ServerPlayer p, boolean big) {
        p.playNotifySound(big ? SoundEvents.AMETHYST_BLOCK_BREAK : SoundEvents.ARROW_HIT_PLAYER, SoundSource.PLAYERS,
                big ? 0.9f : 0.35f, big ? 1.2f : 1.3f + p.getRandom().nextFloat() * 0.2f);
    }

    /** Speeds up an Archer's arrow (same damage) and locks it onto the enemy nearest its line, if any. */
    public static void aim(ServerPlayer p, AbstractArrow arrow) {
        if (arrow.getTags().contains(AIMED)) return;
        arrow.addTag(AIMED);
        arrow.setDeltaMovement(arrow.getDeltaMovement().scale(ARROW_SPEED));
        arrow.setBaseDamage(arrow.getBaseDamage() / ARROW_SPEED * SHOT_DAMAGE);
        LivingEntity target = aimTarget(p, arrow.position(), arrow.getDeltaMovement());
        if (target != null) {
            arrow.getPersistentData().putInt(AIM_TARGET, target.getId());
            steer(arrow); // the first nudge right at the string, so close shots get help too
        }
    }

    /** The enemy closest to the shot's line within the aim cone and in sight, or null. */
    static LivingEntity aimTarget(ServerPlayer p, Vec3 from, Vec3 motion) {
        if (motion.lengthSqr() < 1.0E-4) return null;
        Vec3 dir = motion.normalize();
        LivingEntity best = null;
        double bestCos = AIM_CONE_COS;
        AABB box = new AABB(from, from).inflate(AIM_RANGE);
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class, box, e -> e.isAlive() && Abilities.isEnemy(e, p))) {
            Vec3 to = e.getBoundingBox().getCenter().subtract(from);
            double dist = to.length();
            if (dist < 1 || dist > AIM_RANGE) continue;
            double cos = to.scale(1 / dist).dot(dir);
            if (cos > bestCos && p.hasLineOfSight(e)) {
                bestCos = cos;
                best = e;
            }
        }
        return best;
    }

    static void onEntityTick(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof AbstractArrow arrow && !arrow.level().isClientSide() && arrow.getTags().contains(AIMED)) steer(arrow);
    }

    /** Turns an aimed arrow a little toward its target, keeping its speed. Stops once it lands or after a while. */
    public static void steer(AbstractArrow arrow) {
        var data = arrow.getPersistentData();
        if (!data.contains(AIM_TARGET)) return;
        Vec3 v = arrow.getDeltaMovement();
        double speed = v.length();
        if (arrow.tickCount > AIM_TICKS || speed < 0.3 || !(arrow.level().getEntity(data.getInt(AIM_TARGET)) instanceof LivingEntity t) || !t.isAlive()) {
            data.remove(AIM_TARGET);
            return;
        }
        Vec3 want = t.getBoundingBox().getCenter().subtract(arrow.position());
        if (want.lengthSqr() < 1.0E-4) return;
        Vec3 dir = v.scale(1 / speed);
        Vec3 to = want.normalize();
        double angle = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dir.dot(to)))));
        if (angle < 0.05) return;
        double share = Math.min(1, AIM_TURN_DEGREES / angle);
        Vec3 turned = dir.scale(1 - share).add(to.scale(share));
        if (turned.lengthSqr() < 1.0E-4) return;
        arrow.setDeltaMovement(turned.normalize().scale(speed));
        arrow.hasImpulse = true; // send the new path to clients so the arrow is drawn where it flies
    }

    // ------------------------------------------------------------ point blank

    static void onDamageDealt(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        if (event.getNewDamage() <= 0 || !victim.isAlive()) return;
        if (!(event.getSource().getDirectEntity() instanceof AbstractArrow arrow) || isSkillDamage(arrow)) return;
        if (!(event.getSource().getEntity() instanceof ServerPlayer p) || !Abilities.isEnemy(victim, p)) return;
        if (!arrow.getTags().contains(HEADSHOT_TAG)) hitConfirm(p, false);
        pointBlank(p, victim);
    }

    /** An arrow hit from close range shoves the enemy away from the shooter. */
    public static boolean pointBlank(ServerPlayer p, LivingEntity victim) {
        if (victim.distanceTo(p) > POINT_BLANK_RANGE) return false;
        victim.knockback(POINT_BLANK_KNOCKBACK, p.getX() - victim.getX(), p.getZ() - victim.getZ());
        victim.hurtMarked = true;
        return true;
    }

    // ------------------------------------------------------------ headshots

    /** True if this plain (not skill, not bounce) arrow is hitting the head of a tall enemy. */
    public static boolean headshot(AbstractArrow arrow, LivingEntity victim) {
        if (isSkillDamage(arrow) || victim.getBbHeight() < HEAD_MIN_HEIGHT) return false;
        return impactY(arrow, victim) >= victim.getY() + victim.getBbHeight() * (1 - HEAD_SHARE);
    }

    /** Where the arrow meets the enemy's box: the arrow is hurt before it moves onto the enemy, so trace its path. */
    static double impactY(AbstractArrow arrow, LivingEntity victim) {
        Vec3 from = arrow.position();
        Vec3 to = from.add(arrow.getDeltaMovement());
        AABB box = victim.getBoundingBox().inflate(0.3);
        if (box.contains(from)) return from.y;
        return box.clip(from, to).map(v -> v.y).orElse(from.y);
    }

    static void headshotFx(ServerPlayer p) {
        p.playNotifySound(SoundEvents.ARROW_HIT_PLAYER, SoundSource.PLAYERS, 0.6f, 1.6f);
    }

    // ------------------------------------------------------------ arcane burst

    /**
     * Counts a staff bolt hit for {@code p}.
     * @return true if this hit is the burst (every {@link #BURST_EVERY}th hit); the count then starts again
     */
    public static boolean arcaneCharge(ServerPlayer p) {
        long now = p.server.getTickCount();
        long[] c = CHARGE.computeIfAbsent(p.getUUID(), id -> new long[2]);
        if (now - c[1] > CHARGE_FADE_TICKS) c[0] = 0;
        c[1] = now;
        c[0]++;
        if (c[0] >= BURST_EVERY) {
            c[0] = 0;
            return true;
        }
        if (c[0] == BURST_EVERY - 1) p.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.7f, 1.8f);
        return false;
    }

    /** Bolt hits toward the next burst (for tests and the HUD). */
    public static int charge(ServerPlayer p) {
        long[] c = CHARGE.get(p.getUUID());
        return c == null || p.server.getTickCount() - c[1] > CHARGE_FADE_TICKS ? 0 : (int) c[0];
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        CHARGE.remove(event.getEntity().getUUID());
    }

    public static void reset() {
        CHARGE.clear();
    }
}
