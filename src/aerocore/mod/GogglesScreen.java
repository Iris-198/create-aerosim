// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class GogglesScreen extends AbstractContainerScreen<GogglesMenu> {
   private final Button[] toggles = new Button[6];
   private Button unbind;
   private Button master;
   private Button up;
   private Button down;
   private Button side;
   private Button bodies;
   private static final String[] KEYS = new String[]{"SkinVisible", "EdgesVisible", "CentersVisible", "AxesVisible", "ForcesVisible", "ShocksVisible"};
   private static final String[] NAMES = new String[]{"蒙皮", "边界强调", "质心 / 气动中心", "体轴", "合力箭头", "激波诊断"};

   public GogglesScreen(GogglesMenu menu, Inventory inv, Component title) {
      super(menu, inv, title);
      this.imageWidth = 360;
      this.imageHeight = 254;
   }

   private Button button(int x, int y, int w, String title, int id) {
      return (Button)this.addRenderableWidget(Button.builder(Component.literal(title), b -> {
         if (this.minecraft != null && this.minecraft.gameMode != null) {
            this.minecraft.gameMode.handleInventoryButtonClick(((GogglesMenu)this.menu).containerId, id);
         }
      }).bounds(this.leftPos + x, this.topPos + y, w, 20).build());
   }

   protected void init() {
      this.imageHeight = this.height < 260 ? 238 : 254;
      super.init();
      this.master = this.button(190, 28, 154, "", 7);
      this.side = (Button)this.addRenderableWidget(Button.builder(Component.literal(""), b -> {
         if (this.minecraft != null && this.minecraft.gameMode != null) {
            this.minecraft.gameMode.handleInventoryButtonClick(((GogglesMenu)this.menu).containerId, 17);
         }
      }).bounds(this.leftPos + 271, this.topPos + 50, 73, 14).build());
      int fit = this.imageHeight - 254;

      for (int i = 0; i < 6; i++) {
         this.toggles[i] = this.button(16, 52 + (fit == 0 ? 21 : 18) * i, 155, "", i == 5 ? 6 : i);
      }

      this.bodies=this.button(16,181+fit,155,"",18);
      this.down = this.button(16, 204 + fit, 46, "下移", 9);
      this.up = this.button(67, 204 + fit, 46, "上移", 8);
      this.button(118, 204 + fit, 53, "归零", 10);
      this.unbind = this.button(16, 227 + fit, 155, "解除眼镜绑定", 5);
      this.button(190, 181 + fit, 26, "−", 11);
      this.button(318, 181 + fit, 26, "+", 12);
      this.button(190, 204 + fit, 26, "上", 13);
      this.button(318, 204 + fit, 26, "下", 14);
      this.button(190, 227 + fit, 96, "切换告警颜色", 15);
      this.button(291, 227 + fit, 53, "重置", 16);
      this.sync();
      this.syncSide();
   }

   private void sync() {
      if(bodies!=null){bodies.setMessage(Component.literal(menu.separateBodies()?"气动显示：各物理体":"气动显示：整体等效"));bodies.active=menu.enabled();}
      for (int i = 0; i < 6; i++) {
         if (this.toggles[i] != null) {
            this.toggles[i].setMessage(Component.literal(NAMES[i] + "：" + (((GogglesMenu)this.menu).visible(null, KEYS[i], true) ? "§a开启" : "§7关闭")));
            this.toggles[i].active = ((GogglesMenu)this.menu).enabled();
         }
      }

      if (this.master != null) {
         this.master.setMessage(Component.literal("眼镜总开关：" + (((GogglesMenu)this.menu).enabled() ? "§a开启" : "§7关闭")));
      }

      if (this.unbind != null) {
         this.unbind.active = ((GogglesMenu)this.menu).isBound();
      }

      if (this.up != null) {
         this.up.active = ((GogglesMenu)this.menu).verticalOffset() < 6.0;
      }

      if (this.down != null) {
         this.down.active = ((GogglesMenu)this.menu).verticalOffset() > -6.0;
      }
   }

   private void syncSide() {
      this.side.setMessage(Component.literal(((GogglesMenu)this.menu).hudLeft() ? "位置：左侧" : "位置：右侧"));
   }

   protected void containerTick() {
      super.containerTick();
      this.sync();
      this.syncSide();
   }

   protected void renderBg(GuiGraphics g, float partial, int x, int y) {
      g.fill(this.leftPos, this.topPos, this.leftPos + this.imageWidth, this.topPos + this.imageHeight, -267117530);
      g.renderOutline(this.leftPos, this.topPos, this.imageWidth, this.imageHeight, -11177856);
      g.fill(this.leftPos + 190, this.topPos + 65, this.leftPos + 344, this.topPos + this.imageHeight - 77, -14469823);
   }

   protected void renderLabels(GuiGraphics g, int x, int y) {
      g.drawString(this.font, this.title, 12, 12, 16777215, false);
      g.drawString(this.font, ((GogglesMenu)this.menu).isBound() ? "§a已绑定物理体" : "§7未绑定物理体", 16, 32, 16777215, false);
      g.drawString(this.font, "HUD 预览", 190, 53, 11189450, false);
      g.drawString(
         this.font, "佩戴高度 " + String.format(Locale.ROOT, "%+.2f px", ((GogglesMenu)this.menu).verticalOffset()), 16, this.imageHeight - 63, 16777215, false
      );
      g.drawCenteredString(this.font, "大小 " + ((GogglesMenu)this.menu).hudScale() + "%", 267, this.imageHeight - 67, 15003637);
      g.drawCenteredString(this.font, "高度 " + ((GogglesMenu)this.menu).hudHeight() + "%", 267, this.imageHeight - 44, 15003637);
      float previewScale = this.imageHeight == 254 ? 0.49F : 0.42F;
      AeroHudClient.draw(
         g,
         this.font,
         AeroHudClient.SAMPLE,
         "失速（示例）",
         Math.round((float)((GogglesMenu)this.menu).hudScale() * previewScale),
         ((GogglesMenu)this.menu).hudHeight(),
         ((GogglesMenu)this.menu).warningColor(),
         194,
         68,
         340,
         this.imageHeight - 80,
         ((GogglesMenu)this.menu).hudLeft()
      );
   }
}
