// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import aerocore.skin.*;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import java.util.*;

/** Frozen local mesh. Flight only transforms precompiled panel arrays; never extracts or joins a mesh. */
public final class MovingHull {
    public record Input(KinematicContraption contraption,Map<Long,BlockState> blocks,HullBlockGeometry source,Pose3d pose,Set<Long> enclosedProviders) {
        public Input(KinematicContraption c,Map<Long,BlockState> blocks,HullBlockGeometry source,Pose3d pose) {
            this(c,blocks,source,pose,Set.of());
        }
    }
    public final KinematicContraption contraption;
    public final UUID id;
    public final Map<Long,BlockState> blocks;
    public final Mesh mesh;
    Mesh containmentMesh;
    public final SkinSdf sdf;
    public final byte[] blob;
    final AeroCore.Geometry local;
    private volatile FlightSnapshot.Body current;
    private volatile FlightSnapshot.Body middle;
    private volatile boolean occluded;
    public final Pose3d fittedPose;
    public MovingHull(KinematicContraption c,Map<Long,BlockState> blocks,Mesh mesh){this(c,blocks,mesh,c.sable$getLocalPose(new Pose3d(),1));}
    MovingHull(KinematicContraption c,Map<Long,BlockState> blocks,Mesh mesh,Pose3d captured) {
        contraption=c;this.blocks=Map.copyOf(blocks);this.mesh=SkinCodec.decode(SkinCodec.encode(mesh));
        containmentMesh=this.mesh;fittedPose=new Pose3d(captured);sdf=new SkinSdf(this.mesh);blob=SkinCodec.encode(this.mesh);local=ShipFitter.toGeometry(this.mesh);
        id=UUID.nameUUIDFromBytes(("aerodynamics:contraption:"+SailWing.scope(c)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if(blob.length>524288)throw new IllegalArgumentException("动态蒙皮网络预算超限");
    }
    public static Input prepare(KinematicContraption c,Map<Long,BlockState> all,List<SailWing> wings,SailMode mode) {
        var nativeSails = NativePropeller.owns(c) ? NativePropeller.sails(c, all).keySet() : null;
        return prepare(c, all, wings, mode, nativeSails);
    }
    static Input prepare(KinematicContraption c, Map<Long,BlockState> all, List<SailWing> wings,
                         SailMode mode, Set<Long> nativeSails) {
        var source=new HullBlockGeometry();var getter=AssemblyBlocks.of(c,all);var owned=new HashSet<Long>();
        var claimed=new HashSet<Long>();
        for(var w:wings)if(FlapCompatibility.parent(w.contraption())==c){
            claimed.addAll(w.positions());
            if(w.enabled())owned.addAll(w.positions());
        }
        var enclosed=mode==SailMode.AERODYNAMICS && nativeSails==null
            ? ShipFitter.unclaimedProviders(all,c.sable$liftProviders().values(),claimed,owned)
            : Set.<Long>of();
        for(var e:new TreeMap<>(all).entrySet())if(pressureOwns(e.getKey(), e.getValue(), mode, owned, nativeSails)) {
            var pos=BlockPos.of(e.getKey());source.add(getter.getBlockState(pos),getter,pos,BlockPos.ZERO);
        }
        return new Input(c,Map.copyOf(all),source,c.sable$getLocalPose(new Pose3d(),1),enclosed);
    }
    static boolean pressureOwns(long key, BlockState state, SailMode mode, Set<Long> owned, Set<Long> nativeSails) {
        return ShipFitter.hullOwns(key, state, mode, owned)
            && (nativeSails == null || !nativeSails.contains(key) && !SailCompatibility.isProvider(state));
    }
    static MovingHull build(Input p,int budget,FitStyle style){return build(p,budget,style,RigidIslands.DEFAULT_CHILD_SPACING);}
    static MovingHull build(Input p,int budget,FitStyle style,double spacing) {var result=new MovingHull(p.contraption,p.blocks,SmallBodyBudget.fit(p.source,Math.clamp(budget,6,2000),style,spacing),p.pose);aerocore.skin.SourceFeatures.bake(result.local,p.source.boxes,p.source.solids,0,0,0);return result;}
    public Pose3d pose(double partial){return contraption.sable$getLocalPose(new Pose3d(),partial);}
    public byte[] visibleBlob(){return occluded?BodyInteraction.EMPTY:blob;}
    public boolean occluded(){return occluded;}
    void occluded(boolean value){occluded=value;}
    public static boolean internal(AeroRegistry.ShipAero ship,KinematicContraption c){for(var h:ship.movingHulls)if(h.contraption==c)return h.occluded;return false;}
    public static Mesh transformed(Mesh source,Pose3d pose){var m=new Mesh();m.append(source);var p=new Vector3d();for(int i=0;i<m.vCount;i++){p.set(m.px[i],m.py[i],m.pz[i]);pose.transformPosition(p);m.px[i]=p.x;m.py[i]=p.y;m.pz[i]=p.z;}return m;}
    public static boolean contains(SkinSdf outer,Mesh mesh,Pose3d pose){return IslandGeometry.contained(outer,mesh,pose,64);}
    /** Called at most once per server tick. No SDF, recognition, mesh codec, world scan or topology fit. */
    void tick(MassProperties mass) {
        if(!contraption.sable$isValid()||local.count==0||occluded){current=null;middle=null;return;}
        middle=sample(mass,0,.5);current=sample(mass,.5,1);
    }
    private FlightSnapshot.Body sample(MassProperties mass,double from,double to){
        Pose3d end=pose(to),start=pose(from);var raw=transformPanels(local,end);double frequency=20/(to-from);
        var body=AeroCore.atCenter(raw,mass.x()-raw.originX,mass.y()-raw.originY,mass.z()-raw.originZ);
        var q=new Quaterniond(end.orientation()).mul(new Quaterniond(start.orientation()).invert()).normalize();if(q.w<0)q.set(-q.x,-q.y,-q.z,-q.w);
        double n=Math.sqrt(q.x*q.x+q.y*q.y+q.z*q.z),angle=2*Math.atan2(n,q.w);
        var spin=n<1e-9?new Vector3d():new Vector3d(q.x,q.y,q.z).mul(angle*frequency/n);
        var point=new Vector3d(local.originX,local.originY,local.originZ);var previous=new Vector3d(point);start.transformPosition(previous);end.transformPosition(point);
        var velocity=new Vector3d(point).sub(previous).mul(frequency).sub(new Vector3d(spin).cross(new Vector3d(point).sub(mass.x(),mass.y(),mass.z())));
        return new FlightSnapshot.Body(body,velocity.x,velocity.y,velocity.z,spin.x,spin.y,spin.z);
    }
    public FlightSnapshot.Body snapshot(MassProperties mass){if(current==null&&!occluded)tick(mass);return current;}
    public FlightSnapshot.Body snapshot(MassProperties mass,double partial){
        // Server tick publishes both sample poses. The physics substep never rebuilds a panel array.
        return partial<=.5?middle:current;
    }
    boolean moving(){var b=current;return b!=null&&(Math.abs(b.vx())+Math.abs(b.vy())+Math.abs(b.vz())+Math.abs(b.wx())+Math.abs(b.wy())+Math.abs(b.wz())>1e-6);}
    public static AeroCore.Geometry transformPanels(AeroCore.Geometry source,Pose3d pose) {
        var out=new AeroCore.Geometry(source.count);var p=new Vector3d(source.originX,source.originY,source.originZ);pose.transformPosition(p);
        out.originX=p.x;out.originY=p.y;out.originZ=p.z;var normal=new Vector3d();var offset=new Vector3d();
        for(int i=0;i<source.count;i++) {
            normal.set(source.nx[i],source.ny[i],source.nz[i]);pose.transformNormal(normal);offset.set(source.cx[i],source.cy[i],source.cz[i]);pose.transformNormal(offset);
            out.add(normal.x,normal.y,normal.z,source.area[i],offset.x,offset.y,offset.z);out.quad[i]=source.quad[i];
            for(int k=0;k<3;k++){offset.set(source.quadrature[k*3][i],source.quadrature[k*3+1][i],source.quadrature[k*3+2][i]);pose.transformNormal(offset);out.quadrature[k*3][i]=(float)offset.x;out.quadrature[k*3+1][i]=(float)offset.y;out.quadrature[k*3+2][i]=(float)offset.z;}
        }
        out.compression=source.compression;out.areaRule=source.areaRule;
        out.pressureFrame=new FlowFrame(point(pose.transformPosition(new Vector3d())),
            point(pose.transformNormal(new Vector3d(1,0,0))),point(pose.transformNormal(new Vector3d(0,1,0))),
            point(pose.transformNormal(new Vector3d(0,0,1)))).compose(source.pressureFrame);
        out.planformArea=source.planformArea;out.sourceSharpness=source.sourceSharpness;
        if(source.sourceSharpness!=null){out.creaseX=new float[source.count];out.creaseY=new float[source.count];out.creaseZ=new float[source.count];for(int i=0;i<source.count;i++){normal.set(source.creaseX[i],source.creaseY[i],source.creaseZ[i]);pose.transformNormal(normal);out.creaseX[i]=(float)normal.x;out.creaseY[i]=(float)normal.y;out.creaseZ[i]=(float)normal.z;}}
        out.hullPressureModel=source.hullPressureModel;out.hullShapeAssist=source.hullShapeAssist;out.hullFormDragScale=source.hullFormDragScale;out.exposure=source.exposure;out.seamDrag=source.seamDrag;out.seamSuction=source.seamSuction;out.seamLeak=source.seamLeak;out.sRef=source.sRef;out.chord=source.chord;out.span=source.span;return out;
    }
    private static CompressionZones.Point point(Vector3d v){return new CompressionZones.Point(v.x,v.y,v.z);}
}
