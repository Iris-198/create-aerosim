// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import net.minecraft.nbt.*;
import java.util.*;

/** 切线保存在机构局部平面坐标中，改变弦向或机头不会移动人工切口。 */
public final class WingEditing {
    private WingEditing(){}
    public record Frame(int axis,double originA,double originB,WingPartition partition){
        public Frame{if(axis<0||axis>2||!Double.isFinite(originA)||!Double.isFinite(originB))throw new IllegalArgumentException("invalid partition frame");}
        public double[] point(SailWing w,double c,double s){var surface=w.surface();int a=(axis+1)%3,b=(axis+2)%3;return new double[]{position(surface,a)-originA+forward(surface,a)*c+span(surface,a)*s,position(surface,b)-originB+forward(surface,b)*c+span(surface,b)*s};}
        public WingPlanform shape(SailWing w){var s=w.surface();int a=(axis+1)%3,b=(axis+2)%3;return s.planform().transform(forward(s,a),span(s,a),forward(s,b),span(s,b),position(s,a)-originA,position(s,b)-originB);}
        public boolean compatible(SailWing w){return axis==WingEditing.axis(w);}
        public WingPartition inSurface(SailWing w){var s=w.surface();int a=(axis+1)%3,b=(axis+2)%3;var cells=new ArrayList<WingPartition.Cell>();
            for(var cell:partition.cells()){var regions=new ArrayList<WingPartition.Region>();for(var region:cell.regions()){var planes=new ArrayList<WingPartition.Plane>();for(var p:region.planes())planes.add(new WingPartition.Plane(p.x()*forward(s,a)+p.y()*forward(s,b),p.x()*span(s,a)+p.y()*span(s,b),p.offset()-p.x()*(position(s,a)-originA)-p.y()*(position(s,b)-originB)));regions.add(new WingPartition.Region(planes));}cells.add(new WingPartition.Cell(cell.id(),regions,cell.parameters()));}return new WingPartition(cells);
        }
    }
    private static int axis(SailWing w){var s=w.surface();return Math.abs(s.nx())>.9?0:Math.abs(s.ny())>.9?1:2;}
    private static double position(WingSurface s,int a){return a==0?s.x():a==1?s.y():s.z();}
    private static double forward(WingSurface s,int a){return a==0?s.forwardX():a==1?s.forwardY():s.forwardZ();}
    private static double span(WingSurface s,int a){return a==0?s.spanX():a==1?s.spanY():s.spanZ();}
    public static Frame initial(SailWing w){int axis=axis(w);UUID id=w.id()==null?UUID.nameUUIDFromBytes((w.scope()+":"+w.leader()).getBytes(java.nio.charset.StandardCharsets.UTF_8)):w.id();return new Frame(axis,position(w.surface(),(axis+1)%3),position(w.surface(),(axis+2)%3),new WingPartition(List.of(new WingPartition.Cell(id,List.of(new WingPartition.Region(List.of()))))));}
    public static CompoundTag save(Frame f){var tag=new CompoundTag();tag.putInt("Format",3);tag.putInt("Axis",f.axis);tag.putDouble("OriginA",f.originA);tag.putDouble("OriginB",f.originB);var cells=new ListTag();for(var c:f.partition.cells()){var cell=new CompoundTag();cell.putUUID("Id",c.id());var param=c.parameters();cell.putInt("Profile",param.profile());cell.putInt("Symmetry",param.symmetry());cell.putDouble("LiftScale",param.liftScale());cell.putDouble("DragScale",param.dragScale());cell.put("Fit",WingFitCodec.save(param.fit()));var regions=new ListTag();for(var r:c.regions()){var planes=new ListTag();for(var p:r.planes()){var plane=new ListTag();plane.add(DoubleTag.valueOf(p.x()));plane.add(DoubleTag.valueOf(p.y()));plane.add(DoubleTag.valueOf(p.offset()));planes.add(plane);}regions.add(planes);}cell.put("Regions",regions);cells.add(cell);}tag.put("Cells",cells);return tag;}
    public static Frame load(CompoundTag tag){
        if(tag.getInt("Format")<1||tag.getInt("Format")>3)throw new IllegalArgumentException("unsupported partition format");var cells=tag.getList("Cells",Tag.TAG_COMPOUND);if(cells.isEmpty()||cells.size()>WingPartition.MAX_CELLS)throw new IllegalArgumentException("invalid cells");var out=new ArrayList<WingPartition.Cell>();
        for(int i=0;i<cells.size();i++){var c=cells.getCompound(i);if(!c.hasUUID("Id"))throw new IllegalArgumentException("invalid cell id");var regionTags=c.getList("Regions",Tag.TAG_LIST);if(regionTags.isEmpty()||regionTags.size()>WingPartition.MAX_REGIONS)throw new IllegalArgumentException("invalid regions");var regions=new ArrayList<WingPartition.Region>();
            for(var r:regionTags){var planeTags=(ListTag)r;if(planeTags.size()>WingPartition.MAX_PLANES)throw new IllegalArgumentException("invalid planes");var planes=new ArrayList<WingPartition.Plane>();for(var p:planeTags){if(!(p instanceof ListTag plane)||plane.size()!=3||plane.getElementType()!=Tag.TAG_DOUBLE)throw new IllegalArgumentException("invalid plane");planes.add(new WingPartition.Plane(plane.getDouble(0),plane.getDouble(1),plane.getDouble(2)));}regions.add(new WingPartition.Region(planes));}out.add(new WingPartition.Cell(c.getUUID("Id"),regions,tag.getInt("Format")==1?WingPartition.Parameters.INHERIT:new WingPartition.Parameters(c.getInt("Profile"),c.getInt("Symmetry"),c.getDouble("LiftScale"),c.getDouble("DragScale"),WingFitCodec.load(c.getCompound("Fit")))));
        }return new Frame(tag.getInt("Axis"),tag.getDouble("OriginA"),tag.getDouble("OriginB"),new WingPartition(out));
    }
}
