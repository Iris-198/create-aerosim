// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import aerocore.skin.Mesh;
import aerocore.skin.HullSolid;
import aerocore.skin.HullSolid.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import java.util.*;

/** 每个投影格测自己的法向厚度，在共享边插值，薄帆不再被最厚方块撑成整翼方盒。 */
public final class WingThickness {
    private WingThickness(){}
    private record Limits(double ordinaryMin,double ordinaryMax,List<HullSolid> analytic){}
    private static int coord(BlockPos p,int axis){return axis==0?p.getX():axis==1?p.getY():p.getZ();}
    private static double lo(AABB box,int a){return a==0?box.minX:a==1?box.minY:box.minZ;}
    private static double hi(AABB box,int a){return a==0?box.maxX:a==1?box.maxY:box.maxZ;}
    public static List<AABB> boxes(BlockState state,BlockGetter getter,BlockPos p,Vec3 normal){
        var analytic=WingBlockShape.analytic(state);
        if(analytic!=null)return analytic.stream().map(s->{
            var b=s.bounds();
            return new AABB(b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ());
        }).toList();
        return ordinaryBoxes(state,getter,p);
    }
    private static List<AABB> ordinaryBoxes(BlockState state,BlockGetter getter,BlockPos p){
        if (SailCompatibility.isSail(state)) {
            int axis = SailCompatibility.normal(state).getAxis().ordinal();
            var shape = getter == null ? List.<AABB>of() : state.getShape(getter, p).toAabbs();
            if (thin(shape, axis)) return shape;
            var collision = getter == null ? List.<AABB>of() : state.getCollisionShape(getter, p).toAabbs();
            if (thin(collision, axis)) return collision;
            return List.of(new AABB(axis==0?.4375:0,axis==1?.4375:0,axis==2?.4375:0,
                    axis==0?.5625:1,axis==1?.5625:1,axis==2?.5625:1));
        }
        return FunctionalBlockShape.boxes(state,getter,p);
    }

    private static boolean thin(List<AABB> boxes, int axis) {
        return !boxes.isEmpty() && boxes.stream().anyMatch(box -> hi(box, axis) - lo(box, axis) < .99);
    }

    private record Thickness(double volume, double area, double firstMoment) {}
    private record BoxSample(List<AABB> boxes, int axis) {}
    record Section(double thickness, double center) {}

    static Section section(BlockState state, BlockGetter getter, BlockPos pos, int axis) {
        var analytic = WingBlockShape.analytic(state);
        var sample = measure(analytic, analytic == null ? ordinaryBoxes(state, getter, pos) : List.of(), axis);
        return sample.area > 0 && sample.volume > 0
            ? new Section(sample.volume / sample.area, sample.firstMoment / sample.volume - .5) : new Section(0, 0);
    }

    /** Integrate occupied thickness per ray. Stacked pieces in different blocks each contribute their own material. */
    private static Thickness measure(List<HullSolid> solids, List<AABB> boxes, int axis) {
        if (solids == null && boxes.size() == 1) {
            var box = boxes.getFirst();
            double area = (hi(box,(axis+1)%3)-lo(box,(axis+1)%3))*(hi(box,(axis+2)%3)-lo(box,(axis+2)%3));
            double volume = area * (hi(box,axis)-lo(box,axis));
            return new Thickness(volume, area, volume * (hi(box,axis)+lo(box,axis))*.5);
        }
        int a = (axis+1)%3, b = (axis+2)%3;
        double minA=1, minB=1, maxA=0, maxB=0;
        var bounds = solids == null ? boxes : solids.stream().map(s -> {
            var v=s.bounds();
            return new AABB(v.minX(),v.minY(),v.minZ(),v.maxX(),v.maxY(),v.maxZ());
        }).toList();
        for (var box : bounds) {
            minA=Math.min(minA,lo(box,a)); maxA=Math.max(maxA,hi(box,a));
            minB=Math.min(minB,lo(box,b)); maxB=Math.max(maxB,hi(box,b));
        }
        if (maxA<=minA || maxB<=minB) return new Thickness(0,0,0);
        int steps=16;
        double cellArea=(maxA-minA)*(maxB-minB)/(steps*steps);
        double volume=0, area=0, moment=0;
        var intervals=new ArrayList<double[]>();
        double[] ray=new double[3];
        for (int i=0;i<steps;i++) for (int j=0;j<steps;j++) {
            ray[a]=minA+(maxA-minA)*(i+.5)/steps;
            ray[b]=minB+(maxB-minB)*(j+.5)/steps;
            intervals.clear();
            if (solids == null) {
                for (var box : boxes) if (ray[a]>=lo(box,a) && ray[a]<=hi(box,a) && ray[b]>=lo(box,b) && ray[b]<=hi(box,b))
                    intervals.add(new double[]{lo(box,axis),hi(box,axis)});
            } else {
                var point=new Point(ray[0],ray[1],ray[2]);
                for (var solid : solids) {
                    double[] span=solid.span(axis,point);
                    if (span!=null && span[1]>span[0]+1e-9) intervals.add(span);
                }
            }
            if (intervals.isEmpty()) continue;
            area+=cellArea;
            intervals.sort(Comparator.comparingDouble(range -> range[0]));
            double start=intervals.getFirst()[0], end=start;
            for (var span : intervals) {
                if (span[0]>end) {
                    volume+=(end-start)*cellArea;
                    moment+=(end-start)*(end+start)*.5*cellArea;
                    start=span[0];
                }
                end=Math.max(end,span[1]);
            }
            volume+=(end-start)*cellArea;
            moment+=(end-start)*(end+start)*.5*cellArea;
        }
        return new Thickness(volume,area,moment);
    }

    public static SailWing conform(SailWing wing,Map<Long,BlockState> blocks,BlockGetter getter,Vec3 normal){
        int axis=Math.abs(normal.x)>.9?0:Math.abs(normal.y)>.9?1:2,a=(axis+1)%3,b=(axis+2)%3;
        var s=wing.surface();var cells=new HashMap<Long,Limits>();
        double material=0, projectedArea=0, centerSum=0;
        var camber = new WingCamberFit();
        var outline = s.planform().bounds();
        double length = Math.max(.01, outline[2] - outline[0]);
        double normalSign = axis == 0 ? s.nx() : axis == 1 ? s.ny() : s.nz();
        var analyticByState = new HashMap<BlockState, Optional<List<HullSolid>>>();
        var analyticSamples = new HashMap<BlockState, Thickness>();
        var ordinarySamples = new HashMap<BoxSample, Thickness>();
        boolean symmetric = s.symmetric();
        for (long key : wing.positions()) symmetric |= SailCompatibility.isSymmetricSail(blocks.get(key));
        for(long key:new TreeSet<>(wing.positions())){
            var p=BlockPos.of(key);var state=blocks.get(key);if(state==null)continue;
            var analytic = analyticByState.computeIfAbsent(state, keyState -> Optional.ofNullable(WingBlockShape.analytic(keyState))).orElse(null);
            var ordinary = analytic == null ? ordinaryBoxes(state,getter,p) : List.<AABB>of();
            int thicknessAxis=SailCompatibility.isSail(state)?SailCompatibility.normal(state).getAxis().ordinal():axis;
            var sample = analytic == null
                    ? ordinarySamples.computeIfAbsent(new BoxSample(ordinary,thicknessAxis), box -> measure(null,box.boxes,box.axis))
                    : analyticSamples.computeIfAbsent(state, keyState -> measure(analytic,List.of(),thicknessAxis));
            material+=sample.volume;
            projectedArea+=sample.area;
            centerSum+=coord(p,axis)*sample.volume+(thicknessAxis==axis?sample.firstMoment:.5*sample.volume);
            if (sample.volume > 0) {
                double c = (p.getX() + .5 - s.x()) * s.forwardX() + (p.getY() + .5 - s.y()) * s.forwardY()
                    + (p.getZ() + .5 - s.z()) * s.forwardZ();
                double mid = coord(p, axis) + (thicknessAxis == axis ? sample.firstMoment / sample.volume : .5);
                camber.add((c - outline[0]) / length, normalSign * mid / length, sample.area);
            }
            if (symmetric) continue;
            double lower=Double.POSITIVE_INFINITY,upper=Double.NEGATIVE_INFINITY;
            var volumes=new ArrayList<HullSolid>();
            if(analytic!=null)for(var solid:analytic)volumes.add(solid.translate(p.getX(),p.getY(),p.getZ()));
            else {
                for(var box:ordinary){lower=Math.min(lower,coord(p,axis)+lo(box,axis));upper=Math.max(upper,coord(p,axis)+hi(box,axis));}
                if(!Double.isFinite(lower))continue;
                double center=(lower+upper)/2;if(upper-lower<.125){lower=center-.0625;upper=center+.0625;}
            }
            long cell=WingPlanform.cell(coord(p,a),coord(p,b));var previous=cells.get(cell);
            if(previous!=null){
                lower=Math.min(lower,previous.ordinaryMin);upper=Math.max(upper,previous.ordinaryMax);
                volumes.addAll(previous.analytic());
            }
            cells.put(cell,new Limits(lower,upper,List.copyOf(volumes)));
        }
        if (material <= 0 || projectedArea <= 0) return wing;
        double thickness = material/projectedArea;
        if (symmetric) {
            double mid=centerSum/material;
            var centered=s.withPlacement(axis==0?mid:s.x(),axis==1?mid:s.y(),axis==2?mid:s.z(),
                    s.forwardX(),s.forwardY(),s.forwardZ(),s.nx(),s.ny(),s.nz(),s.spanX(),s.spanY(),s.spanZ())
                    .withVisualThickness(thickness);
            return new SailWing(centered,wing.positions(),wing.leader(),wing.contraption(),wing.id(),
                    wing.geometryCenter(),wing.reverseRootTip(),thickness,new WingEnvelope(centered.mesh()));
        }
        if (cells.isEmpty()) return wing.withMeasuredThickness(thickness);
        var mesh=new Mesh();var vertices=new HashMap<String,Integer>();var caps=s.planform().patches();
        for(var p:caps)for(int layer=0;layer<2;layer++){
            int[] v=new int[4];for(int i=0;i<4;i++)v[i]=vertex(mesh,vertices,wing,p[i*2],p[i*2+1],layer,axis,a,b,cells);
            if(layer==0)mesh.addQuad(v[3],v[2],v[1],v[0]);else mesh.addQuad(v[0],v[1],v[2],v[3]);
        }
        for(var edge:s.planform().edges()){
            int al=vertex(mesh,vertices,wing,edge[0],edge[1],0,axis,a,b,cells),bl=vertex(mesh,vertices,wing,edge[2],edge[3],0,axis,a,b,cells);
            int ah=vertex(mesh,vertices,wing,edge[0],edge[1],1,axis,a,b,cells),bh=vertex(mesh,vertices,wing,edge[2],edge[3],1,axis,a,b,cells);
            mesh.addQuad(al,bl,bh,ah);
        }
        return new SailWing(s.withVisualThickness(thickness).withMeasuredCamber(camber.camber()),wing.positions(),wing.leader(),wing.contraption(),wing.id(),wing.geometryCenter(),wing.reverseRootTip(),thickness,new WingEnvelope(mesh));
    }
    private static int vertex(Mesh mesh,Map<String,Integer> vertices,SailWing wing,double c,double span,int layer,int axis,int a,int b,Map<Long,Limits> cells){
        String key=Math.round(c*1e8)+":"+Math.round(span*1e8)+":"+layer;var known=vertices.get(key);if(known!=null)return known;
        var s=wing.surface();double[] p={s.x()+s.forwardX()*c+s.spanX()*span,s.y()+s.forwardY()*c+s.spanY()*span,s.z()+s.forwardZ()*c+s.spanZ()*span};
        int ia=(int)Math.floor(p[a]+1e-8),ib=(int)Math.floor(p[b]+1e-8);double lower=0,upper=0;int count=0;
        double[] probe=p.clone();probe[axis]=0;
        Point ray=new Point(probe[0],probe[1],probe[2]);
        for(int da=-1;da<=0;da++)for(int db=-1;db<=0;db++){
            if(p[a]<ia+da-1e-7||p[a]>ia+da+1+1e-7||p[b]<ib+db-1e-7||p[b]>ib+db+1+1e-7)continue;
            var limits=cells.get(WingPlanform.cell(ia+da,ib+db));
            if(limits==null)continue;
            double lo=limits.ordinaryMin,hi=limits.ordinaryMax;
            for(var solid:limits.analytic){
                double[] range=solid.span(axis,ray);
                if(range!=null){lo=Math.min(lo,range[0]);hi=Math.max(hi,range[1]);}
            }
            if(lo<=hi){lower+=lo;upper+=hi;count++;}
        }
        if(count==0){lower=p[axis]-.0625;upper=p[axis]+.0625;count=1;}
        double sign=axis==0?s.nx():axis==1?s.ny():s.nz();p[axis]=(layer==0?sign>=0?lower:upper:sign>=0?upper:lower)/count;
        int index=mesh.vCount;mesh.addVertex(p[0],p[1],p[2]);vertices.put(key,index);return index;
    }
}
