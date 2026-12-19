package com.dominiontrademarketing.kingdomcore.skills;

import com.dominiontrademarketing.kingdomcore.anim.WarriorEffect;
import com.dominiontrademarketing.kingdomcore.anim.WarriorEffect.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Warrior: melee damage. Numbers are Draft. */
final class WarriorSkills {
    private WarriorSkills() {}

    static void register() {
        SkillRegistry.register("warrior:charge", WarriorSkills::charge);
        SkillRegistry.register("warrior:cleave", WarriorSkills::cleave);
        SkillRegistry.register("warrior:war_cry", WarriorSkills::warCry);
        SkillRegistry.register("warrior:ground_slam", WarriorSkills::groundSlam);
        SkillRegistry.register("warrior:rage", WarriorSkills::rage);
        SkillRegistry.register("warrior:whirlwind", WarriorSkills::whirlwind);
        SkillRegistry.register("warrior:earthshatter", WarriorSkills::earthshatter);
    }

    private static float weapon(ServerPlayer p) {
        return Abilities.weaponDamage(p);
    }

    private static void sound(ServerPlayer p, net.minecraft.sounds.SoundEvent s, float vol, float pitch) {
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), s, SoundSource.PLAYERS, vol, pitch);
    }

    /** Dash about 8 blocks; enemies run through take 6 and are knocked aside. */
    private static boolean charge(ServerPlayer p) {
        Vec3 dir = Abilities.flatLook(p);
        p.setDeltaMovement(dir.x * 1.8, 0.25, dir.z * 1.8);
        p.hurtMarked = true;
        Set<Integer> hit = new HashSet<>();
        Abilities.repeat(p.server, 10, 1, () -> {
            if (!p.isAlive()) return;
            ServerLevel level = p.serverLevel();
            level.sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.2, p.getZ(), 2, 0.2, 0.05, 0.2, 0);
            for (LivingEntity t : Abilities.enemiesNear(p, p.position(), 1.6)) {
                if (!hit.add(t.getId())) continue;
                Abilities.hit(p, t, 6f);
                Vec3 push = t.position().subtract(p.position());
                t.knockback(1.2, -push.x, -push.z);
                level.sendParticles(ParticleTypes.CRIT, t.getX(), t.getY(0.5), t.getZ(), 10, 0.3, 0.3, 0.3, 0.2);
            }
        });
        sound(p, SoundEvents.RAVAGER_ROAR, 0.6f, 1.4f);
        return true;
    }

    private static boolean cleave(ServerPlayer p) {
        float damage = 4f + weapon(p);
        var hits = new ArrayList<Vec3>();
        for (LivingEntity t : Abilities.enemiesInFront(p, 4.0, 0.3)) {
            if (Abilities.hit(p, t, damage) && hits.size()<12) hits.add(t.getBoundingBox().getCenter());
            Vec3 to = t.position().subtract(p.position());
            t.knockback(0.5, -to.x, -to.z);
        }
        WarriorEffect.send(p,Kind.CUT,hits);
        sound(p, SoundEvents.PLAYER_ATTACK_SWEEP, 1f, 0.8f);
        return true;
    }

    private static boolean warCry(ServerPlayer p) {
        var recipients = new ArrayList<Vec3>();
        for (LivingEntity ally : Abilities.alliesNear(p, p.position(), 10)) {
            ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200, 0), p);
            if (ally!=p && recipients.size()<12) recipients.add(ally.position());
        }
        WarriorEffect.send(p,Kind.CRY,recipients);
        sound(p, SoundEvents.EVOKER_PREPARE_ATTACK, 1f, 0.7f);
        return true;
    }

    private static boolean groundSlam(ServerPlayer p) {
        var hits = new ArrayList<Vec3>();
        for (LivingEntity t : Abilities.enemiesNear(p, p.position(), 5)) {
            if (Abilities.hit(p, t, 5f) && hits.size()<12) hits.add(t.getBoundingBox().getCenter());
            t.setDeltaMovement(t.getDeltaMovement().add(0, 0.8, 0));
            t.hurtMarked = true;
        }
        WarriorEffect.send(p,Kind.SLAM,hits);
        sound(p, SoundEvents.GENERIC_EXPLODE.value(), 0.6f, 1.3f);
        return true;
    }

    private static boolean rage(ServerPlayer p) {
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 160, 1));
        p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 160, 0));
        WarriorEffect.send(p,Kind.RAGE,List.of());
        sound(p, SoundEvents.RAVAGER_ROAR, 1f, 0.9f);
        return true;
    }

    /** Spin for 3 seconds, hitting everything close by every half second. */
    private static boolean whirlwind(ServerPlayer p) {
        WarriorEffect.send(p,Kind.SPIN,List.of());
        Abilities.repeat(p.server, 6, 10, () -> {
            if (!p.isAlive()) return;
            var hits = new ArrayList<Vec3>();
            for (LivingEntity t : Abilities.enemiesNear(p, p.position(), 3.5)) {
                if (Abilities.hit(p, t, 3f + weapon(p) * 0.5f) && hits.size()<12)
                    hits.add(t.getBoundingBox().getCenter());
            }
            if (!hits.isEmpty()) WarriorEffect.send(p,Kind.CONTACT,hits);
            sound(p, SoundEvents.PLAYER_ATTACK_SWEEP, 0.8f, 1.2f);
        });
        return true;
    }

    /** A shockwave travelling 12 blocks forward along the ground. */
    private static boolean earthshatter(ServerPlayer p) {
        Vec3 dir = Abilities.flatLook(p);
        ServerLevel level = p.serverLevel();
        // Follows the ground: up steps, down ledges, and it stops at a wall.
        java.util.List<Vec3> path = Abilities.groundPath(level, p.position(), dir, 12);
        Set<Integer> hit = new HashSet<>();
        WarriorEffect.send(p,Kind.FRACTURE,path);
        for (int i = 1; i <= path.size(); i++) {
            int step = i;
            Vec3 at = path.get(i - 1);
            Abilities.later(p.server, i, () -> {
                for (LivingEntity t : Abilities.enemiesNear(p, at, 1.8)) {
                    if (!hit.add(t.getId())) continue;
                    Abilities.hit(p, t, 9f);
                    t.setDeltaMovement(t.getDeltaMovement().add(0, 0.9, 0));
                    t.hurtMarked = true;
                }
                if (step % 3 == 0) level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.4f, 1.6f);
            });
        }
        return true;
    }
}
