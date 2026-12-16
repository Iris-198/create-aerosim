// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent.Post;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(
   modid = "aerodynamics",
   value = {Dist.CLIENT}
)
public final class WingPlannerKeys {
   private static int request;

   private WingPlannerKeys() {
   }

   @SubscribeEvent
   public static void tick(Post e) {
      Minecraft mc = Minecraft.getInstance();

      while (AeroClient.PLANNER_KEY.consumeClick()) {
         if (mc.player != null && mc.screen == null && !WingPlannerItem.held(mc.player).isEmpty()) {
            PlannerPayloads.PickState session = WingSelectionClient.state();
            if (session != null && mc.player.isShiftKeyDown()) {
               PacketDistributor.sendToServer(new PlannerPayloads.PickClick(session.token(), Long.MIN_VALUE, false), new CustomPacketPayload[0]);
            }

            int id = request = request == Integer.MAX_VALUE ? 1 : request + 1;
            mc.setScreen(new WingPlannerScreen(id));
            PacketDistributor.sendToServer(new PlannerScreenSession.Open(id), new CustomPacketPayload[0]);
         }
      }

      while (AeroClient.VISOR_KEY.consumeClick()) {
         if (mc.player != null && mc.screen == null && AeroGogglesItem.isWorn(mc.player)) {
            PacketDistributor.sendToServer(new ToggleWornVisor(), new CustomPacketPayload[0]);
         }
      }
   }
}
