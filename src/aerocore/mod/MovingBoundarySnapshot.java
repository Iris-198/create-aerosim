// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.SkinSdf;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

public final class MovingBoundarySnapshot {
   private final Map<KinematicContraption, Map<Long, LiftProviderContext>> original = new IdentityHashMap<>();
   private final Map<KinematicContraption, Map<Long, BlockState>> material = new IdentityHashMap<>();
   private final SkinSdf hull;

   public MovingBoundarySnapshot(ServerSubLevel sub, List<SailWing> wings, SkinSdf hull) {
      this.hull = hull;

      for (SailWing wing : wings) {
         if (wing.contraption() != null) {
            Map<Long, BlockState> positions = this.material.computeIfAbsent(wing.contraption(), cx -> new HashMap<>());

            for (long key : wing.positions()) {
               positions.put(key, Blocks.AIR.defaultBlockState());
               BlockPos position = BlockPos.of(key);

               for (Direction d : Direction.values()) {
                  positions.put(position.relative(d).asLong(), Blocks.AIR.defaultBlockState());
               }
            }
         }
      }

      for (KinematicContraption c : sub.getPlot().getContraptions()) {
         if (c.sable$isValid()) {
            Map<Long, BlockState> blocks = ShipFitter.readMovingBlocks(c);
            this.original.put(c, SailCompatibility.discover(blocks, c.sable$liftProviders().values()));
            this.material.put(c,new HashMap<>(blocks));
            Map<Long, BlockState> watched = this.material.get(c);
            if (watched != null) {
               watched.replaceAll((keyx, state) -> fingerprint(blocks.get(keyx)));
            }
         }
      }
   }

   public static boolean exposed(LiftProviderContext context, KinematicContraption c, SkinSdf hull) {
      BlockPos p = context.pos();
      Vector3d point = new Vector3d((double)p.getX() + 0.5, (double)p.getY() + 0.5, (double)p.getZ() + 0.5);
      c.sable$getLocalPose(new Pose3d(), 1.0).transformPosition(point);
      return hull.sdf(point.x, point.y, point.z) >= -0.5;
   }

   public boolean changed(ServerSubLevel sub) {
      Set<KinematicContraption> present = Collections.newSetFromMap(new IdentityHashMap<>());

      for (KinematicContraption c : sub.getPlot().getContraptions()) {
         if (c.sable$isValid()) {
            present.add(c);
            Map<Long, BlockState> blocks = ShipFitter.readMovingBlocks(c);
            if(!this.material.containsKey(c)||blocks.size()!=this.material.get(c).size())return true;

            for (Entry<Long, BlockState> entry : this.material.getOrDefault(c, Map.of()).entrySet()) {
               if (fingerprint(blocks.get(entry.getKey())) != entry.getValue()) {
                  return true;
               }
            }

            Map<Long, LiftProviderContext> before = this.original.getOrDefault(c, Map.of());

            for (LiftProviderContext sail : SailCompatibility.discover(blocks, c.sable$liftProviders().values()).values()) {
               if (!sail.equals(before.get(sail.pos().asLong())) && exposed(sail, c, this.hull)) {
                  return true;
               }
            }
         }
      }

      for (KinematicContraption cx : this.original.keySet()) {
         if (!present.contains(cx)) {
            return true;
         }
      }

      return false;
   }

   private static BlockState fingerprint(BlockState state) {
      if (state != null && !HullBlockGeometry.ignored(state)) {
         return PlacementGeometry.variable(state) && !SailCompatibility.isSail(state) ? state.getBlock().defaultBlockState() : state;
      } else {
         return Blocks.AIR.defaultBlockState();
      }
   }
}
