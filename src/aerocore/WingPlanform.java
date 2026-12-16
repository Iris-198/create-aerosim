// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;
import aerocore.skin.Mesh;

/** 方块投影的精确平面并集，保留凹边和孔洞；只供测量与显示，不作压力积分。 */
public final class WingPlanform {
    private final double[][] patches,edges;
    private final double[] bounds;
    private final double area;
    public WingPlanform(double[][] patches,double[][] edges) {
        this.patches=copy(patches);this.edges=copy(edges);
        bounds=new double[]{Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        double total=0;
        for(var patch:this.patches){
            double twiceArea=0;
            for(int i=0;i<patch.length;i+=2){
                double x=patch[i],y=patch[i+1];int next=(i+2)%patch.length;
                bounds[0]=Math.min(bounds[0],x);bounds[1]=Math.min(bounds[1],y);
                bounds[2]=Math.max(bounds[2],x);bounds[3]=Math.max(bounds[3],y);
                twiceArea+=x*patch[next+1]-patch[next]*y;
            }
            total+=Math.abs(twiceArea)*.5;
        }
        area=total;
    }
    private static double[][] copy(double[][] a){
        var out=new double[a.length][];
        for(int i=0;i<a.length;i++)out[i]=a[i].clone();
        return out;
    }
    public double[][] patches(){return copy(patches);}
    public double[][] edges(){return copy(edges);}
    public static long cell(int x,int y){return ((long)x<<32)^(y&0xffffffffL);}
    private static int x(long c){return (int)(c>>32);} private static int y(long c){return (int)c;}
    public static WingPlanform grid(Set<Long> cells) {
        var patches=new ArrayList<double[]>();var edges=new ArrayList<double[]>();
        for(long c:new TreeSet<>(cells)){int a=x(c),b=y(c);patches.add(new double[]{a,b,a+1,b,a+1,b+1,a,b+1});}
        for(long c:new TreeSet<>(cells)) {
            int a=x(c),b=y(c);
            if(!cells.contains(cell(a,b-1)))edges.add(new double[]{a,b,a+1,b});
            if(!cells.contains(cell(a+1,b)))edges.add(new double[]{a+1,b,a+1,b+1});
            if(!cells.contains(cell(a,b+1)))edges.add(new double[]{a+1,b+1,a,b+1});
            if(!cells.contains(cell(a-1,b)))edges.add(new double[]{a,b+1,a,b});
        }
        return new WingPlanform(patches.toArray(double[][]::new),edges.toArray(double[][]::new));
    }
    public static WingPlanform rectangle(double chord,double span) {
        double a=-chord/2,b=-span/2,c=chord/2,d=span/2;
        return new WingPlanform(new double[][]{{a,b,c,b,c,d,a,d}},new double[][]{{a,b,c,b},{c,b,c,d},{c,d,a,d},{a,d,a,b}});
    }
    /** 刚性平面坐标变换，轮廓在世界中的位置不会随弦向编辑变动。 */
    public WingPlanform transform(double ax,double ay,double bx,double by,double ox,double oy) {
        return new WingPlanform(transform(patches,ax,ay,bx,by,ox,oy),transform(edges,ax,ay,bx,by,ox,oy));
    }
    private static double[][] transform(double[][] source,double ax,double ay,double bx,double by,double ox,double oy) {
        var out=copy(source);for(var p:out)for(int i=0;i<p.length;i+=2){double x=p[i],y=p[i+1];p[i]=ax*x+ay*y+ox;p[i+1]=bx*x+by*y+oy;}return out;
    }
    public double area() {return area;}
    /** 面积质心，不依赖如何拆成显示四边形。 */
    public double[] centroid(){
        double area=0,x=0,y=0;for(var p:patches){double cross=0,cx=0,cy=0;
            for(int i=0;i<p.length;i+=2){int j=(i+2)%p.length;double c=p[i]*p[j+1]-p[j]*p[i+1];cross+=c;cx+=(p[i]+p[j])*c;cy+=(p[i+1]+p[j+1])*c;}
            if(Math.abs(cross)>1e-12){double a=Math.abs(cross)*.5;area+=a;x+=a*cx/(3*cross);y+=a*cy/(3*cross);}
        }return area>0?new double[]{x/area,y/area}:new double[2];
    }
    /** 指定展向位置的所有实心弦段并集；凹口和孔洞不填成外接矩形。 */
    public double[][] chordIntervals(double station){
        var hits=new double[Math.min(edges.length,16)];
        int count=0;
        for(var edge:edges){
            double y0=edge[1],y1=edge[3];
            if((y0<=station&&station<y1)||(y1<=station&&station<y0)){
                if(count==hits.length)hits=Arrays.copyOf(hits,Math.min(edges.length,2*count));
                hits[count++]=edge[0]+(edge[2]-edge[0])*(station-y0)/(y1-y0);
            }
        }
        Arrays.sort(hits,0,count);
        var intervals=new double[count/2][];
        int kept=0;
        for(int i=0;i+1<count;i+=2)if(hits[i+1]-hits[i]>1e-9)intervals[kept++]=new double[]{hits[i],hits[i+1]};
        return kept==intervals.length?intervals:Arrays.copyOf(intervals,kept);
    }
    public double[] bounds() {return bounds.clone();}
    double spanMin(){return bounds[1];}
    double spanMax(){return bounds[3];}
    public Mesh mesh(double x,double y,double z,double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz,double thickness) {
        // 1/16格序列化会将±1/32同时舍入成0，因此至少保留上下各1/16格。
        var m=new Mesh();double h=Math.max(.125,thickness)*.5;var vertices=new HashMap<String,Integer>();var caps=new ArrayList<int[]>();
        for(var p:patches) {
            for(int layer=0;layer<2;layer++) {
                int[] v=new int[p.length/2];for(int i=0;i<p.length;i+=2)v[i/2]=vertex(m,vertices,p[i],p[i+1],layer==0?-h:h,x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz);
                if(v.length==4){if(layer==0)m.addQuad(v[3],v[2],v[1],v[0]);else m.addQuad(v[0],v[1],v[2],v[3]);}
                else for(int i=1;i+1<v.length;i++)caps.add(layer==0?new int[]{v[0],v[i+1],v[i]}:new int[]{v[0],v[i],v[i+1]});
            }
        }
        for(var e:edges){int a=vertex(m,vertices,e[0],e[1],-h,x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz),b=vertex(m,vertices,e[2],e[3],-h,x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz);
            int c=vertex(m,vertices,e[2],e[3],h,x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz),d=vertex(m,vertices,e[0],e[1],h,x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz);
            m.addQuad(a,b,c,d);
        }for(var cap:caps)m.addTri(cap[0],cap[1],cap[2]);return m;
    }
    private static int vertex(Mesh m,Map<String,Integer> vertices,double c,double s,double n,double x,double y,double z,double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz) {
        String key=Math.round(c*1e8)+":"+Math.round(s*1e8)+":"+Math.round(n*1e8);var index=vertices.get(key);if(index!=null)return index;
        int next=m.vCount;m.addVertex(x+fx*c+sx*s+nx*n,y+fy*c+sy*s+ny*n,z+fz*c+sz*s+nz*n);vertices.put(key,next);return next;
    }
    @Override public boolean equals(Object o){return o instanceof WingPlanform p&&Arrays.deepEquals(patches,p.patches)&&Arrays.deepEquals(edges,p.edges);}
    @Override public int hashCode(){return Arrays.deepHashCode(patches);}
}
