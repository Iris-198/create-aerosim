// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingSurface;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.Set;

/** 连续翼面的原生方块映射，可选绑定到轴承等可动机构。 */
public record SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,
                       java.util.UUID id,org.joml.Vector3dc geometryCenter,boolean reverseRootTip,double measuredThickness,aerocore.WingEnvelope envelope,WingLifecycle lifecycle,aerocore.WingEnvelope bodyEnvelope, boolean integrated) {
    public SailWing {positions=Set.copyOf(positions);geometryCenter=new org.joml.Vector3d(geometryCenter);}
    @Override public org.joml.Vector3dc geometryCenter(){return new org.joml.Vector3d(geometryCenter);}
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,java.util.UUID id,
                    org.joml.Vector3dc center,boolean reverse,double thickness,aerocore.WingEnvelope envelope,WingLifecycle lifecycle,aerocore.WingEnvelope bodyEnvelope) {
        this(surface,positions,leader,contraption,id,center,reverse,thickness,envelope,lifecycle,bodyEnvelope,contraption instanceof FlapCompatibility.SurfaceMotion);
    }
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption){
        this(surface,positions,leader,contraption,null,new org.joml.Vector3d());
    }
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,java.util.UUID id,org.joml.Vector3dc center){this(surface,positions,leader,contraption,id,center,false,0);}
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,java.util.UUID id,org.joml.Vector3dc center,boolean reverse){this(surface,positions,leader,contraption,id,center,reverse,0);}
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,java.util.UUID id,org.joml.Vector3dc center,boolean reverse,double thickness){this(surface,positions,leader,contraption,id,center,reverse,thickness,null);}
    public SailWing(WingSurface surface,Set<Long> positions,long leader,KinematicContraption contraption,java.util.UUID id,org.joml.Vector3dc center,boolean reverse,double thickness,aerocore.WingEnvelope envelope){this(surface,positions,leader,contraption,id,center,reverse,thickness,envelope,WingLifecycle.AUTOMATIC,null);}
    public SailWing withSurface(WingSurface value){return new SailWing(measuredThickness>0?value.withVisualThickness(measuredThickness):value,positions,leader,contraption,id,geometryCenter,reverseRootTip,measuredThickness,envelope,lifecycle,bodyEnvelope,integrated);}
    public SailWing translated(double x,double y,double z){
        var s=surface;var moved=s.withPlacement(s.x()+x,s.y()+y,s.z()+z,s.forwardX(),s.forwardY(),s.forwardZ(),s.nx(),s.ny(),s.nz(),s.spanX(),s.spanY(),s.spanZ());
        aerocore.WingEnvelope e=envelope;if(e!=null){var mesh=e.mesh();for(int i=0;i<mesh.vCount;i++){mesh.px[i]+=x;mesh.py[i]+=y;mesh.pz[i]+=z;}e=new aerocore.WingEnvelope(mesh);}
        return new SailWing(moved,positions,leader,contraption,id,geometryCenter,reverseRootTip,measuredThickness,e,lifecycle,bodyEnvelope,integrated);
    }
    public SailWing withRootTipReversed(boolean value){return new SailWing(surface,positions,leader,contraption,id,geometryCenter,value,measuredThickness,envelope,lifecycle,bodyEnvelope,integrated);}
    public SailWing withMeasuredThickness(double value){return new SailWing(surface.withVisualThickness(value),positions,leader,contraption,id,geometryCenter,reverseRootTip,value,envelope,lifecycle,bodyEnvelope,integrated);}
    public SailWing withLifecycle(WingLifecycle value){return new SailWing(surface,positions,leader,contraption,id,geometryCenter,reverseRootTip,measuredThickness,envelope,value,bodyEnvelope,integrated);}
    public SailWing withBody(aerocore.WingEnvelope value){return new SailWing(surface,positions,leader,contraption,id,geometryCenter,reverseRootTip,measuredThickness,envelope,lifecycle,value,integrated);}
    SailWing asIntegrated(Set<Long> members){return new SailWing(surface,members,leader,contraption,id,geometryCenter,reverseRootTip,measuredThickness,envelope,lifecycle,bodyEnvelope,true);}
    public boolean enabled(){return lifecycle.enabled();}
    public aerocore.skin.Mesh wingMesh(){return envelope==null||surface.symmetric()&&measuredThickness>0?surface.mesh():envelope.mesh();}
    public aerocore.skin.Mesh mesh(){return !enabled()&&bodyEnvelope!=null?bodyEnvelope.mesh():wingMesh();}
    public double centerOffset(){var s=surface;return (s.x()-geometryCenter.x())*s.spanX()+(s.y()-geometryCenter.y())*s.spanY()+(s.z()-geometryCenter.z())*s.spanZ();}
    private record Measures(aerocore.WingMeasurements measurements,aerocore.WingSections sections){}
    private static final java.util.Map<SailWing,Measures> MEASURES=java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private Measures measured(){return MEASURES.computeIfAbsent(this,w->{var m=aerocore.WingMeasurements.measure(surface.planform(),centerOffset(),reverseRootTip);return new Measures(m,aerocore.WingSections.measure(surface.planform(),centerOffset(),m));});}
    public aerocore.WingSections sections(){return measured().sections();}
    public aerocore.WingMeasurements measurements(){
        return measured().measurements();
    }
    /** 机构身份不依赖其当前姿态；未知类型仅在区域匹配无歧义时继承设置。 */
    public String scope(){
        return scope(contraption);
    }
    public static String scope(KinematicContraption contraption){
        if(contraption==null)return "static";
        if(contraption instanceof FlapCompatibility.SurfaceMotion flap)return flap.scope();
        if(contraption instanceof net.minecraft.world.entity.Entity e)return "entity:"+e.getUUID();
        if(contraption instanceof net.minecraft.world.level.block.entity.BlockEntity b)return "block:"+b.getBlockPos().asLong();
        return "moving:"+contraption.getClass().getName();
    }
    public Pose3d pose(float partial) {
        Pose3d pose=new Pose3d();
        if(contraption!=null)contraption.sable$getLocalPose(pose,partial);
        return pose;
    }
    /** 0..1 spans one 50 ms game tick, independently of the physics substep. */
    public org.joml.Vector3d localVelocity() {
        if(contraption==null)return new org.joml.Vector3d();
        var a=new org.joml.Vector3d(surface.x(),surface.y(),surface.z());
        var b=new org.joml.Vector3d(a);
        pose(0).transformPosition(a);pose(1).transformPosition(b);
        return b.sub(a).mul(20);
    }
    /** Direction and lever arm follow the current bearing pose. */
    public WingSurface transformed(Pose3d pose) {
        if(pose==null)return surface;
        var p=new org.joml.Vector3d(surface.x(),surface.y(),surface.z());
        var f=new org.joml.Vector3d(surface.forwardX(),surface.forwardY(),surface.forwardZ());
        var n=new org.joml.Vector3d(surface.nx(),surface.ny(),surface.nz());
        pose.transformPosition(p);pose.transformNormal(f);pose.transformNormal(n);
        return surface.withPlacement(p.x,p.y,p.z,f.x,f.y,f.z,n.x,n.y,n.z);
    }
}
