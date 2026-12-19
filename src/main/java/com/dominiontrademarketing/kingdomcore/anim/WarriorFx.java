package com.dominiontrademarketing.kingdomcore.anim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;

import com.dominiontrademarketing.kingdomcore.KingdomCore;
import com.dominiontrademarketing.kingdomcore.anim.WarriorEffect.Kind;
import com.dominiontrademarketing.kingdomcore.gear.Gear;
import com.dominiontrademarketing.kingdomcore.gear.GearDefinition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;

public final class WarriorFx {
    private static final ResourceLocation HEAT = ResourceLocation.fromNamespaceAndPath(
            KingdomCore.MODID,"textures/fx/warrior_heat.png");
    private static final Map<Integer,WarriorBlade> blades = new HashMap<>();
    private static final List<Cast> casts = new ArrayList<>();
    private static ClientLevel level;
    private static long kick = -100;
    private static int chips;
    private enum Quality { LOW, MEDIUM, HIGH, ULTRA }
    private static ModConfigSpec.EnumValue<Quality> quality;
    private static ModConfigSpec.BooleanValue reduce, shake;
    private static ModConfigSpec.DoubleValue intensity;
    private record Cast(WarriorEffect cue, long start, AABB bounds) {}

    private WarriorFx() {}

    public static void configure(ModContainer container) {
        var config = new ModConfigSpec.Builder();
        quality=config.defineEnum("quality",Quality.HIGH);
        reduce=config.define("reducedFlash",false);
        shake=config.define("cameraShake",false);
        intensity=config.defineInRange("intensity",1.0,0,1.4);
        container.registerConfig(ModConfig.Type.CLIENT,config.build(),"kingdom-core-warrior.toml");
        NeoForge.EVENT_BUS.addListener(WarriorFx::tick);
        NeoForge.EVENT_BUS.addListener(WarriorFx::render);
        NeoForge.EVENT_BUS.addListener(WarriorFx::camera);
    }

    private static int detail() {
        var particles=Minecraft.getInstance().options.particles().get();
        return Math.min(quality.get().ordinal(),particles==ParticleStatus.MINIMAL ? 0 :
                particles==ParticleStatus.DECREASED ? 1 : 3);
    }

    private static void sync() {
        if (level!=Minecraft.getInstance().level) {
            casts.clear();
            blades.clear();
            level=Minecraft.getInstance().level;
            kick=-100;
        }
    }

    static void replace(LivingEntity actor,String clip) {
        sync();
        blades.remove(actor.getId());
        if (level!=null && WarriorHand.supported(clip) && intensity.get()>0 && blades.size()<48)
            blades.put(actor.getId(),new WarriorBlade(level.getGameTime(),clip));
    }

    static void receive(WarriorEffect cue) {
        sync();
        if (level==null || intensity.get()==0) return;
        var kind=cue.kind();
        if (kind==Kind.RAGE || kind==Kind.SPIN)
            casts.removeIf(c -> c.cue.kind()==kind && c.cue.actor()==cue.actor());
        if (casts.size()>=80) casts.removeFirst();
        var bounds=new AABB(cue.origin(),cue.origin());
        for (var point:cue.points()) bounds=bounds.minmax(new AABB(point,point));
        long now=level.getGameTime();
        casts.add(new Cast(cue,now,bounds.inflate(kind==Kind.CRY ? 11 : 6)));
        if (level.getEntity(cue.actor())==Minecraft.getInstance().player) {
            if (kind==Kind.SLAM) kick=now+4;
            if (kind==Kind.FRACTURE) kick=now+12;
        }
    }

    private static void camera(ViewportEvent.ComputeCameraAngles e) {
        if (level==null || !shake.get()) return;
        double t=level.getGameTime()-kick+e.getPartialTick();
        if (t>=0 && t<5) e.setRoll(e.getRoll()+(float)(.36*Math.sin(2.1*t)*(1-t/5)));
    }

    private static void debris(Vec3 at,int count) {
        var p=Minecraft.getInstance().player;
        if (chips<=0 || p==null || p.distanceToSqr(at)>24*24) return;
        var pos=BlockPos.containing(at.add(0,-.08,0));
        if (!level.hasChunkAt(pos)) return;
        var state=level.getBlockState(pos);
        if (state.isAir() || state.getCollisionShape(level,pos).isEmpty()) return;
        var chip=new BlockParticleOption(ParticleTypes.BLOCK,state);
        for (int i=0;i<count && chips>0;i++,chips--) {
            double f=i*2.4+at.x;
            level.addParticle(chip,at.x,at.y+.08,at.z,Math.cos(f)*.18,.12+.045*(i%4),Math.sin(f)*.18);
        }
    }

    private static void tick(ClientTickEvent.Post e) {
        sync();
        if (level==null || casts.isEmpty() && blades.isEmpty()) return;
        long now=level.getGameTime();
        blades.entrySet().removeIf(b -> now-b.getValue().start>=WarriorHand.duration(b.getValue().clip)
                || !(level.getEntity(b.getKey()) instanceof LivingEntity actor) || !actor.isAlive());
        int q=detail();
        chips=q*8;
        for (int i=casts.size()-1;i>=0;i--) {
            Cast cast=casts.get(i);
            var cue=cast.cue;
            var actor=level.getEntity(cue.actor());
            int t=(int)(now-cast.start);
            if (t<0 || t>=cue.kind().ticks || moving(cue.kind()) && (actor==null || !actor.isAlive())) {
                casts.remove(i);
                continue;
            }
            if (cue.kind()==Kind.FRACTURE && t>=1 && t<=cue.points().size()) debris(cue.points().get(t-1),q+1);
            if (cue.kind()==Kind.SLAM && t==4)
                for (int n=0;n<8;n++) debris(cue.origin().add(1.6*Math.cos(n*.785),0,1.6*Math.sin(n*.785)),q);
        }
    }

    private static boolean moving(Kind k) { return k==Kind.SPIN || k==Kind.RAGE; }

    /** Camera-space trails use the same projection and buffer as the first-person item. */
    public static void sample(LivingEntity actor,ItemStack stack,ItemDisplayContext view,boolean left,
                              PoseStack poses,MultiBufferSource source) {
        if (blades.isEmpty() || actor.level()!=level || actor.isInvisible() || !ItemStack.isSameItemSameComponents(actor.getMainHandItem(),stack)) return;
        WarriorBlade blade=blades.get(actor.getId());
        if (blade==null || actor.isUsingItem()) return;
        var mc=Minecraft.getInstance();
        boolean first=view.firstPerson();
        if (!first && view!=ItemDisplayContext.THIRD_PERSON_LEFT_HAND && view!=ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) return;
        var origin=first ? Vec3.ZERO : mc.gameRenderer.getMainCamera().getPosition();
        if (!first && origin.distanceToSqr(actor.position())>40*40) return;
        if (!(stack.getItem() instanceof SwordItem)) {
            var w=Gear.weapon(stack);
            if (w==null || w.type()!=GearDefinition.WeaponType.LONGSWORD) return;
        }
        double t=level.getGameTime()-blade.start+mc.getTimer().getGameTimeDeltaPartialTick(false);
        blade.capture(actor,stack,view,left,poses,origin,t);
        if (first && blade.history.size()>1) {
            var out=source.getBuffer(RenderType.entityTranslucentEmissive(HEAT,false));
            new WarriorHeat(out,new Matrix4f(),Vec3.ZERO,detail(),intensity.get()*.54,reduce.get(),180)
                    .ribbon(blade,t,true);
        }
    }

    private static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || level==null
                || level!=Minecraft.getInstance().level || casts.isEmpty() && blades.isEmpty()) return;
        var camera=event.getCamera();
        Vec3 eye=camera.getPosition();
        int q=detail(),range=30+12*q;
        float dt=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var source=Minecraft.getInstance().renderBuffers().bufferSource();
        var type=RenderType.entityTranslucentEmissive(HEAT,false);
        var heat=new WarriorHeat(source.getBuffer(type),event.getPoseStack().last().pose(),eye,q,
                intensity.get(),reduce.get(),750+750*q);
        long now=level.getGameTime();
        for (var entry:blades.entrySet()) {
            var actor=level.getEntity(entry.getKey());
            if (actor==null || actor.isInvisible() || actor==camera.getEntity() && !camera.isDetached()
                    || actor.distanceToSqr(eye)>range*range || !event.getFrustum().isVisible(actor.getBoundingBox().inflate(3))) continue;
            var blade=entry.getValue();
            if (!blade.firstPerson()) heat.ribbon(blade,now-blade.start+dt,false);
            if (heat.full()) break;
        }
        for (int i=casts.size()-1;i>=0 && !heat.full();i--) {
            var cast=casts.get(i);
            var cue=cast.cue;
            var actor=level.getEntity(cue.actor());
            boolean follow=moving(cue.kind());
            if (follow && (actor==null || actor.isInvisible())) continue;
            Vec3 p=follow ? actor.getPosition(dt) : cue.origin();
            if (p.distanceToSqr(eye)>range*range || !event.getFrustum().isVisible(
                    follow ? actor.getBoundingBox().inflate(4) : cast.bounds)) continue;
            heat.draw(cue,p,now-cast.start+dt,actor==camera.getEntity() && !camera.isDetached());
        }
        source.endBatch(type);
    }
}
