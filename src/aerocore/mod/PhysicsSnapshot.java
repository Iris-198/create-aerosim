// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.FlightSnapshot;
import aerocore.MassProperties;
import aerocore.PhysicsSettings;
import aerocore.WingAerodynamics;
import aerocore.WingSurface;
import aerocore.skin.Mesh;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

public final class PhysicsSnapshot {
   private PhysicsSnapshot() {
   }

   public static MassProperties mass(ServerSubLevel sub, AeroCore.Geometry fallback) {
      PhysicsSnapshot.MassRead read = readMass(sub, fallback);
      return read == null ? null : read.properties();
   }

   public static PhysicsSnapshot.MassRead readMass(ServerSubLevel sub, AeroCore.Geometry fallback) {
      MassData tracker = sub.getMassTracker();
      if (tracker == null) {
         return null;
      } else {
         double mass = tracker.getMass();
         Vector3dc center = tracker.getCenterOfMass();
         Matrix3dc tensor = tracker.getInertiaTensor();
         if (tensor == null) {
            return null;
         } else {
            boolean missing = center == null || !center.isFinite();
            if (missing && fallback == null) {
               return null;
            } else {
               Vector3d cg = !missing
                  ? new Vector3d(center)
                  : new Vector3d(fallback.cgX + fallback.originX, fallback.cgY + fallback.originY, fallback.cgZ + fallback.originZ);
               Matrix3d i = new Matrix3d(tensor);
               MassProperties snapshot = new MassProperties(
                  mass, cg.x, cg.y, cg.z, i.m00(), i.m11(), i.m22(), (i.m01() + i.m10()) * 0.5, (i.m02() + i.m20()) * 0.5, (i.m12() + i.m21()) * 0.5
               );
               return snapshot.valid() ? new PhysicsSnapshot.MassRead(snapshot, missing) : null;
            }
         }
      }
   }

   public static FlightSnapshot capture(AeroRegistry.ShipAero ship, ServerSubLevel sub, AeroCore.Flow flow, Vector3dc worldOmega, PhysicsSettings settings) {
      AeroCore.Geometry g = ship.geometry;
      MassProperties mass = mass(sub, g);
      return mass == null ? null : capture(ship, sub, flow, worldOmega, settings, mass);
   }

   public static FlightSnapshot capture(
      AeroRegistry.ShipAero ship, ServerSubLevel sub, AeroCore.Flow flow, Vector3dc worldOmega, PhysicsSettings settings, MassProperties mass
   ) {
      return capture(ship,sub,flow,worldOmega,settings,mass,1);
   }
   public static FlightSnapshot capture(AeroRegistry.ShipAero ship,ServerSubLevel sub,AeroCore.Flow flow,Vector3dc worldOmega,PhysicsSettings settings,MassProperties mass,double partial){
      AeroCore.Geometry g;
      List<SailWing> definitions;
      synchronized (ship) {
         g = ship.geometry;
         definitions = ship.wings;
      }

      if (g == null) {
         return null;
      } else {
         AeroCore.Geometry geometry = AeroCore.atCenter(g, mass.x() - g.originX, mass.y() - g.originY, mass.z() - g.originZ);
         geometry.hullPressureModel=true;
         geometry.hullShapeAssist=ship.controller==null?1:ship.controller.wingSettings().hullShapeAssist();
         geometry.hullFormDragScale=AeroConfig.INSTANCE.hullFormDragScale.get();
         if(ship.occluded){geometry=new AeroCore.Geometry(0);geometry.cgX=mass.x();geometry.cgY=mass.y();geometry.cgZ=mass.z();geometry.sRef=0;}
         WingSettings wingSettings = ship.controller == null ? null : ship.settings();
         AeroEnvironment.Sample environment = ship.environment;
         boolean environmentValid = environment != null
            && environment.geometry() == g
            && wingSettings != null
            && environment.revision() == wingSettings.revision();
         if (environmentValid&&!ship.occluded) {
            geometry.exposure = environment.exposure();
         }

         Vector3d omega = new Vector3d(worldOmega);
         sub.logicalPose().transformNormalInverse(omega);

         if(settings.solver()==0){
            var air=Atmosphere.sample(sub.getLevel(),sub.logicalPose().position());
            var owner=ship.managedBy==null?sub.getUniqueId():ship.managedBy;
            settings=settings.withMode(PhysicsLod.mode(owner),air.temperature(),air.pressureRatio());
         }
         var relations=WingRelations.links(ship);var indices=new java.util.IdentityHashMap<SailWing,Integer>();
         ArrayList<FlightSnapshot.Wing> wings = new ArrayList<>();
         ArrayList<FlightSnapshot.Body> bodies = new ArrayList<>();
         double area = 0.0;
         double chordArea = 0.0;
         double span = 0.0;
         BodyConstraints.RotorJoint joint = null;
         boolean checkedJoint = false;

         for (SailWing wing : definitions) {
            if(ship.buriedWings.contains(wing)||ship.occluded&&wing.contraption()==null)continue;
            if(wing.contraption()!=null&&NativePropeller.owns(wing.contraption()))continue;
            if (wing.contraption() == null || wing.contraption().sable$isValid() && !MovingHull.internal(ship,wing.contraption())) {
               Pose3d end = wing.contraption() == null ? null : wing.pose((float)partial);
               if (wing.enabled()) {
                  WingSurface surface = wingSettings == null ? wing.transformed(end) : wing.withSurface(wingSettings.fittedSurface(wing)).transformed(end);
                  boolean bladeMode=wingSettings!=null&&wingSettings.mode(wing)==WingMode.BLADE&&!wingSettings.control(wing);
                  if(bladeMode&&end==null&&!checkedJoint){
                     joint=BodyConstraints.rotorJoint(sub,worldOmega);
                     checkedJoint=true;
                  }
                  var rotor=bladeMode?RotorMotion.identify(sub,wing,surface,partial,joint):null;
                  boolean blade=rotor!=null;
                  if(blade){
                     var hub=rotor.hub();
                     var axis=rotor.axis();
                     double collective=PitchControllerBlockEntity.collective(sub.getLevel(),new Vector3d(hub.x(),hub.y(),hub.z()),new Vector3d(axis.x(),axis.y(),axis.z()));
                     surface=surface.withInstallation(surface.pitch()+collective,surface.roll());
                     if(end==null && partial!=1)surface=RotorMotion.phase(surface,rotor,(partial-1)*.05);
                  }
                  Vector3d offset = new Vector3d(surface.x() - mass.x(), surface.y() - mass.y(), surface.z() - mass.z());
                  Vector3d extra = new Vector3d(omega).cross(offset);
                  double startPartial=Math.max(0,partial-.5),sampleDuration=(partial-startPartial)*.05;
                  var relativeSpin=BladeGeometry.motionOmega(wing,startPartial,partial);
                  if (end != null) {
                     var start=wing.pose((float)startPartial);
                     var pivotVelocity=new Vector3d(end.position()).sub(start.position()).mul(1/Math.max(.0001,sampleDuration));
                     var radial=new Vector3d(surface.x(),surface.y(),surface.z()).sub(end.position());
                     extra.add(pivotVelocity).add(new Vector3d(relativeSpin).cross(radial));
                  }

                  if(settings.simulation()){
                     double localSpeed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
                     Vector3d wash=BodyInteraction.wash(ship,new Vector3d(surface.x(),surface.y(),surface.z()),localSpeed);
                     var lag=ship.unsteady.lagDownwash(wing.id()==null?wing.leader():wing.id(),wash.x,wash.y,wash.z,sampleDuration,surface.chord(),localSpeed);
                     extra.add(lag[0],lag[1],lag[2]);
                  }
                  AeroEnvironment.WingSample sampled = environmentValid ? environment.wings().get(wing) : null;
                  WingAerodynamics.Domain domain = sampled != null
                     ? sampled.domain()
                     : (wingSettings != null ? wingSettings.domain(wing) : WingAerodynamics.compileUncut(surface,0,false,false));
                  // Ordinary wings store relative spin; FlightSnapshot adds the parent spin once.
                  var spin=blade?new Vector3d(omega).add(relativeSpin):relativeSpin;
                  indices.put(wing,wings.size());
                  wings.add(new FlightSnapshot.Wing(surface, extra.x, extra.y, extra.z, domain, sampled == null ? Double.POSITIVE_INFINITY : sampled.height(),spin.x,spin.y,spin.z,blade).withRotor(rotor));
                  double a = surface.area();
                  area += a;
                  chordArea += a * surface.chord();
                  span = Math.max(span, surface.span());
               }
            }
         }

         for(var entry:indices.entrySet()){
            var wing=entry.getKey();int local=entry.getValue(),original=definitions.indexOf(wing),parent=relations.parent()[original];
            Integer parentIndex=parent<0?null:indices.get(definitions.get(parent));
            var role=ship.assemblyWings.get(wing);
            boolean trailing=parent>=0&&parent!=original||role!=null&&role.parentWing()!=null&&role.parentWing()!=wing;
            boolean control=wingSettings!=null&&wingSettings.control(wing)||trailing;
            var sample=wings.get(local).withTopology(parentIndex==null?-1:parentIndex,relations.tips()[original],control,wing.id()==null?wing.leader():wing.id());
            wings.set(local,control?ControlSurfaceBinding.attach(sample,ship,wing,role,trailing):sample);
         }
         // Disabled/hidden controls must not suppress the parent's own induced drag.
         for(int i=0;i<wings.size();i++)if(wings.get(i).group()==i){boolean child=false;for(int j=0;j<wings.size();j++)if(j!=i&&wings.get(j).group()==i)child=true;if(!child)wings.set(i,wings.get(i).withTopology(-1,wings.get(i).tipMask(),wings.get(i).control(),wings.get(i).identity()));}
         for(var entry:indices.entrySet()){var role=ship.assemblyWings.get(entry.getKey());if(role!=null){int i=entry.getValue();var old=wings.get(i);wings.set(i,role.load()!=null?old.withExternal(role.load(),role.tips()):old.withTopology(old.group(),role.tips(),old.control(),old.identity()));}}
         var blades=new java.util.IdentityHashMap<Object,Integer>();
         for(var entry:indices.entrySet())if(wings.get(entry.getValue()).rotor()!=null){
            var c=entry.getKey().contraption();
            blades.merge(c==null?sub:c,1,Integer::sum);
         }
         for(var entry:indices.entrySet()){
            int i=entry.getValue();
            var sample=wings.get(i);
            if(sample.rotor()==null)continue;
            var c=entry.getKey().contraption();
            wings.set(i,sample.withRotor(sample.rotor().withBlades(blades.get(c==null?sub:c))));
         }
         ship.unsteady.retain(wings.stream().map(FlightSnapshot.Wing::identity).toList());
         for(var moving:ship.movingHulls)if(moving.mesh.tCount>0&&!moving.occluded()&&moving.contraption.sable$isValid()){var snapshot=moving.snapshot(mass,partial);if(snapshot!=null){snapshot.geometry().hullPressureModel=true;snapshot.geometry().hullShapeAssist=ship.controller==null?1:ship.controller.wingSettings().hullShapeAssist();snapshot.geometry().hullFormDragScale=AeroConfig.INSTANCE.hullFormDragScale.get();bodies.add(snapshot);}}

         if (area > 0.0) {
            geometry.sRef = area;
            geometry.chord = chordArea / area;
            geometry.span = span;
         } else if (!bodies.isEmpty()) {
            if (geometry.count == 0) {
               geometry.sRef = 0.0;
            }

            double weighted = geometry.sRef * geometry.chord;

            for (FlightSnapshot.Body b : bodies) {
               weighted += b.geometry().sRef * b.geometry().chord;
               geometry.sRef = geometry.sRef + b.geometry().sRef;
               geometry.span = Math.max(geometry.span, b.geometry().span);
            }

            geometry.chord = weighted / Math.max(0.001, geometry.sRef);
         }
         if(area==0&&geometry.planformArea>0)geometry.sRef=geometry.planformArea;

         return new FlightSnapshot(geometry, flow, omega.x, omega.y, omega.z, mass, settings, wings, bodies).withMemory(ship.unsteady);
      }
   }

   public static PhysicsSettings settings() {
      AeroConfig c = AeroConfig.INSTANCE;
      return new PhysicsSettings(
         (Double)c.friction.get(),
         (Double)c.stallRetention.get(),
         (Double)c.transonicDip.get(),
         (Double)c.transonicDipWidth.get(),
         (Double)c.oswald.get(),
         (Double)c.suctionFloor.get(),
         (Double)c.clMaxScale.get(),c.waveDragScale.get(),c.hullFormDragScale.get()
      );
   }

   public static record MassRead(MassProperties properties, boolean centerFallback) {
   }
}
