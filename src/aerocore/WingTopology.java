// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** Frozen aerodynamic adjacency in fitted/rest coordinates. No distance queries in the force loop. */
public final class WingTopology {
    private WingTopology(){}
    public record Entry(WingSurface surface,boolean control,boolean blade,boolean active){public Entry(WingSurface surface,boolean control,boolean blade){this(surface,control,blade,true);}}
    public record Links(int[] parent,int[] tips){public Links{parent=parent.clone();tips=tips.clone();}}
    public static Links compile(List<Entry> entries){
        int n=entries.size();int[] parents=new int[n],tips=new int[n];Arrays.fill(parents,-1);Arrays.fill(tips,3);
        for(int i=0;i<n;i++){
            var child=entries.get(i);if(child.blade()||!child.active())continue;
            if(child.control()){
                tips[i]=0;double best=Double.POSITIVE_INFINITY;
                for(int j=0;j<n;j++)if(j!=i&&entries.get(j).active()&&!entries.get(j).control()&&!entries.get(j).blade()){
                    var main=entries.get(j).surface();if(main.area()<child.surface().area()*.8)continue;
                    double distance=contact(child.surface(),main);
                    if(distance<best-1e-9){best=distance;parents[i]=distance<=.55?j:-1;}
                }
            }
        }
        for(int i=0;i<n;i++)if(parents[i]>=0)parents[parents[i]]=parents[i];
        for(int i=0;i<n;i++)if(entries.get(i).active()&&!entries.get(i).control()&&!entries.get(i).blade()){
            var a=entries.get(i).surface();var bounds=a.planform().bounds();
            for(int tip=0;tip<2;tip++)for(int j=0;j<n;j++)if(j!=i&&entries.get(j).active()&&!entries.get(j).control()&&!entries.get(j).blade()){
                var b=entries.get(j).surface();if(Math.abs(a.nx()*b.nx()+a.ny()*b.ny()+a.nz()*b.nz())<.88)continue;
                double[] bb=project(b,a);double edge=tip==0?bounds[1]:bounds[3];
                double overlap=Math.min(bounds[2],bb[2])-Math.max(bounds[0],bb[0]);
                if(overlap<.15*Math.min(a.chord(),b.chord())||Math.abs(bb[4])>Math.max(.35,(a.visualThickness()+b.visualThickness())*.55))continue;
                if(tip==0?bb[1]<edge-.05:bb[3]>edge+.05)tips[i]&=~(1<<tip);
            }
        }
        return new Links(parents,tips);
    }
    private static double[] project(WingSurface b,WingSurface a){
        double minC=1e30,minS=1e30,maxC=-1e30,maxS=-1e30;
        for(var patch:b.planform().patches())for(int i=0;i<patch.length;i+=2){
            double x=b.x()+patch[i]*b.forwardX()+patch[i+1]*b.spanX()-a.x(),y=b.y()+patch[i]*b.forwardY()+patch[i+1]*b.spanY()-a.y(),z=b.z()+patch[i]*b.forwardZ()+patch[i+1]*b.spanZ()-a.z();
            double c=x*a.forwardX()+y*a.forwardY()+z*a.forwardZ(),s=x*a.spanX()+y*a.spanY()+z*a.spanZ();
            minC=Math.min(minC,c);maxC=Math.max(maxC,c);minS=Math.min(minS,s);maxS=Math.max(maxS,s);
        }
        return new double[]{minC,minS,maxC,maxS,(b.x()-a.x())*a.nx()+(b.y()-a.y())*a.ny()+(b.z()-a.z())*a.nz()};
    }
    public static double contact(WingSurface a,WingSurface b){
        if(Math.abs(a.nx()*b.nx()+a.ny()*b.ny()+a.nz()*b.nz())<.45)return Double.POSITIVE_INFINITY;
        var box=a.planform().bounds();var p=project(b,a);
        double dc=Math.max(0,Math.max(box[0]-p[2],p[0]-box[2])),ds=Math.max(0,Math.max(box[1]-p[3],p[1]-box[3]));
        double dn=Math.max(0,Math.abs(p[4])-(a.visualThickness()+b.visualThickness())*.5);
        if(Math.min(box[2],p[2])-Math.max(box[0],p[0])<-.55||Math.min(box[3],p[3])-Math.max(box[1],p[1])<-.55)return Double.POSITIVE_INFINITY;
        return Math.sqrt(dc*dc+ds*ds+dn*dn);
    }
}
