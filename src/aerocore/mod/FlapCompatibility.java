// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingSurface;
import aerocore.WingPlanform;
import aerocore.WingProfile;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.api.physics.mass.MassTracker;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.companion.math.*;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Quaterniond;
import org.joml.Matrix3d;
import java.lang.reflect.*;
import java.util.*;

/** Optional control-surface ABIs. World/reflection reads happen during capture or the server tick only. */
public final class FlapCompatibility {
    private FlapCompatibility(){}
    private static final Map<AeroRegistry.ShipAero,Boolean> INTEGRATED=Collections.synchronizedMap(new WeakHashMap<>());
    static void publish(AeroRegistry.ShipAero ship,boolean enabled){INTEGRATED.put(ship,enabled);}
    public static boolean managesIntegrated(ServerSubLevel sub){
        var ship=sub==null?null:AeroRegistry.peek(sub.getUniqueId());if(ship==null)return false;
        synchronized(ship){return managed(sub)&&INTEGRATED.getOrDefault(ship,true);}
    }
    static Map<Long,BlockState> withoutIntegrated(Map<Long,BlockState> blocks){
        var result=new HashMap<>(blocks);result.entrySet().removeIf(e->isIntegratedSail(e.getValue()));return result;
    }
    private static final Map<Object,Object> NATIVE_CONFIGS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final ClassValue<Map<String,Method>> METHODS=new ClassValue<>(){
        protected Map<String,Method> computeValue(Class<?> type){
            var out=new HashMap<String,Method>();
            for(var m:type.getMethods())if(m.trySetAccessible())out.putIfAbsent(m.getName()+"/"+m.getParameterCount(),m);
            for(Class<?> c=type;c!=null;c=c.getSuperclass())for(var m:c.getDeclaredMethods())if(m.trySetAccessible())out.putIfAbsent(m.getName()+"/"+m.getParameterCount(),m);
            return out;
        }
    };
    private static final ClassValue<Map<String,Field>> FIELDS=new ClassValue<>(){
        protected Map<String,Field> computeValue(Class<?> type){var out=new HashMap<String,Field>();for(Class<?> c=type;c!=null;c=c.getSuperclass())for(var f:c.getDeclaredFields())if(f.trySetAccessible())out.putIfAbsent(f.getName(),f);return out;}
    };
    static Object call(Object o,String name,Object... args){
        if(o==null)return null;var m=METHODS.get(o.getClass()).get(name+"/"+args.length);if(m==null)return null;
        try{return m.invoke(o,args);}catch(ReflectiveOperationException|RuntimeException e){return null;}
    }
    static Object field(Object o,String name){if(o==null)return null;var f=FIELDS.get(o.getClass()).get(name);if(f==null)return null;try{return f.get(o);}catch(ReflectiveOperationException e){return null;}}
    private static double number(Object o,double fallback){return o instanceof Number n&&Double.isFinite(n.doubleValue())?n.doubleValue():fallback;}
    private static Vector3d vector(Object o){if(o instanceof Vector3dc v)return new Vector3d(v);if(o instanceof Vec3 v)return new Vector3d(v.x,v.y,v.z);return null;}
    private static Vector3d direction(Direction d){return new Vector3d(d.getStepX(),d.getStepY(),d.getStepZ());}
    static boolean synaxis(Object o){return o!=null&&o.getClass().getName().equals("com.verr1.synaxis.content.blocks.flap.CompactFlapBlockEntity");}
    static boolean fcc(Object o){return o!=null&&METHODS.get(o.getClass()).containsKey("sampleFCCFlapGeometry/1");}
    static boolean compactBearing(Object o){return o!=null&&o.getClass().getName().startsWith("dev.qwxon.compactflap.");}
    /** Never persist a replacement LEGACY setting. Native aerodynamics resumes when our controller stops. */
    public static Object nativeConfig(Object owner,Object config){
        if(!owns(owner))return config;
        return withoutNativeAero(config);
    }
    static Object withoutNativeAero(Object config){
        if(config==null||!config.getClass().isRecord())return config;
        var cached=NATIVE_CONFIGS.get(config);if(cached!=null)return cached;
        try{var parts=config.getClass().getRecordComponents();var types=new Class<?>[parts.length];var values=new Object[parts.length];
            for(int i=0;i<parts.length;i++){var p=parts[i];types[i]=p.getType();values[i]=switch(p.getName()){case "lift","drag"->0.0;case "legacyAerodynamics"->false;default->p.getAccessor().invoke(config);};}
            var replacement=config.getClass().getConstructor(types).newInstance(values);NATIVE_CONFIGS.put(config,replacement);return replacement;
        }catch(ReflectiveOperationException|RuntimeException e){return config;}
    }
    public static boolean managed(ServerSubLevel sub){var ship=sub==null?null:AeroRegistry.peek(sub.getUniqueId());return ship!=null&&ship.geometry!=null&&ship.logic.aeroEnabled()&&ship.sailMode==SailMode.AERODYNAMICS&&ship.controller!=null&&!ship.controller.isRemoved();}
    public static boolean owns(Object owner){
        if(!(owner instanceof BlockEntity be)||be.getLevel()==null)return false;
        var sub=Sable.HELPER.getContaining(be.getLevel(),be.getBlockPos());
        if(!(sub instanceof ServerSubLevel server)||!managed(server))return false;
        var ship=AeroRegistry.peek(server.getUniqueId());
        synchronized(ship){for(var w:ship.wings)if(w.contraption() instanceof SurfaceMotion m&&m.owner==owner)return true;}
        return false;
    }
    static Object controller(KinematicContraption c){Object o=call(c,"getController");return o==null?field(c,"controller"):o;}
    static KinematicContraption moved(Object owner){
        Object value=call(owner,"getMovedContraption");if(!(value instanceof KinematicContraption))value=field(owner,"physicalWing");
        return value instanceof KinematicContraption c&&c.sable$isValid()?c:null;
    }
    static boolean nativeIntegrated(BlockState state){
        if(isIntegratedSail(state))return true;
        var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id.getNamespace().equals("synaxis")&&id.getPath().equals("compact_flap");
    }
    public static boolean isIntegratedSail(BlockState state){return state!=null&&state.getBlock().getClass().getName().equals("ace.flight.block.IntegratedSailBlock");}

    record Surface(long local,Vector3d center,Vector3d normal,Vector3d span,double chord,double width,double thickness){}
    private static Surface synaxisSurface(Object owner){
        Object config=field(owner,"physicsConfig");
        Vector3d normal=vector(call(config,"baseNormalLocal")),span=vector(call(config,"angleAxisLocal")),tiltAxis=vector(call(config,"tiltAxisLocal"));
        if(normal==null||span==null||tiltAxis==null){
            Object d=call(owner,"getDirection"),left=call(owner,"leftDirection");if(!(d instanceof Direction facing)||!(left instanceof Direction l))return null;
            span=direction(facing);tiltAxis=direction(l);normal=facing==Direction.UP?new Vector3d(0,0,1):facing==Direction.DOWN?new Vector3d(0,0,-1):new Vector3d(0,1,0);
        }
        // CURRENT_ANGLE includes the native offset. CURRENT_TILT/TILT are actual runtime angles, never targets.
        double angle=number(call(owner,"currentFlapAngle"),number(call(owner,"angle"),0)+number(call(owner,"offset"),0));
        double tilt=number(call(owner,"currentFlapTilt"),number(call(owner,"tilt"),0));
        normal.rotateAxis(Math.toRadians(angle),span.x,span.y,span.z).rotateAxis(Math.toRadians(tilt),tiltAxis.x,tiltAxis.y,tiltAxis.z).normalize();
        span.rotateAxis(Math.toRadians(tilt),tiltAxis.x,tiltAxis.y,tiltAxis.z).normalize();
        Vector3d center=vector(call(config,"flapCenterLocal"));
        if(center==null&&owner instanceof BlockEntity b)center=new Vector3d(b.getBlockPos().getX()+.5,b.getBlockPos().getY()+.5,b.getBlockPos().getZ()+.5);
        double width=Math.clamp(number(call(owner,"flapWidth"),1),.25,1);
        if(center==null)return null;
        return new Surface(owner instanceof BlockEntity b?b.getBlockPos().asLong():0,center,normal,span,width,.875,.125);
    }
    static List<Surface> surfaces(Object owner,double partial){
        var result=new ArrayList<Surface>();
        // The Synaxis base must be exactly one sail, even if FCC returns it in its surface list as well.
        if(synaxis(owner)){var s=synaxisSurface(owner);if(s!=null)result.add(s);}
        Object geometry=call(owner,"sampleFCCFlapGeometry",partial);
        if(geometry==null)return result;
        Object values=call(geometry,"surfaces");if(!(values instanceof List<?> list))return result;
        Vector3d axis=vector(call(geometry,"rotationAxis"));
        for(Object value:list){
            Object p=call(value,"localPos");if(!(p instanceof BlockPos pos))continue;
            if(synaxis(owner)&&owner instanceof BlockEntity b&&pos.equals(b.getBlockPos()))continue;
            var center=vector(call(value,"worldCenter"));var normal=vector(call(value,"worldNormal"));
            if(center==null||normal==null||!center.isFinite()||normal.lengthSquared()<1e-10)continue;
            normal.normalize();var span=axis==null?new Vector3d(0,0,1):new Vector3d(axis);span.fma(-span.dot(normal),normal);
            if(span.lengthSquared()<.01)span=new Vector3d(1,0,0).cross(normal);
            if(span.lengthSquared()<.01)span=new Vector3d(0,0,1).cross(normal);
            double area=number(call(value,"area"),1),width=number(call(value,"width"),1);
            if(area<=0||width<=0)continue;
            result.add(new Surface(pos.asLong(),center,normal,span.normalize(),Math.clamp(area/width,.0625,32),Math.clamp(width,.0625,32),.125));
        }
        return result;
    }

    /** Adds only API surfaces not already represented by an actual moving sail. */
    static Set<Long> capture(ServerSubLevel sub,Map<Long,BlockState> all,List<SailWing> wings,WingProfile profile){return capture(sub,all,wings,profile,true);}
    static Set<Long> capture(ServerSubLevel sub,Map<Long,BlockState> all,List<SailWing> wings,WingProfile profile,boolean enabled){
        var holes=new HashSet<Long>();var owners=new LinkedHashSet<Object>();
        for(var c:sub.getPlot().getContraptions()){if(NativePropeller.owns(c))continue;var o=controller(c);if(fcc(o)||synaxis(o)||compactBearing(o))owners.add(o);}
        for(var e:all.entrySet()){
            var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock());
            if(id.getNamespace().equals("synaxis")&&id.getPath().equals("compact_flap")||id.getNamespace().equals("compactflap")||id.getNamespace().equals("create_flight_control")){
                Object o=sub.getLevel().getBlockEntity(BlockPos.of(e.getKey()));if(fcc(o)||synaxis(o)||compactBearing(o))owners.add(o);
            }
        }
        Set<Long> exposed = owners.isEmpty() ? Set.of() : WingRecognition.exterior(all);
        for(Object owner:owners){
            if(owner instanceof BlockEntity be&&(be.isRemoved()||be.getLevel()!=null&&be.getLevel()!=sub.getLevel()||!all.containsKey(be.getBlockPos().asLong())))continue;
            var ownerParent=moved(owner);if(ownerParent!=null&&NativePropeller.owns(ownerParent))continue;
            if(ownerParent!=null&&!sub.getPlot().getContraptions().contains(ownerParent))continue;
            var samples=surfaces(owner,1);var parent=moved(owner);
            var blocks = parent == null ? Map.<Long,BlockState>of() : ShipFitter.readMovingBlocks(parent);
            for(var s:samples){
                boolean base=synaxis(owner)&&owner instanceof BlockEntity b&&b.getBlockPos().asLong()==s.local;
                if(base)holes.add(s.local);
                if(!enabled || base && !exposed.contains(s.local))continue;
                if (!base && parent != null && SailCompatibility.isSail(blocks.get(s.local))) continue;
                boolean exists=false;
                if(!base&&parent!=null)for(var w:wings)if(w.contraption()==parent&&w.positions().contains(s.local)){exists=true;break;}
                if(exists)continue;
                var motion=new SurfaceMotion(owner,parent,s,base);
                var shape=new WingSurface(0,0,0,1,0,0,0,0,1,0,1,0,profile,WingPlanform.rectangle(s.chord,s.width),s.thickness);
                var scope=motion.scope();
                var wing=new SailWing(shape,Set.of(s.local),s.local,motion,UUID.nameUUIDFromBytes(scope.getBytes(java.nio.charset.StandardCharsets.UTF_8)),new Vector3d()).withMeasuredThickness(s.thickness);
                wings.add(wing);
            }
        }
        return holes;
    }
    static void tick(){
        for(var ship:AeroRegistry.all())if(managed(ship.subLevel)){
            var sampled=new IdentityHashMap<Object,List<Surface>>();
            for(var w:ship.wings)if(w.contraption() instanceof SurfaceMotion m){
                var values=sampled.computeIfAbsent(m.owner,o->surfaces(o,1));m.update(values);
                if(m.geometryChanged&&!ship.fitRequested){AeroEvents.scheduleRebuild(ship);m.geometryChanged=false;}
            }
        }
    }
    static KinematicContraption parent(KinematicContraption c){return c instanceof SurfaceMotion m?m.parent:c;}

    static Pose3d neutral(KinematicContraption c) {
        if (c == null) return new Pose3d();
        if (c instanceof SurfaceMotion motion) return new Pose3d(motion.neutral);
        var pose = c.sable$getLocalPose(new Pose3d(), 1);
        if (c instanceof com.simibubi.create.content.contraptions.ControlledContraptionEntity bearing && bearing.getRotationAxis() != null) {
            double angle = -Math.toRadians(bearing.getAngle(1));
            var axis = bearing.getRotationAxis();
            pose.orientation().rotateAxis(angle, axis == Direction.Axis.X ? 1 : 0, axis == Direction.Axis.Y ? 1 : 0, axis == Direction.Axis.Z ? 1 : 0);
        }
        return pose;
    }
    /** Cached rigid frame; physics substeps and overlays perform no reflection, world access or refits. */
    public static final class SurfaceMotion implements KinematicContraption {
        final Object owner;final KinematicContraption parent;final long local;final boolean base;
        final double chord,width;private final Pose3d captured, neutral;private volatile Pose3d start,end;private volatile boolean valid=true;boolean geometryChanged;
        SurfaceMotion(Object owner,KinematicContraption parent,Surface s,boolean base){this.owner=owner;this.parent=parent;local=s.local;this.base=base;chord=s.chord;width=s.width;start=end=frame(s);captured=new Pose3d(end);
            if (parent != null) neutral=BodyInteraction.compose(FlapCompatibility.neutral(parent),BodyInteraction.relative(parent.sable$getLocalPose(new Pose3d(),1),captured));
            else if (base && vector(call(field(owner,"physicsConfig"),"baseNormalLocal")) != null) {
                var n = vector(call(field(owner,"physicsConfig"),"baseNormalLocal"));
                var axis = vector(call(field(owner,"physicsConfig"),"angleAxisLocal"));
                neutral = axis == null ? new Pose3d(captured) : frame(new Surface(local,s.center,n,axis,chord,width,s.thickness));
            } else neutral = new Pose3d(captured);
        }
        Pose3d capturedPose(){return new Pose3d(captured);}
        String scope(){return "flap:"+(owner instanceof BlockEntity b?b.getBlockPos().asLong():owner.getClass().getName())+":"+local;}
        void update(List<Surface> values){for(var s:values)if(s.local==local){start=end;end=frame(s);valid=true;geometryChanged=Math.abs(chord-s.chord)>1e-6||Math.abs(width-s.width)>1e-6;return;}valid=false;}
        static Pose3d frame(Surface s){var up=new Vector3d(s.normal).normalize();var z=new Vector3d(s.span).fma(-s.span.dot(up),up).normalize();var x=new Vector3d(up).cross(z).normalize();var pose=new Pose3d();pose.position().set(s.center);pose.orientation().setFromNormalized(new Matrix3d().setColumn(0,x).setColumn(1,up).setColumn(2,z));return pose;}
        public Pose3d sable$getLocalPose(Pose3d target,double p){var a=start;var b=end;target.set(a);target.position().lerp(b.position(),p);target.orientation().slerp(b.orientation(),p);return target;}
        public void sable$getLocalBounds(BoundingBox3i bounds){}
        public BlockGetter sable$blockGetter(){return net.minecraft.world.level.EmptyBlockGetter.INSTANCE;}
        public MassTracker sable$getMassTracker(){return parent==null?null:parent.sable$getMassTracker();}
        public Vector3dc sable$getPosition(double p){return sable$getLocalPose(new Pose3d(),p).position();}
        public Quaterniond sable$getOrientation(double p){return sable$getLocalPose(new Pose3d(),p).orientation();}
        public Map<BlockPos,LiftProviderContext> sable$liftProviders(){return Map.of();}
        public dev.ryanhcode.sable.physics.floating_block.FloatingClusterContainer sable$getFloatingClusterContainer(){return null;}
        public boolean sable$shouldCollide(){return false;}
        public boolean sable$isValid(){return valid&&(!(owner instanceof BlockEntity b)||!b.isRemoved())&&(parent==null||parent.sable$isValid());}
    }
}
