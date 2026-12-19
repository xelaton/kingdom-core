package com.dominiontrademarketing.kingdomcore.anim;

import static java.lang.Math.*;

import org.joml.Matrix4f;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;

/** The atlas has two rows of four masks. Color, taper and lifetime are per stroke. */
final class WarriorHeat {
    private static final int RED=0xf41638, HOT=0xff5722, SUN=0xffb527, WHITE=0xfff1c9,
            BLOOD=0x8f0321, SMOKE=0x563735;
    private static final Vec3 UP=new Vec3(0,1,0);
    private final VertexConsumer out;
    private final Matrix4f matrix;
    private final Vec3 eye;
    private final double intensity, flash;
    private final int limit;
    private int budget, q;

    WarriorHeat(VertexConsumer out,Matrix4f matrix,Vec3 eye,int limit,double intensity,boolean reduce,int budget) {
        this.out=out;
        this.matrix=matrix;
        this.eye=eye;
        this.limit=limit;
        this.intensity=intensity;
        this.flash=reduce ? .24 : 1;
        this.budget=budget;
    }

    boolean full() { return budget<=0; }

    private void detail(Vec3 p) {
        double d=p.distanceToSqr(eye);
        q=d>24*24 ? 0 : d>14*14 ? min(1,limit) : limit;
    }

    private void point(Vec3 p,int color,float u,float v) {
        out.addVertex(matrix,(float)(p.x-eye.x),(float)(p.y-eye.y),(float)(p.z-eye.z)).setColor(color)
                .setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }

    private void quad(int tile,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color,double alpha) {
        if (full() || alpha<.01) return;
        int tint=color|((int)(255*min(1,alpha*intensity))<<24);
        float u=(tile%4+.006f)/4,v=(tile/4+.006f)/2;
        point(a,tint,u,v); point(b,tint,u+.247f,v);
        point(c,tint,u+.247f,v+.494f); point(d,tint,u,v+.494f);
        budget--;
    }

    private static double ease(double u) {
        u=clamp(u,0,1);
        return u*u*(3-2*u);
    }

    private static Vec3 dir(double angle) { return new Vec3(cos(angle),0,sin(angle)); }

    private void stroke(Vec3 a,Vec3 b,double w,int color,double alpha) {
        if (full() || alpha<.01 || w<=.0001) return;
        Vec3 side=b.subtract(a).cross(eye.subtract(a)).normalize().scale(w);
        quad(0,a.add(side),b.add(side),b.subtract(side),a.subtract(side),color,alpha);
    }

    private void stamp(int tile,Vec3 p,double w,double h,double tilt,int tint,double alpha) {
        if (full() || alpha<.01) return;
        Vec3 right=eye.subtract(p).cross(UP).normalize();
        Vec3 x=right.scale(w*cos(tilt)).add(0,w*sin(tilt),0);
        Vec3 y=right.scale(-h*sin(tilt)).add(0,h*cos(tilt),0);
        quad(tile,p.add(y).subtract(x),p.add(y).add(x),p.subtract(y).add(x),p.subtract(y).subtract(x),tint,alpha);
    }

    private void spark(Vec3 p,double r,double power) {
        stamp(2,p,r,r,0,HOT,power*.85*flash);
        stamp(3,p,r*1.26,r*.87,.35,WHITE,power*flash);
    }

    // Short chord subdivision normalizes the angular interpolation, keeping the
    // tip on an arc through fast swings even when render samples are sparse.
    void ribbon(WarriorBlade blade,double time,boolean first) {
        if (blade.history.size()<2) return;
        detail(blade.history.getLast().grip());
        double life=(first ? 1.45 : 2.05)+q*.37;
        double strength=switch (blade.clip) {
            case "warrior_cleave" -> 1.16*ease((12-time)/4);
            case "warrior_whirlwind" -> ease((68-time)/9);
            case "warrior_ground_slam" -> ease((13-time)/6);
            case "warrior_earthshatter" -> time<21 ? 1.1 : .67*ease((36-time)/7);
            case "warrior_rage" -> .78*ease((34-time)/9);
            default -> .54*ease((32-time)/9);
        };
        if (strength<=0) return;
        var it=blade.history.descendingIterator();
        var b=it.next();
        int ghost=-1;
        while (it.hasNext() && time-b.time()<life && !full()) {
            var a=it.next();
            Vec3 axis=b.tip().subtract(b.grip()), end=a.tip().subtract(a.grip());
            double dist=b.tip().distanceTo(a.tip());
            double speed=dist/max(.08,b.time()-a.time());
            double force=strength*ease(speed*(first ? 5 : 2.6));
            if (force>.025) {
                int steps=min(q+2,1+(int)(dist*3));
                Vec3 outer=b.tip(), hand=b.grip();
                double f=ease(1-(time-b.time())/life);
                for (int i=1;i<=steps;i++) {
                    double u=(double)i/steps;
                    Vec3 grip=b.grip().lerp(a.grip(),u);
                    Vec3 tip=grip.add(axis.lerp(end,u).normalize().scale(axis.length()));
                    double g=ease(1-(time-b.time()+(b.time()-a.time())*u)/life);
                    double width=(.33+.44*min(1,force))*(first ? .66 : 1);
                    Vec3 inner=outer.lerp(hand,width*f);
                    Vec3 next=tip.lerp(grip,width*g);
                    if (q>0) quad(0,outer.lerp(hand,-.08*f),tip.lerp(grip,-.08*g),
                            tip.lerp(grip,(width+.13)*g),outer.lerp(hand,(width+.13)*f),BLOOD,force*f*.94);
                    quad(1,outer,tip,next,inner,RED,force*f);
                    quad(0,outer,tip,tip.lerp(next,.46),outer.lerp(inner,.46),HOT,force*f);
                    double radius=(first ? .027 : .064)*f;
                    stroke(outer,tip,radius,WHITE,force*sqrt(f));
                    if (q>0) stroke(outer.lerp(hand,.21),tip.lerp(grip,.21),radius*.54,SUN,force*f);
                    if (q>1) stroke(inner,next,radius*.32,RED,force*f);
                    outer=tip;
                    hand=grip;
                    f=g;
                }
                int mark=(int)((time-a.time())/.76);
                if (!first && q>1 && mark>0 && mark!=ghost) {
                    ghost=mark;
                    stroke(a.grip(),a.tip(),.058,WHITE,.48*f*force);
                    var chip=a.tip().add(0,.13*sin(a.time()*13),0);
                    stroke(chip,chip.add(0,.15,.06),.035,SUN,.88*force*f);
                }
            }
            b=a;
        }
    }

    void draw(WarriorEffect cue,Vec3 p,double t,boolean local) {
        if (t<0 || t>=cue.kind().ticks) return;
        detail(p);
        Vec3 forward=cue.direction();
        double angle=atan2(forward.z,forward.x);
        switch (cue.kind()) {
            case CUT -> {
                double u=ease(t/10);
                arc(p.add(0,1.34-.7*u,0),angle-1.45+2.9*u,2.14+u,2.12,.12,RED,1-u,.48);
                if (q>0) arc(p.add(0,1.51-.7*u,0),angle-1.25+2.9*u,2.34+u,1.53,.046,SUN,1-u,.51);
                contacts(cue,t);
            }
            case CONTACT -> contacts(cue,t);
            case CRY -> {
                roar(p,t,local);
                for (Vec3 ally:cue.points()) {
                    double u=ease(t/23);
                    stamp(7,ally.add(0,1.5+u,0),.43,.56,0,SUN,sin(PI*u));
                }
            }
            case SLAM -> {
                quake(p,t);
                contacts(cue,t);
            }
            case RAGE -> rage(p,t,local);
            case SPIN -> vortex(p,t);
            case FRACTURE -> rupture(cue,t);
        }
    }

    private void arc(Vec3 p,double head,double r,double length,double width,int color,double alpha,double slope) {
        int n=10+q*4;
        Vec3 a=p.add(dir(head).scale(r));
        for (int i=1;i<=n;i++) {
            double u=(double)i/n;
            Vec3 b=p.add(dir(head-u*length).scale(r*(1-.12*u))).add(0,u*slope,0);
            stroke(a,b,width*2.4*(1-u),color,alpha*.72);
            stroke(a,b,width*(1-u),color==RED ? HOT : WHITE,alpha);
            a=b;
        }
    }

    private void contacts(WarriorEffect cue,double t) {
        if (t>=8) return;
        double u=1-pow(1-t/8,2);
        Vec3 side=cue.direction().cross(UP);
        for (var point:cue.points()) {
            spark(point,1.07,1-u);
            for (int i=0;i<4+q*3;i++) {
                double a=i*2.4;
                Vec3 delta=side.scale(cos(a)).add(0,sin(a),0).add(cue.direction().scale(.52+.31*cos(13*a)));
                Vec3 tip=point.add(delta.scale(u*(.69+.28*sin(3*a)))).add(0,-.004*t*t,0);
                stroke(tip,tip.subtract(delta.scale(.32*(1-u)+.11)),.042,i%2==0 ? SUN : WHITE,1-u*u);
            }
        }
    }

    private void roar(Vec3 p,double t,boolean local) {
        double load=ease(t/9),release=ease((t-6)/21);
        for (int i=0;i<8;i++) {
            double a=i*TAU/8;
            Vec3 axis=dir(a);
            Vec3 at=p.add(axis.scale(1.95-1.39*load+release*6.4)).add(0,.45+.84*load+.55*release,0);
            double crest=sin(PI*load*.5)*(1-release);
            double scale=i%2==0 ? .86 : .48;
            stamp(7,at,.36*scale,scale*.78,.3*cos(a),HOT,crest*(local ? .24 : .76));
            stamp(2,at,.64,.88,0,RED,crest*.39);
            if (q>0 && !local && i%2==0) {
                Vec3 apex=at.add(0,.89*scale,0);
                stroke(at.subtract(axis.scale(.54)),apex,.07,SUN,crest);
                spark(apex,.29,crest);
            }
            if (q>0) stroke(at,at.subtract(axis.scale(.8)),.096,SUN,load*(1-release));
        }
        if (t<7) return;
        for (int i=0;i<=min(2,q);i++) {
            double u=ease((t-7-3*i)/18);
            if (u<=0 || u>=1) continue;
            double radius=.7+u*(9.3-i);
            double amp=(1-u)*(.25+.12*i);
            Vec3 prev=null;
            for (int j=0;j<=32;j++) {
                double a=j*TAU/32;
                double wave=amp*(.6+.4*cos(5*a+i*1.6+t*.42));
                Vec3 at=p.add(dir(a).scale(radius)).add(0,.18+.25*i+wave,0);
                if (prev!=null) {
                    stroke(prev,at,.13-.025*i,i==1 ? RED : SUN,1-u);
                    if (q>1) stroke(prev,at,.38,RED,(1-u)*.4);
                }
                prev=at;
            }
        }
    }

    private void rage(Vec3 p,double t,boolean local) {
        double surge=ease((t-10)/7)*ease((32-t)/10), fade=ease((160-t)/12);
        for (int i=0;i<5+q*3;i++) {
            double u=(i*.618+t*.065)%1, angle=i*2.4+t*.083;
            double r=.56+.16*cos(5*angle)+surge*.6;
            Vec3 at=p.add(dir(angle).scale(r)).add(0,.16+u*(1.36+surge),0);
            double alpha=sin(PI*u)*fade*(local ? .36 : .85);
            if (q>0) stamp(2,at,.31+.28*surge,.57+.26*surge,0,RED,alpha*.51);
            stamp(4,at,.115+surge*.17,.28+surge*.39,.35*sin(angle),i%3==0 ? HOT : RED,alpha);
            if (q>0) stroke(at,at.add(.06,.14+surge*.34,.03),.027,SUN,alpha);
        }
        if (t<24) for (int i=0;i<3;i++)
            arc(p.add(0,.17,0),t*.12+TAU*i/3,.82+surge*1.8,1.8,.11,RED,ease((24-t)/6),.7);
    }

    private void vortex(Vec3 p,double t) {
        double beat=(t%10)/10, fade=ease((60-t)/7);
        double angle=-t*TAU/10;
        double lift=sin(PI*beat);
        for (int i=0;i<2+q;i++) {
            double offset=i*TAU/(2+q);
            double r=1.42+.37*i+.46*sin(beat*PI);
            double h=.21+i*.28+.19*sin(angle+offset)+.17*lift;
            arc(p.add(0,h,0),angle+offset,r,-2.74,.114,i%2==0 ? RED : HOT,fade,.72*sin(offset+angle*.5));
            if (q>0) stamp(6,p.add(dir(angle+offset).scale(r)).add(0,.19,0),.71,.35,angle,SMOKE,.84*fade);
            if (q>1) {
                Vec3 tail=p.add(dir(angle+offset).scale(r)).add(0,h,0);
                Vec3 crest=p.add(dir(angle+offset+.73).scale(r-.32)).add(0,h+.36,0);
                stroke(tail,crest,.042,SUN,.65*fade);
                stamp(3,tail,.44,.17,.38,SUN,lift*fade*flash);
            }
        }
        if (q>0) for (int j=0;j<10;j++) {
            double a=j*TAU/10;
            Vec3 tip=p.add(dir(a).scale(2.1+beat*1.4)).add(0,.18+.6*beat,0);
            stroke(tip,tip.add(dir(a+.86).scale(.38)),.055,SUN,(1-beat)*fade);
        }
    }

    private void quake(Vec3 p,double t) {
        double u=ease((t-2)/13),fade=ease((24-t)/12);
        Vec3 center=p.add(0,.095,0);
        spark(center,1.92,ease((10-t)/6));
        for (int i=0;i<12;i++) {
            double a=TAU*i/12+.07*sin(i*4.7);
            Vec3 out=dir(a);
            Vec3 knee=center.add(dir(a-.16).scale(1.24+.41*sin(i*8.41)));
            Vec3 bend=center.add(dir(a+.13).scale(2.27+.35*cos(i*4.2)));
            Vec3 end=center.add(out.scale(3.4+.7*sin(i*7)));
            double glow=fade*ease(t/4);
            if (q>0) {
                stroke(center,knee,.36,BLOOD,glow);
                stroke(knee,bend,.24,BLOOD,glow);
                stroke(bend,end,.18,BLOOD,glow);
                Vec3 fault=knee.lerp(bend,.63).add(dir(a-.59).scale(1.18));
                stroke(knee.lerp(bend,.63),fault,.092,HOT,glow*.82);
                stamp(2,bend,.58,.38,0,HOT,glow*.53);
            }
            stroke(center,knee,.14,HOT,glow);
            stroke(knee,bend,.084,SUN,glow);
            stroke(bend,end,.064,RED,glow);
            Vec3 at=center.add(out.scale(.51+4.49*u));
            stroke(at,center.add(dir(TAU*(i+1)/12+.07*sin(((i+1)%12)*4.7)).scale(.51+4.49*u)),.17,HOT,fade);
            if (q>0) stamp(6,at,.95,.61+.52*u,a,0xb08462,.97*fade);
            if (q>1) {
                double rise=sin(PI*ease((t-3-i%3)/16));
                Vec3 shard=at.add(0,rise*(.76+.77*abs(cos(7*i))),0);
                stamp(5,shard,.23*rise,.33*rise,a+t*.19,SMOKE,fade);
                stroke(shard,shard.add(0,-.55*rise,0),.038,SUN,.89*rise);
            }
        }
    }

    private void rupture(WarriorEffect cue,double t) {
        Vec3 side=cue.direction().cross(UP);
        Vec3 last=cue.origin().add(0,.12,0);
        int count=cue.points().size();
        for (int i=0;i<count;i++) {
            double age=t-i-1;
            if (age<0) break;
            Vec3 p=cue.points().get(i).add(0,.12,0);
            boolean finalStep=i==count-1;
            double fade=ease((21-age)/10), bloom=ease(age/3)*ease((16-age)/9);
            Vec3 seam=p.add(side.scale(.28*sin(14*i)));
            stroke(last,seam,.56,BLOOD,fade);
            stroke(last,seam,.23,HOT,fade);
            stroke(last,seam,.085,WHITE,fade);
            last=seam;
            if (age>=20) continue;
            double h=(finalStep ? 3.85 : 1.27+.9*abs(sin(i*5)))*bloom;
            if (finalStep) {
                Vec3 top=p.add(0,h*1.2,0);
                stroke(p,top,.53,HOT,bloom);
                stroke(p,top,.14,WHITE,bloom);
                spark(top,.91,bloom);
                if (q>1) for (int n=0;n<9;n++) {
                    double f=(n-4)/4.0;
                    Vec3 ray=p.add(side.scale(f*2.6*bloom)).add(0,h*(.86-f*f*.61),0);
                    stroke(p,ray,.074,SUN,bloom*.62);
                    stamp(3,ray,.28,.38,.24,WHITE,bloom*flash);
                }
            }
            if (i%3==2 || finalStep) spark(p.add(0,.36,0),finalStep ? 2.14 : 1.11,ease((9-age)/8));
            for (int sign=-1;sign<=1;sign+=2) {
                Vec3 foot=p.add(side.scale(sign*(.36+.23*sin(i))));
                Vec3 tip=foot.add(side.scale(sign*h*.39)).add(0,h,0).add(cue.direction().scale((finalStep ? -.12 : .21)*h));
                Vec3 root=foot.add(side.scale(sign*.46));
                Vec3 back=root.subtract(cue.direction().scale(.62));
                Vec3 ridge=tip.lerp(foot,.34).subtract(cue.direction().scale(.24));
                quad(5,tip,ridge,foot,root,0x692833,fade);
                quad(5,tip,back,root,ridge,0xa03324,fade);
                stroke(back,tip,.086,HOT,bloom);
                stroke(foot,tip,.23,RED,fade);
                stroke(foot,tip,.071,SUN,fade);
                if (q>0) {
                    stamp(4,tip.lerp(foot,.46),.38,.52*h,sign*.25,HOT,bloom*.86);
                    stamp(6,root.add(side.scale(sign*age*.07)),.8,.68,.3*age,0x987966,fade*.81);
                }
                if (q>1) {
                    Vec3 fragment=tip.add(side.scale(sign*.61*bloom)).add(0,bloom*.39,0);
                    stamp(5,fragment,.18*bloom,.27*bloom,age*.18,SMOKE,bloom);
                    stroke(fragment,fragment.add(0,-.64*bloom,0),.047,HOT,bloom);
                }
                if (q==3) for (int j=1;j<=3;j++) {
                    Vec3 fleck=tip.lerp(root,j*.24).add(side.scale(sign*.23*j)).add(0,bloom*j*.52,0);
                    stroke(fleck,fleck.add(0,-.32,.08),.042,WHITE,bloom);
                }
            }
        }
    }
}
