// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.CompressionZones;
import aerocore.PrincipalAxes;
import aerocore.WingEnvelope;
import aerocore.WingProfile;
import aerocore.skin.FitStyle;
import aerocore.skin.Mesh;
import aerocore.skin.SkinCodec;
import aerocore.skin.SkinSdf;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Vector3d;

public final class ShipFitter {
   private ShipFitter() {
   }

   public static ShipFitter.Fitted fit(ServerSubLevel sub, int panelBudget, FitStyle style, SailMode mode, WingProfile profile, Direction forward) {
      return fit(sub, panelBudget, style, mode, profile, forward, new WingSettings(), 1);
   }

   public static ShipFitter.Fitted fit(
      ServerSubLevel sub, int panelBudget, FitStyle style, SailMode mode, WingProfile profile, Direction forward, WingSettings settings, int axisUp
   ) {
      return fitBlocks(sub, panelBudget, style, mode, profile, forward, settings, axisUp, readBlocks(sub));
   }

   public record Prepared(ServerSubLevel sub,Map<Long,BlockState> blocks,List<SailWing> wings,
       WingSettings settings,HullBlockGeometry source,BlockPos origin,List<MovingHull.Input> moving,String status,Set<KinematicContraption> allContraptions,Set<Long> enclosedProviders) {
       public Prepared(ServerSubLevel sub,Map<Long,BlockState> blocks,List<SailWing> wings,WingSettings settings,HullBlockGeometry source,BlockPos origin,List<MovingHull.Input> moving,String status){this(sub,blocks,wings,settings,source,origin,moving,status,Set.of());}
       public Prepared(ServerSubLevel sub,Map<Long,BlockState> blocks,List<SailWing> wings,WingSettings settings,HullBlockGeometry source,BlockPos origin,List<MovingHull.Input> moving,String status,Set<KinematicContraption> allContraptions){this(sub,blocks,wings,settings,source,origin,moving,status,allContraptions,Set.of());}
       public Prepared{allContraptions=Set.copyOf(allContraptions);enclosedProviders=Set.copyOf(enclosedProviders);}
   }
   /** World reads and model access stay on the server thread; no mesh extraction occurs here. */
   public static Prepared prepare(ServerSubLevel sub,SailMode mode,WingProfile profile,Direction forward,WingSettings settings,int axisUp,Map<Long,BlockState> blocks) {
       return prepare(sub,mode,profile,forward,settings,axisUp,blocks,true);
   }
   public static Prepared prepare(ServerSubLevel sub,SailMode mode,WingProfile profile,Direction forward,WingSettings settings,int axisUp,Map<Long,BlockState> blocks,boolean integratedFlaps) {
       return prepare(sub,mode,profile,forward,settings,axisUp,blocks,integratedFlaps,false);
   }

   static Prepared prepare(ServerSubLevel sub,SailMode mode,WingProfile profile,Direction forward,WingSettings settings,int axisUp,
         Map<Long,BlockState> blocks,boolean integratedFlaps,boolean nativeRotorSkins) {
       Map<Long,BlockState> all=Map.copyOf(blocks);var wings=new ArrayList<SailWing>();var staged=settings.copy();String status="";
       if(mode==SailMode.AERODYNAMICS) {
           if (integratedFlaps && BodyConstraints.nativeMovingMember(sub) && all.values().stream().anyMatch(FlapCompatibility::isIntegratedSail)) {
               wings.addAll(assembleIntegrated(all,sub.getLevel(),sub.getPlot().getLiftProviders(),null,forward,profile,new Vector3d(0,axisUp,0),staged));
           } else {
           var ordinary = FlapCompatibility.withoutIntegrated(all);
           var report=WingRecognition.identify(all,sub.getLevel(),sub.getPlot().getLiftProviders(),p -> ordinary.containsKey(p.asLong()));report=staged.reconcile("static",report,ordinary);var selected=new HashMap<Long,Set<Long>>();
           for(var region:report.regions())selected.put(region.anchor().pos().asLong(),staged.selectedFor("static",region.positions()));
           wings.addAll(WingAssembler.recognized(report,null,forward,profile,WingAssembler.geometryCenter(all),new Vector3d(0,axisUp,0),selected,all,sub.getLevel()));
           if (integratedFlaps) for (var region : IntegratedWings.standalone(all, sub.getPlot().getLiftProviders())) {
               var single = new WingRecognition.Report(List.of(region), 0, "");
               Map<Long, Set<Long>> extra = Map.of(region.anchor().pos().asLong(), staged.selectedFor("static", region.positions()));
               for (var w : WingAssembler.recognized(single,null,forward,profile,WingAssembler.geometryCenter(all),new Vector3d(0,axisUp,0),extra,all,sub.getLevel())) {
                   wings.add(w.asIntegrated(w.positions()));
               }
           }
           if(report.rejected()>0)status="待确认帆 "+report.rejected()+"："+report.reason();
           }
       }
       wings=new ArrayList<>(staged.apply(wings));var owned=new HashSet<Long>();for(var w:wings)if(w.enabled())owned.addAll(w.positions());
       BlockPos anchor=sub.getPlot().getCenterBlock();var source=new HullBlockGeometry();
       var movingBlocks=new java.util.IdentityHashMap<KinematicContraption,Map<Long,BlockState>>();
       var rotors=NativePropeller.activeRotors(sub);
       var allContraptions=contraptions(sub,rotors.keySet());
       var rotorBladePositions = new java.util.IdentityHashMap<KinematicContraption, Set<Long>>();
       for(var c:allContraptions) {
           var bearing=rotors.get(c);
           boolean nativeRotor=bearing!=null;
           var material=readMovingBlocks(c);
           if(!integratedFlaps&&!nativeRotor)material=FlapCompatibility.withoutIntegrated(material);
           movingBlocks.put(c,material);
           if(mode==SailMode.AERODYNAMICS || nativeRotor) {
               var getter=AssemblyBlocks.of(c,material);
               if (!nativeRotor && integratedFlaps && IntegratedWings.assembled(c, material)) {
                   wings.addAll(assembleIntegrated(material,getter,c.sable$liftProviders().values(),c,forward,profile,new Vector3d(0,axisUp,0),staged));
                   continue;
               }
               if (nativeRotor && c instanceof com.simibubi.create.content.contraptions.ControlledContraptionEntity entity) {
                   if (entity.getContraption() != null) {
                       var sails = NativePropeller.sails(bearing, material, c.sable$liftProviders().values());
                       var scope = SailWing.scope(c);
                       var report = staged.reconcile(scope, WingRecognition.identifyKnownSails(material, sails, pos -> true), material);
                       var selected = new HashSet<Long>();
                       for (var region : report.regions()) for (long key : staged.selectedFor(scope, region.positions())) {
                           var state = material.get(key);
                           if (state != null && !sails.containsKey(key) && !HullBlockGeometry.ignored(state)
                                 && !(state.getBlock() instanceof AeroControllerBlock)
                                 && WingBlockShape.usable(state, getter, BlockPos.of(key))) selected.add(key);
                       }
                       var plan = RotorWingPlan.fitted(bearing, entity, selected);
                       var excluded = new HashSet<>(sails.keySet());
                       for (var blade : plan.blades) {
                           wings.add(blade.plannerWing(c, profile));
                           excluded.addAll(blade.positions());
                       }
                       rotorBladePositions.put(c, excluded);
                   }
                   continue;
               }
               var report = WingRecognition.identify(material, getter, c.sable$liftProviders().values());
               report=staged.reconcile(SailWing.scope(c),report,material);var selected=new HashMap<Long,Set<Long>>();
               for(var r:report.regions())selected.put(r.anchor().pos().asLong(),staged.selectedFor(SailWing.scope(c),r.positions()));
               wings.addAll(WingAssembler.recognized(report,c,forward,profile,WingAssembler.geometryCenter(all),new Vector3d(0,axisUp,0),selected,material,getter));
           }
       }
       var flapHoles=mode==SailMode.AERODYNAMICS?FlapCompatibility.capture(sub,all,wings,profile,integratedFlaps):Set.<Long>of();
       owned.addAll(flapHoles);
       Set<Long> enclosedProviders=Set.of();
       if(mode==SailMode.AERODYNAMICS){
           var claimed=new HashSet<Long>();
           for(var w:wings)if(FlapCompatibility.parent(w.contraption())==null)claimed.addAll(w.positions());
           enclosedProviders=unclaimedProviders(all,sub.getPlot().getLiftProviders(),claimed,owned);
       }
       if(!integratedFlaps)for(var e:all.entrySet())if(FlapCompatibility.nativeIntegrated(e.getValue()))owned.add(e.getKey());
       for(var e:new TreeMap<>(all).entrySet())if(hullOwns(e.getKey(),e.getValue(),mode,owned))source.add(e.getValue(),sub.getLevel(),BlockPos.of(e.getKey()),anchor);
       wings=new ArrayList<>(staged.apply(wings));if(mode==SailMode.AERODYNAMICS){
           var scopes=new HashSet<String>();scopes.add("static");for(var c:movingBlocks.keySet())scopes.add(SailWing.scope(c));
           staged.retainMergeScopes(scopes);staged.pruneAbsent(wings);
       }
       if(wings.size()>1024)throw new IllegalArgumentException("翼面定义超过1024");
       var moving=new ArrayList<MovingHull.Input>();
       // The moving hull owns the hub and frame. The shared blade plan supplies the blade skin and loads.
       for(var e:movingBlocks.entrySet()){
           var excluded = rotorBladePositions.get(e.getKey());
           if(excluded==null || nativeRotorSkins) {
               moving.add(MovingHull.prepare(e.getKey(),e.getValue(),wings,mode,excluded));
           }
       }
       for(var w:wings)if(!w.enabled()&&w.contraption() instanceof FlapCompatibility.SurfaceMotion flap&&flap.base){
           var blade=new HullBlockGeometry();var s=w.surface();
           blade.boxes.add(new aerocore.skin.BlockVolume.Box(-s.chord()*.5,-w.measuredThickness()*.5,-s.span()*.5,
                   s.chord()*.5,w.measuredThickness()*.5,s.span()*.5));blade.contributions(1);
           moving.add(new MovingHull.Input(flap,Map.of(),blade,flap.capturedPose()));
       }
       return new Prepared(sub,all,List.copyOf(wings),staged,source,anchor,List.copyOf(moving),status,allContraptions,enclosedProviders);
   }

   static Set<KinematicContraption> contraptions(ServerSubLevel sub) {
       return contraptions(sub, NativePropeller.activeRotors(sub).keySet());
   }

   private static Set<KinematicContraption> contraptions(ServerSubLevel sub,
         Set<com.simibubi.create.content.contraptions.ControlledContraptionEntity> rotors) {
       var result = new HashSet<KinematicContraption>();
       for (var motion : sub.getPlot().getContraptions()) {
           if (motion.sable$isValid() && !NativePropeller.owns(motion)) result.add(motion);
       }
       for (var entity : rotors) {
           if (entity instanceof KinematicContraption motion && motion.sable$isValid()) result.add(motion);
       }
       return result;
   }

   static Set<Long> unclaimedProviders(Map<Long,BlockState> blocks, java.util.Collection<LiftProviderContext> providers,
                                        Set<Long> claimed, Set<Long> excludedFromHull){
       var unclaimed=new HashSet<Long>();
       for(var provider:providers){
           long pos=provider.pos().asLong();
           if(!claimed.contains(pos) && blocks.get(pos)==provider.state() && SailCompatibility.isProvider(provider.state()))unclaimed.add(pos);
       }
       if(unclaimed.isEmpty())return Set.of();
       excludedFromHull.addAll(unclaimed);
       unclaimed.removeAll(WingRecognition.exterior(blocks));
       return Set.copyOf(unclaimed);
   }

   static List<SailWing> assembleIntegrated(Map<Long,BlockState> blocks, BlockGetter getter,
         java.util.Collection<LiftProviderContext> providers, KinematicContraption contraption, Direction heading,
         WingProfile profile, Vector3d up, WingSettings settings) {
       var sails = SailCompatibility.discover(blocks,providers);
       var region = IntegratedWings.exposedGroup(blocks,sails);
       if (region == null) return List.of();
       var exposed = WingRecognition.exterior(blocks);
       var chosen = new HashSet<>(settings.selectedFor(SailWing.scope(contraption),sails.keySet()));
       chosen.retainAll(exposed);
       var report = new WingRecognition.Report(List.of(region),0,"");
       var selections = Map.<Long,Set<Long>>of(region.anchor().pos().asLong(),chosen);
       return WingAssembler.recognized(report,contraption,heading,profile,WingAssembler.geometryCenter(blocks),up,selections,blocks,getter)
           .stream().map(wing -> {
               var membership = new HashSet<>(sails.keySet());
               membership.addAll(wing.positions());
               return wing.asIntegrated(membership);
           }).toList();
   }
   public static Fitted build(Prepared p,int hullBudget,int childBudget,FitStyle style) {
       double[] used={.25};Mesh hull=p.source.fit(hullBudget,style,used);hull.translate(p.origin.getX(),p.origin.getY(),p.origin.getZ());
       var moving=new ArrayList<MovingHull>();for(var input:p.moving)moving.add(MovingHull.build(input,childBudget,style,RigidIslands.DEFAULT_CHILD_SPACING));
       Mesh wing=new Mesh();for(var w:p.wings)if(w.enabled()&&w.contraption()==null)wing.append(WingFitDisplay.mesh(w,p.settings));
       Mesh display=new Mesh();display.append(hull);display.append(wing);
       var geometry=toGeometry(hull);aerocore.skin.SourceFeatures.bake(geometry,p.source.boxes,p.source.solids,p.origin.getX(),p.origin.getY(),p.origin.getZ());
       return new Fitted(geometry,SkinCodec.encode(display),hull.qCount+wing.qCount,used[0],p.blocks.size(),p.blocks,p.wings,SkinCodec.encode(hull),SkinCodec.encode(wing),p.status,List.copyOf(moving),p.source,p.origin);
   }
   public static Fitted fitBlocks(ServerSubLevel sub,int budget,FitStyle style,SailMode mode,WingProfile profile,Direction forward,WingSettings settings,int axisUp,Map<Long,BlockState> all) {
       var p=prepare(sub,mode,profile,forward,settings,axisUp,all);var f=build(p,budget,96,style);settings.load(p.settings.save());return f;
   }

   /** Fit a set of owned block positions into a skin mesh expressed about {@code origin}. */
   public static Mesh fitPositions(Map<Long, BlockState> blocks, BlockGetter getter, BlockPos origin, int budget, FitStyle style) {
      HullBlockGeometry source = new HullBlockGeometry();
      double h = 0.25;
      for (long key : blocks.keySet()) {
         BlockState state = blocks.get(key);
         if (state != null && !state.isAir()) {
            source.add(state, getter, BlockPos.of(key), origin);
         }
      }
      double[] used = new double[]{0.25};
      Mesh mesh = source.fit(budget, style, used);
      return mesh;
   }

   public static Mesh bodyMesh(SailWing wing, Map<Long, BlockState> blocks, BlockGetter getter, int budget, FitStyle style) {
      BlockPos origin = BlockPos.of(wing.leader());
      HullBlockGeometry source = new HullBlockGeometry();

      for (long key : wing.positions().stream().sorted().toList()) {
         BlockPos p = BlockPos.of(key);
         BlockState state = blocks.get(key);
         if (state != null && !state.isAir()) {
            source.add(state, getter, p, origin);
         }
      }

      Mesh mesh = source.fit(budget, style, new double[]{0.25});
      mesh.translate((double)origin.getX(), (double)origin.getY(), (double)origin.getZ());
      return mesh;
   }

   public static boolean hullOwns(long pos, BlockState state, SailMode mode, Set<Long> wingPositions) {
      return !wingPositions.contains(pos) && (mode != SailMode.COMPATIBLE || !SailCompatibility.isProvider(state));
   }

   public static Map<Long, BlockState> readMovingBlocks(KinematicContraption c) {
      if (NativePropeller.owns(c) && c instanceof com.simibubi.create.content.contraptions.ControlledContraptionEntity entity) {
         return NativePropeller.blocks(entity);
      }
      BoundingBox3i bounds = new BoundingBox3i();
      c.sable$getLocalBounds(bounds);
      long volume = 1L;

      for (long size : new long[]{
         (long)bounds.maxX() - (long)bounds.minX() + 1L, (long)bounds.maxY() - (long)bounds.minY() + 1L, (long)bounds.maxZ() - (long)bounds.minZ() + 1L
      }) {
         if (size <= 0L) {
            return Map.of();
         }

         if (size > 500000L / volume) {
            throw new IllegalArgumentException("moving wing block scan exceeds 500000 cells");
         }

         volume *= size;
      }

      BlockGetter getter = c.sable$blockGetter();
      HashMap<Long, BlockState> result = new HashMap<>();
      MutableBlockPos p = new MutableBlockPos();

      for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
         for (int y = bounds.minY(); y <= bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
               p.set(x, y, z);
               BlockState state = getter.getBlockState(p);
               if (!state.isAir()) {
                  result.put(p.asLong(), state);
               }
            }
         }
      }

      for (LiftProviderContext provider : c.sable$liftProviders().values()) {
         result.putIfAbsent(provider.pos().asLong(), provider.state());
      }

      return result;
   }

   public static Map<Long, BlockState> readBlocks(ServerSubLevel sub) {
      Map<Long,BlockState> result=new HashMap<>();
      MutableBlockPos cursor=new MutableBlockPos();long scanned=0;
      // Plot bounds enclose sparse blueprints; absent holders in that box are ordinary empty space.
      // Read the existing chunk objects directly, without asking the world to load or create chunks.
      for(var holder:sub.getPlot().getLoadedChunks()){
         LevelChunk chunk=holder.getChunk();
         if(chunk==null)throw new IllegalStateException("已有结构holder缺少chunk，保留旧拟合");
         int baseX=chunk.getPos().getMinBlockX(),baseZ=chunk.getPos().getMinBlockZ();
         var sections=chunk.getSections();
         for(int index=0;index<sections.length;index++){
            var section=sections[index];if(section==null||section.hasOnlyAir())continue;
            scanned+=4096;if(scanned>16_777_216L)throw new IllegalArgumentException("结构非空区段捕获超过16777216格");
            int baseY=chunk.getSectionYFromSectionIndex(index)<<4;
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
               var state=section.getBlockState(x,y,z);if(state.isAir())continue;
               cursor.set(baseX+x,baseY+y,baseZ+z);result.put(cursor.asLong(),state);
               if(result.size()>500_000)throw new IllegalArgumentException("结构实际方块超过500000");
            }
         }
      }
      return result;
   }

   public static AeroCore.Geometry toGeometry(Mesh mesh) {
      return toGeometry(mesh,true,true);
   }

   static AeroCore.Geometry contactGeometry(Mesh mesh,boolean mirror) {
      return toGeometry(mesh,false,mirror);
   }

   private static AeroCore.Geometry toGeometry(Mesh mesh,boolean pressure,boolean mirror) {
      AeroCore.Geometry g = new AeroCore.Geometry(Math.max(8, mesh.qCount + mesh.tCount));
      if (mesh.vCount == 0) {
         return g;
      } else {
         double[] bounds = mesh.bounds();
         g.originX = (bounds[0] + bounds[3]) / 2.0;
         g.originY = (bounds[1] + bounds[4]) / 2.0;
         g.originZ = (bounds[2] + bounds[5]) / 2.0;
         int count = mesh.tCount - mesh.qCount;
         int[][] panelFaces = pressure?new int[count][]:null;
         CompressionZones.Point[] vertices = pressure?new CompressionZones.Point[mesh.vCount]:null;
         if(pressure){
            for(int i=0;i<vertices.length;i++) vertices[i]=new CompressionZones.Point(mesh.px[i],mesh.py[i],mesh.pz[i]);
            g.panelCorners=new CompressionZones.Point[count][];
         }

         for (int face = 0; face < count; face++) {
            boolean quad = face < mesh.qCount;
            int size = quad ? 4 : 3;
            int[] indices = quad ? mesh.quad : mesh.tri;
            int offset = quad ? 4 * face : 3 * (mesh.qCount + face);
            double nx = 0.0;
            double ny = 0.0;
            double nz = 0.0;
            double cx = 0.0;
            double cy = 0.0;
            double cz = 0.0;
            double centroidWeight = 0.0;
            int origin = indices[offset];

            for (int corner = 0; corner < size; corner++) {
               int a = indices[offset + corner];
               int b = indices[offset + (corner + 1) % size];
               double ax = mesh.px[a] - mesh.px[origin];
               double ay = mesh.py[a] - mesh.py[origin];
               double az = mesh.pz[a] - mesh.pz[origin];
               double bx = mesh.px[b] - mesh.px[origin];
               double by = mesh.py[b] - mesh.py[origin];
               double bz = mesh.pz[b] - mesh.pz[origin];
               double ux = ay * bz - az * by;
               double uy = az * bx - ax * bz;
               double uz = ax * by - ay * bx;
               nx += ux;
               ny += uy;
               nz += uz;
               double weight = Math.sqrt(ux * ux + uy * uy + uz * uz);
               centroidWeight += weight;
               cx += weight * (mesh.px[origin] - g.originX + (ax + bx) / 3.0);
               cy += weight * (mesh.py[origin] - g.originY + (ay + by) / 3.0);
               cz += weight * (mesh.pz[origin] - g.originZ + (az + bz) / 3.0);
            }

            double area = 0.5 * Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (area > 1.0E-10) {
               int panel = g.count;
               g.add(nx, ny, nz, area, cx / centroidWeight, cy / centroidWeight, cz / centroidWeight);
               if(!pressure)continue;
               panelFaces[panel] = Arrays.copyOfRange(indices, offset, offset + size);
               CompressionZones.Point[] corners = new CompressionZones.Point[size];

               for (int k = 0; k < size; k++) {
                  corners[k] = vertices[panelFaces[panel][k]];
               }

               g.panelCorners[panel] = corners;
               if (size == 4) {
                  double[][] points = new double[4][3];

                  for (int k = 0; k < 4; k++) {
                     int a = indices[offset + k];
                     points[k] = new double[]{mesh.px[a] - g.originX, mesh.py[a] - g.originY, mesh.pz[a] - g.originZ};
                  }

                  g.quadOffsets(panel, points);
               }
            }
         }

         if(mirror)g.mirrorPartners=IslandGeometry.symmetry(g);
         if(!pressure)return g;
         g.hullPressureModel = true;
         g.sRef = Math.max(0.001, mesh.projectedArea(1));
         g.planformArea=g.sRef;
         g.span = Math.max(0.1, bounds[5] - bounds[2]);
         g.chord = Math.max(0.1, bounds[3] - bounds[0]);
         double[][] points = new double[mesh.vCount][3];

         for (int v = 0; v < mesh.vCount; v++) {
            points[v] = new double[]{mesh.px[v] - g.originX, mesh.py[v] - g.originY, mesh.pz[v] - g.originZ};
         }

         double[][] axes = PrincipalAxes.of(points);
         double extent = 0.0;
         double lo = Double.POSITIVE_INFINITY;
         double hi = -lo;
         double projection = 0.0;

         for (double[] point : points) {
            double d = point[0] * axes[0][0] + point[1] * axes[0][1] + point[2] * axes[0][2];
            lo = Math.min(lo, d);
            hi = Math.max(hi, d);
         }

         for (int face = 0; face < g.count; face++) {
            projection += 0.5
               * (double)g.area[face]
               * Math.abs((double)g.nx[face] * axes[0][0] + (double)g.ny[face] * axes[0][1] + (double)g.nz[face] * axes[0][2]);
         }

         g.sRef = Math.max(0.001, projection);
         g.chord = Math.max(0.1, hi - lo);
         lo = Double.POSITIVE_INFINITY;
         hi = -lo;

         for (double[] point : points) {
            double d = point[0] * axes[1][0] + point[1] * axes[1][1] + point[2] * axes[1][2];
            lo = Math.min(lo, d);
            hi = Math.max(hi, d);
         }

         g.span = Math.max(0.1, hi - lo);
         double[] cg = mesh.volumeAndCentroid();
         g.cgX = cg[1] - g.originX;
         g.cgY = cg[2] - g.originY;
         g.cgZ = cg[3] - g.originZ;
         g.compression = CompressionZones.fitMeasured(g, panelFaces, vertices);
         g.areaRule = aerocore.AreaRule.fitCached(vertices, java.util.Arrays.copyOf(panelFaces,g.count), axes);
         return g;
      }
   }

   public static record Fitted(
      AeroCore.Geometry geometry,
      byte[] blob,
      int panels,
      double cellSize,
      int blockCount,
      Map<Long, BlockState> blocks,
      List<SailWing> wings,
      byte[] hullBlob,
      byte[] wingBlob,
      String wingStatus,
      List<MovingHull> movingHulls,
      HullBlockGeometry source,
      BlockPos sourceOrigin
   ) {
   }
}
