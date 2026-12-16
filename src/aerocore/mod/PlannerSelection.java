// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

public final class PlannerSelection {
   private static final Map<UUID, PlannerSelection.Session> SESSIONS = new HashMap<>();

   private PlannerSelection() {
   }

   public static boolean active(Player p) {
      return SESSIONS.containsKey(p.getUUID());
   }

   private static boolean holding(Player p) {
      return p.getMainHandItem().getItem() instanceof WingPlannerItem || p.getOffhandItem().getItem() instanceof WingPlannerItem;
   }

   public static boolean begin(Player p, AeroRegistry.ShipAero ship, SailWing wing) {
      if (!wing.enabled() || ship.buriedWings.contains(wing)) return false;
      var session = new Session();
      session.ship = ship.subLevel.getUniqueId();
      session.wing = wing.id();
      session.revision = ship.settings().revision();
      for (var segment : WingRelations.group(ship,wing)) {
         if (!segment.wing().enabled() || segment.ship().buriedWings.contains(segment.wing())) continue;
         var frontier = new WingMaterialFrontier(segment.ship(),segment.wing());
         var frame = new EditFrame(frontier);
         if (!frontier.candidates(frame.selected).isEmpty()) session.frames.add(frame);
         if (session.frames.size() == WingMaterialFrames.MAX_FRAMES) break;
      }
      if (session.frames.isEmpty() || session.frames.stream().mapToInt(frame -> frame.selected.size()).sum() >= WingMaterialFrontier.LIMIT) {
         p.displayClientMessage(Component.literal("当前翼面没有可编辑的连续邻接翼块，或已达到选择上限"), true);
         return false;
      }
      SESSIONS.put(p.getUUID(), session);
      PlannerPlayerData.wing(p,session.ship,session.wing);
      p.closeContainer();
      send(p,session,wing,true);
      refreshCandidates(session);
      sendFrames(p,session);
      p.displayClientMessage(Component.literal("青色可选 · 金色已选 · 右Alt保存，潜行右键移除"), true);
      return true;
   }

   public static boolean inspect(Player p,AeroRegistry.ShipAero ship,SailWing wing){
      var s=new Session();s.inspect=true;s.ship=ship.subLevel.getUniqueId();s.wing=wing.id();s.revision=ship.settings().revision();
      s.surface=aerocore.skin.SkinCodec.encode(WingFitDisplay.mesh(wing,ship.settings()));
      if(s.surface.length>524288){p.displayClientMessage(Component.literal("翼面查看网格超过512KiB上限"),true);return false;}
      SESSIONS.put(p.getUUID(),s);PlannerPlayerData.wing(p,s.ship,s.wing);p.closeContainer();send(p,s,wing,true);
      p.displayClientMessage(Component.literal("查看翼面 · 右Alt确认并返回 · 潜行+右Alt取消"),true);return true;
   }

   private static AeroRegistry.ShipAero validShip(Player p, PlannerSelection.Session s) {
      AeroRegistry.ShipAero ship = AeroRegistry.peek(s.ship);
      return p.isAlive()
            && !WingPlannerItem.find(p).isEmpty()
            && PlannerPlayerData.permits(p,s.ship)
            && ship != null
            && ship.subLevel != null
            && !ship.subLevel.isRemoved()
            && ship.subLevel.getLevel() == p.level()
            && ship.controller != null
            && !ship.controller.isRemoved()
            && ship.logic.aeroEnabled()
            && !ship.rebuildPending
            && ship.settings().revision() == s.revision
         ? ship
         : null;
   }

   private static SailWing wing(AeroRegistry.ShipAero ship, PlannerSelection.Session s) {
      return ship.wings.stream().filter(w -> (s.inspect||w.enabled()) && s.wing.equals(w.id())).findFirst().orElse(null);
   }

   public static double[] pose(Pose3d p) {
      return new double[]{
         p.position().x(),
         p.position().y(),
         p.position().z(),
         p.orientation().x(),
         p.orientation().y(),
         p.orientation().z(),
         p.orientation().w(),
         p.rotationPoint().x(),
         p.rotationPoint().y(),
         p.rotationPoint().z(),
         p.scale().x(),
         p.scale().y(),
         p.scale().z()
      };
   }

   public static Pose3d pose(double[] a) {
      Pose3d p = new Pose3d();
      p.position().set(a[0], a[1], a[2]);
      p.orientation().set(a[3], a[4], a[5], a[6]);
      p.rotationPoint().set(a[7], a[8], a[9]);
      p.scale().set(a[10], a[11], a[12]);
      return p;
   }

   private static void send(Player p, PlannerSelection.Session s, SailWing wing, boolean active) {
      if (p instanceof ServerPlayer sp && sp.connection != null) {
         PacketDistributor.sendToPlayer(
            sp,
            new PlannerPayloads.PickState(
               p.level().dimension().location(),
               s.ship,
               s.wing,
               s.token,
               s.revision,
               active,
               new long[0],
               new long[0],
               pose(wing == null ? new Pose3d() : wing.pose(1.0F)),s.inspect,active?s.surface:new byte[0]
            ),
            new CustomPacketPayload[0]
         );
      }
   }

   private static void refreshCandidates(Session session) {
      int remaining = WingMaterialFrontier.LIMIT - session.frames.stream().mapToInt(f -> f.selected.size()).sum();
      for (int i = 0; i < session.frames.size(); i++) {
         var frame = session.frames.get(i);
         int slots = frame.selected.size() + remaining / (session.frames.size() - i);
         frame.candidates = frame.frontier.candidates(frame.selected,slots);
         remaining -= frame.candidates.size() - frame.selected.size();
      }
   }

   private static void sendFrames(Player player, Session session) {
      if (!(player instanceof ServerPlayer server) || server.connection == null) return;
      var frames = new ArrayList<WingMaterialFrames.Frame>();
      for (var frame : session.frames) frames.add(new WingMaterialFrames.Frame(frame.frontier.ship.subLevel.getUniqueId(),
          pose(frame.frontier.wing.pose(1)),frame.candidates.stream().mapToLong(Long::longValue).toArray(),
          frame.selected.stream().mapToLong(Long::longValue).toArray()));
      PacketDistributor.sendToPlayer(server,new WingMaterialFrames.State(session.token,List.copyOf(frames)));
   }

   record Hit(long position, double distance) {}

   static Hit nearest(Set<Long> candidates, Pose3d parent, Pose3d local, Vec3 start, Vec3 end) {
      Vector3d a = new Vector3d(start.x,start.y,start.z), b = new Vector3d(end.x,end.y,end.z);
      parent.transformPositionInverse(a);
      parent.transformPositionInverse(b);
      local.transformPositionInverse(a);
      local.transformPositionInverse(b);
      Vec3 from = new Vec3(a.x,a.y,a.z), to = new Vec3(b.x,b.y,b.z);
      double length = from.distanceToSqr(to);
      if (!(length > 0)) return null;
      Hit nearest = null;
      for (long key : candidates) {
         Optional<Vec3> hit = new AABB(BlockPos.of(key)).inflate(.025).clip(from,to);
         if (hit.isEmpty()) continue;
         double distance = hit.get().distanceToSqr(from) / length;
         if (nearest == null || distance < nearest.distance || distance == nearest.distance && key < nearest.position) nearest = new Hit(key,distance);
      }
      return nearest;
   }

   public static Long ray(Set<Long> candidates, Pose3d parent, Pose3d local, Vec3 start, Vec3 end) {
      var hit = nearest(candidates,parent,local,start,end);
      return hit == null ? null : hit.position();
   }

   public static boolean click(Player player, PlannerPayloads.PickClick request) {
      Session session = SESSIONS.get(player.getUUID());
      if (session == null || !session.token.equals(request.token()) || request.position() != Long.MIN_VALUE) return false;
      if (request.remove()) return undo(player);
      cancel(player,"本次选择已取消，保留原有翼面");
      return true;
   }

   static boolean clickFrame(Player player, WingMaterialFrames.Click request) {
      Session session = SESSIONS.get(player.getUUID());
      if (session == null || session.inspect || !session.token.equals(request.token()) || !holding(player)) return false;
      if (validShip(player,session) == null || !framesValid(session)) {
         cancel(player,"结构已变化，本次未保存的选择已取消");
         return false;
      }
      if (request.frame() < 0 || request.frame() >= session.frames.size()) return false;
      var start = player.getEyePosition();
      var end = start.add(player.getLookAngle().scale(player.blockInteractionRange()));
      Hit nearest = null;
      int chosen = -1;
      for (int i = 0; i < session.frames.size(); i++) {
         var frame = session.frames.get(i);
         var hit = nearest(frame.candidates,new Pose3d(frame.frontier.ship.subLevel.logicalPose()),frame.frontier.wing.pose(1),start,end);
         if (hit != null && (nearest == null || hit.distance < nearest.distance)) { chosen = i; nearest = hit; }
      }
      if (chosen != request.frame() || nearest == null || nearest.position != request.position()) return false;
      var frame = session.frames.get(chosen);
      if (frame.selected.contains(nearest.position) != request.remove()) return false;
      if (session.undo.size() >= 32) session.undo.removeFirst();
      session.undo.addLast(session.frames.stream().map(f -> Set.copyOf(f.selected)).toList());
      if (request.remove()) {
         frame.selected.remove(nearest.position);
         frame.frontier.prune(frame.selected);
      } else {
         frame.selected.add(nearest.position);
      }
      refreshCandidates(session);
      sendFrames(player,session);
      return true;
   }

   private static boolean framesValid(Session session) {
      var primary = AeroRegistry.peek(session.ship);
      if (primary == null) return false;
      for (var frame : session.frames) {
         var ship = frame.frontier.ship;
         if (AeroRegistry.peek(ship.subLevel.getUniqueId()) != ship || ship.rebuildPending
             || ship.controller != primary.controller || ship.assembly != primary.assembly
             || ship.settings().revision() != frame.revision || !ship.wings.contains(frame.frontier.wing)) return false;
      }
      return true;
   }

   static void selectionGroup(Set<Long> selected,Set<Long> candidates,SailWing master,List<SailWing> wings,long hit,boolean remove){
      var group=new TreeSet<Long>();group.add(hit);
      for(var target:wings)if(target!=master&&WingMerges.compatible(master,target)&&target.positions().contains(hit))
         for(long member:target.positions())if(candidates.contains(member))group.add(member);
      if(remove)selected.removeAll(group);else selected.addAll(group);
   }

   public static boolean undo(Player p) {
      PlannerSelection.Session s = SESSIONS.get(p.getUUID());
      if (s == null) {
         return false;
      } else {
         AeroRegistry.ShipAero ship = validShip(p, s);
         SailWing wing = ship == null ? null : wing(ship, s);
         if (wing == null) {
            cancel(p, "结构已变化，选择已取消");
            return false;
         } else {
            if (!s.undo.isEmpty()) {
               var saved = s.undo.removeLast();
               for (int i = 0; i < saved.size(); i++) s.frames.get(i).selected = new TreeSet<>(saved.get(i));
               refreshCandidates(s);
               sendFrames(p,s);
            }

            return true;
         }
      }
   }

   public static boolean finish(Player p) {
      PlannerSelection.Session s = SESSIONS.remove(p.getUUID());
      if (s == null) {
         return true;
      } else {
         AeroRegistry.ShipAero ship = validShip(p, s);
         SailWing wing = ship == null ? null : wing(ship, s);
         send(p, s, null, false);
         if (wing == null) {
            p.displayClientMessage(Component.literal("结构已变化，未保存选择；请重新进入"), true);
            return false;
         } else {
            if (s.inspect) {
               if (!wing.lifecycle().confirmed() || wing.lifecycle().review()) {
                  var history = PlannerEditHistory.of(p, ship);
                  var before = new PlannerEditHistory.WingState(ship, wing);
                  var index = ship.wings.indexOf(wing);
                  if (WingPlannerMenu.lifecycle(ship, index, 14)) {
                     history.add(before, new PlannerEditHistory.WingState(ship, ship.wings.get(index)));
                  }
               }
            } else {
               if (!framesValid(s)) return false;
               var staged = new IdentityHashMap<AeroRegistry.ShipAero,WingSettings>();
               var claimed = new IdentityHashMap<AeroRegistry.ShipAero,Map<Object,Set<Long>>>();
               try {
                  for (var frame : s.frames) {
                     var owner = frame.frontier.ship;
                     var master = frame.frontier.wing;
                     var bySpace = claimed.computeIfAbsent(owner,k -> new IdentityHashMap<>());
                     var used = bySpace.computeIfAbsent(master.contraption(),k -> new java.util.HashSet<>());
                     for (long key : frame.selected) if (!used.add(key)) throw new IllegalArgumentException("同一翼块只能归属一个可动段");
                     if (frame.selected.equals(frame.original)) continue;
                     var fresh = new WingMaterialFrontier(owner,master);
                     fresh.validate(frame.selected);
                     staged.computeIfAbsent(owner,k -> k.settings().copy()).commitMaterials(master,owner.wings,frame.selected,fresh.blocks);
                  }
               } catch (IllegalArgumentException failure) {
                  p.displayClientMessage(Component.literal("未保存翼面选择："+failure.getMessage()),true);
                  return false;
               }
               if (!staged.isEmpty()) {
                  var history = PlannerEditHistory.of(p, ship);
                  var before = new PlannerEditHistory.ColdState(staged.keySet());
                  staged.forEach((owner,settings) -> owner.settings().load(settings.save()));
                  ship.controller.setChanged();
                  history.addRefit(before);
               }
            }

            return true;
         }
      }
   }

   public static void cancel(Player p, String reason) {
      PlannerSelection.Session s = SESSIONS.remove(p.getUUID());
      if (s != null) {
         send(p, s, null, false);
         if (!reason.isEmpty()) {
            p.displayClientMessage(Component.literal(reason), true);
         }
      }
   }

   public static void clear() {
      SESSIONS.clear();
   }

   public static void tick(MinecraftServer server) {
      for (UUID id : new ArrayList<>(SESSIONS.keySet())) {
         ServerPlayer p = server.getPlayerList().getPlayer(id);
         if (p == null) {
            SESSIONS.remove(id);
         } else {
            PlannerSelection.Session s = SESSIONS.get(id);
            AeroRegistry.ShipAero ship = validShip(p, s);
            SailWing w = ship == null ? null : wing(ship, s);
            if (w == null || !framesValid(s)) {
               cancel(p, "结构或绑定已变化，未保存选择已取消");
            } else if (!s.inspect && server.getTickCount() % 3 == 0 && s.frames.stream().anyMatch(f -> f.frontier.wing.contraption() != null)) {
               sendFrames(p,s);
            } else if (s.inspect && p.connection != null && w.contraption() != null) {
               PacketDistributor.sendToPlayer(p, new PlannerPayloads.PickPose(s.token, pose(w.pose(1.0F))), new CustomPacketPayload[0]);
            }
         }
      }
   }

   private static final class EditFrame {
      final WingMaterialFrontier frontier;
      final long revision;
      final Set<Long> original;
      Set<Long> candidates = Set.of();
      Set<Long> selected;
      EditFrame(WingMaterialFrontier frontier) {
         this.frontier = frontier;
         revision = frontier.ship.settings().revision();
         selected = frontier.original();
         frontier.prune(selected);
         original = Set.copyOf(selected);
      }
   }

   private static final class Session {
      boolean inspect;
      byte[] surface = new byte[0];
      UUID ship;
      UUID wing;
      UUID token = UUID.randomUUID();
      long revision;
      final List<EditFrame> frames = new ArrayList<>();
      final Deque<List<Set<Long>>> undo = new ArrayDeque<>();
   }
}
