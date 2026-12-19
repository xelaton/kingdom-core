package com.dominiontrademarketing.kingdomcore.anim;

import com.dominiontrademarketing.kingdomcore.gear.Gear;
import com.dominiontrademarketing.kingdomcore.gear.GearDefinition;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/** Camera-space beats. Leave vanilla equip, slot changes and use in control. */
final class WarriorHand implements IClientItemExtensions {
    private static final WarriorHand INSTANCE = new WarriorHand();
    private int actor, start, length;
    private String clip = "";

    static void register(RegisterClientExtensionsEvent e) {
        for (var item : Gear.items()) {
            var weapon = Gear.weapon(item.getDefaultInstance());
            if (weapon != null && weapon.type() == GearDefinition.WeaponType.LONGSWORD && !e.isItemRegistered(item))
                e.registerItem(INSTANCE, item);
        }
    }

    static int duration(String name) {
        return switch (name) {
            case "warrior_cleave" -> 20;
            case "warrior_war_cry" -> 37;
            case "warrior_ground_slam" -> 25;
            case "warrior_rage", "warrior_earthshatter" -> 41;
            case "warrior_whirlwind" -> 73;
            default -> 0;
        };
    }

    static boolean supported(String name) { return duration(name)>0; }

    static void play(LocalPlayer p, String name) {
        INSTANCE.actor = p.getId();
        INSTANCE.start = p.tickCount;
        INSTANCE.clip = name;
        INSTANCE.length = duration(name);
    }

    private static double ease(double t) {
        double u = Math.clamp(t,0,1);
        return u*u*(3-2*u);
    }

    private static double beat(double t, double a, double b, double c) {
        return ease((t-a)/(b-a))*ease((c-t)/(c-b));
    }

    @Override public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer p, HumanoidArm arm,
            ItemStack item, float dt, float equip, float swing) {
        double t = p.tickCount-start+dt;
        if (p.getId()!=actor || t<0 || t>=length || arm!=p.getMainArm() || p.isUsingItem()
                || p.isSwimming() || p.isFallFlying() || !p.isAlive()) return false;
        double x,y,z,roll;
        switch (clip) {
            case "warrior_cleave" -> {
                double draw=beat(t,0,1.4,3.6), cut=beat(t,1.4,5.6,16);
                x=.09*draw-.53*cut; y=.24*draw-.09*cut; z=-.26*cut; roll=-24*draw+69*cut;
            }
            case "warrior_war_cry" -> {
                double load=beat(t,0,5,11), salute=beat(t,5,13,33);
                x=-.28*load-.16*salute; y=-.13*load+.46*salute; z=-.11*salute; roll=39*load-13*salute;
            }
            case "warrior_ground_slam" -> {
                double lift=beat(t,0,1.6,4), slam=beat(t,1.4,5,19), bounce=beat(t,6,8,12);
                x=-.25*slam; y=.44*lift-.26*slam+.11*bounce; z=-.35*slam; roll=-18*lift+26*slam;
            }
            case "warrior_rage" -> {
                double draw=beat(t,0,11,17), tear=beat(t,12,18,30), guard=beat(t,19,27,41);
                x=-.36*draw+.19*tear; y=.19*draw-.13*tear-.09*guard; z=.13*draw-.22*guard;
                roll=48*draw-32*tear+18*guard;
            }
            case "warrior_whirlwind" -> {
                double a=t*Math.PI/5, u=ease(t/3)*ease((61-t)/9), stop=beat(t,53,61,73);
                x=u*(.32*Math.sin(a)-.19)-.45*stop; y=u*(.11+.21*Math.cos(a))-.1*stop;
                z=u*(.18*Math.sin(a)-.13); roll=u*(20-42*Math.sin(a))+56*stop;
            }
            case "warrior_earthshatter" -> {
                double stab=ease(t/3)*ease((14-t)/4), rip=beat(t,9,16,26), check=beat(t,19,28,41);
                x=-.31*stab-.12*rip-.46*check; y=-.16*stab+.46*rip+.07*check;
                z=-.41*stab+.12*rip; roll=21*stab-24*rip+57*check;
            }
            default -> { return false; }
        }
        int sign = arm==HumanoidArm.RIGHT ? 1 : -1;
        // Rotate around the equipped grip. A camera-origin roll lifts the pommel
        // off the lower edge of the screen on a crossing cut.
        double grip = sign*.59;
        pose.translate(grip+sign*x*.69,-.56+y*.49,-.75+z*.43);
        pose.mulPose(Axis.ZP.rotationDegrees((float)(sign*.74*roll)));
        pose.mulPose(Axis.XP.rotationDegrees((float)(12*z-15*y)));
        pose.translate(-grip,.56,.75);
        return false;
    }
}
