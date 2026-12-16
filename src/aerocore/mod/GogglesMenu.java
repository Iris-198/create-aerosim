// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

public final class GogglesMenu extends AbstractContainerMenu {
   private static final int COUNT = 22;
   private static final String[] FLAGS = new String[]{"SkinVisible", "EdgesVisible", "CentersVisible", "AxesVisible", "ForcesVisible"};
   private final ItemStack stack;
   private final InteractionHand hand;
   private final ContainerData data;

   public GogglesMenu(int id, Inventory inventory, final InteractionHand hand) {
      super((MenuType)Aerodynamics.GOGGLES_MENU.get(), id);
      this.hand = hand;
      this.stack = inventory.player.getItemInHand(hand);
      this.data = new ContainerData() {
         public int get(int i) {
            if(i==21)return AeroGogglesItem.flag(GogglesMenu.this.stack,"SeparateBodies",false)?1:0;
            if (i == 5) {
               return AeroGogglesItem.enabled(GogglesMenu.this.stack) ? 1 : 0;
            } else if (i == 15) {
               return AeroGogglesItem.flag(GogglesMenu.this.stack, "ShocksVisible", true) ? 1 : 0;
            } else if (i < 5) {
               return AeroGogglesItem.flag(GogglesMenu.this.stack, GogglesMenu.FLAGS[i], true) ? 1 : 0;
            } else if (i < 13) {
               return 0;
            } else if (i == 13) {
               return AeroGogglesItem.bound(GogglesMenu.this.stack) == null ? 0 : 1;
            } else if (i == 16) {
               return (int)Math.round(AeroGogglesItem.verticalOffset(GogglesMenu.this.stack) * 4.0);
            } else if (i == 17) {
               return AeroHud.scale(GogglesMenu.this.stack);
            } else if (i == 18) {
               return AeroHud.height(GogglesMenu.this.stack);
            } else if (i == 19) {
               return AeroHud.color(GogglesMenu.this.stack);
            } else if (i == 20) {
               return AeroHud.left(GogglesMenu.this.stack) ? 1 : 0;
            } else {
               return hand.ordinal();
            }
         }

         public void set(int i, int v) {
         }

         public int getCount() {
            return 22;
         }
      };
      this.addDataSlots(this.data);
   }

   private GogglesMenu(int id) {
      super((MenuType)Aerodynamics.GOGGLES_MENU.get(), id);
      this.stack = ItemStack.EMPTY;
      this.hand = InteractionHand.MAIN_HAND;
      this.data = new SimpleContainerData(22);
      this.data.set(17, 100);
      this.data.set(18, 18);
      this.addDataSlots(this.data);
   }

   public static GogglesMenu client(int id, Inventory inventory) {
      return new GogglesMenu(id);
   }

   public boolean isBound() {
      return this.data.get(13) != 0;
   }

   public double verticalOffset() {
      return (double)this.data.get(16) / 4.0;
   }

   public int hudScale() {
      return this.data.get(17);
   }

   public int hudHeight() {
      return this.data.get(18);
   }

   public int warningColor() {
      return this.data.get(19);
   }

   public boolean hudLeft() {
      return this.data.get(20) != 0;
   }

   public boolean separateBodies(){return data.get(21)!=0;}
   public boolean enabled() {
      return this.data.get(5) != 0;
   }

   public boolean visible(Player player, String key, boolean fallback) {
      if (key.equals("ShocksVisible")) {
         return this.data.get(15) != 0;
      } else {
         for (int i = 0; i < FLAGS.length; i++) {
            if (FLAGS[i].equals(key)) {
               return this.data.get(i) != 0;
            }
         }

         return fallback;
      }
   }

   public int color(Player player, String key, int fallback) {
      return fallback;
   }

   public void setColor(Player player, String key, int value) {
   }

   public boolean clickMenuButton(Player player, int id) {
      if (!this.stillValid(player)) {
         return false;
      } else {
         if(id==18){var tag=AeroGogglesItem.read(stack);tag.putBoolean("SeparateBodies",!AeroGogglesItem.flag(stack,"SeparateBodies",false));AeroGogglesItem.write(stack,tag);}
         else if (id == 7) {
            AeroGogglesItem.toggleEnabled(this.stack);
         } else if (id == 6) {
            CompoundTag tag = AeroGogglesItem.read(this.stack);
            tag.putBoolean("ShocksVisible", !AeroGogglesItem.flag(this.stack, "ShocksVisible", true));
            AeroGogglesItem.write(this.stack, tag);
         } else if (id == 8 || id == 9 || id == 10) {
            CompoundTag tag = AeroGogglesItem.read(this.stack);
            double offset = id == 10 ? 0.0 : AeroGogglesItem.verticalOffset(this.stack) + (id == 8 ? 0.25 : -0.25);
            tag.putDouble("VisorVerticalOffset", Math.clamp(offset, -6.0, 6.0));
            AeroGogglesItem.write(this.stack, tag);
         } else if (id >= 11 && id <= 17) {
            CompoundTag tag = AeroGogglesItem.read(this.stack);
            switch (id) {
               case 11:
               case 12:
                  tag.putInt("AeroHudScale", Math.clamp((long)(AeroHud.scale(this.stack) + (id == 11 ? -5 : 5)), 65, 160));
                  break;
               case 13:
               case 14:
                  tag.putInt("AeroHudHeight", Math.clamp((long)(AeroHud.height(this.stack) + (id == 13 ? -5 : 5)), 0, 100));
                  break;
               case 15:
                  tag.putInt("AeroHudWarningColor", (AeroHud.color(this.stack) + 1) % AeroHud.COLORS.length);
                  break;
               case 16:
                  tag.remove("AeroHudScale");
                  tag.remove("AeroHudHeight");
                  tag.remove("AeroHudWarningColor");
                  tag.remove("AeroHudLeft");
                  break;
               case 17:
                  tag.putBoolean("AeroHudLeft", !AeroHud.left(this.stack));
            }

            AeroGogglesItem.write(this.stack, tag);
         } else if (id == 5) {
            AeroGogglesItem.unbind(this.stack);
         } else {
            if (id < 0 || id >= FLAGS.length) {
               return false;
            }

            String key = FLAGS[id];
            CompoundTag tag = AeroGogglesItem.read(this.stack);
            tag.putBoolean(key, !AeroGogglesItem.flag(this.stack, key, true));
            AeroGogglesItem.write(this.stack, tag);
         }

         player.getInventory().setChanged();
         this.broadcastFullState();
         return true;
      }
   }

   public ItemStack quickMoveStack(Player player, int index) {
      return ItemStack.EMPTY;
   }

   public boolean stillValid(Player player) {
      return player.isAlive() && this.stack.getItem() instanceof AeroGogglesItem && player.getItemInHand(this.hand) == this.stack;
   }
}
