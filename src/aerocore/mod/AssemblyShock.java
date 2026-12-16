// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.*;
import aerocore.CompressionZones.Point;
import aerocore.skin.Mesh;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.*;
import org.joml.Vector3d;
/** Capture poses only on the server; compile a single max-envelope from all members on the shock worker. */
final class AssemblyShock {
 record Part(FlightSnapshot snapshot,Pose3d relative,long epoch){}
 record Scene(FlightSnapshot main,List<Part> parts){}
 private AssemblyShock(){}
 static Scene capture(AeroRegistry.ShipAero root,FlightSnapshot main){var parts=new ArrayList<Part>();for(var member:AssemblyDiagnostics.members(root)){var s=member==root?main:member.physicsSnapshot;if(s==null||!member.aerodynamicVisible()||System.nanoTime()-member.lastSolveNanos>1000000000L)continue;parts.add(new Part(s,new Pose3d(BodyInteraction.relative(root,member)),member.definitionEpoch));}return new Scene(main,List.copyOf(parts));}
 static boolean changed(Scene a,Scene b){if(a.parts.size()!=b.parts.size())return true;for(int i=0;i<a.parts.size();i++){var x=a.parts.get(i);var y=b.parts.get(i);if(x.epoch!=y.epoch||x.snapshot.geometry()!=y.snapshot.geometry()&&x.snapshot.geometry().count!=y.snapshot.geometry().count||x.relative.position().distanceSquared(y.relative.position())>1e-8||1-Math.abs(x.relative.orientation().dot(y.relative.orientation()))>1e-8)return true;}return false;}
 static ShockField.Definition build(Scene scene){return ShockField.build(snapshot(scene));}
 static FlightSnapshot snapshot(Scene scene){var base=scene.main;var bodies=new ArrayList<FlightSnapshot.Body>();var wings=new ArrayList<FlightSnapshot.Wing>();
  for(var part:scene.parts){var source=part.snapshot;var pose=part.relative;var localFlow=direction(new Vector3d(source.flow().vx(),source.flow().vy(),source.flow().vz()),pose);var difference=localFlow.sub(base.flow().vx(),base.flow().vy(),base.flow().vz());
   if(source.geometry().count>0)bodies.add(new FlightSnapshot.Body(transform(source.geometry(),pose),difference.x,difference.y,difference.z,0,0,0));
   for(var moving:source.bodies()){var v=direction(new Vector3d(moving.vx(),moving.vy(),moving.vz()),pose).add(difference);bodies.add(new FlightSnapshot.Body(transform(moving.geometry(),pose),v.x,v.y,v.z,0,0,0));}
   for(var wing:source.wings()){var w=wing.surface();var center=new Vector3d(w.x(),w.y(),w.z());pose.transformPosition(center);var f=direction(new Vector3d(w.forwardX(),w.forwardY(),w.forwardZ()),pose);var n=direction(new Vector3d(w.nx(),w.ny(),w.nz()),pose);var span=direction(new Vector3d(w.spanX(),w.spanY(),w.spanZ()),pose);var surface=w.withPlacement(center.x,center.y,center.z,f.x,f.y,f.z,n.x,n.y,n.z,span.x,span.y,span.z);var v=direction(new Vector3d(wing.vx(),wing.vy(),wing.vz()),pose).add(difference);var spin=new Vector3d(wing.wx(),wing.wy(),wing.wz());if(!wing.blade())spin.add(source.wx(),source.wy(),source.wz());spin=direction(spin,pose);if(!wing.blade())spin.sub(base.wx(),base.wy(),base.wz());wings.add(new FlightSnapshot.Wing(surface,v.x,v.y,v.z,wing.domain(),wing.groundHeight(),spin.x,spin.y,spin.z,wing.blade()));}
  }
  var empty=new AeroCore.Geometry(0);empty.originX=base.geometry().originX;empty.originY=base.geometry().originY;empty.originZ=base.geometry().originZ;
  return new FlightSnapshot(empty,base.flow(),base.wx(),base.wy(),base.wz(),base.mass(),base.settings(),wings,bodies,base.loadScale());
 }
 static AeroCore.Geometry transform(AeroCore.Geometry g,Pose3d pose){
  var mesh=new Mesh();var vertices=new HashMap<Point,Integer>();for(int i=0;i<g.count;i++){
   var face=g.panelCorners==null?null:g.panelCorners[i];if(face==null){var n=new Vector3d(g.nx[i],g.ny[i],g.nz[i]);var u=new Vector3d(Math.abs(n.y)<.9?new Vector3d(0,1,0):new Vector3d(1,0,0)).cross(n).normalize(Math.sqrt(g.area[i])*.5);var v=new Vector3d(n).cross(u);var c=new Vector3d(g.originX+g.cx[i],g.originY+g.cy[i],g.originZ+g.cz[i]);face=new Point[4];for(int k=0;k<4;k++){var q=new Vector3d(c).fma(k==0||k==3?-1:1,u).fma(k<2?-1:1,v);face[k]=new Point(q.x,q.y,q.z);}}
   int[] indices=new int[face.length];for(int k=0;k<face.length;k++){var point=face[k];var v=new Vector3d(point.x(),point.y(),point.z());pose.transformPosition(v);var key=new Point(v.x,v.y,v.z);Integer j=vertices.get(key);if(j==null){j=mesh.vCount;vertices.put(key,j);mesh.addVertex(v.x,v.y,v.z);}indices[k]=j;}if(indices.length==4)mesh.addQuad(indices[0],indices[1],indices[2],indices[3]);else for(int k=1;k+1<indices.length;k++)mesh.addTri(indices[0],indices[k],indices[k+1]);
  }
  return ShipFitter.toGeometry(mesh);
 }
 private static Vector3d direction(Vector3d v,Pose3d pose){pose.transformNormal(v);return v;}
}
