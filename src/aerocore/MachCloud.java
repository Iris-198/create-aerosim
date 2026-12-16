// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;
import java.util.*;

/** Compact visual condensation cloud, separate from shock/force calculations. */
public final class MachCloud {
    private MachCloud(){}
    /** Elliptical cone, in ship coordinates. radius is transverse U, radiusV transverse V. */
    public record Descriptor(double ax,double ay,double az,double dx,double dy,double dz,
                             double radius,double length,double radiusV){
        public Descriptor{
            for(double v:new double[]{ax,ay,az,dx,dy,dz,radius,length,radiusV})
                if(!Double.isFinite(v))throw new IllegalArgumentException("nonfinite cloud");
            if(radius<=0||radiusV<=0||length<=0||Math.abs(dx*dx+dy*dy+dz*dz-1)>1e-5)
                throw new IllegalArgumentException("invalid cloud extent or axis");
        }
    }
    public record Layer(Mesh mesh,float[] alpha){
        public Layer{if(mesh==null||alpha.length!=mesh.vCount)throw new IllegalArgumentException("invalid alpha");}
    }
    private static double[] transverse(double dx,double dy,double dz){
        double rx=0,ry=1;
        if(Math.abs(dy)>.95){rx=1;ry=0;}
        double x=-dz*ry,y=dz*rx,z=dx*ry-dy*rx,n=Math.sqrt(x*x+y*y+z*z);
        return new double[]{x/n,y/n,z/n};
    }
    private static void include(double[] range,double x,double y,double z,double[] u,double[] v,double dx,double dy,double dz){
        double[] projections={x*dx+y*dy+z*dz,x*u[0]+y*u[1]+z*u[2],x*v[0]+y*v[1]+z*v[2]};
        for(int i=0;i<3;i++){range[i*2]=Math.min(range[i*2],projections[i]);range[i*2+1]=Math.max(range[i*2+1],projections[i]);}
    }
    public static Optional<Descriptor> describe(AeroCore.Geometry g,List<WingSurface> wings,AeroCore.Flow flow){
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        if(!Double.isFinite(speed)||!Double.isFinite(flow.soundSpeed())||speed<=Math.max(1,flow.soundSpeed())
                ||(g.count==0&&wings.isEmpty()))return Optional.empty();
        // Flow stores body velocity: the nose is MINIMUM projection onto downstream.
        double dx=-flow.vx()/speed,dy=-flow.vy()/speed,dz=-flow.vz()/speed;
        double[] u=transverse(dx,dy,dz),v={dy*u[2]-dz*u[1],dz*u[0]-dx*u[2],dx*u[1]-dy*u[0]};
        double[] range={Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(int i=0;i<g.count;i++)include(range,g.cx[i]+g.originX,g.cy[i]+g.originY,g.cz[i]+g.originZ,u,v,dx,dy,dz);
        for(var w:wings)for(var e:w.planform().edges())for(int k=0;k<4;k+=2)
            include(range,w.x()+e[k]*w.forwardX()+e[k+1]*w.spanX(),w.y()+e[k]*w.forwardY()+e[k+1]*w.spanY(),w.z()+e[k]*w.forwardZ()+e[k+1]*w.spanZ(),u,v,dx,dy,dz);
        double front=range[0]-.5,cu=(range[2]+range[3])*.5,cv=(range[4]+range[5])*.5;
        // Independent dimensions keep a wide, thin plane's cloud flat rather than a giant circle.
        double ru=Math.max(.65,(range[3]-range[2])*.5+.5),rv=Math.max(.65,(range[5]-range[4])*.5+.5);
        double length=Math.max(1,range[1]-range[0]+1);
        return Optional.of(new Descriptor(front*dx+cu*u[0]+cv*v[0],front*dy+cu*u[1]+cv*v[1],front*dz+cu*u[2]+cv*v[2],dx,dy,dz,ru,length,rv));
    }
    /** Closed 360-degree cone with softly varied shells; alpha zero at tip and rim. */
    public static List<Layer> layers(Descriptor d){
        double[] u=transverse(d.dx,d.dy,d.dz),v={d.dy*u[2]-d.dz*u[1],d.dz*u[0]-d.dx*u[2],d.dx*u[1]-d.dy*u[0]};
        int rings=12,segments=40;
        var out=new ArrayList<Layer>();
        for(int layer=0;layer<3;layer++){
            Mesh mesh=new Mesh();var alpha=new ArrayList<Float>();double scale=1-layer*.065;
            for(int ring=0;ring<=rings;ring++){
                double t=ring/(double)rings;
                for(int i=0;i<segments;i++){
                    double angle=2*Math.PI*i/segments;
                    double noise=.65+.22*Math.sin(5*angle+t*17+layer)+.13*Math.cos(9*angle-t*23);
                    double radius=t*scale*(1+.015*Math.sin(7*angle+t*8+layer));
                    double a=d.radius*radius*Math.cos(angle),b=d.radiusV*radius*Math.sin(angle),along=d.length*t;
                    mesh.addVertex(d.ax+along*d.dx+a*u[0]+b*v[0],d.ay+along*d.dy+a*u[1]+b*v[1],d.az+along*d.dz+a*u[2]+b*v[2]);
                    double fade=Math.pow(Math.sin(Math.PI*t),1.4);
                    alpha.add((float)((.23-layer*.045)*fade*noise));
                }
            }
            for(int ring=0;ring<rings;ring++)for(int i=0;i<segments;i++){
                int j=(i+1)%segments;
                mesh.addQuad(ring*segments+i,ring*segments+j,(ring+1)*segments+j,(ring+1)*segments+i);
            }
            int center=mesh.vCount;mesh.addVertex(d.ax+d.length*d.dx,d.ay+d.length*d.dy,d.az+d.length*d.dz);alpha.add(0f);
            for(int i=0;i<segments;i++)mesh.addQuad(center,rings*segments+i,rings*segments+(i+1)%segments,center);
            float[] a=new float[alpha.size()];for(int i=0;i<a.length;i++)a[i]=alpha.get(i);
            out.add(new Layer(mesh,a));
        }
        return List.copyOf(out);
    }
}
