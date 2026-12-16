// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class WingRecognition {
   private final Map<Long, BlockState> blocks;
   private final Predicate<BlockPos> boundaryAllowed;
   private final Set<Long> outside = new HashSet<>();
   private final Set<Long> exposed = new HashSet<>();
   private final int[] min = new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
   private final int[] max = new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};

   private WingRecognition(Map<Long, BlockState> blocks, Predicate<BlockPos> allowed) {
      this.blocks = blocks;
      this.boundaryAllowed = allowed;
      this.flood();
   }

   public static WingRecognition.Report identify(Map<Long, BlockState> blocks, BlockGetter getter, Collection<LiftProviderContext> providers) {
      return identify(blocks, getter, providers, p -> true);
   }

   public static WingRecognition.Report identify(
      Map<Long, BlockState> blocks, BlockGetter getter, Collection<LiftProviderContext> providers, Predicate<BlockPos> allowed
   ) {
      return identifyKnownSails(blocks, SailCompatibility.discover(blocks, providers), allowed);
   }

   static Report identifyKnownSails(Map<Long, BlockState> blocks, Map<Long, LiftProviderContext> sails,
                                   Predicate<BlockPos> allowed) {
      return sails.isEmpty() ? new WingRecognition.Report(List.of(), 0, "") : new WingRecognition(blocks, allowed).group(sails);
   }

   public static Set<Long> exterior(Map<Long, BlockState> blocks) {
      return Set.copyOf((new WingRecognition(blocks, p -> true)).exposed);
   }

   private static boolean sameSail(LiftProviderContext a, LiftProviderContext b) {
      return b != null && FlapCompatibility.isIntegratedSail(a.state()) == FlapCompatibility.isIntegratedSail(b.state())
          && SailCompatibility.directionAxis(a.dir()) == SailCompatibility.directionAxis(b.dir());
   }

   private static boolean hasFace(LiftProviderContext sail, Map<Long, LiftProviderContext> all) {
      for (Direction direction : Direction.values()) if (sameSail(sail, all.get(sail.pos().relative(direction).asLong()))) return true;
      return false;
   }

   private static int coord(BlockPos p, int axis) {
      return axis == 0 ? p.getX() : (axis == 1 ? p.getY() : p.getZ());
   }

   private void flood() {
      if (!this.blocks.isEmpty()) {
         for (long k : this.blocks.keySet()) {
            BlockPos p = BlockPos.of(k);

            for (int a = 0; a < 3; a++) {
               this.min[a] = Math.min(this.min[a], coord(p, a) - 1);
               this.max[a] = Math.max(this.max[a], coord(p, a) + 1);
            }
         }

         long volume = 1L;

         for (int a = 0; a < 3; a++) {
            long size = (long)this.max[a] - (long)this.min[a] + 1L;
            if (size <= 0L || size > 4000000L / volume) {
               throw new IllegalArgumentException("wing exterior scan exceeds 4 million cells");
            }

            volume *= size;
         }

         ArrayDeque<BlockPos> queue = new ArrayDeque<>();
         BlockPos start = new BlockPos(this.min[0], this.min[1], this.min[2]);
         queue.add(start);
         this.outside.add(start.asLong());

         while (!queue.isEmpty()) {
            BlockPos p = queue.removeFirst();

            for (Direction d : Direction.values()) {
               BlockPos n = p.relative(d);
               if (n.getX() >= this.min[0]
                  && n.getY() >= this.min[1]
                  && n.getZ() >= this.min[2]
                  && n.getX() <= this.max[0]
                  && n.getY() <= this.max[1]
                  && n.getZ() <= this.max[2]) {
                  if (this.blocks.containsKey(n.asLong())) {
                     this.exposed.add(n.asLong());
                  } else if (this.outside.add(n.asLong())) {
                     queue.addLast(n);
                  }
               }
            }
         }
      }
   }

   private WingRecognition.Report group(Map<Long, LiftProviderContext> sails) {
      TreeMap<Long, LiftProviderContext> remaining = new TreeMap<>(sails);
      remaining.values().removeIf(p -> !this.boundaryAllowed.test(p.pos()));
      Map<Long, LiftProviderContext> eligible = Map.copyOf(remaining);
      var faceConnected = new HashSet<Long>();
      for (var sail : eligible.values()) if (hasFace(sail, eligible)) faceConnected.add(sail.pos().asLong());
      int rejected = sails.size() - remaining.size();
      ArrayList<WingRecognition.Region> regions = new ArrayList<>();

      while (!remaining.isEmpty()) {
         LiftProviderContext seed = remaining.pollFirstEntry().getValue();
         ArrayDeque<LiftProviderContext> queue = new ArrayDeque<>();
         TreeSet<Long> positions = new TreeSet<>();
         int[] axes = new int[3];
         LiftProviderContext exposedAnchor = null;
         queue.add(seed);

         while (!queue.isEmpty()) {
            LiftProviderContext current = queue.removeFirst();
            long key = current.pos().asLong();
            if (this.exposed.contains(key) && (exposedAnchor == null || key < exposedAnchor.pos().asLong())) {
               exposedAnchor = current;
            }

            positions.add(key);
            int axis = SailCompatibility.directionAxis(current.dir());
            if (axis >= 0) {
               axes[axis]++;
            }

            for (int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++){
               int count = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
               if(count == 0 || count == 3)continue;
               LiftProviderContext next=remaining.get(current.pos().offset(dx,dy,dz).asLong());
               if(sameSail(current, next) && (count == 1 || !faceConnected.contains(key) && !faceConnected.contains(next.pos().asLong()))){
                  remaining.remove(next.pos().asLong());queue.addLast(next);
               }
            }
         }

         if (exposedAnchor == null) {
            rejected += positions.size();
         } else {
            int axis = SailCompatibility.directionAxis(exposedAnchor.dir());
            if (axis < 0) {
               axis = 1;
            }

            for (int i = 0; i < axes.length; i++) {
               if (axes[i] > axes[axis]) {
                  axis = i;
               }
            }

            Vec3 normal = axis == 0 ? new Vec3(1.0, 0.0, 0.0) : (axis == 1 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(0.0, 0.0, 1.0));
            LiftProviderContext anchor = new LiftProviderContext(exposedAnchor.pos(), exposedAnchor.state(), normal);
            regions.add(new WingRecognition.Region(anchor, positions, 0.125));
         }
      }

      return new WingRecognition.Report(regions, rejected, rejected == 0 ? "" : "帆埋在封闭结构中，需手动确认");
   }

   public static record Region(LiftProviderContext anchor, Set<Long> positions, double thickness) {
      public Region(LiftProviderContext anchor, Set<Long> positions, double thickness) {
         positions = Set.copyOf(positions);
         this.anchor = anchor;
         this.positions = positions;
         this.thickness = thickness;
      }
   }

   public static record Report(List<WingRecognition.Region> regions, int rejected, String reason) {
      public Report(List<WingRecognition.Region> regions, int rejected, String reason) {
         regions = List.copyOf(regions);
         this.regions = regions;
         this.rejected = rejected;
         this.reason = reason;
      }
   }
}
