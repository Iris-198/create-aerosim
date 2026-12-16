// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingFit;
import aerocore.WingPlanform;
import aerocore.skin.HullSolid;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

/** Projects the already decoded convex visual pieces before measuring a wing planform. */
final class WingBlockShape {
    private WingBlockShape(){}

    static List<HullSolid> analytic(BlockState state){
        if(state==null)return null;
        try{return HullBlockGeometry.parametric(BuiltInRegistries.BLOCK.getKey(state.getBlock()),state);}
        catch(IllegalArgumentException|ClassCastException unavailable){return null;}
    }

    static boolean usable(BlockState state,net.minecraft.world.level.BlockGetter getter,BlockPos pos){
        var known=analytic(state);
        return known!=null?!known.isEmpty():!state.getCollisionShape(getter,pos).isEmpty();
    }

    static WingPlanform project(Set<Long> positions,Map<Long,BlockState> blocks,BlockPos origin,int a,int b){
        boolean hasAnalytic=false;
        var ordinary=new TreeSet<Long>();
        var shapes=new ArrayList<double[]>();
        for(long key:positions){
            var p=BlockPos.of(key).subtract(origin);
            var solids=analytic(blocks.get(key));
            int x=coord(p,a),y=coord(p,b);
            if(solids==null){ordinary.add(WingPlanform.cell(x,y));continue;}
            hasAnalytic=true;
            for(var s:solids){
                double[] polygon=hull(s.corners().stream().map(v->new Vertex(v.at(a)+x,v.at(b)+y)).toList());
                if(polygon.length>=6)shapes.add(polygon);
            }
        }
        if(!hasAnalytic)return null;
        for(var rectangle:WingPlanform.grid(ordinary).patches())shapes.add(rectangle);
        var areas=new ArrayList<Area>(shapes.size());
        for(double[] polygon:shapes){
            var path=new Path2D.Double();
            path.moveTo(polygon[0],polygon[1]);
            for(int i=2;i<polygon.length;i+=2)path.lineTo(polygon[i],polygon[i+1]);
            path.closePath();areas.add(new Area(path));
        }
        if(areas.isEmpty())return null;
        // Merge batches of similar size so a large accumulated boundary isn't rebuilt for every block.
        for(int step=1;step<areas.size();step*=2)
            for(int i=0;i+step<areas.size();i+=2*step)areas.get(i).add(areas.get(i+step));
        var sides=new ArrayList<Edge>();
        var lines=new TreeSet<Double>();
        var iterator=areas.getFirst().getPathIterator(null);
        double[] coords=new double[6];
        Vertex start=null,last=null;
        while(!iterator.isDone()){
            int type=iterator.currentSegment(coords);
            if(type==PathIterator.SEG_MOVETO)start=last=new Vertex(coords[0],coords[1]);
            else if(type==PathIterator.SEG_LINETO||type==PathIterator.SEG_CLOSE){
                Vertex next=type==PathIterator.SEG_CLOSE?start:new Vertex(coords[0],coords[1]);
                if(Math.abs(last.y-next.y)>1e-9){
                    sides.add(new Edge(last,next));lines.add(last.y);lines.add(next.y);
                }
                last=next;
            }
            iterator.next();
        }
        var patches=new ArrayList<double[]>();
        Double low=null;
        for(double high:lines){
            if(low!=null&&high-low>1e-9){
                double mid=(low+high)*.5;
                var hits=sides.stream().filter(e->e.crosses(mid)).sorted(Comparator.comparingDouble(e->e.x(mid))).toList();
                for(int i=0;i+1<hits.size();i+=2){
                    Edge left=hits.get(i),right=hits.get(i+1);
                    if(right.x(mid)-left.x(mid)>1e-9)
                        patches.add(new double[]{left.x(low),low,right.x(low),low,right.x(high),high,left.x(high),high});
                }
            }
            low=high;
        }
        return patches.isEmpty()?null:WingFit.polygons(patches);
    }

    private record Vertex(double x,double y){}
    private static int coord(BlockPos p,int axis){return axis==0?p.getX():axis==1?p.getY():p.getZ();}
    private record Edge(Vertex a,Vertex b){
        boolean crosses(double y){return y>Math.min(a.y,b.y)&&y<Math.max(a.y,b.y);}
        double x(double y){return a.x+(b.x-a.x)*(y-a.y)/(b.y-a.y);}
    }

    private static double[] hull(List<Vertex> points){
        var order=points.stream().distinct().sorted(Comparator.comparingDouble(Vertex::x).thenComparingDouble(Vertex::y)).toList();
        if(order.size()<3)return new double[0];
        var outline=new ArrayList<Vertex>();
        for(var p:order)add(outline,p,0);
        int lower=outline.size()-1;
        for(int i=order.size()-2;i>=0;i--)add(outline,order.get(i),lower);
        outline.removeLast();
        var polygon=new double[outline.size()*2];
        for(int i=0;i<outline.size();i++){polygon[2*i]=outline.get(i).x;polygon[2*i+1]=outline.get(i).y;}
        return polygon;
    }

    private static void add(ArrayList<Vertex> chain,Vertex c,int start){
        while(chain.size()>=start+2){
            Vertex a=chain.get(chain.size()-2),b=chain.getLast();
            if((b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x)>1e-10)break;
            chain.removeLast();
        }
        chain.add(c);
    }
}
