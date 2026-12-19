package com.dominiontrademarketing.kingdomcore.anim;

import java.util.ArrayDeque;
import org.joml.Vector3f;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** A short history per cast. Measure the rendered blade once per model and perspective. */
final class WarriorBlade {
    record Edge(Vec3 grip, Vec3 tip, double time) {}
    final ArrayDeque<Edge> history = new ArrayDeque<>();
    final long start;
    final String clip;
    private BakedModel model;
    private ItemDisplayContext context;
    private Vector3f point;
    private boolean mirrored;

    WarriorBlade(long start, String clip) {
        this.start = start;
        this.clip = clip;
    }

    private static Vector3f measure(BakedModel base, ItemDisplayContext view, boolean left) {
        var transform = new PoseStack();
        var held = base.applyTransform(view,transform,left);
        var matrix = transform.last().pose();
        Vector3f far = new Vector3f(), v = new Vector3f();
        // The long axis of a sword runs from the grip to the farthest end of the blade.
        // Average the end cap to avoid following a single corner on broad models.
        var faces = held.getQuads(null,null,RandomSource.create(42));
        float max = 0;
        for (int pass=0;pass<2;pass++) {
            for (var face : faces) {
                int[] data = face.getVertices();
                for (int i=0;i<data.length;i+=data.length/4) {
                    v.set(Float.intBitsToFloat(data[i])-.5f,Float.intBitsToFloat(data[i+1])-.5f,
                            Float.intBitsToFloat(data[i+2])-.5f);
                    matrix.transformPosition(v);
                    if (pass==0) max = Math.max(max,v.lengthSquared());
                    else if (v.lengthSquared()>=max*.96f) far.add(v);
                }
            }
        }
        if (far.lengthSquared()<.001 || max>9) return null;
        return far.normalize((float)Math.sqrt(max));
    }

    boolean firstPerson() { return context!=null && context.firstPerson(); }

    void capture(LivingEntity actor, ItemStack stack, ItemDisplayContext view, boolean left, PoseStack poses,
                 Vec3 origin, double t) {
        var base = Minecraft.getInstance().getItemRenderer().getModel(stack,actor.level(),actor,actor.getId());
        if (context!=view || base!=model || left!=mirrored) {
            history.clear();
            model=base;
            context=view;
            mirrored=left;
            point=measure(base,view,left);
        }
        if (point==null) return;
        var mat=poses.last().pose();
        var tip=mat.transformPosition(new Vector3f(point));
        var a=origin.add(mat.m30(),mat.m31(),mat.m32());
        var b=origin.add(tip.x,tip.y,tip.z);
        if (!view.firstPerson() && a.distanceToSqr(actor.position())>16) return;
        var last=history.peekLast();
        if (last!=null && (t-last.time>1.9 || a.distanceToSqr(last.grip)>9 || t<last.time)) history.clear();
        else if (last!=null && t-last.time<.105) return;
        while (!history.isEmpty() && (history.size()>=31 || t-history.getFirst().time>3.5)) history.removeFirst();
        history.addLast(new Edge(a,b,t));
    }
}
