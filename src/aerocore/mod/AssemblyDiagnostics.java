// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.*;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.*;
import org.joml.Vector3d;
/** Display-only sum of native-body wrenches, with all moments referred to one combined CG. */
final class AssemblyDiagnostics {
 record Wrench(Vector3d cg,Vector3d force,Vector3d moment,Vector3d center,Vector3d residual,boolean massValid,boolean centerValid){}
 private record Cached(long tick,RigidIslands.Assembly assembly,Wrench wrench){}
 private static final Map<UUID,Cached> CACHE=new HashMap<>();
 private AssemblyDiagnostics(){}
 static void clear(){CACHE.clear();}
 static AeroRegistry.ShipAero root(AeroRegistry.ShipAero ship){var root=ship.managedBy==null?ship:AeroRegistry.peek(ship.managedBy);return root==null?ship:root;}
 static List<AeroRegistry.ShipAero> members(AeroRegistry.ShipAero root){if(root.assembly==null)return List.of(root);var result=new ArrayList<AeroRegistry.ShipAero>();for(UUID id:root.assembly.members()){var s=AeroRegistry.peek(id);if(s!=null&&s.subLevel!=null&&s.logic.aeroEnabled()&&(s==root||root.subLevel.getUniqueId().equals(s.managedBy)))result.add(s);}return result;}
 static boolean visible(AeroRegistry.ShipAero ship){if(ship.aerodynamicVisible())return true;if(ship.managedBy!=null)return false;for(var member:members(ship))if(member.aerodynamicVisible())return true;return false;}
 static Wrench equivalent(Vector3d cg,Vector3d force,Vector3d moment,boolean massValid){
  if(!massValid||!cg.isFinite()||!force.isFinite()||!moment.isFinite())return new Wrench(new Vector3d(),new Vector3d(),new Vector3d(),new Vector3d(),new Vector3d(),false,false);
  double f2=force.lengthSquared();if(f2<1e-14)return new Wrench(cg,force,moment,new Vector3d(cg),new Vector3d(moment),true,false);
  var offset=new Vector3d(force).cross(moment).div(f2);var residual=new Vector3d(moment).sub(new Vector3d(offset).cross(force));
  return new Wrench(cg,force,moment,new Vector3d(cg).add(offset),residual,true,offset.isFinite());
 }
 static Wrench local(AeroRegistry.ShipAero ship){
  var snapshot=ship.physicsSnapshot;var mass=snapshot==null?PhysicsSnapshot.mass(ship.subLevel,ship.geometry):snapshot.mass();if(mass==null)return equivalent(new Vector3d(),new Vector3d(),new Vector3d(),false);
  var force=new Vector3d();var moment=new Vector3d();var result=ship.lastResult;if(result!=null&&System.nanoTime()-ship.lastSolveNanos<1000000000L){force.set(result.fx(),result.fy(),result.fz());moment.set(result.tx(),result.ty(),result.tz());}
  return equivalent(new Vector3d(mass.x(),mass.y(),mass.z()),force,moment,true);
 }
 static Wrench aggregate(AeroRegistry.ShipAero root){long tick=root.subLevel.getLevel().getGameTime();UUID id=root.subLevel.getUniqueId();var old=CACHE.get(id);if(old!=null&&old.tick==tick&&old.assembly==root.assembly)return old.wrench;
  var members=members(root);var samples=new ArrayList<Wrench>();var poses=new ArrayList<Pose3d>();var combined=new Vector3d();double totalMass=0;
  for(var member:members){var snapshot=member.physicsSnapshot;var mass=snapshot==null?PhysicsSnapshot.mass(member.subLevel,member.geometry):snapshot.mass();if(mass==null)continue;var pose=BodyInteraction.relative(root,member);var sample=local(member);var cg=new Vector3d(sample.cg);pose.transformPosition(cg);combined.fma(mass.mass(),cg);totalMass+=mass.mass();samples.add(sample);poses.add(pose);}
  if(totalMass>0)combined.div(totalMass);var force=new Vector3d();var moment=new Vector3d();for(int i=0;i<samples.size();i++){var s=samples.get(i);var pose=poses.get(i);var cg=new Vector3d(s.cg);pose.transformPosition(cg);var f=new Vector3d(s.force);var t=new Vector3d(s.moment);pose.transformNormal(f);pose.transformNormal(t);force.add(f);moment.add(t).add(new Vector3d(cg).sub(combined).cross(f));}
  var result=equivalent(combined,force,moment,totalMass>0);if(CACHE.size()>1024)CACHE.clear();CACHE.put(id,new Cached(tick,root.assembly,result));return result;
 }
 static double[] basis(AeroRegistry.ShipAero root,AeroRegistry.ShipAero target){double[][] axes=AeroDisplay.bodyAxes(root.forwardX,root.forwardZ,root.controller.axisUp(),root.controller.leftHanded());var pose=BodyInteraction.relative(target,root);double[] out=new double[9];for(int i=0;i<3;i++){var d=new Vector3d(axes[i]);pose.transformNormal(d);d.normalize();out[3*i]=d.x;out[3*i+1]=d.y;out[3*i+2]=d.z;}return out;}
}
