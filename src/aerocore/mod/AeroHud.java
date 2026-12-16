// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroUnits;
import aerocore.AeroMode;
import aerocore.FlightSnapshot;
import aerocore.ImpulseBudget;
import aerocore.AeroCore.Result;
import aerocore.ctrl.ControllerLogic.State;
import aerocore.mod.AeroRegistry.ShipAero;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3d;

record AeroHud(ResourceLocation dimension, UUID ship, List<String> rows, String warning) implements CustomPacketPayload {
   static final int DEFAULT_SCALE = 100;
   static final int DEFAULT_HEIGHT = 18;
   static final String SCALE = "AeroHudScale";
   static final String HEIGHT = "AeroHudHeight";
   static final String COLOR = "AeroHudWarningColor";
   static final String LEFT = "AeroHudLeft";
   static final int[] COLORS = new int[]{16744833, 16759909, 16769418, 9233906, 10479527, 15771889, 16777215};
   private static final int MAX_ROWS = 16;
   private static final int MAX_LENGTH = 160;
   static final Type<AeroHud> TYPE = new Type(ResourceLocation.fromNamespaceAndPath("aerodynamics", "hud"));
   static final StreamCodec<RegistryFriendlyByteBuf, AeroHud> CODEC = StreamCodec.of((buf, hud) -> {
      buf.writeResourceLocation(hud.dimension);
      buf.writeUUID(hud.ship);
      buf.writeVarInt(hud.rows.size());

      for (String s : hud.rows) {
         buf.writeUtf(s, 160);
      }

      buf.writeUtf(hud.warning, 160);
   }, buf -> {
      ResourceLocation dimension = buf.readResourceLocation();
      UUID ship = buf.readUUID();
      int n = buf.readVarInt();
      if (n >= 0 && n <= 16) {
         ArrayList<String> rows = new ArrayList<>(n);

         for (int i = 0; i < n; i++) {
            rows.add(buf.readUtf(160));
         }

         return new AeroHud(dimension, ship, rows, buf.readUtf(160));
      } else {
         throw new IllegalArgumentException("invalid HUD row count");
      }
   });

   AeroHud(ResourceLocation dimension, UUID ship, List<String> rows, String warning) {
      rows = List.copyOf(rows);
      this.dimension = dimension;
      this.ship = ship;
      this.rows = rows;
      this.warning = warning;
   }

   public Type<AeroHud> type() {
      return TYPE;
   }

   boolean empty() {
      return this.rows.isEmpty() && this.warning.isEmpty();
   }

   static int scale(ItemStack stack) {
      return option(AeroGogglesItem.read(stack), "AeroHudScale", 100, 65, 160);
   }

   static int height(ItemStack stack) {
      return option(AeroGogglesItem.read(stack), "AeroHudHeight", 18, 0, 100);
   }

   static int color(ItemStack stack) {
      return option(AeroGogglesItem.read(stack), "AeroHudWarningColor", 0, 0, COLORS.length - 1);
   }

   static boolean left(ItemStack stack) {
      return AeroGogglesItem.read(stack).getBoolean("AeroHudLeft");
   }

   private static int option(CompoundTag tag, String key, int fallback, int min, int max) {
      return Math.clamp(tag.contains(key) ? (long)tag.getInt(key) : (long)fallback, min, max);
   }

   static AeroHud snapshot(ShipAero ship, ResourceLocation dimension) {
      boolean still = noFlow(ship);
      Result result = still ? null : ship.lastResult;
      ArrayList<String> rows = new ArrayList<>();
      var owner=ship.managedBy==null?ship.subLevel.getUniqueId():ship.managedBy;
      var active=PhysicsLod.mode(owner);
      rows.add(modeReadout(ship.controller==null?AeroMode.SIMPLE:ship.controller.aeroMode(),active,PhysicsLod.timeoutCount(owner)));
      rows.add(String.format(Locale.ROOT,"速度 TAS  %.1f 格/s",still?0:ship.lastSpeed));
      rows.add(still ? "马赫数  0.00 · 无来流" : (result == null ? "马赫数  —" : String.format(Locale.ROOT, "马赫数  %.2f", result.mach())));
      rows.add(result == null ? "迎角  —" : String.format(Locale.ROOT, "迎角  %.1f°", ship.displayAlpha));
      double magnitude = !still && ship.forceValid && ship.forceVector != null ? ship.forceVector.length() : 0.0;
      rows.add("合力  " + AeroUnits.force(magnitude));
      rows.add(result == null ? "升力系数 CL  —" : String.format(Locale.ROOT, "升力系数 CL  %.2f", result.cl()));
      rows.add(result == null ? "阻力系数 CD  —" : String.format(Locale.ROOT, "阻力系数 CD  %.3f", result.cd()));
      rows.add(result != null && !(result.cd() <= 1.0E-9) ? String.format(Locale.ROOT, "升阻比 L/D  %.2f", result.cl() / result.cd()) : "升阻比 L/D  —");
      rows.add(result == null ? "钝度  —" : String.format(Locale.ROOT, "钝度  %.0f%%", result.bluntness() * 100.0));
      rows.add("整体蒙皮  " + RigidIslands.totalPanels(ship) + " 面 · " + RigidIslands.totalBlocks(ship) + " 方块"
         +(active==AeroMode.SIMULATION?" · 翼段 LOD "+ship.aeroLodBands:""));
      String warning = warnings(ship);

      ImpulseBudget budget = still ? null : ship.appliedImpulse;
      rows.add(budget==null?"安全限幅保留  —":String.format(Locale.ROOT,"安全限幅保留  %.0f%% / %.0f%%",100*budget.linearRatio(),100*budget.angularRatio()));

      if(ship.controller!=null&&ship.physicsSnapshot!=null&&ship.physicsSnapshot.settings().simulation()){
         var snapshot=ship.physicsSnapshot;double speed=ship.lastSpeed;
         rows.add(String.format(Locale.ROOT,"动压 q∞  %.2f · ρ %.3f",.5*snapshot.flow().density()*speed*speed,snapshot.flow().density()));
         rows.add(String.format(Locale.ROOT,"雷诺数 Re  %.2e · Cf %.4f",aerocore.AirViscosity.reynolds(speed,snapshot.geometry().chord,snapshot.settings().airDensity(),snapshot.settings().temperature()),aerocore.AirViscosity.cf(speed,snapshot.geometry().chord,speed/Math.max(1,snapshot.flow().soundSpeed()),snapshot.settings().airDensity(),snapshot.settings().temperature())));
         rows.add(String.format(Locale.ROOT,"参考面积 S  %.2f · 展弦比 AR %.2f",snapshot.geometry().sRef,snapshot.geometry().aspectRatio()));
         rows.add(String.format(Locale.ROOT,"体轴角速 p/q/r  %.2f / %.2f / %.2f rad/s",snapshot.wx()*ship.forwardX+snapshot.wz()*ship.forwardZ,-snapshot.wx()*ship.forwardZ+snapshot.wz()*ship.forwardX,snapshot.wy()*(ship.controller.axisUp())));
         double along=snapshot.flow().vx()*ship.forwardX+snapshot.flow().vz()*ship.forwardZ,lateral=-snapshot.flow().vx()*ship.forwardZ+snapshot.flow().vz()*ship.forwardX;
         rows.add(String.format(Locale.ROOT,"侧滑角 β  %.2f° · 翼载 m/S %.2f",Math.toDegrees(Math.atan2(lateral,Math.hypot(along,snapshot.flow().vy()))),snapshot.mass().mass()/Math.max(.001,snapshot.geometry().sRef)));
      }
      if (warning.length() > 160) {
         warning = warning.substring(0, 160);
      }

      return new AeroHud(dimension, ship.subLevel.getUniqueId(), rows, warning);
   }

   static String warnings(ShipAero ship){
      var members=new java.util.ArrayList<ShipAero>();members.add(ship);
      if(ship.assembly!=null)for(var id:ship.assembly.members()){var child=AeroRegistry.peek(id);if(child!=null&&child!=ship&&child.controller==ship.controller&&child.assembly==ship.assembly)members.add(child);}
      var messages=new java.util.LinkedHashSet<String>();
      if(ship.subLevel!=null){
         var owner=ship.managedBy==null?ship.subLevel.getUniqueId():ship.managedBy;
         var timeout=PhysicsLod.hudWarning(owner);
         if(!timeout.isEmpty())messages.add(timeout);
         if(ship.controller!=null&&shockLiftUnavailable(ship.controller.aeroMode(),PhysicsLod.mode(owner),
               members.stream().anyMatch(member->member.lastResult!=null&&member.lastResult.mach()>=1.3
                  &&member.physicsSnapshot!=null&&member.physicsSnapshot.memory().attachedCompression())))
            messages.add("乘波体激波升力暂不可用");
      }
      for(var member:members)if(member.lastResult!=null&&member.lastResult.stalled())messages.add((member==ship?"":"子体")+"失速");
      for(var member:members)collectWarnings(member,member==ship?"":"子体",messages);
      String warning=String.join(" · ",messages);return warning.length()>160?warning.substring(0,160):warning;
   }

   static String modeReadout(AeroMode requested,AeroMode actual,long timeouts) {
      return "请求 "+requested.label+" · 实际 "+actual.label+" · 超时降级 "+timeouts+" 次";
   }

   static boolean shockLiftUnavailable(AeroMode requested,AeroMode actual,boolean recentAttachedSupersonic) {
      return requested==AeroMode.SIMULATION&&actual==AeroMode.SIMPLE&&recentAttachedSupersonic;
   }

   static String timeoutWarning(PhysicsLod.Cooldown cooldown,long tick) {
      if(cooldown==null||cooldown.remaining(tick)==0)return "";
      return "超时降级 · 简易模式 · 单物理步超过 5 ms · 剩余 "+cooldown.remaining(tick)+" tick";
   }
   private static void collectWarnings(ShipAero ship,String prefix,java.util.Set<String> messages){
      if(ship.logic.state()==State.STALE)messages.add(prefix+"调试停机 · "+(ship.debugReason==null?"需要重新启用":ship.debugReason));
      var budget=ship.appliedImpulse;if(budget!=null&&(budget.linearRatio()<.98||budget.angularRatio()<.98))messages.add(prefix+"气动安全限幅");
      if(ship.physicsWarning!=null&&!ship.physicsWarning.isBlank())messages.add(prefix+ship.physicsWarning);
      var snapshot=ship.physicsSnapshot;
      if(snapshot!=null&&snapshot.settings().simulation()&&snapshot.memory().shockDetached())
         messages.add(prefix+"激波脱体 · 局部倾角回退");
      if(snapshot!=null&&snapshot.memory().shockSeparated())messages.add(prefix+"激波诱导分离");
   }

   private static boolean noFlow(ShipAero ship) {
      FlightSnapshot snapshot = ship.physicsSnapshot;
      if (snapshot != null) {
         if (Math.abs(snapshot.wx()) + Math.abs(snapshot.wy()) + Math.abs(snapshot.wz()) > 0.001) {
            return false;
         }

         if (snapshot.wings().stream().anyMatch(w -> w.vx() * w.vx() + w.vy() * w.vy() + w.vz() * w.vz() > 0.0025)) {
            return false;
         }

         if (snapshot.bodies()
            .stream()
            .anyMatch(b -> b.vx() * b.vx() + b.vy() * b.vy() + b.vz() * b.vz() > 0.0025 || Math.abs(b.wx()) + Math.abs(b.wy()) + Math.abs(b.wz()) > 0.001)) {
            return false;
         }
      }

      Vector3d velocity = ship.subLevel.latestLinearVelocity;
      Vector3d angular = ship.subLevel.latestAngularVelocity;
      return (velocity == null ? ship.lastSpeed < 0.05 : velocity.lengthSquared() < 0.0025) && (angular == null || angular.lengthSquared() < 1.0E-6);
   }
}
