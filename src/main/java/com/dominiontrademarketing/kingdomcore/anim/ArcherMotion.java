package com.dominiontrademarketing.kingdomcore.anim;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.combat.RangedFeel;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.AnimationContainer;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.BowItem;

/** The grip stays on the main arm, as required by the vanilla held-item layer. */
final class ArcherMotion extends AnimationContainer<IAnimation> {
    private final AbstractClientPlayer p;
    private final boolean roll, sky;
    private float feet, oldFeet;
    private int age;
    private float forward = -1, lateral;

    ArcherMotion(AbstractClientPlayer player, String clip, IAnimation keys) {
        super(keys);
        p = player;
        roll = clip.equals("archer_roll");
        sky = clip.equals("archer_arrow_rain");
        feet = oldFeet = planted(p) ? 1 : 0;
    }

    static void register() {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(
                ResourceLocation.fromNamespaceAndPath(KingdomCore.MODID, "bow_stance"), 9, Stance::new);
    }

    static boolean bow(AbstractClientPlayer p) {
        return p.getMainHandItem().getItem() instanceof BowItem;
    }

    private static boolean planted(AbstractClientPlayer p) {
        return p.onGround() && !p.isCrouching() && !p.isSprinting() && p.walkAnimation.speed() < .08f;
    }

    static boolean occupied(AbstractClientPlayer p) {
        return !p.isAlive() || p.isSpectator() || p.isSwimming() || p.isFallFlying() || p.isSleeping()
                || p.isPassenger() || (p.isUsingItem() && p.getUseItem() != p.getMainHandItem());
    }

    private static String mirror(String part) {
        return switch (part) {
            case "rightArm" -> "leftArm";
            case "leftArm" -> "rightArm";
            case "rightItem" -> "leftItem";
            case "leftItem" -> "rightItem";
            case "rightLeg" -> "leftLeg";
            case "leftLeg" -> "rightLeg";
            default -> part;
        };
    }

    private static Vec3f reflect(Vec3f v, TransformType type) {
        return switch (type) {
            case POSITION -> new Vec3f(-v.getX(), v.getY(), v.getZ());
            case ROTATION -> new Vec3f(v.getX(), -v.getY(), -v.getZ());
            default -> v;
        };
    }

    @Override public void tick() {
        super.tick();
        age++;
        if (roll && age <= 3) {
            var velocity = p.getDeltaMovement();
            if (velocity.horizontalDistanceSqr() > .025) {
                var axis = p.getViewVector(1).multiply(1, 0, 1).normalize();
                var direction = velocity.multiply(1, 0, 1).normalize();
                forward = (float) axis.dot(direction);
                lateral = (float) axis.cross(direction).y;
            }
        }
        oldFeet = feet;
        feet = Mth.approach(feet, planted(p) ? 1 : 0, .32f);
    }

    @Override public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
        if (occupied(p) || p.isUsingItem() && !bow(p)) return base;
        boolean left = p.getMainArm() == HumanoidArm.LEFT;
        Vec3f v = super.get3DTransform(left ? mirror(part) : part, type, delta, left ? reflect(base, type) : base);
        if (left) v = reflect(v, type);
        if (roll) {
            // Only "body" (Player Animator's whole-model transform) turns and lifts. "torso" is the chest part alone:
            // turning both spun the chest twice and lifted it off the legs mid-roll.
            if (type == TransformType.POSITION && part.equals("body")) {
                // The pivot is 0.7 blocks up, below the midpoint of the helmeted model.
                float lift = Mth.sin(Mth.PI * Mth.clamp((age + delta - 2) / 10f, 0, 1));
                return new Vec3f(v.getX(), v.getY() + .54f * lift * lift, v.getZ());
            }
            if (type == TransformType.ROTATION && part.equals("body")) {
                // Rotate about the dominant travel axis. Finish a complete turn before the blend out.
                float f = Mth.clamp((age + delta - 1) / 11f, 0, 1);
                float angle = (float) (2 * Math.PI * (f - .065 * Math.sin(2 * Math.PI * f)));
                if (f >= 1) angle = 0;
                return Math.abs(forward) >= Math.abs(lateral)
                        ? new Vec3f(v.getX() - Math.copySign(angle, forward), v.getY(), v.getZ())
                        : new Vec3f(v.getX(), v.getY(), v.getZ() - Math.copySign(angle, lateral));
            }
            return v;
        }
        if (part.endsWith("Leg") || part.equals("body") || part.equals("torso")) {
            return base.add(v.subtract(base).scale(Mth.lerp(delta, oldFeet, feet)));
        }
        if (type == TransformType.ROTATION && (part.endsWith("Arm") || part.equals("head"))) {
            float amount = part.equals("head") ? 1 : Mth.clamp((-v.getX() - .4f) / 1.1f, 0, 1);
            if (sky) return v;
            float pitch = Mth.clamp(p.getViewXRot(delta), -65, 65) * Mth.DEG_TO_RAD;
            return new Vec3f(v.getX() + pitch * amount, v.getY(), v.getZ());
        }
        return v;
    }

    private static final class Stance implements IAnimation {
        private final AbstractClientPlayer p;
        private float weight, previous, draw, oldDraw, ground, oldGround, landing;
        private float w, d, tension, breath, yaw, pitch, kick, step, lean, run, air, nock, strafe;
        private boolean airborne;

        Stance(AbstractClientPlayer player) { p = player; }

        // AnimationStack only ticks active layers. Wake on equip even at zero blend weight.
        @Override public boolean isActive() {
            return previous > 0 || weight > 0 || (bow(p) && ArcherPose.active(p));
        }

        @Override public void tick() {
            previous = weight;
            oldDraw = draw;
            oldGround = ground;
            float loose = ArcherPose.looseAge(p, 0);
            boolean ready = ArcherPose.active(p) && bow(p) && !occupied(p)
                    && (!p.swinging || p.isUsingItem() || loose >= 0 && loose < 9);
            weight = Mth.approach(weight, ready ? 1 : 0, ready ? .24f : .45f);
            boolean pulling = ready && p.isUsingItem();
            draw = Mth.approach(draw, pulling ? 1 : 0, pulling ? .21f : .23f);
            ground = Mth.approach(ground, planted(p) ? 1 : 0, .22f);
            landing = airborne && p.onGround() ? 1 : Math.max(0, landing - .17f);
            airborne = !p.onGround();
        }

        @Override public void setupAnim(float delta) {
            w = Mth.lerp(delta, previous, weight);
            d = Mth.lerp(delta, oldDraw, draw);
            float time = p.tickCount + delta;
            float loose = ArcherPose.looseAge(p, delta);
            kick = loose < 0 || loose >= 9 ? 0 : Mth.sin(Math.min(1, loose * .56f) * 1.57f) * (1 - loose / 9);
            if (loose >= 0 && loose < 9 && !p.isUsingItem()) d = Math.max(d, 1 - (float) Mth.smoothstep(loose / 9));
            if (p.isUsingItem()) kick = 0;
            tension = p.isUsingItem() ? Math.min(1, (RangedFeel.drawCharge(p.getTicksUsingItem()) + delta) / 20f) : d;
            nock = Mth.sin(d * Mth.PI) * (1 - kick);
            breath = Mth.sin((time + p.getId()) * .092f);
            float body = Mth.rotLerp(delta, p.yBodyRotO, p.yBodyRot);
            yaw = Mth.clamp(Mth.wrapDegrees(p.getViewYRot(delta) - body), -72, 72) * Mth.DEG_TO_RAD;
            pitch = p.getViewXRot(delta) * Mth.DEG_TO_RAD;
            step = Mth.lerp(delta, oldGround, ground);
            run = p.isSprinting() ? 1 : 0;
            air = (float) Mth.clamp(p.getDeltaMovement().y, -.45, .45);
            var view = p.getLookAngle();
            var motion = p.getDeltaMovement();
            lean = (float) Mth.clamp(motion.dot(view), -.3, .3);
            strafe = (float) Mth.clamp(view.z * motion.x - view.x * motion.z, -.22, .22);
        }

        @Override public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            if (occupied(p) || !bow(p)) return base;
            if (type == TransformType.POSITION && part.equals(p.getMainArm() == HumanoidArm.LEFT ? "rightArm" : "leftArm")) {
                return base.add(new Vec3f(0, 0, w * d * (3.65f * tension + 2.25f * kick)));
            }
            if (type != TransformType.ROTATION) return base;
            boolean left = p.getMainArm() == HumanoidArm.LEFT;
            float s = left ? -1 : 1;
            float lift = -1.49f + pitch;
            float turn = .14f * d * step;
            float sway = .026f * breath * (1 - .75f * tension);
            Vec3f pose = switch (left ? mirror(part) : part) {
                case "rightArm" -> new Vec3f(Mth.lerp(d, -.32f - .6f * run + sway - .32f * air,
                        lift - .09f * tension + .045f * lean) - kick * .12f,
                        s * (.19f - .29f * d - turn) + yaw * d, s * (.19f - .16f * d + kick * .13f));
                case "leftArm" -> new Vec3f(Mth.lerp(d, base.getX() - .15f, lift + sway) + .38f * nock,
                        d * (yaw + s * (.76f - .22f * tension - turn - .65f * kick)),
                        s * (-.11f + .17f * d - .31f * nock - .25f * kick));
                case "rightItem" -> new Vec3f(.32f * (1 - d) - kick * .15f, 0, s * (.36f * (1 - d) + kick * .11f));
                case "head" -> new Vec3f(base.getX() + .4f * sway + .05f * nock, base.getY() - s * turn, -.03f * s * d);
                case "body", "torso" -> new Vec3f(-.085f * landing - .035f * run, -s * turn, s * step * (sway - .042f * d) + .18f * strafe * d);
                case "leftLeg", "rightLeg" -> {
                    float side = part.equals("leftLeg") ? 1 : -1;
                    yield base.add(new Vec3f(side * step * (.045f + .11f * d + sway), -side * step * .14f, -side * step * .09f));
                }
                default -> base;
            };
            return base.add(pose.subtract(base).scale(w));
        }
    }
}
