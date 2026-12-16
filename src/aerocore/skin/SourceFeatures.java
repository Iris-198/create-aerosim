// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.AeroCore;
import java.util.*;

/** Fitting-only source occupancy at two scales, weighted by the fitted surface's normal continuity. */
public final class SourceFeatures {
    private SourceFeatures(){}
    public static void bake(AeroCore.Geometry g,List<BlockVolume.Box> boxes,List<HullSolid> solids,double ox,double oy,double oz){
        if(g.count==0||boxes.isEmpty()&&solids.isEmpty())return;
        double h=.25;double[] bounds={1e30,1e30,1e30,-1e30,-1e30,-1e30};
        for(var b:boxes)include(bounds,b);for(var s:solids)include(bounds,s.bounds());
        for(int tries=0;tries<40;tries++){
            double nx=Math.ceil((bounds[3]-bounds[0])/h)+12,ny=Math.ceil((bounds[4]-bounds[1])/h)+12,nz=Math.ceil((bounds[5]-bounds[2])/h)+12;
            if(nx<=512&&ny<=512&&nz<=512&&nx*ny*nz<=1_048_576)break;h*=1.25;
        }
        var v=BlockVolume.build(boxes,solids,h,6);
        var cornerNormals=new HashMap<String,double[]>();
        if(g.panelCorners!=null)for(int i=0;i<g.count;i++)for(var p:g.panelCorners[i]){
            var sum=cornerNormals.computeIfAbsent(key(p.x(),p.y(),p.z()),k->new double[3]);sum[0]+=g.area[i]*g.nx[i];sum[1]+=g.area[i]*g.ny[i];sum[2]+=g.area[i]*g.nz[i];
        }
        g.sourceSharpness=new float[g.count];g.creaseX=new float[g.count];g.creaseY=new float[g.count];g.creaseZ=new float[g.count];
        for(int i=0;i<g.count;i++){
            double x=g.originX+g.cx[i]-ox,y=g.originY+g.cy[i]-oy,z=g.originZ+g.cz[i]-oz;
            double radius=Math.max(.16,h*.7);var center=normal(v,x,y,z,radius);double raw=0;double[] edge={0,0,0};
            for(int a=0;a<3;a++)for(int sign:new int[]{-1,1}){
                var other=normal(v,x+(a==0?sign*.65:0),y+(a==1?sign*.65:0),z+(a==2?sign*.65:0),radius);
                if(center[0]*center[0]+center[1]*center[1]+center[2]*center[2]<.5||other[0]*other[0]+other[1]*other[1]+other[2]*other[2]<.5)continue;
                double dot=center[0]*other[0]+center[1]*other[1]+center[2]*other[2];
                if(dot<1&&1-dot>raw){raw=1-dot;edge=new double[]{center[1]*other[2]-center[2]*other[1],center[2]*other[0]-center[0]*other[2],center[0]*other[1]-center[1]*other[0]};}
            }
            double skin=0;
            if(g.panelCorners!=null)for(var p:g.panelCorners[i]){var n=cornerNormals.get(key(p.x(),p.y(),p.z()));double len=Math.sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]);if(len>1e-8)skin=Math.max(skin,1-(n[0]*g.nx[i]+n[1]*g.ny[i]+n[2]*g.nz[i])/len);}
            // Block-scale stair noise alone cannot create full-strength leading-edge lift.
            double confidence=Math.clamp(raw,0,1)*(.2+.8*Math.clamp(skin*6,0,1));
            double len=Math.sqrt(edge[0]*edge[0]+edge[1]*edge[1]+edge[2]*edge[2]);g.sourceSharpness[i]=len>1e-8?(float)confidence:0;
            if(len>1e-8){g.creaseX[i]=(float)(edge[0]/len);g.creaseY[i]=(float)(edge[1]/len);g.creaseZ[i]=(float)(edge[2]/len);}
        }
    }
    private static String key(double x,double y,double z){return Math.round(x*1e5)+","+Math.round(y*1e5)+","+Math.round(z*1e5);}
    private static void include(double[] a,BlockVolume.Box b){a[0]=Math.min(a[0],b.minX());a[1]=Math.min(a[1],b.minY());a[2]=Math.min(a[2],b.minZ());a[3]=Math.max(a[3],b.maxX());a[4]=Math.max(a[4],b.maxY());a[5]=Math.max(a[5],b.maxZ());}
    private static double density(Volume v,double x,double y,double z){
        int ix=(int)Math.floor((x-v.x0)/v.h),iy=(int)Math.floor((y-v.y0)/v.h),iz=(int)Math.floor((z-v.z0)/v.h);
        return ix<0||iy<0||iz<0||ix>=v.nx||iy>=v.ny||iz>=v.nz?0:v.solid[(iz*v.ny+iy)*v.nx+ix]?1:0;
    }
    private static double[] normal(Volume v,double x,double y,double z,double radius){
        double[] n=new double[3];
        for(int a=0;a<3;a++)for(int b=-1;b<=1;b++)for(int c=-1;c<=1;c++){
            double[] p={x,y,z};p[(a+1)%3]+=b*radius*.5;p[(a+2)%3]+=c*radius*.5;
            p[a]-=radius;double low=density(v,p[0],p[1],p[2]);p[a]+=2*radius;n[a]+=low-density(v,p[0],p[1],p[2]);
        }
        double length=Math.sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]);if(length>1e-8){n[0]/=length;n[1]/=length;n[2]/=length;}return n;
    }
}
