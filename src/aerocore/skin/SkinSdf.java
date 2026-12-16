// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.ctrl.ControllerLogic;
import java.util.Arrays;

/** Immutable triangle BVH. Construction is off-thread; all queries visit bounded spatial branches. */
public final class SkinSdf implements ControllerLogic.SkinField {
    private final Mesh mesh;
    private final double[] bounds;
    private final int[] order,left,right,start,end;
    private final double[] boxes;
    private int nodes;
    private final ThreadLocal<Scratch> scratch=ThreadLocal.withInitial(Scratch::new);
    private static final class Scratch {double[] hits=new double[32];int count,nearest;double distance;}
    public SkinSdf(Mesh mesh) {
        this.mesh=mesh;int n=mesh.tCount,capacity=Math.max(1,2*n);
        order=new int[n];left=new int[capacity];right=new int[capacity];start=new int[capacity];end=new int[capacity];boxes=new double[capacity*6];
        for(int i=0;i<n;i++)order[i]=i;
        if(n>0){build(0,n);bounds=Arrays.copyOf(boxes,6);}else bounds=new double[]{0,0,0,0,0,0};
    }
    public Mesh mesh(){return mesh;}
    public double[] bounds(){return bounds;}
    private int build(int lo,int hi){
        int node=nodes++;start[node]=lo;end[node]=hi;int off=node*6;
        Arrays.fill(boxes,off,off+3,Double.POSITIVE_INFINITY);Arrays.fill(boxes,off+3,off+6,Double.NEGATIVE_INFINITY);
        for(int i=lo;i<hi;i++)for(int k=0;k<3;k++){
            int v=mesh.tri[order[i]*3+k];double[] p={mesh.px[v],mesh.py[v],mesh.pz[v]};
            for(int a=0;a<3;a++){boxes[off+a]=Math.min(boxes[off+a],p[a]);boxes[off+a+3]=Math.max(boxes[off+a+3],p[a]);}
        }
        left[node]=right[node]=-1;if(hi-lo<=8)return node;
        int axis=0;for(int a=1;a<3;a++)if(boxes[off+a+3]-boxes[off+a]>boxes[off+axis+3]-boxes[off+axis])axis=a;
        int mid=(lo+hi)>>>1;select(lo,hi-1,mid,axis);left[node]=build(lo,mid);right[node]=build(mid,hi);return node;
    }
    private double center(int triangle,int axis){double[] p=axis==0?mesh.px:axis==1?mesh.py:mesh.pz;int off=triangle*3;return (p[mesh.tri[off]]+p[mesh.tri[off+1]]+p[mesh.tri[off+2]])/3;}
    private void select(int lo,int hi,int target,int axis){
        while(lo<hi){double pivot=center(order[(lo+hi)>>>1],axis);int i=lo,j=hi;
            while(i<=j){while(center(order[i],axis)<pivot)i++;while(center(order[j],axis)>pivot)j--;if(i<=j){int t=order[i];order[i++]=order[j];order[j--]=t;}}
            if(target<=j)hi=j;else if(target>=i)lo=i;else return;
        }
    }
    private double distanceBox(int n,double x,double y,double z){int o=n*6;double dx=Math.max(0,Math.max(boxes[o]-x,x-boxes[o+3])),dy=Math.max(0,Math.max(boxes[o+1]-y,y-boxes[o+4])),dz=Math.max(0,Math.max(boxes[o+2]-z,z-boxes[o+5]));return dx*dx+dy*dy+dz*dz;}
    private void nearest(int node,double x,double y,double z,Scratch s){
        if(distanceBox(node,x,y,z)>=s.distance*s.distance)return;
        if(left[node]<0){for(int i=start[node];i<end[node];i++){
            int t=order[i],a=mesh.tri[t*3],b=mesh.tri[t*3+1],c=mesh.tri[t*3+2];
            double d=Volume.pointTriangleDistance(x,y,z,mesh.px[a],mesh.py[a],mesh.pz[a],mesh.px[b],mesh.py[b],mesh.pz[b],mesh.px[c],mesh.py[c],mesh.pz[c]);
            if(d<s.distance){s.distance=d;s.nearest=t;}
        }}else{int a=left[node],b=right[node];if(distanceBox(a,x,y,z)>distanceBox(b,x,y,z)){int t=a;a=b;b=t;}nearest(a,x,y,z,s);nearest(b,x,y,z,s);}
    }
    public double distanceWithin(double x,double y,double z,double limit){if(limit<=0)return 0;var s=scratch.get();s.distance=limit;s.nearest=-1;if(mesh.tCount>0)nearest(0,x,y,z,s);return s.distance;}
    public int nearestTriangle(double x,double y,double z,double limit){var s=scratch.get();s.distance=limit;s.nearest=-1;if(mesh.tCount>0)nearest(0,x,y,z,s);return s.nearest;}
    public double sdf(double x,double y,double z){if(mesh.tCount==0)return Double.POSITIVE_INFINITY;var s=scratch.get();s.distance=Double.POSITIVE_INFINITY;s.nearest=-1;nearest(0,x,y,z,s);double d=s.distance;return inside(x,y,z)?-d:d;}
    public boolean inside(double x,double y,double z){
        if(mesh.tCount==0||x<bounds[0]||x>bounds[3]||y<bounds[1]||y>bounds[4]||z<bounds[2]||z>bounds[5])return false;
        int votes=0;for(int axis=0;axis<3;axis++){var s=scratch.get();s.count=0;ray(0,x,y,z,axis,s);Arrays.sort(s.hits,0,s.count);int crossings=0;double previous=Double.NEGATIVE_INFINITY;for(int i=0;i<s.count;i++)if(s.hits[i]-previous>1e-7){crossings++;previous=s.hits[i];}if((crossings&1)!=0)votes++;}return votes>=2;
    }
    private void ray(int node,double x,double y,double z,int axis,Scratch s){
        int o=node*6;for(int a=0;a<3;a++){double value=a==0?x:a==1?y:z;if(a!=axis&&(value<boxes[o+a]-1e-10||value>boxes[o+a+3]+1e-10))return;}if(boxes[o+axis+3]<=(axis==0?x:axis==1?y:z)+1e-6)return;
        if(left[node]>=0){ray(left[node],x,y,z,axis,s);ray(right[node],x,y,z,axis,s);return;}
        double dx=axis==0?1:0,dy=axis==1?1:0,dz=axis==2?1:0;
        for(int i=start[node];i<end[node];i++){
            int t=order[i]*3,a=mesh.tri[t],b=mesh.tri[t+1],c=mesh.tri[t+2];double ax=mesh.px[a],ay=mesh.py[a],az=mesh.pz[a];
            double ux=mesh.px[b]-ax,uy=mesh.py[b]-ay,uz=mesh.pz[b]-az,vx=mesh.px[c]-ax,vy=mesh.py[c]-ay,vz=mesh.pz[c]-az;
            double hx=dy*vz-dz*vy,hy=dz*vx-dx*vz,hz=dx*vy-dy*vx,det=ux*hx+uy*hy+uz*hz;if(Math.abs(det)<1e-12)continue;
            double sx=x-ax,sy=y-ay,sz=z-az,inv=1/det,u=(sx*hx+sy*hy+sz*hz)*inv;if(u<0||u>1)continue;
            double qx=sy*uz-sz*uy,qy=sz*ux-sx*uz,qz=sx*uy-sy*ux,v=(dx*qx+dy*qy+dz*qz)*inv;if(v<0||u+v>1)continue;
            double d=(vx*qx+vy*qy+vz*qz)*inv;if(d<=1e-6)continue;
            if(s.count==s.hits.length)s.hits=Arrays.copyOf(s.hits,2*s.hits.length);s.hits[s.count++]=d;
        }
    }
}
