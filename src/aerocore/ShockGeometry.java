// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;
import java.util.*;

/** Diagnostic shock envelopes, not extra force surfaces. Flow direction is always physical velocity, never the nose setting. */
public final class ShockGeometry {
    private ShockGeometry(){}
    public record Cone(double x,double y,double z,double dx,double dy,double dz,double angle,double length,boolean detached){
        public Cone{
            for(double v:new double[]{x,y,z,dx,dy,dz,angle,length})if(!Double.isFinite(v))throw new IllegalArgumentException("invalid shock geometry");
            if(Math.abs(dx*dx+dy*dy+dz*dz-1)>1e-5||angle<=0||angle>Math.PI/2||length<=0||length>256)throw new IllegalArgumentException("invalid shock envelope");
        }
        public Mesh mesh(){
            var mesh=new Mesh();double ax=Math.abs(dy)<.8?0:1,ay=Math.abs(dy)<.8?1:0;
            double ux=-dz*ay,uy=dz*ax,uz=dx*ay-dy*ax,len=Math.sqrt(ux*ux+uy*uy+uz*uz);ux/=len;uy/=len;uz/=len;
            double vx=dy*uz-dz*uy,vy=dz*ux-dx*uz,vz=dx*uy-dy*ux;
            double radius=Math.min(length*2,length*Math.tan(Math.min(Math.toRadians(70),angle)));
            for(int ring=0;ring<4;ring++){
                double t=ring/3.,r=detached?radius*Math.sqrt(t):radius*t,along=length*t;
                for(int i=0;i<32;i++){double a=2*Math.PI*i/32,c=Math.cos(a),s=Math.sin(a);mesh.addVertex(x+along*dx+r*(c*ux+s*vx),y+along*dy+r*(c*uy+s*vy),z+along*dz+r*(c*uz+s*vz));}
            }
            for(int ring=1;ring<3;ring++)for(int i=0;i<32;i++){int next=(i+1)%32;mesh.addQuad(ring*32+i,ring*32+next,(ring+1)*32+next,(ring+1)*32+i);}
            for(int i=0;i<32;i++)mesh.addTri(0,32+(i+1)%32,32+i);
            return mesh;
        }
    }
    public static List<Cone> from(FlightSnapshot snapshot){
        if(snapshot==null)return List.of();var flow=snapshot.flow();var result=new ArrayList<Cone>();
        addBody(result,snapshot.geometry(),flow);
        for(var body:snapshot.bodies())if(result.size()<33)addBody(result,body.geometry(),new AeroCore.Flow(flow.vx()+body.vx(),flow.vy()+body.vy(),flow.vz()+body.vz(),flow.density(),flow.soundSpeed()));
        for(var w:snapshot.wings()){
            if(result.size()>=33)break;
            double vx=flow.vx()+w.vx(),vy=flow.vy()+w.vy(),vz=flow.vz()+w.vz(),speed=Math.sqrt(vx*vx+vy*vy+vz*vz),mach=speed/Math.max(1,flow.soundSpeed());if(mach<=1.001)continue;
            double ux=vx/speed,uy=vy/speed,uz=vz/speed;var s=w.surface();var f=s.aerodynamicFrame();double along=vx*f[0][0]+vy*f[0][1]+vz*f[0][2],normal=vx*f[2][0]+vy*f[2][1]+vz*f[2][2];
            double thickness=0;for(var part:w.domain().elements())thickness=Math.max(thickness,part.parameters().profile(s).thickness);
            double incidence=Math.abs(Math.atan2(normal,Math.max(1e-9,Math.abs(along))))+Math.atan(thickness),beta=Shock.beta(mach,incidence);boolean detached=Double.isNaN(beta);
            double c=along>=0?s.planform().bounds()[2]:s.planform().bounds()[0];
            result.add(new Cone(s.x()+c*s.forwardX(),s.y()+c*s.forwardY(),s.z()+c*s.forwardZ(),-ux,-uy,-uz,detached?Math.PI/2:Math.max(Shock.machAngle(mach),beta),Math.max(2,Math.min(64,s.chord()*3)),detached));
        }return List.copyOf(result);
    }
    private static void addBody(List<Cone> result,AeroCore.Geometry g,AeroCore.Flow flow){
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz()),mach=speed/Math.max(1,flow.soundSpeed());if(g.count==0||mach<=1.001)return;
        double ux=flow.vx()/speed,uy=flow.vy()/speed,uz=flow.vz()/speed,front=-Double.MAX_VALUE;int index=0;
        for(int i=0;i<g.count;i++){double projection=g.cx[i]*ux+g.cy[i]*uy+g.cz[i]*uz;if(projection>front){front=projection;index=i;}}
        double incidence=Math.asin(Math.max(0,Math.min(1,g.nx[index]*ux+g.ny[index]*uy+g.nz[index]*uz))),beta=Shock.beta(mach,incidence);boolean detached=Double.isNaN(beta);
        double offset=detached?Math.max(.1,Math.min(2,g.chord*.1)):0;
        result.add(new Cone(g.cx[index]+g.originX+ux*offset,g.cy[index]+g.originY+uy*offset,g.cz[index]+g.originZ+uz*offset,-ux,-uy,-uz,detached?Math.PI/2:Math.max(Shock.machAngle(mach),beta),Math.max(2,Math.min(96,g.chord*2)),detached));
    }
}
