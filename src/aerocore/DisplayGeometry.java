// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;

/** Solid arrow triangles, built in the same double-precision plot frame as CG/CP. */
public final class DisplayGeometry {
    private DisplayGeometry(){}
    public static Mesh arrow(double x,double y,double z,double dx,double dy,double dz,double length,double radius) {
        Mesh mesh=new Mesh();double n=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(!Double.isFinite(n)||n<1e-9||!Double.isFinite(length)||length<=0)return mesh;
        dx/=n;dy/=n;dz/=n;
        double sx=-dy,sy=dx,sz=0;
        if(Math.abs(dz)>.9){sx=1;sy=0;sz=0;}
        double sn=Math.sqrt(sx*sx+sy*sy+sz*sz);sx/=sn;sy/=sn;sz/=sn;
        double tx=dy*sz-dz*sy,ty=dz*sx-dx*sz,tz=dx*sy-dy*sx;
        double head=Math.min(length*.28,Math.max(.35,radius*5)),shaft=length-head;
        for(int ring=0;ring<3;ring++)for(int i=0;i<8;i++) {
            double angle=i*Math.PI/4,r=ring==2?radius*2.8:radius;
            double along=ring==0?0:shaft,c=Math.cos(angle)*r,s=Math.sin(angle)*r;
            mesh.addVertex(x+dx*along+sx*c+tx*s,y+dy*along+sy*c+ty*s,z+dz*along+sz*c+tz*s);
        }
        int tip=mesh.vCount;mesh.addVertex(x+dx*length,y+dy*length,z+dz*length);
        int start=mesh.vCount;mesh.addVertex(x,y,z);
        for(int i=0;i<8;i++) {
            int next=(i+1)%8;
            mesh.addTri(i,next,next+8);mesh.addTri(i,next+8,i+8);
            mesh.addTri(start,next,i);
            mesh.addTri(i+8,next+8,next+16);mesh.addTri(i+8,next+16,i+16);
            mesh.addTri(i+16,next+16,tip);
        }
        return mesh;
    }
    /** One block past the farthest surface projection along an individual positive axis. */
    public static double reach(Mesh mesh,double cx,double cy,double cz,double dx,double dy,double dz) {
        double distance=0;
        for(int i=0;i<mesh.vCount;i++)distance=Math.max(distance,(mesh.px[i]-cx)*dx+(mesh.py[i]-cy)*dy+(mesh.pz[i]-cz)*dz);
        return distance+1;
    }
}
