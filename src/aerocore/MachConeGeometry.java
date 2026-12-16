// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;
import java.util.*;

/** Naked-eye Mach envelope, mu=asin(1/M); separate from goggle-only shock diagnostics. */
public final class MachConeGeometry {
    private MachConeGeometry(){}
    public static Optional<ShockGeometry.Cone> from(AeroCore.Geometry g,AeroCore.Flow flow,List<WingSurface> wings){
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz()),mach=speed/Math.max(1,flow.soundSpeed());
        if(!Double.isFinite(mach)||mach<=1)return Optional.empty();
        double dx=flow.vx()/speed,dy=flow.vy()/speed,dz=flow.vz()/speed,x=0,y=0,z=0,front=-Double.MAX_VALUE,extent=Math.max(2,g.chord);
        for(int i=0;i<g.count;i++){double px=g.cx[i]+g.originX,py=g.cy[i]+g.originY,pz=g.cz[i]+g.originZ,value=px*dx+py*dy+pz*dz;if(value>front){front=value;x=px;y=py;z=pz;}}
        for(var wing:wings){extent=Math.max(extent,Math.max(wing.chord(),wing.span()));for(var edge:wing.planform().edges())for(int i=0;i<4;i+=2){
            double px=wing.x()+edge[i]*wing.forwardX()+edge[i+1]*wing.spanX(),py=wing.y()+edge[i]*wing.forwardY()+edge[i+1]*wing.spanY(),pz=wing.z()+edge[i]*wing.forwardZ()+edge[i+1]*wing.spanZ(),value=px*dx+py*dy+pz*dz;
            if(value>front){front=value;x=px;y=py;z=pz;}
        }}
        if(front==-Double.MAX_VALUE)return Optional.empty();
        double angle=Math.asin(1/mach),length=Math.min(Math.min(96,Math.max(6,extent*2)),48/Math.tan(angle));
        return Optional.of(new ShockGeometry.Cone(x,y,z,-dx,-dy,-dz,angle,length,false));
    }
    /** Keep the true Mach angle even close to M=1, shortening the visible length instead of changing mu. */
    public static Mesh mesh(ShockGeometry.Cone cone){
        var mesh=new Mesh();double dx=cone.dx(),dy=cone.dy(),dz=cone.dz(),ax=Math.abs(dy)<.8?0:1,ay=Math.abs(dy)<.8?1:0;
        double ux=-dz*ay,uy=dz*ax,uz=dx*ay-dy*ax,n=Math.sqrt(ux*ux+uy*uy+uz*uz);ux/=n;uy/=n;uz/=n;
        double vx=dy*uz-dz*uy,vy=dz*ux-dx*uz,vz=dx*uy-dy*ux;
        mesh.addVertex(cone.x(),cone.y(),cone.z());
        for(int ring=1;ring<=3;ring++){double length=cone.length()*ring/3,radius=length*Math.tan(cone.angle());for(int i=0;i<48;i++){double a=2*Math.PI*i/48,c=Math.cos(a),s=Math.sin(a);mesh.addVertex(cone.x()+length*dx+radius*(c*ux+s*vx),cone.y()+length*dy+radius*(c*uy+s*vy),cone.z()+length*dz+radius*(c*uz+s*vz));}}
        for(int ring=0;ring<2;ring++)for(int i=0;i<48;i++)mesh.addQuad(1+ring*48+i,1+ring*48+(i+1)%48,1+(ring+1)*48+(i+1)%48,1+(ring+1)*48+i);
        for(int i=0;i<48;i++)mesh.addTri(0,1+(i+1)%48,1+i);
        return mesh;
    }
}
