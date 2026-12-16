// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** 0.4.4轮廓：在原四边形拓扑上限制位移、守恒面积，退化或角接触保留精确投影。 */
public final class WingContour {
    private WingContour(){}
    private record Point(int x,int y) implements Comparable<Point>{public int compareTo(Point p){int c=Integer.compare(x,p.x);return c!=0?c:Integer.compare(y,p.y);}}
    public static WingPlanform fit(Set<Long> cells){
        var original=WingPlanform.grid(cells);if(cells.isEmpty()||cells.size()>65536)return original;
        var vertices=new TreeMap<Point,Integer>();var boundary=new HashMap<Integer,Set<Integer>>();
        double[][] patches=original.patches(),edges=original.edges();
        for(var p:patches)for(int i=0;i<8;i+=2)vertices.computeIfAbsent(new Point((int)p[i],(int)p[i+1]),k->vertices.size());
        int count=vertices.size();double[][] pos=new double[count][2];for(var e:vertices.entrySet())pos[e.getValue()]=new double[]{e.getKey().x,e.getKey().y};
        var adjacency=new ArrayList<Set<Integer>>();for(int i=0;i<count;i++)adjacency.add(new TreeSet<>());
        int[][] quads=new int[patches.length][4];
        for(int p=0;p<patches.length;p++)for(int i=0;i<4;i++)quads[p][i]=vertices.get(new Point((int)patches[p][i*2],(int)patches[p][i*2+1]));
        for(var q:quads)for(int i=0;i<4;i++){int a=q[i],b=q[(i+1)%4];adjacency.get(a).add(b);adjacency.get(b).add(a);}
        int[][] lines=new int[edges.length][2];
        for(int i=0;i<edges.length;i++){
            var e=edges[i];int a=vertices.get(new Point((int)e[0],(int)e[1])),b=vertices.get(new Point((int)e[2],(int)e[3]));lines[i]=new int[]{a,b};
            boundary.computeIfAbsent(a,k->new TreeSet<>()).add(b);boundary.computeIfAbsent(b,k->new TreeSet<>()).add(a);
        }
        if(boundary.values().stream().anyMatch(n->n.size()!=2))return original;
        var bounds=original.bounds();if(Math.abs(original.area()-(bounds[2]-bounds[0])*(bounds[3]-bounds[1]))<1e-9)return original;
        double[][] relaxed=Arrays.stream(pos).map(double[]::clone).toArray(double[][]::new);
        for(int pass=0;pass<8;pass++){
            double[][] next=Arrays.stream(relaxed).map(double[]::clone).toArray(double[][]::new);
            for(int i=0;i<count;i++){
                var neighbors=boundary.getOrDefault(i,adjacency.get(i));double x=0,y=0;for(int j:neighbors){x+=relaxed[j][0];y+=relaxed[j][1];}
                x/=neighbors.size();y/=neighbors.size();
                next[i][0]=pos[i][0]+clamp(relaxed[i][0]+.45*(x-relaxed[i][0])-pos[i][0],.30);
                next[i][1]=pos[i][1]+clamp(relaxed[i][1]+.45*(y-relaxed[i][1])-pos[i][1],.30);
            }relaxed=next;
        }
        double target=original.area();
        for(double strength=1;strength>=.0625;strength*=.5){
            double[][] candidate=new double[count][2];for(int i=0;i<count;i++)for(int a=0;a<2;a++)candidate[i][a]=pos[i][a]+strength*(relaxed[i][a]-pos[i][a]);
            double area=area(candidate,quads);if(area<=0)continue;
            double scale=Math.sqrt(target/area),cx=(bounds[0]+bounds[2])/2,cy=(bounds[1]+bounds[3])/2;
            boolean safe=true;for(int i=0;i<count;i++){
                candidate[i][0]=cx+(candidate[i][0]-cx)*scale;candidate[i][1]=cy+(candidate[i][1]-cy)*scale;
                if(Math.abs(candidate[i][0]-pos[i][0])>.45||Math.abs(candidate[i][1]-pos[i][1])>.45)safe=false;
            }
            if(!safe||!convex(candidate,quads))continue;
            var fitted=new WingPlanform(map(candidate,quads),map(candidate,lines));
            if(Math.abs(fitted.area()/target-1)<.001)return fitted;
        }return original;
    }
    private static double clamp(double value,double limit){return Math.max(-limit,Math.min(limit,value));}
    private static double area(double[][] p,int[][] q){double sum=0;for(var poly:q)for(int i=0;i<4;i++){var a=p[poly[i]];var b=p[poly[(i+1)%4]];sum+=a[0]*b[1]-b[0]*a[1];}return sum*.5;}
    private static boolean convex(double[][] p,int[][] q){for(var poly:q)for(int i=0;i<4;i++){var a=p[poly[i]];var b=p[poly[(i+1)%4]];var c=p[poly[(i+2)%4]];if((b[0]-a[0])*(c[1]-b[1])-(b[1]-a[1])*(c[0]-b[0])<.02)return false;}return true;}
    private static double[][] map(double[][] p,int[][] indices){var result=new double[indices.length][];for(int i=0;i<indices.length;i++){result[i]=new double[indices[i].length*2];for(int j=0;j<indices[i].length;j++){result[i][j*2]=p[indices[i][j]][0];result[i][j*2+1]=p[indices[i][j]][1];}}return result;}
}
