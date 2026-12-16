// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.skin.*;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.*;
import org.joml.Vector3d;
/** Ten-hertz, four-neighbour coupling. No per-panel distance queries in flight. */
public final class BodyInteraction {
 private BodyInteraction(){} static final byte[] EMPTY=SkinCodec.encode(new Mesh());
 public record Coupling(double[] exposure,double x,double y,double z){static final Coupling NONE=new Coupling(null,0,0,0);}
 public static Pose3d relative(AeroRegistry.ShipAero a,AeroRegistry.ShipAero b){return relative(a.subLevel.logicalPose(),b.subLevel.logicalPose());}
 static Pose3d relative(Pose3d a,Pose3d b){var p=new Pose3d();p.rotationPoint().set(b.rotationPoint());p.position().set(b.position());a.transformPositionInverse(p.position());p.orientation().set(a.orientation()).invert().mul(b.orientation()).normalize();p.scale().set(b.scale()).div(a.scale());return p;}
 static Pose3d compose(Pose3d a,Pose3d b){var p=new Pose3d();p.rotationPoint().set(b.rotationPoint());p.position().set(b.position());a.transformPosition(p.position());p.orientation().set(a.orientation()).mul(b.orientation()).normalize();p.scale().set(a.scale()).mul(b.scale());return p;}
 public static List<AeroRegistry.ShipAero> nearby(AeroRegistry.ShipAero self){
  var best=new AeroRegistry.ShipAero[4];double[] distance={16384,16384,16384,16384};if(self.subLevel==null)return List.of();
  for(var s:AeroRegistry.all()){
   if(s==self||s.subLevel==null||s.subLevel.isRemoved()||s.subLevel.getLevel()!=self.subLevel.getLevel()||s.occluded||!s.logic.aeroEnabled()||s.geometry==null||s.geometry.count==0)continue;
   if(self.assembly!=null&&self.assembly.sameIsland(self,s))continue;
   double d=s.subLevel.logicalPose().position().distanceSquared(self.subLevel.logicalPose().position());
   for(int k=0;k<4;k++)if(d<distance[k]||d==distance[k]&&(best[k]==null||s.subLevel.getUniqueId().compareTo(best[k].subLevel.getUniqueId())<0)){for(int j=3;j>k;j--){best[j]=best[j-1];distance[j]=distance[j-1];}best[k]=s;distance[k]=d;break;}
  }
  var out=new ArrayList<AeroRegistry.ShipAero>(4);for(var s:best)if(s!=null)out.add(s);return out;
 }
 public static Vector3d wash(AeroRegistry.ShipAero self,Vector3d point,double speed){var c=self.coupling;var v=new Vector3d(c.x,c.y,c.z);double max=.3*Math.max(0,speed);if(v.lengthSquared()>max*max)v.normalize(max);return v;}
 static void tick(){for(var s:AeroRegistry.all())if(s.subLevel!=null&&s.geometry!=null&&!s.occluded&&s.logic.aeroEnabled())update(s);}
 private static void update(AeroRegistry.ShipAero self){
  var g=self.geometry;int n=Math.min(64,g.count);var points=new Vector3d[n];double[] proxy=new double[n];Arrays.fill(proxy,1);
  var upstream=new Vector3d(self.subLevel.latestLinearVelocity);self.subLevel.logicalPose().transformNormalInverse(upstream);double speed=upstream.length();if(speed>1e-6)upstream.div(speed);
  for(int k=0;k<n;k++){int i=(int)((long)k*g.count/n);points[k]=new Vector3d(g.originX+g.cx[i],g.originY+g.cy[i],g.originZ+g.cz[i]);}
  var total=new Vector3d();int sources=0;
  for(var other:nearby(self)){
   var pose=relative(other,self);double[] bounds=other.fittedHull==null?null:other.fittedHull.bounds();
   if(bounds!=null&&speed>.1)for(int k=0;k<n;k++){var p=new Vector3d(points[k]);var d=new Vector3d(upstream);pose.transformPosition(p);pose.transformNormal(d);if(rayBox(p,d,bounds))proxy[k]=.3;}
   for(var e:other.wingLoads.entrySet()){
    if(sources++>=64)break;if(!e.getKey().enabled())continue;var w=e.getKey();var surface=w.transformed(w.contraption()==null?null:w.pose(1));
    var origin=new Vector3d(surface.x(),surface.y(),surface.z());other.subLevel.logicalPose().transformPosition(origin);self.subLevel.logicalPose().transformPositionInverse(origin);
    var delta=new Vector3d(g.originX,g.originY,g.originZ).sub(origin);double stream=-delta.dot(upstream),span=Math.max(.5,surface.span()),chord=Math.max(.25,surface.chord());if(Math.abs(stream)>Math.min(96,8*span))continue;
    var normal=new Vector3d(surface.nx(),surface.ny(),surface.nz());other.subLevel.logicalPose().transformNormal(normal);self.subLevel.logicalPose().transformNormalInverse(normal);
    double strength=e.getValue().lift()/Math.max(.25,(other.physicsSnapshot==null?AeroConfig.INSTANCE.referenceDensity.get():other.physicsSnapshot.flow().density())*Math.max(1,speed)*span*span),radial=Math.max(0,delta.lengthSquared()-stream*stream);
    double k=stream/(Math.abs(stream)+chord)/(1+radial/(.25*span*span))/(1+Math.abs(stream)/(6*span));total.fma(Math.clamp(strength,-.3*speed,.3*speed)*k,normal);
   }
  }
  if(total.lengthSquared()>.09*speed*speed)total.normalize(.3*speed);double[] exposure=new double[g.count];
  for(int i=0;i<g.count;i++){int k=n==0?0:Math.min(n-1,(int)((long)i*n/Math.max(1,g.count)));exposure[i]=(g.exposure==null?1:g.exposure[i])*(n==0?1:proxy[k]);}
  if(IslandGeometry.mirror(g,exposure))total.z=0;self.coupling=new Coupling(exposure,total.x,total.y,total.z);AeroEnvironment.update(self);
 }
 private static boolean rayBox(Vector3d p,Vector3d d,double[] b){double lo=.08,hi=128;for(int a=0;a<3;a++){double x=a==0?p.x:a==1?p.y:p.z,v=a==0?d.x:a==1?d.y:d.z;if(Math.abs(v)<1e-10){if(x<b[a]||x>b[a+3])return false;}else{double u=(b[a]-x)/v,w=(b[a+3]-x)/v;if(u>w){double t=u;u=w;w=t;}lo=Math.max(lo,u);hi=Math.min(hi,w);if(lo>hi)return false;}}return hi>=lo;}
 /** Only changes visibility. Motion cannot invalidate topology or enqueue a fit. */
 private static List<AeroRegistry.ShipAero> enclosureSweep=List.of();private static int enclosureCursor;private static long enclosureRevision=-1;
 static void clear(){enclosureSweep=List.of();enclosureCursor=0;enclosureRevision=-1;}
 static void enclosureTick(int tick){
  long revision=BodyConstraints.revision();if(revision!=enclosureRevision||tick%40==0){enclosureSweep=List.copyOf(AeroRegistry.all());enclosureCursor=0;enclosureRevision=revision;}
  int end=Math.min(enclosureSweep.size(),enclosureCursor+Math.max(1,(enclosureSweep.size()+39)/40));updateEnclosure(enclosureSweep,enclosureCursor,end);enclosureCursor=end;
 }
 static void updateEnclosure(){var ships=List.copyOf(AeroRegistry.all());updateEnclosure(ships,0,ships.size());}
 private static void updateEnclosure(List<AeroRegistry.ShipAero> ships,int first,int end){
  for(int index=first;index<end;index++){var self=ships.get(index);if(self.subLevel==null||self.fittedHull==null)continue;boolean hidden=false;
   for(var outer:ships)if(outer!=self&&outer.subLevel!=null&&outer.fittedHull!=null&&outer.fittedHull.mesh().tCount>0&&outer.logic.aeroEnabled()&&outer.subLevel.getLevel()==self.subLevel.getLevel()){
    if(self.assembly!=null&&self.assembly.sameIsland(self,outer))continue;
    if(IslandGeometry.contained(outer.fittedHull,self.containmentMesh==null?self.fittedHull.mesh():self.containmentMesh,relative(outer,self),64)){hidden=true;break;}
   }
   if(self.occluded!=hidden){self.occluded=hidden;self.movingEpoch++;self.definitionEpoch++;self.clearPhysics(null);}
   for(var h:self.movingHulls){boolean inside=false;for(var outer:ships)if(outer.subLevel!=null&&outer.fittedHull!=null&&outer.fittedHull.mesh().tCount>0&&outer.logic.aeroEnabled()&&outer.subLevel.getLevel()==self.subLevel.getLevel()){
    var pose=compose(relative(outer,self),h.pose(1));if(IslandGeometry.contained(outer.fittedHull,h.containmentMesh,pose,64)){inside=true;break;}
   }if(inside!=h.occluded()){h.occluded(inside);self.movingEpoch++;}}
  }
 }
}
