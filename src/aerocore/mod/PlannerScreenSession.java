// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

final class PlannerScreenSession {
   private static final Map<UUID, WingPlannerMenu> OPEN = new HashMap<>();

   private PlannerScreenSession() {
   }

   static void open(Player player, int request) {
      if (player instanceof ServerPlayer server && request > 0 && player.isAlive() && player.containerMenu == player.inventoryMenu) {
         ItemStack stack = WingPlannerItem.held(player);
         if (stack.isEmpty()) {
            return;
         }

         PlannerSelection.finish(player);
         WingPlannerMenu session = new WingPlannerMenu(request, player.getInventory(), stack);
         OPEN.put(server.getUUID(), session);
         PlannerPlayerData.sync(server);
         session.push(true);
         return;
      }
   }

   static WingPlannerMenu get(Player player) {
      WingPlannerMenu session = OPEN.get(player.getUUID());
      return session != null && player.containerMenu == player.inventoryMenu && session.stillValid(player) ? session : null;
   }

   static void close(Player player) {
      OPEN.remove(player.getUUID());
   }

   static void clear() {
      OPEN.clear();
   }

   static void tick(MinecraftServer server) {
      OPEN.entrySet().removeIf(entry -> {
         ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
         if (player != null && get(player) != null) {
            entry.getValue().push(false);
            return false;
         } else {
            return true;
         }
      });
   }

   private static ResourceLocation id(String path) {
      return ResourceLocation.fromNamespaceAndPath("aerodynamics", path);
   }

   static record Command(int request, UUID token, int button) implements CustomPacketPayload {
      static final Type<PlannerScreenSession.Command> TYPE = new Type(PlannerScreenSession.id("planner_screen_button"));
      static final StreamCodec<FriendlyByteBuf, PlannerScreenSession.Command> CODEC = StreamCodec.of((b, p) -> {
         b.writeVarInt(p.request);
         b.writeUUID(p.token);
         b.writeVarInt(p.button);
      }, b -> new PlannerScreenSession.Command(b.readVarInt(), b.readUUID(), b.readVarInt()));

      public Type<PlannerScreenSession.Command> type() {
         return TYPE;
      }

      void run(Player player) {
         WingPlannerMenu session = PlannerScreenSession.get(player);
         if (session != null) {
            if (this.button == -1) {
               if (session.matches(this.request, this.token) || this.token.equals(PlannerPayloads.NONE) && session.containerId == this.request) {
                  PlannerScreenSession.close(player);
               }
            } else if (session.matches(this.request, this.token)) {
               session.clickMenuButton(player, this.button);
            }
         }
      }
   }

   static record Open(int request) implements CustomPacketPayload {
      static final Type<PlannerScreenSession.Open> TYPE = new Type(PlannerScreenSession.id("planner_screen_open"));
      static final StreamCodec<FriendlyByteBuf, PlannerScreenSession.Open> CODEC = StreamCodec.of(
         (b, p) -> b.writeVarInt(p.request), b -> new PlannerScreenSession.Open(b.readVarInt())
      );

      public Type<PlannerScreenSession.Open> type() {
         return TYPE;
      }
   }
}
