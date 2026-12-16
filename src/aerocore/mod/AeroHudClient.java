// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent.Post;

@EventBusSubscriber(
   modid = "aerodynamics",
   value = {Dist.CLIENT}
)
public final class AeroHudClient {
   static final List<String> SAMPLE = List.of(
      "马赫数  1.02", "迎角  4.2°", "合力  84.0 pN", "升力系数 CL  0.42", "阻力系数 CD  0.083", "升阻比 L/D  5.06", "钝度  24%", "整体蒙皮  722 面 · 184 方块", "安全限幅保留  100% / 100%"
   );
   private static AeroHud frame;
   private static Object level;
   private static long expires;

   private AeroHudClient() {
   }

   static void receive(AeroHud data) {
      Minecraft client = Minecraft.getInstance();
      if (client.level != null && data.dimension().equals(client.level.dimension().location())) {
         frame = data.empty() ? null : data;
         level = client.level;
         expires = System.nanoTime() + 1250000000L;
      }
   }

   @SubscribeEvent
   public static void overlay(Post event) {
      Minecraft client = Minecraft.getInstance();
      if (client.level != level || System.nanoTime() > expires) {
         frame = null;
      } else if (frame != null && client.player != null && !client.options.hideGui && client.screen == null) {
         ItemStack stack = AeroGogglesItem.worn(client.player);
         UUID bound = AeroGogglesItem.bound(stack);
         if (frame.ship().equals(bound) && AeroGogglesItem.enabled(stack)) {
            GuiGraphics g = event.getGuiGraphics();
            boolean left = AeroHud.left(stack);
            int width = Math.min(g.guiWidth() - 12, Math.max(156, g.guiWidth() / 2));
            int x = left ? 8 : g.guiWidth() - 8 - width;
            draw(
               g,
               client.font,
               frame.rows(),
               frame.warning(),
               AeroHud.scale(stack),
               AeroHud.height(stack),
               AeroHud.color(stack),
               x,
               8,
               x + width,
               g.guiHeight() - 12,
               left
            );
         }
      }
   }

   static void draw(
      GuiGraphics g, Font font, List<String> rows, String warning, int scale, int position, int color, int x0, int y0, int right, int bottom, boolean left
   ) {
      int count = rows.size() + (warning.isBlank() ? 0 : 1);
      if (count != 0 && right - x0 >= 20 && bottom - y0 >= 15) {
         float size = Math.min((float)scale / 100.0F, (float)(bottom - y0) / (float)(count * 11 + 8));
         int y = y0 + Math.round(Math.max(0.0F, (float)(bottom - y0) - (float)(count * 11 + 8) * size) * (float)position / 100.0F);
         int max = Math.max(12, (int)((float)(right - x0) / size) - 8);
         int width = 0;

         for (String row : rows) {
            width = Math.max(width, font.width(row));
         }

         if (!warning.isBlank()) {
            width = Math.max(width, font.width("告警  " + warning));
         }

         width = Math.min(width, max);
         PoseStack pose = g.pose();
         pose.pushPose();

         try {
            pose.translate(left ? (float)x0 : (float)right, (float)y, 0.0F);
            pose.scale(size, size, 1.0F);
            int start = left ? 0 : -width - 8;
            g.fill(start, 0, start + width + 8, count * 11 + 8, -1777330142);
            int line = 4;

            for (String row : rows) {
               g.drawString(font, font.plainSubstrByWidth(row, max), start + 4, line, 15003637, false);
               line += 11;
            }

            if (!warning.isBlank()) {
               g.drawString(
                  font,
                  font.plainSubstrByWidth("告警  " + warning, max),
                  start + 4,
                  line,
                  AeroHud.COLORS[Math.clamp((long)color, 0, AeroHud.COLORS.length - 1)],
                  false
               );
            }
         } finally {
            pose.popPose();
         }
      }
   }
}
