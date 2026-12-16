// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingContour;
import aerocore.WingPlanform;
import aerocore.WingProfile;
import aerocore.WingSurface;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

public final class WingAssembler {
   private WingAssembler() {
   }

   public static List<SailWing> assemble(
      Collection<LiftProviderContext> providers, Set<Long> exposed, KinematicContraption moving, Direction heading, WingProfile profile
   ) {
      return assemble(providers, exposed, moving, heading, profile, null);
   }

   public static List<SailWing> assemble(
      Collection<LiftProviderContext> providers, Set<Long> exposed, KinematicContraption moving, Direction heading, WingProfile profile, Vector3d center
   ) {
      return assemble(providers, exposed, moving, heading, profile, center, new Vector3d(0.0, 1.0, 0.0));
   }

   public static List<SailWing> assemble(
      Collection<LiftProviderContext> providers,
      Set<Long> exposed,
      KinematicContraption moving,
      Direction heading,
      WingProfile profile,
      Vector3d center,
      Vector3d up
   ) {
      return assemble(providers, exposed, moving, heading, profile, center, up, false, Map.of());
   }

   public static List<SailWing> recognized(
      WingRecognition.Report report, KinematicContraption moving, Direction heading, WingProfile profile, Vector3d center, Vector3d up
   ) {
      return recognized(report, moving, heading, profile, center, up, Map.of(), Map.of(), null);
   }

   public static List<SailWing> recognized(
      WingRecognition.Report report,
      KinematicContraption moving,
      Direction heading,
      WingProfile profile,
      Vector3d center,
      Vector3d up,
      Map<Long, Set<Long>> selections,
      Map<Long, BlockState> blocks,
      BlockGetter getter
   ) {
      ArrayList<SailWing> result = new ArrayList<>();
      HashSet<Long> claimed = new HashSet<>();

      for (WingRecognition.Region region : report.regions()) {
         LiftProviderContext anchor = region.anchor();
         TreeSet<Long> included = new TreeSet<>(region.positions());

         for (long key : selections.getOrDefault(anchor.pos().asLong(), Set.of())) {
            BlockPos pos = BlockPos.of(key);
            if (!claimed.contains(key)
               && blocks.containsKey(key) && !blocks.get(key).isAir() && !SailCompatibility.isSail(blocks.get(key)) && !HullBlockGeometry.ignored(blocks.get(key)) && !(blocks.get(key).getBlock() instanceof AeroControllerBlock)
               && (getter == null || WingBlockShape.usable(blocks.get(key), getter, pos))) {
               included.add(key);
            }
         }

         claimed.addAll(included);
         List<LiftProviderContext> providers = included.stream()
            .sorted()
            .map(p -> new LiftProviderContext(BlockPos.of(p), anchor.state(), anchor.dir().normalize()))
            .toList();

         for (SailWing wing : assemble(providers, null, moving, heading, profile, center, up, true, blocks)) {
            SailWing fitted = new SailWing(wing.surface(), wing.positions(), anchor.pos().asLong(), moving, null, wing.geometryCenter())
               .withMeasuredThickness(region.thickness());
            Vector3d localUp = new Vector3d(up);if(moving!=null)FlapCompatibility.neutral(moving).transformNormalInverse(localUp);
            // A newly discovered vertical tail has no built-in left/right camber bias. Saved per-wing edits still apply afterwards.
            boolean symmetric = Math.abs(localUp.dot(anchor.dir().x,anchor.dir().y,anchor.dir().z)) < .5
               || SailCompatibility.isSymmetricSail(anchor.state())
               || region.positions().stream().anyMatch(keyx -> SailCompatibility.isSymmetricSail(blocks.get(keyx)));
            if (symmetric) {
               fitted = fitted.withSurface(fitted.surface().withSymmetric(true));
            }

            if (!blocks.isEmpty()) {
               fitted = WingThickness.conform(fitted, blocks, getter, anchor.dir());
            }

            result.add(fitted);
         }
      }

      return List.copyOf(result);
   }

   public static boolean validAdjacent(LiftProviderContext anchor, Set<Long> sails, BlockPos candidate, Map<Long, BlockState> blocks) {
      BlockState state = blocks == null ? null : blocks.get(candidate.asLong());
      if (state != null
         && !state.isAir()
         && !SailCompatibility.isSail(state)
         && !HullBlockGeometry.ignored(state)
         && !(state.getBlock() instanceof AeroControllerBlock)) {
         for (BlockPos pos : neighbors(candidate)) {
            if (sails.contains(pos.asLong())) {
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   static List<BlockPos> neighbors(BlockPos center) {
      ArrayList<BlockPos> points = new ArrayList<>(26);

      for (int x = -1; x <= 1; x++) {
         for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
               if (x != 0 || y != 0 || z != 0) {
                  points.add(center.offset(x, y, z));
               }
            }
         }
      }

      return points;
   }

   private static int coord(BlockPos p, Axis a) {
      return a == Axis.X ? p.getX() : (a == Axis.Y ? p.getY() : p.getZ());
   }

   private static List<SailWing> assemble(
      Collection<LiftProviderContext> providers,
      Set<Long> exposed,
      KinematicContraption moving,
      Direction heading,
      WingProfile profile,
      Vector3d center,
      Vector3d up,
      boolean fitContour,
      Map<Long, BlockState> blocks
   ) {
      TreeMap<Long, LiftProviderContext> remaining = new TreeMap<>();

      for (LiftProviderContext p : providers) {
         // Recognized regions already supply validated sail positions, including native copycat materials.
         if ((fitContour || SailCompatibility.isSail(p.state())) && (exposed == null || exposed.contains(p.pos().asLong()))) {
            remaining.put(p.pos().asLong(), p);
         }
      }

      ArrayList<SailWing> result = new ArrayList<>();
      Vector3d forwardHint = new Vector3d((double)heading.getStepX(), 0.0, (double)heading.getStepZ());
      Vector3d upHint = new Vector3d(up);
      Vector3d geometryCenter = center == null ? null : new Vector3d(center);
      if (moving != null) {
         Pose3d pose = new Pose3d();
         pose.set(FlapCompatibility.neutral(moving));
         pose.transformNormalInverse(forwardHint);
         pose.transformNormalInverse(upHint);
         if (geometryCenter != null) {
            pose.transformPositionInverse(geometryCenter);
         }
      }

      while (!remaining.isEmpty()) {
         LiftProviderContext seed = remaining.firstEntry().getValue();
         Vector3d normal = new Vector3d(seed.dir().x, seed.dir().y, seed.dir().z);
         if (normal.lengthSquared() < 1.0E-9) {
            remaining.remove(seed.pos().asLong());
         } else {
            normal.normalize();
            TreeSet<Long> group = new TreeSet<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            queue.add(seed.pos());
            if(fitContour)for(var provider:remaining.values())queue.add(provider.pos());

            while (!queue.isEmpty()) {
               BlockPos px = queue.remove();
               LiftProviderContext entry = remaining.get(px.asLong());
               if (entry != null && !(Math.abs(normal.dot(entry.dir().x, entry.dir().y, entry.dir().z)) < 0.99)) {
                  remaining.remove(px.asLong());
                  group.add(px.asLong());
                  if (fitContour) {
                     queue.addAll(neighbors(px));
                  } else {
                     for (Direction d : Direction.values()) {
                        queue.add(px.relative(d));
                     }
                  }
               }
            }

            double upProjection = normal.dot(upHint);
            if (upProjection < 0.0 || Math.abs(upProjection) < 1.0E-9 && (normal.x < 0.0 || normal.x == 0.0 && normal.z < 0.0)) {
               normal.negate();
            }

            Vector3d forward = new Vector3d(forwardHint).fma(-forwardHint.dot(normal), normal);
            if (forward.lengthSquared() < 1.0E-9) {
               forward.set(Math.abs(normal.x) < 0.8 ? 1.0 : 0.0, Math.abs(normal.x) < 0.8 ? 0.0 : 1.0, 0.0).fma(-forward.dot(normal), normal);
            }

            forward.normalize();
            Vector3d side = normal.cross(forward, new Vector3d()).normalize();
            BlockPos anchor = seed.pos();
            int axis = Math.abs(normal.x) > 0.9 ? 0 : (Math.abs(normal.y) > 0.9 ? 1 : 2);
            int a = (axis + 1) % 3;
            int b = (axis + 2) % 3;
            if (Math.max(Math.abs(normal.x), Math.max(Math.abs(normal.y), Math.abs(normal.z))) < 0.999) {
               throw new IllegalArgumentException("wing provider normal must align with block plane");
            }

            TreeSet<Long> cells = new TreeSet<>();
            double normalSum = 0.0;

            for (long key : group) {
               BlockPos px = BlockPos.of(key);
               int[] v = new int[]{px.getX() - anchor.getX(), px.getY() - anchor.getY(), px.getZ() - anchor.getZ()};
               cells.add(WingPlanform.cell(v[a], v[b]));
               normalSum += (double)v[axis] + 0.5;
            }

            WingPlanform shape = fitContour ? WingBlockShape.project(group, blocks, anchor, a, b) : null;
            if (shape == null) {
               shape = fitContour ? WingContour.fit(cells) : WingPlanform.grid(cells);
            }

            double[] centroid = shape.centroid();
            double ca = centroid[0];
            double cb = centroid[1];
            double[] offsets = new double[3];
            offsets[a] = ca;
            offsets[b] = cb;
            offsets[axis] = normalSum / (double)group.size();
            Vector3d wingCenter = new Vector3d((double)anchor.getX() + offsets[0], (double)anchor.getY() + offsets[1], (double)anchor.getZ() + offsets[2]);
            if (geometryCenter != null && new Vector3d(wingCenter).sub(geometryCenter).dot(side) < 0.0) {
               side.negate();
            }

            double[] f = new double[]{forward.x, forward.y, forward.z};
            double[] s = new double[]{side.x, side.y, side.z};
            WingPlanform polygon = shape.transform(f[a], f[b], s[a], s[b], -f[a] * ca - f[b] * cb, -s[a] * ca - s[b] * cb);
            WingSurface surface = new WingSurface(
               wingCenter.x,
               wingCenter.y,
               wingCenter.z,
               forward.x,
               forward.y,
               forward.z,
               side.x,
               side.y,
               side.z,
               normal.x,
               normal.y,
               normal.z,
               profile,
               polygon,
               0
            );
            result.add(
               new SailWing(
                  surface.withSymmetric(Math.abs(upProjection) < 0.2),
                  Set.copyOf(group),
                  group.first(),
                  moving,
                  null,
                  geometryCenter == null ? new Vector3d() : geometryCenter
               )
            );
         }
      }

      return List.copyOf(result);
   }

   public static Vector3d geometryCenter(Map<Long, BlockState> blocks) {
      if (blocks.isEmpty()) {
         return new Vector3d();
      } else {
         double[] b = new double[]{
            Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY
         };

         for (long key : blocks.keySet()) {
            BlockPos p = BlockPos.of(key);
            b[0] = Math.min(b[0], (double)p.getX());
            b[1] = Math.min(b[1], (double)p.getY());
            b[2] = Math.min(b[2], (double)p.getZ());
            b[3] = Math.max(b[3], (double)(p.getX() + 1));
            b[4] = Math.max(b[4], (double)(p.getY() + 1));
            b[5] = Math.max(b[5], (double)(p.getZ() + 1));
         }

         return new Vector3d((b[0] + b[3]) / 2.0, (b[1] + b[4]) / 2.0, (b[2] + b[5]) / 2.0);
      }
   }

   public static Set<Long> exterior(Map<Long, BlockState> blocks) {
      return WingRecognition.exterior(blocks);
   }
}
