// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public final class FunctionalBlockShape {
   private static final Set<String> SWITCH_PROPERTIES = Set.of(
      "powered",
      "power",
      "open",
      "lit",
      "enabled",
      "triggered",
      "extended",
      "attached",
      "disarmed",
      "conditional",
      "inverted",
      "active",
      "running",
      "has_record",
      "has_book",
      "occupied",
      "locked",
      "crafting",
      "signal_fire",
      "delay",
      "mode",
      "output",
      "output_signal",
      "in_wall"
   );
   private static final List<AABB> CUBE = List.of(new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));

   private FunctionalBlockShape() {
   }

   public static boolean isFunctional(BlockState state) {
      return state.hasBlockEntity()
         || state.getBlock() instanceof AeroControllerBlock
         || state.getProperties().stream().anyMatch(property -> SWITCH_PROPERTIES.contains(property.getName()));
   }

   public static List<AABB> boxes(BlockState state, BlockGetter level, BlockPos position) {
      return isFunctional(state) ? CUBE : state.getCollisionShape(level, position).toAabbs();
   }

   public static BlockState fingerprintState(BlockState state) {
      return isFunctional(state) ? state.getBlock().defaultBlockState() : state;
   }
}
