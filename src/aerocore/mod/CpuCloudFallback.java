// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.CloudLighting;
import aerocore.Condensation;
import aerocore.CompressionZones.Point;
import aerocore.mod.gpu.VortexTrail;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import org.joml.Vector3d;
import java.util.*;

/** Bounded position/colour geometry when the private GPU cloud pipeline is unavailable. No entities. */
final class CpuCloudFallback {
    static final int MAX_QUADS=1536,MAX_SHIPS=32;
    record Quad(Point a,Point b,Point c,Point d,int colour){}
    private final Map<UUID,VortexTrail> trails=new LinkedHashMap<>();
    private final Set<UUID> updated=new HashSet<>();
    private final List<Quad> faces=new ArrayList<>();
    private CloudLighting.Sample light;private Point sun,eye;private double time;
    void clear(){trails.clear();faces.clear();updated.clear();}
    void begin(double now,Point eye,CloudLighting.Sample light,Point sun){this.time=now;this.eye=eye;this.light=light;this.sun=sun;faces.clear();updated.clear();}
    void submit(UUID id,Condensation.Definition definition,Pose3dc pose,double fade){
        if(world(definition.origin(),pose).minus(eye).length()>188)return;
        var tips=new ArrayList<VortexTrail.Source>();int index=0;
        for(var e:definition.emitters()){
            if(e.kind()==Condensation.TIP){
                Point at=world(e.at().plus(definition.origin()),pose),side=normal(e.side(),pose);
                boolean rotor=Condensation.rotorTip(e);
                Point wake=rotor?normal(e.axis(),pose).times(e.length()/Condensation.TRAIL_LIFETIME):null;
                tips.add(new VortexTrail.Source(rotor?e.group():(e.group()<<5)|index++,e.at().plus(definition.origin()),at,side,e.radius(),e.density()*fade,e.speed(),e.circulation(),wake));
            }else volume(e,definition.origin(),pose,fade);
        }
        if(trails.containsKey(id)||trails.size()<MAX_SHIPS){var trail=trails.computeIfAbsent(id,VortexTrail::new);trail.update(time,tips);updated.add(id);}
    }
    List<Quad> finish(){
        var segments=new ArrayList<VortexTrail.Segment>();
        trails.entrySet().removeIf(e->{if(!updated.contains(e.getKey()))e.getValue().update(time,List.of());e.getValue().collect(time,eye,segments,192);return e.getValue().empty();});
        for(var s:segments){
            var axis=s.b().minus(s.a()).unit();var side=axis.cross(new Point(0,1,0));if(side.length()<.01)side=axis.cross(new Point(1,0,0));side=side.unit();var up=axis.cross(side);
            for(int j=0;j<6&&faces.size()<MAX_QUADS;j++){
                double a=j*Math.TAU/6,b=(j+1)*Math.TAU/6;var n=side.times(Math.cos(a)).plus(up.times(Math.sin(a)));var m=side.times(Math.cos(b)).plus(up.times(Math.sin(b)));
                double coverage=(s.coverageA()+s.coverageB())*.5;
                // Age erodes parcels instead of reducing the surviving droplets to grey transparent lines.
                if(.50+.34*Math.sin(s.phaseA()+j*1.7)<1-coverage)continue;
                add(s.a().plus(n.times(s.ra())),s.b().plus(n.times(s.rb())),s.b().plus(m.times(s.rb())),s.a().plus(m.times(s.ra())),n,.20,.20);
            }
        }
        return List.copyOf(faces);
    }
    private void volume(Condensation.Emitter e,Point origin,Pose3dc pose,double fade){
        if(e.density()*fade<.008)return;
        int stations=e.kind()==Condensation.BODY?8:6,sides=10;
        for(int i=0;i<stations&&faces.size()<MAX_QUADS-384;i++)for(int j=0;j<sides&&faces.size()<MAX_QUADS-384;j++){
            double a=i/(double)stations,b=(i+1)/(double)stations,u=j*Math.TAU/sides,v=(j+1)*Math.TAU/sides;
            var p=world(shape(e,a,u).plus(origin),pose);var q=world(shape(e,b,u).plus(origin),pose);var r=world(shape(e,b,v).plus(origin),pose);var s=world(shape(e,a,v).plus(origin),pose);
            var n=q.minus(p).cross(s.minus(p)).unit();if(n.length()<.01)continue;
            double strength=Math.min(1,e.density()*fade),edge=Math.sin(Math.PI*(a+b)*.5);
            double mask=.50+.25*Math.sin(j*1.43+i*.91+time*1.2+e.group());if(mask>strength+.2)continue;
            add(p,q,r,s,n,(.07+.10*edge)*Math.min(1,strength*2),.25);
        }
    }
    private static Point shape(Condensation.Emitter e,double t,double angle){
        var up=e.axis().cross(e.side());double c=Math.cos(angle),s=Math.sin(angle),width,height;
        if(e.kind()==Condensation.BODY){width=e.radius()*(.04+.96*t);height=e.radiusV()*(.04+.96*t);}
        else if(e.kind()==Condensation.POCKET){double cap=Math.sqrt(Math.max(.0001,1-Math.pow((t-.5)*2,2)));width=e.radius()*cap;height=e.radiusV()*Math.pow(cap,.6);}
        else{width=e.radius()*(.55+.64*t);height=e.radiusV()*(.61+t);}
        double x=c*width,y=s*height;
        if(e.kind()==Condensation.POCKET)y-=.5*e.circulation()*x*x;
        else if(e.kind()==Condensation.BODY)y+=e.circulation()*Math.min(1,t/.55);
        return e.at().plus(e.axis().times(e.length()*t)).plus(e.side().times(x)).plus(up.times(y));
    }
    private void add(Point a,Point b,Point c,Point d,Point normal,double alpha,double ceiling){
        Point at=a.plus(b).plus(c).plus(d).times(.25),view=at.minus(eye).unit();
        double facing=Math.clamp(.53+.35*normal.y(),0,1),transmission=.50+.50*Math.max(0,normal.dot(sun));
        var rgb=CloudLighting.radiance(light,CloudLighting.phase(view.dot(sun)),transmission,facing,ceiling,.10);
        int colour=((int)Math.clamp(alpha*255,0,255)<<24);
        for(int i=0;i<3;i++)colour|=((int)Math.clamp((1-Math.exp(-rgb[i]*1.68))*255,0,255))<<(16-8*i);
        faces.add(new Quad(a,b,c,d,colour));
    }
    private static Point world(Point p,Pose3dc pose){var v=pose.transformPosition(new Vector3d(p.x(),p.y(),p.z()));return new Point(v.x,v.y,v.z);}
    private static Point normal(Point p,Pose3dc pose){var v=pose.transformNormal(new Vector3d(p.x(),p.y(),p.z())).normalize();return new Point(v.x,v.y,v.z);}
}
