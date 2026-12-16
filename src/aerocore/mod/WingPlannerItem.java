// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item.Properties;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class WingPlannerItem extends Item implements PlannerTool {
   public WingPlannerItem(Properties p) {
      super(p.stacksTo(1));
   }

   public static ItemStack held(Player p) {
      for (InteractionHand hand : InteractionHand.values()) {
         ItemStack stack = p.getItemInHand(hand);
         if (stack.getItem() instanceof WingPlannerItem) {
            return stack;
         }
      }

      return ItemStack.EMPTY;
   }

   public static ItemStack find(Player p) {
      ItemStack held = held(p);
      if (!held.isEmpty()) {
         return held;
      } else {
         for (ItemStack stack : p.getInventory().items) {
            if (stack.getItem() instanceof WingPlannerItem) {
               return stack;
            }
         }

         return ItemStack.EMPTY;
      }
   }

   public static CompoundTag read(ItemStack s) {
      return ((CustomData)s.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)).copyTag();
   }

   public static void write(ItemStack s, CompoundTag t) {
      s.set(DataComponents.CUSTOM_DATA, CustomData.of(t));
   }

   public static void interact(Level level, BlockPos pos, Player p, InteractionHand hand) {
      if (!level.isClientSide()) {
         ItemStack stack = p.getItemInHand(hand);
         if (stack.getItem() instanceof WingPlannerItem) {
            if (!PlannerSelection.active(p)) {
               SubLevel sub = Sable.HELPER.getContaining(level, pos);
               if (sub == null) {
                  p.displayClientMessage(Component.literal("§c控制器尚未装配到物理体"), true);
               } else {
                  PlannerPlayerData.migrate(p, stack);
                  List<UUID> ids = PlannerPlayerData.bindings(p);
                  UUID assembly=PlannerPlayerData.assemblyId(sub.getUniqueId());
                  if (!ids.stream().map(PlannerPlayerData::assemblyId).toList().contains(assembly)) {
                     if (ids.size() >= 16) {
                        p.displayClientMessage(Component.literal("§c最多绑定16个物理体，请先解绑"), true);
                        return;
                     }

                     ids.add(assembly);
                     PlannerPlayerData.save(p, ids);
                  }

                  PlannerPlayerData.select(p, PlannerPlayerData.assemblies(p).indexOf(assembly));
                  PlannerPlayerData.sync(p);
                  p.displayClientMessage(Component.literal("§a规划工具已绑定 · 手持工具按右Alt打开"), true);
               }
            }
         }
      }
   }

   public InteractionResult useOn(UseOnContext c) {
      Player p = c.getPlayer();
      if (p == null) {
         return InteractionResult.PASS;
      } else if (c.getLevel().getBlockState(c.getClickedPos()).getBlock() instanceof AeroControllerBlock) {
         interact(c.getLevel(), c.getClickedPos(), p, c.getHand());
         return InteractionResult.sidedSuccess(c.getLevel().isClientSide());
      } else {
         var sub=Sable.HELPER.getContaining(c.getLevel(),c.getClickedPos());var ship=sub==null?null:AeroRegistry.peek(sub.getUniqueId());
         if(ship!=null&&ship.controller!=null&&!ship.controller.isRemoved()){
            interact(c.getLevel(),c.getClickedPos(),p,c.getHand());return InteractionResult.sidedSuccess(c.getLevel().isClientSide());
         }
         return InteractionResult.PASS;
      }
   }
}
