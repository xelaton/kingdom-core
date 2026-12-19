package com.dominiontrademarketing.kingdomcore.anim;

import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.AnimationContainer;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

/** Keep moving legs under vanilla control, without suppressing the sword and counterbalance. */
final class WarriorMotion extends AnimationContainer<IAnimation> {
    private final AbstractClientPlayer actor;
    private final boolean spin;
    private float ground, previous;

    WarriorMotion(AbstractClientPlayer p, String name, IAnimation clip) {
        super(clip);
        actor = p;
        spin = name.equals("warrior_whirlwind");
        previous = ground = grounded() ? 1 : 0;
    }

    private boolean grounded() {
        return actor.onGround() && actor.walkAnimation.speed() < .09f && !actor.isSprinting()
                && !actor.isCrouching() && !actor.isPassenger();
    }

    @Override public void tick() {
        super.tick();
        previous = ground;
        ground = Mth.approach(ground, grounded() ? 1 : 0, .25f);
    }

    private static String opposite(String part) {
        return switch (part) {
            case "rightArm" -> "leftArm";
            case "leftArm" -> "rightArm";
            case "rightLeg" -> "leftLeg";
            case "leftLeg" -> "rightLeg";
            case "rightItem" -> "leftItem";
            case "leftItem" -> "rightItem";
            default -> part;
        };
    }

    private static Vec3f mirror(Vec3f v, TransformType type) {
        return switch (type) {
            case POSITION -> new Vec3f(-v.getX(), v.getY(), v.getZ());
            case ROTATION -> new Vec3f(v.getX(), -v.getY(), -v.getZ());
            default -> v;
        };
    }

    @Override public Vec3f get3DTransform(String part, TransformType type, float dt, Vec3f base) {
        if (!actor.isAlive() || actor.isSleeping() || actor.isSwimming() || actor.isFallFlying()
                || (actor.isUsingItem() && !actor.isBlocking())) return base;
        boolean left = actor.getMainArm() == HumanoidArm.LEFT;
        String bone = left ? opposite(part) : part;
        Vec3f pose = super.get3DTransform(bone, type, dt, left ? mirror(base, type) : base);
        if (left) pose = mirror(pose, type);
        if (!spin && (part.endsWith("Leg") || part.equals("body") || part.equals("torso"))) {
            return base.add(pose.subtract(base).scale(Mth.lerp(dt, previous, ground)));
        }
        return pose;
    }
}
