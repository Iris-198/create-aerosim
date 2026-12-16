// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.TreeSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent.Post;
import net.neoforged.neoforge.client.event.InputEvent.InteractionKeyMappingTriggered;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(
   modid = "aerodynamics",
   value = {Dist.CLIENT}
)
public final class WingSelectionClient {
   private static PlannerPayloads.PickState state;
   private static Object level;
   private static List<WingMaterialFrames.Frame> frames = List.of();
   private static Pose3d previous = new Pose3d();
   private static Pose3d target = new Pose3d();
   private static long poseAt;
   private static aerocore.skin.Mesh inspection;
   public static aerocore.skin.Mesh inspection(){return inspection;}

   private WingSelectionClient() {
   }

   public static PlannerPayloads.PickState state() {
      return state;
   }

   public static void receive(PlannerPayloads.PickState p) {
      Minecraft mc = Minecraft.getInstance();
      if (mc.level != null && mc.level.dimension().location().equals(p.dimension())) {
         if (!p.active()) {
            if (state != null && state.token().equals(p.token())) {
               state = null;inspection=null;frames=List.of();
            }
         } else {
            boolean fresh = state == null || !state.token().equals(p.token());
            if (fresh) frames = List.of();
            state = p;
            inspection=p.inspect()?aerocore.skin.SkinCodec.decode(p.surface()):null;
            if(mc.screen instanceof WingPlannerScreen)mc.setScreen(null);
            level = mc.level;
            if (fresh) {
               previous = PlannerSelection.pose(p.pose());
               target = new Pose3d(previous);
               poseAt = System.nanoTime();
            } else {
               receivePose(new PlannerPayloads.PickPose(p.token(), p.pose()));
            }
         }
      }
   }

   public static void receivePose(PlannerPayloads.PickPose p) {
      if (state != null && state.token().equals(p.token())) {
         previous = local();
         target = PlannerSelection.pose(p.pose());
         poseAt = System.nanoTime();
      }
   }

   public static Pose3d local() {
      double t = Math.max(0.0, Math.min(1.0, (double)(System.nanoTime() - poseAt) / 1.0E8));
      return new Pose3d(previous).lerp(target, t);
   }

   static void receiveFrames(WingMaterialFrames.State packet) {
      if (state != null && !state.inspect() && state.token().equals(packet.token())) frames = packet.frames();
   }

   static List<WingMaterialFrames.Frame> frames() { return frames; }

   public static ClientSubLevel sub() { return state == null ? null : sub(state.ship()); }

   static ClientSubLevel sub(UUID id) {
      var level = Minecraft.getInstance().level;
      if (level == null) return null;
      ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
      if (container == null) return null;
      var body = container.getSubLevel(id);
      return body instanceof ClientSubLevel client && !client.isRemoved() ? client : null;
   }

   public static boolean holding() {
      LocalPlayer p = Minecraft.getInstance().player;
      return p != null && (p.getMainHandItem().getItem() instanceof PlannerTool || p.getOffhandItem().getItem() instanceof PlannerTool);
   }

   record Target(int frame, long position) {}

   static Target target(float partial) {
      var player = Minecraft.getInstance().player;
      if (player == null) return null;
      Vec3 eye = player.getEyePosition(partial);
      var end = eye.add(player.getViewVector(partial).scale(player.blockInteractionRange()));
      Target target = null;
      double distance = Double.POSITIVE_INFINITY;
      for (int i = 0; i < frames.size(); i++) {
         var frame = frames.get(i);
         var sub = sub(frame.ship());
         if (sub == null) continue;
         TreeSet<Long> candidates = new TreeSet<>();
         for (long position : frame.candidates()) candidates.add(position);
         var hit = PlannerSelection.nearest(candidates,new Pose3d(sub.renderPose(partial)),PlannerSelection.pose(frame.pose()),eye,end);
         if (hit != null && hit.distance() < distance) {
            target = new Target(i,hit.position());
            distance = hit.distance();
         }
      }
      return target;
   }

   public static Long hit(float partial) {
      var target = target(partial);
      return target == null ? null : target.position;
   }

   @SubscribeEvent
   public static void tick(Post event) {
      Minecraft mc = Minecraft.getInstance();
      if (level != mc.level || mc.player == null) {
         state = null;inspection=null;frames=List.of();
         level = mc.level;
      }
   }

   @SubscribeEvent
   public static void gui(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
      Minecraft mc = Minecraft.getInstance();
      if (state != null && mc.screen == null) {
         GuiGraphics g = event.getGuiGraphics();
         String key = AeroClient.PLANNER_KEY.getTranslatedKeyMessage().getString();
         if(state.inspect()){
            g.fill(5,5,275,32,0xE0142230);g.drawString(mc.font,"查看翼面 · 高亮为当前选中的拟合翼面",10,9,0xFFE070,false);g.drawString(mc.font,key+" 确认并返回 · 潜行+"+key+" 取消",10,20,0xFFFFFF,false);return;
         }
         String first = "邻接翼块编辑 · 已选 " + frames.stream().mapToInt(frame -> frame.selected().length).sum() + " / " + frames.stream().mapToInt(frame -> frame.candidates().length).sum() + " · 青色可选 / 金色已选";
         String second = holding() ? "右键添加 · 潜行右键移除 · 潜行右键空气撤销" : "请手持翼面规划工具，再右键选取邻接方块";
         String third = key + " 完成保存 · 潜行 + " + key + " 取消本次修改";
         int width = Math.max(mc.font.width(first), Math.max(mc.font.width(second), mc.font.width(third)));
         int x = (g.guiWidth() - width) / 2;
         g.fill(x - 5, 5, x + width + 5, 43, -1609294810);
         g.drawString(mc.font, first, x, 9, 8972786, false);
         g.drawString(mc.font, second, x, 20, 16777215, false);
         g.drawString(mc.font, third, x, 31, 16766586, false);
      }
   }

   @SubscribeEvent(
      priority = EventPriority.HIGHEST
   )
   public static void input(InteractionKeyMappingTriggered event) {
      Minecraft mc = Minecraft.getInstance();
      // Planner tools never break or place blocks; left-click is swallowed too.
      if (event.isAttack() && holding()) {
         event.setCanceled(true);
         event.setSwingHand(false);
         return;
      }
      if (state != null && mc.screen == null) {
         event.setCanceled(true);
         event.setSwingHand(false);
         if(state.inspect())return;
         if (event.isUseItem() && !WingPlannerItem.held(mc.player).isEmpty() && event.getHand() == InteractionHand.MAIN_HAND) {
            Target target = target(1.0F);
            if (target != null) {
               PacketDistributor.sendToServer(new WingMaterialFrames.Click(state.token(), target.frame(), target.position(), mc.player.isShiftKeyDown()), new CustomPacketPayload[0]);
            } else if (mc.player.isShiftKeyDown()) {
               PacketDistributor.sendToServer(new PlannerPayloads.PickClick(state.token(), Long.MIN_VALUE, true), new CustomPacketPayload[0]);
            } else {
               mc.player.displayClientMessage(Component.literal("请靠近并瞄准青色邻接方块；右Alt完成保存"), true);
            }
         }
      }
   }
}
