// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** 编辑分片是平面半空间并集，不创建新的翼求解域，不改变原投影或网格。 */
public final class WingPartition {
    public static final int MAX_CELLS=16,MAX_REGIONS=128,MAX_PLANES=32,MAX_WORK=262144;
    private static final double EPS=1e-8;
    public record Plane(double x,double y,double offset){
        public Plane{if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(offset)||Math.abs(Math.hypot(x,y)-1)>1e-6||Math.abs(offset)>1e8)throw new IllegalArgumentException("invalid partition plane");}
        public double distance(double px,double py){return x*px+y*py-offset;}
        public Plane reversed(){return new Plane(-x,-y,-offset);}
    }
    public record Region(List<Plane> planes){public Region{planes=List.copyOf(planes);if(planes.size()>MAX_PLANES)throw new IllegalArgumentException("分片切线层数达到上限");}public boolean contains(double x,double y){return planes.stream().allMatch(p->p.distance(x,y)<=EPS);}}
    public record Parameters(int profile,int symmetry,double liftScale,double dragScale,WingFit fit){
        public Parameters(int profile,int symmetry,double liftScale,double dragScale){this(profile,symmetry,liftScale,dragScale,WingFit.CUSTOM);}
        public static final Parameters INHERIT=new Parameters(-1,-1,1,1);
        public Parameters{Objects.requireNonNull(fit);if(profile< -1||profile>3||symmetry< -1||symmetry>1||!Double.isFinite(liftScale)||!Double.isFinite(dragScale)||liftScale<0||liftScale>2||dragScale<.1||dragScale>3)throw new IllegalArgumentException("分片参数超出范围");}
        public WingProfile profile(WingSurface s){return profile<0?s.profile():WingProfile.from(profile);}
        public boolean symmetric(WingSurface s){return symmetry<0?s.symmetric():symmetry==1;}
    }
    public WingPartition withParameters(UUID id,Parameters parameters){cell(id);return new WingPartition(cells.stream().map(c->c.id.equals(id)?new Cell(c.id,c.regions,parameters):c).toList());}
    public record Cell(UUID id,List<Region> regions,Parameters parameters){public Cell(UUID id,List<Region> regions){this(id,regions,Parameters.INHERIT);}public Cell{Objects.requireNonNull(parameters);Objects.requireNonNull(id);regions=List.copyOf(regions);if(regions.isEmpty()||regions.size()>MAX_REGIONS)throw new IllegalArgumentException("invalid partition cell");}public boolean contains(double x,double y){return regions.stream().anyMatch(r->r.contains(x,y));}}
    public record Measurement(UUID id,double area){}
    public record Cut(double ax,double ay,double bx,double by,UUID first,UUID second){}
    private final List<Cell> cells;
    public WingPartition(List<Cell> cells){this.cells=List.copyOf(cells);if(cells.isEmpty()||cells.size()>MAX_CELLS||cells.stream().map(Cell::id).distinct().count()!=cells.size()||cells.stream().mapToInt(c->c.regions.size()).sum()>MAX_REGIONS)throw new IllegalArgumentException("invalid partition budget");}
    public static WingPartition single(){return new WingPartition(List.of(new Cell(UUID.randomUUID(),List.of(new Region(List.of())))));}
    public List<Cell> cells(){return cells;}
    @Override public boolean equals(Object other){return other instanceof WingPartition p&&cells.equals(p.cells);}
    @Override public int hashCode(){return cells.hashCode();}
    public Cell cell(UUID id){return cells.stream().filter(c->c.id.equals(id)).findFirst().orElseThrow(()->new IllegalArgumentException("分片已变化，请重新选择"));}
    private void budget(WingPlanform shape){if((long)shape.patches().length*cells.stream().mapToInt(c->c.regions.size()).sum()>MAX_WORK)throw new IllegalArgumentException("当前轮廓超出分片测量预算，请缩小翼面后重试");}
    public List<Measurement> measure(WingPlanform shape){budget(shape);var result=new ArrayList<Measurement>();var patches=shape.patches();for(var cell:cells){double area=0;for(var region:cell.regions)for(var patch:patches)area+=area(clip(patch,region));result.add(new Measurement(cell.id,area));}return List.copyOf(result);}
    public WingPartition split(WingPlanform shape,UUID id,double ax,double ay,double bx,double by){
        for(double v:new double[]{ax,ay,bx,by})if(!Double.isFinite(v)||Math.abs(v)>1e8)throw new IllegalArgumentException("切线坐标无效");
        if(cells.size()>=MAX_CELLS)throw new IllegalArgumentException("每翼最多16个编辑分片");double dx=bx-ax,dy=by-ay,len=Math.hypot(dx,dy);if(len<.01)throw new IllegalArgumentException("请拉长切分线");
        var plane=new Plane(dy/len,-dx/len,(dy*ax-dx*ay)/len);var source=cell(id);var left=new ArrayList<Region>();var right=new ArrayList<Region>();
        for(var r:source.regions){var a=new ArrayList<>(r.planes);a.add(plane);left.add(new Region(a));var b=new ArrayList<>(r.planes);b.add(plane.reversed());right.add(new Region(b));}
        var a=new Cell(UUID.randomUUID(),left,source.parameters);var b=new Cell(UUID.randomUUID(),right,source.parameters);var next=new ArrayList<Cell>();for(var c:cells)if(c.id.equals(id)){next.add(a);next.add(b);}else next.add(c);var result=new WingPartition(next);var areas=result.measure(shape);
        double minimum=Math.max(.01,shape.area()*1e-6);for(var m:areas)if((m.id.equals(a.id)||m.id.equals(b.id))&&m.area<minimum)throw new IllegalArgumentException("切线须穿过选中分片，并在两侧留下有效面积");
        return result;
    }
    public WingPartition merge(WingPlanform shape,UUID first,UUID second){
        if(first.equals(second))throw new IllegalArgumentException("请选择两个相邻分片");var a=cell(first);var b=cell(second);if(cuts(shape).stream().noneMatch(c->c.first.equals(first)&&c.second.equals(second)||c.first.equals(second)&&c.second.equals(first)))throw new IllegalArgumentException("只能合并同一翼中有实际公共边的分片");
        if(!a.parameters.equals(b.parameters))throw new IllegalArgumentException("请先统一两片参数，再合并（安装角已继承整翼）");
        var regions=new ArrayList<>(a.regions);regions.addAll(b.regions);var merged=new Cell(a.id,regions,a.parameters);var next=new ArrayList<Cell>();for(var c:cells)if(c.id.equals(first))next.add(merged);else if(!c.id.equals(second))next.add(c);
        // 合回一片时恢复无约束整翼，避免反复拆分/合并累积冗余半空间。
        if(next.size()==1)return new WingPartition(List.of(new Cell(a.id,List.of(new Region(List.of())),a.parameters)));
        return new WingPartition(next);
    }
    /** 实际公共边才是人工切口；孔洞和外翼尖不画成内部切线。 */
    public List<Cut> cuts(WingPlanform shape){
        budget(shape);var groups=new TreeMap<String,LineGroup>();var patches=shape.patches();
        for(var cell:cells)for(var region:cell.regions)for(var constraint:region.planes){
            Plane p=constraint;if(p.x< -EPS||Math.abs(p.x)<EPS&&p.y<0)p=p.reversed();String key=Math.round(p.x*1e7)+":"+Math.round(p.y*1e7)+":"+Math.round(p.offset*1e6);var group=groups.get(key);if(group==null){group=new LineGroup(p);groups.put(key,group);}var intervals=group.intervals.computeIfAbsent(cell.id,k->new ArrayList<>());
            for(var patch:patches){var poly=clip(patch,region);for(int i=0;i<poly.length;i+=2){int j=(i+2)%poly.length;if(Math.abs(p.distance(poly[i],poly[i+1]))<1e-6&&Math.abs(p.distance(poly[j],poly[j+1]))<1e-6){double a=-p.y*poly[i]+p.x*poly[i+1],b=-p.y*poly[j]+p.x*poly[j+1];if(Math.abs(a-b)>1e-7)intervals.add(new double[]{Math.min(a,b),Math.max(a,b)});}}}
        }
        var result=new ArrayList<Cut>();for(var group:groups.values()){
            var entries=new ArrayList<>(group.intervals.entrySet());for(int i=0;i<entries.size();i++)for(int j=i+1;j<entries.size();j++){
                var a=union(entries.get(i).getValue());var b=union(entries.get(j).getValue());int ai=0,bi=0;while(ai<a.size()&&bi<b.size()){double lo=Math.max(a.get(ai)[0],b.get(bi)[0]),hi=Math.min(a.get(ai)[1],b.get(bi)[1]);if(hi-lo>1e-6){var p=group.plane;result.add(new Cut(p.x*p.offset-p.y*lo,p.y*p.offset+p.x*lo,p.x*p.offset-p.y*hi,p.y*p.offset+p.x*hi,entries.get(i).getKey(),entries.get(j).getKey()));}if(a.get(ai)[1]<b.get(bi)[1])ai++;else bi++;}
            }
        }return List.copyOf(result);
    }
    private static final class LineGroup{final Plane plane;final Map<UUID,List<double[]>> intervals=new TreeMap<>();LineGroup(Plane p){plane=p;}}
    private static List<double[]> union(List<double[]> input){var sorted=new ArrayList<>(input);sorted.sort(Comparator.comparingDouble(a->a[0]));var out=new ArrayList<double[]>();for(var i:sorted)if(out.isEmpty()||i[0]>out.getLast()[1]+1e-6)out.add(i.clone());else out.getLast()[1]=Math.max(out.getLast()[1],i[1]);return out;}
    public static double[] clip(double[] polygon,Region region){var result=polygon;for(var p:region.planes){if(result.length<6)return new double[0];var next=new ArrayList<Double>();for(int i=0;i<result.length;i+=2){int j=(i+2)%result.length;double ax=result[i],ay=result[i+1],bx=result[j],by=result[j+1],da=p.distance(ax,ay),db=p.distance(bx,by);boolean a=da<=EPS,b=db<=EPS;if(a){next.add(ax);next.add(ay);}if(a!=b){double t=da/(da-db);next.add(ax+t*(bx-ax));next.add(ay+t*(by-ay));}}result=next.stream().mapToDouble(Double::doubleValue).toArray();}return result;}
    public static double area(double[] polygon){double a=0;for(int i=0;i<polygon.length;i+=2){int j=(i+2)%polygon.length;a+=polygon[i]*polygon[j+1]-polygon[j]*polygon[i+1];}return Math.abs(a)/2;}
}
