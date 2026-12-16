// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.Clone;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.BlockEvent.BreakEvent;
import net.neoforged.neoforge.event.level.BlockEvent.EntityMultiPlaceEvent;
import net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent.Post;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

@EventBusSubscriber(
   modid = "aerodynamics",
   bus = Bus.GAME
)
public final class AeroEvents {
   private static final int HUD_INTERVAL = 5;
   private static final double HUD_RANGE = 48.0;
   private static int tickCounter;
   private static int focusCursor;
   private static final Set<UUID> HUD_VIEWERS = new HashSet<>();

   private AeroEvents() {
   }

   private static AeroRegistry.ShipAero shipAt(BlockEvent event) {
      if (event.getLevel() instanceof ServerLevel level) {
         SubLevel sub = Sable.HELPER.getContaining(level, event.getPos());
         return sub == null ? null : AeroRegistry.peek(sub.getUniqueId());
      } else {
         return null;
      }
   }

   public static void scheduleRebuild(AeroRegistry.ShipAero ship) {
      if(ship==null)return;
      var root=ship.managedBy==null?ship:AeroRegistry.peek(ship.managedBy);
      if(root!=null&&root.controller!=null&&root.subLevel!=null)RigidIslands.request(root.controller,root.subLevel,false);
   }

   public static boolean recordRebuild(AeroRegistry.ShipAero ship, long tick, int limit) {
      while (!ship.rebuildHistory.isEmpty() && tick - ship.rebuildHistory.peekFirst() >= 20L) {
         ship.rebuildHistory.removeFirst();
      }

      if (ship.rebuildHistory.size() >= limit - 1) {
         return false;
      } else {
         ship.rebuildHistory.addLast(tick);
         return true;
      }
   }

   public static boolean allowFit(AeroRegistry.ShipAero ship, int limit) {
      if (recordRebuild(ship, (long)tickCounter, limit)) {
         return true;
      } else {
         debugStop(ship, "蒙皮 1 秒内拟合达到 " + limit + " 次");
         return false;
      }
   }

   private static void debugStop(AeroRegistry.ShipAero ship, String reason) {
      if (ship != null && ship.managedBy != null) { scheduleRebuild(AeroRegistry.peek(ship.managedBy)); return; }
      if (ship != null && ship.logic.aeroEnabled()) {
         ship.debugReason = reason;
         ship.rebuildPending = false;
         ship.refitSchedule.cancel();
         ship.logic.markStale();
         ship.geometry = null;
         ship.clearPhysics(null);
         ship.wingLoads.clear();
         ship.previewEnabled = false;
         if (ship.controller != null) {
            ship.controller.setChanged();
         }

         Aerodynamics.LOGGER.warn("aerodynamics debug stop for {}: {}", ship.subLevel.getUniqueId(), reason);
      }
   }

   @SubscribeEvent(priority=EventPriority.HIGHEST)
   public static void protectPlannerBreak(BreakEvent e) {
      var p=e.getPlayer();
      if(p.getMainHandItem().getItem() instanceof PlannerTool||p.getOffhandItem().getItem() instanceof PlannerTool)e.setCanceled(true);
   }
   @SubscribeEvent(priority=EventPriority.HIGHEST)
   public static void protectPlannerAttack(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.LeftClickBlock e) {
      var p=e.getEntity();
      if(p.getMainHandItem().getItem() instanceof PlannerTool||p.getOffhandItem().getItem() instanceof PlannerTool)e.setCanceled(true);
   }

   @SubscribeEvent(
      priority = EventPriority.LOWEST
   )
   public static void onPlace(EntityPlaceEvent event) {
      AeroRegistry.ShipAero ship = shipAt(event);
      if(ship!=null&&ship.logic.aeroEnabled())scheduleRebuild(ship);
   }

   @SubscribeEvent(
      priority = EventPriority.LOWEST
   )
   public static void onBreak(BreakEvent event) {
      AeroRegistry.ShipAero ship = shipAt(event);
      if(ship!=null&&ship.logic.aeroEnabled())scheduleRebuild(ship);
   }

   @SubscribeEvent
   public static void onServerStopped(ServerStoppedEvent event) {
      RigidIslands.clear();
      AeroRegistry.clear();
      PlannerSelection.clear();
      PlannerScreenSession.clear();
      AeroControllerBlockEntity.clearRestoreQueue();
      AeroOverlaySync.clear();
      tickCounter = 0;
      HUD_VIEWERS.clear();
   }

   @SubscribeEvent
   public static void onLogout(PlayerLoggedOutEvent event) {
      AeroOverlaySync.forget(event.getEntity().getUUID());
      PlannerSelection.cancel(event.getEntity(), "");
      PlannerScreenSession.close(event.getEntity());
   }

   @SubscribeEvent
   public static void onRespawn(PlayerRespawnEvent event) {
      AeroOverlaySync.forget(event.getEntity().getUUID());
      PlannerSelection.cancel(event.getEntity(), "");
      PlannerScreenSession.close(event.getEntity());
      PlannerPlayerData.sync(event.getEntity());
   }

   @SubscribeEvent
   public static void plannerClone(Clone event) {
      PlannerPlayerData.copy(event.getOriginal(), event.getEntity());
   }

   @SubscribeEvent
   public static void plannerLogin(PlayerLoggedInEvent event) {
      PlannerPlayerData.sync(event.getEntity());
   }

   @SubscribeEvent
   public static void onDimensionChange(PlayerChangedDimensionEvent event) {
      AeroOverlaySync.forget(event.getEntity().getUUID());
      PlannerSelection.cancel(event.getEntity(), "");
      PlannerScreenSession.close(event.getEntity());
      PlannerPlayerData.sync(event.getEntity());
   }

   @SubscribeEvent(
      priority = EventPriority.HIGHEST
   )
   public static void onSelectionBlockUse(RightClickBlock event) {
      if (event.getEntity() instanceof ServerPlayer player && PlannerSelection.active(player)) {
         event.setCancellationResult(InteractionResult.CONSUME);
         event.setCanceled(true);
      }
   }

   @SubscribeEvent(
      priority = EventPriority.HIGHEST
   )
   public static void onSelectionItemUse(RightClickItem event) {
      if (event.getEntity() instanceof ServerPlayer player && PlannerSelection.active(player)) {
         event.setCancellationResult(InteractionResult.CONSUME);
         event.setCanceled(true);
      }
   }

   @SubscribeEvent
   public static void onServerTick(Post event) {
      tickCounter++;
      FlapCompatibility.tick();
      MeshTransfer.tick(event.getServer());
      RigidIslands.tick(event.getServer(),tickCounter);
      if (tickCounter % 2 == 0) {
         PlannerSelection.tick(event.getServer());
         PlannerScreenSession.tick(event.getServer());
      }

      if (tickCounter % 20 == 0) {
         AeroControllerBlockEntity.restoreLoaded();
      }

      for (AeroRegistry.ShipAero ship : AeroRegistry.all()) {
         if(ship.managedBy!=null)continue;
         ServerSubLevel sub = ship.subLevel;
         if (sub != null && !sub.isRemoved() && ship.controller != null && !ship.controller.isRemoved() && ship.logic.aeroEnabled()) {
            Vector3d p = sub.logicalPose().position();
            if (p.isFinite() && !(Math.abs(p.x) > 3.0E7) && !(Math.abs(p.z) > 3.0E7) && !(Math.abs(p.y) > 4096.0)) {
               double actualSpeed = sub.latestLinearVelocity.length();
               if (Double.isFinite(actualSpeed) && sub.latestAngularVelocity.isFinite() && sub.logicalPose().orientation().isFinite()) {
                  if (ship.lastValidPosition != null && ship.lastValidPosition.distance(p) > Math.max(512.0, actualSpeed * 0.2)) {
                     debugStop(ship, "飞行器坐标突跳，疑似载具丢失");
                  } else {
                     ship.lastValidPosition = new Vector3d(p);
                     if (actualSpeed >= 10.0 * Atmosphere.sample(sub.getLevel(),p).soundSpeed()) {
                        debugStop(ship, "速度达到 10 马赫");
                     }
                  }
               } else {
                  debugStop(ship, "飞行器速度或姿态数值异常");
               }
            } else {
               debugStop(ship, "飞行器坐标异常");
            }
         }
      }

      if((tickCounter&1)==0)BodyInteraction.tick();
      for(var ship:AeroRegistry.all())if(ship.geometry!=null) {
         var mass=PhysicsSnapshot.mass(ship.subLevel,ship.geometry);
         if(mass!=null)for(var h:ship.movingHulls)h.tick(mass);
      }

      AssemblyWings.tick();
      FlightAudio.tick(event.getServer(),tickCounter);
      ContinuousFlightAudio.tick(event.getServer(),tickCounter);
      AeroOverlaySync.tickMotion(event.getServer());
      if (tickCounter % 5 != 0) {
         AeroOverlaySync.tickShocks(event.getServer());
         AeroOverlaySync.tickClouds(event.getServer());
      }

      if (tickCounter % 5 == 0) {
         HashSet<UUID> currentViewers = new HashSet<>();

         for (AeroRegistry.ShipAero shipxx : AeroRegistry.all()) {
            refreshIdleDisplay(shipxx);
            if(focusCursor++%Math.max(1,AeroRegistry.all().size())==tickCounter/5%Math.max(1,AeroRegistry.all().size()))FocusSolver.update(shipxx);
            ServerSubLevel sub = shipxx.subLevel;
            if (sub != null && !sub.isRemoved()) {
               if (shipxx.controller == null || shipxx.controller.isRemoved()) {
                  shipxx.clearSkin();
                  AeroRegistry.remove(sub.getUniqueId());
               }

               ServerLevel var24 = sub.getLevel();
               if (var24 instanceof ServerLevel) {
                  ServerLevel level = var24;
                  Pose3d pose = sub.logicalPose();
                  if (pose != null) {
                     Vector3d hudPosition = shipxx.debugReason != null && shipxx.lastValidPosition != null ? shipxx.lastValidPosition : pose.position();
                     Vec3 center = new Vec3(hudPosition.x, hudPosition.y, hudPosition.z);
                     if (shipxx.hudEnabled && shipxx.hudVisible()) {
                        AeroHud hud = null;

                        for (ServerPlayer player : var24.players()) {
                           if (player.distanceToSqr(center) <= 2304.0 && AeroGogglesItem.boundTo(player, sub.getUniqueId())) {
                              if (hud == null) {
                                 hud = AeroHud.snapshot(shipxx, level.dimension().location());
                              }

                              PacketDistributor.sendToPlayer(player, hud, new CustomPacketPayload[0]);
                              currentViewers.add(player.getUUID());
                           }
                        }
                     }
                  }
               }
            } else if (sub != null) {
               shipxx.clearSkin();
               AeroRegistry.remove(sub.getUniqueId());
            }
         }

         for (UUID id : HUD_VIEWERS) {
            if (!currentViewers.contains(id)) {
               ServerPlayer playerx = event.getServer().getPlayerList().getPlayer(id);
               if (playerx != null) {
                  PacketDistributor.sendToPlayer(
                     playerx, new AeroHud(playerx.level().dimension().location(), PlannerPayloads.NONE, List.of(), ""), new CustomPacketPayload[0]
                  );
               }
            }
         }

         HUD_VIEWERS.clear();
         HUD_VIEWERS.addAll(currentViewers);
         AeroOverlaySync.tick(event.getServer());
      }
   }

   public static void refreshIdleDisplay(AeroRegistry.ShipAero ship) {
      ServerSubLevel sub = ship.subLevel;
      if (sub != null
         && ship.geometry != null
         && ship.logic.aeroEnabled()
         && ship.physicsWarning == null
         && System.nanoTime() - ship.lastSolveNanos >= 300000000L
         && sub.latestLinearVelocity != null
         && sub.latestAngularVelocity != null
         && !(sub.latestLinearVelocity.lengthSquared() > 1.0E-10)
         && !(sub.latestAngularVelocity.lengthSquared() > 1.0E-10)) {
         for(var hull:ship.movingHulls)if(hull.moving())return;
         for (SailWing wing : ship.wings) {
            if (wing.localVelocity().lengthSquared() > 1.0E-10) {
               return;
            }

            if (wing.contraption() != null && 1.0 - Math.abs(wing.pose(0.0F).orientation().dot(wing.pose(1.0F).orientation())) > 1.0E-12) {
               return;
            }
         }

         synchronized (ship) {
            ship.clearPhysics(null);
            ship.lastSpeed = 0.0;
            ship.displayAlpha = 0.0;
         }
      }
   }
}
