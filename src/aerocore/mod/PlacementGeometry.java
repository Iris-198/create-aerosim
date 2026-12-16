// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.core.HolderLookup.RegistryLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedData.Factory;

public final class PlacementGeometry extends SavedData {
   private static final List<String> MOVING = List.of(
      "open", "powered", "extended", "active", "enabled", "triggered", "attached", "pressed", "lit", "power", "running", "moving", "in_wall"
   );
   private static final Factory<PlacementGeometry> FACTORY = new Factory<>(PlacementGeometry::new, PlacementGeometry::load);
   private final Map<Long, BlockState> initial = new TreeMap<>();

   private static PlacementGeometry state(ServerLevel level) {
      return (PlacementGeometry)level.getDataStorage().computeIfAbsent(FACTORY, "aerodynamics_placement_geometry");
   }

   public static boolean variable(BlockState s) {
      if (s.getBlock() instanceof AeroControllerBlock) {
         return true;
      } else {
         for (Property<?> property : s.getProperties()) {
            if (MOVING.contains(property.getName())) {
               return true;
            }
         }

         return false;
      }
   }

   static BlockState frozen(BlockGetter world, BlockPos pos, BlockState live) {
      if (world instanceof AssemblyBlocks || !variable(live)) {
         return live;
      } else {
         if (world instanceof ServerLevel level) {
            BlockState saved = state(level).initial.get(pos.asLong());
            if (saved != null && saved.getBlock() == live.getBlock()) {
               return saved;
            }
         }

         BlockState canonical = live.getBlock().defaultBlockState();
         if (live.getBlock() instanceof AeroControllerBlock) {
            return canonical;
         } else {
            for (Property<?> p : live.getProperties()) {
               if (MOVING.contains(p.getName())) {
                  live = reset(live, canonical, p);
               }
            }

            return live;
         }
      }
   }

   private static <T extends Comparable<T>> BlockState reset(BlockState live, BlockState initial, Property<T> p) {
      return (BlockState)live.setValue(p, initial.getValue(p));
   }

   public static void placed(ServerLevel level, BlockPos pos, BlockState previous, BlockState next) {
      if (previous.getBlock() != next.getBlock() && (variable(previous) || variable(next)) && level.getServer().isSameThread()) {
         store(level, pos, variable(next) ? next : null);
      }
   }

   private static void store(ServerLevel level, BlockPos pos, BlockState captured) {
      PlacementGeometry data = state(level);
      BlockState previous = captured == null ? data.initial.remove(pos.asLong()) : data.initial.put(pos.asLong(), captured);
      if (previous != captured) {
         data.setDirty();
      }
   }

   public static List<PlacementGeometry.Move> prepare(ServerLevel from, AssemblyTransform transform, Iterable<BlockPos> blocks) {
      ArrayList<PlacementGeometry.Move> pending = new ArrayList<>();

      for (BlockPos pos : blocks) {
         BlockState present = from.getBlockState(pos);
         if (variable(present)) {
            pending.add(new PlacementGeometry.Move(pos.immutable(), transform.apply(pos), transform.apply(frozen(from, pos, present))));
         }
      }

      return pending;
   }

   public static void finish(ServerLevel from, ServerLevel to, List<PlacementGeometry.Move> pending) {
      for (PlacementGeometry.Move move : pending) {
         if (from.getBlockState(move.from).getBlock() != move.snapshot.getBlock()) {
            store(from, move.from, null);
         }
      }

      for (PlacementGeometry.Move movex : pending) {
         if (to.getBlockState(movex.to).getBlock() == movex.snapshot.getBlock()) {
            store(to, movex.to, movex.snapshot);
         }
      }
   }

   public CompoundTag save(CompoundTag tag, Provider providers) {
      ListTag values = new ListTag();
      this.initial.forEach((key, block) -> {
         CompoundTag e = new CompoundTag();
         e.putLong("Pos", key);
         e.put("State", NbtUtils.writeBlockState(block));
         values.add(e);
      });
      tag.put("Placements", values);
      return tag;
   }

   private static PlacementGeometry load(CompoundTag tag, Provider providers) {
      PlacementGeometry result = new PlacementGeometry();
      RegistryLookup<Block> blocks = providers.lookupOrThrow(Registries.BLOCK);

      for (Tag value : tag.getList("Placements", 10)) {
         CompoundTag e = (CompoundTag)value;
         BlockState s = NbtUtils.readBlockState(blocks, e.getCompound("State"));
         if (variable(s)) {
            result.initial.put(e.getLong("Pos"), s);
         }
      }

      return result;
   }

   public static record Move(BlockPos from, BlockPos to, BlockState snapshot) {
   }
}
