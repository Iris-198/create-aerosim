// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.*;
import java.util.*;
/** Snapshot of bounded proxy coupling; no world scans or distance queries. */
public final class AeroEnvironment {
 private AeroEnvironment(){}
 public static void update(AeroRegistry.ShipAero ship){
  var g=ship.geometry;if(g==null||ship.controller==null)return;var settings=ship.settings();var samples=new HashMap<SailWing,WingSample>();
  double exposure=1;var c=ship.coupling;if(c.exposure()!=null&&c.exposure().length>0){double sum=0;for(double e:c.exposure())sum+=e;exposure=sum/c.exposure().length;}
  WingRelations.prepare(ship);double distance=Double.POSITIVE_INFINITY;var center=ship.subLevel.logicalPose().position();
  if(!ship.wings.isEmpty())for(var player:ship.subLevel.getLevel().players())distance=Math.min(distance,player.distanceToSqr(center.x,center.y,center.z));
  int bands=distance>256*256?3:distance>128*128?6:12;ship.aeroLodBands=bands;
  for(var w:ship.wings)if(w.enabled()){var domain=settings.domain(w);var elements=new ArrayList<WingAerodynamics.Element>();for(var e:domain.elements())elements.add(e.withExposure(exposure));
   var sampled=domain.withElements(elements);if(settings.mode(w)!=WingMode.BLADE)sampled=WingLod.reduce(sampled,bands);
   double height=Double.POSITIVE_INFINITY;var s=w.transformed(w.contraption()==null?null:w.pose(1));var world=new org.joml.Vector3d(s.x(),s.y(),s.z());ship.subLevel.logicalPose().transformPosition(world);
   var pos=net.minecraft.core.BlockPos.containing(world.x,world.y,world.z);var level=ship.subLevel.getLevel();if(level.hasChunkAt(pos)){int ground=level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,pos.getX(),pos.getZ());height=Math.max(.05,world.y-ground);}
   samples.put(w,new WingSample(sampled,height));}
  ship.environment=new Sample(g,settings.revision(),c.exposure()==null?g.exposure:c.exposure(),Map.copyOf(samples),Map.of());
 }
 public record Sample(AeroCore.Geometry geometry,long revision,double[] exposure,Map<SailWing,WingSample> wings,Map<SailWing,double[]> bodies){}
 public record WingSample(WingAerodynamics.Domain domain,double height){}
}
