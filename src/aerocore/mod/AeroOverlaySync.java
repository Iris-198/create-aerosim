// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.AerodynamicCenter;
import aerocore.Condensation;
import aerocore.FlightSnapshot;
import aerocore.MassProperties;
import aerocore.skin.SkinCodec;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class AeroOverlaySync {
   private static final Map<UUID, Map<UUID, AeroOverlaySync.Sent>> SENT = new HashMap<>();
   private static final Map<UUID, Map<UUID, ResourceLocation>> MACH_SENT = new HashMap<>();
   private static final Map<UUID, Map<UUID, AeroOverlaySync.MotionSent>> MOTION_SENT = new HashMap<>();
   private static final Map<SailWing, byte[]> WING_BLOBS = java.util.Collections.synchronizedMap(new WeakHashMap<>());
   private static final Map<UUID, Map<UUID, byte[]>> WINGSENT = new HashMap<>();
   private static final Map<UUID, Map<UUID, java.util.Map<UUID, byte[]>>> BODYSENT = new HashMap<>();
   /** Translucent green so independent sub-bodies read apart from hull (blue) and wings (cyan). */
   static final int BODY_TINT = 0x483A8C6E;
   /** Cyan-tinted wing skin so wings read apart from the fuselage but stay clearly aerodynamic. */
   static final int WING_TINT = 0x5A8FE6EF;

   private AeroOverlaySync() {
   }

   static byte[] prepareWing(SailWing wing,WingSettings settings){byte[] blob=SkinCodec.encode(WingFitDisplay.mesh(wing,settings));MeshTransfer.prepare(blob);return blob;}
   static void publishWingMeshes(Map<SailWing,byte[]> meshes){WING_BLOBS.putAll(meshes);}
   public static void clear() {
      MeshTransfer.clear();AssemblyDiagnostics.clear();
      SENT.clear();
      MACH_SENT.clear();
      MOTION_SENT.clear();
      WING_BLOBS.clear();
      WINGSENT.clear();
      BODYSENT.clear();
      ShockSync.clear();
      CloudSources.clear();AssemblyWings.clear();FlightAudio.clear();
   }

   public static void forget(UUID player) {
      MeshTransfer.forget(player);
      SENT.remove(player);
      MACH_SENT.remove(player);
      MOTION_SENT.remove(player);
      WINGSENT.remove(player);
      BODYSENT.remove(player);
      ShockSync.forget(player);
   }

   static void invalidateWingMeshes() {
      MOTION_SENT.clear();
   }

   static void retireTopology(ServerSubLevel sub) {
      UUID id = sub.getUniqueId();
      for (var player : sub.getLevel().players()) {
         UUID viewer = player.getUUID();
         var hulls = SENT.get(viewer);
         var visible = hulls == null ? null : hulls.remove(id);
         var motion = MOTION_SENT.get(viewer);
         var lastMotion = motion == null ? null : motion.remove(id);
         var wings = WINGSENT.get(viewer);
         if (wings != null) wings.remove(id);
         var bodies = BODYSENT.get(viewer);
         if (bodies != null) bodies.remove(id);
         MeshTransfer.forget(viewer, id);
         if (visible != null || lastMotion != null) {
            PacketDistributor.sendToPlayer(player, AeroOverlayPayloads.State.hidden(sub.getLevel().dimension().location(), id));
         }
      }
   }

   private static List<SailWing> movingWings(AeroRegistry.ShipAero ship){ArrayList<SailWing> result=null;for(var w:ship.wings)if(w.enabled()&&!ship.buriedWings.contains(w)&&w.contraption()!=null&&w.contraption().sable$isValid()&&!MovingHull.internal(ship,w.contraption())){if(result==null)result=new ArrayList<>();result.add(w);}return result==null?List.of():result;}
   public static void tickMotion(MinecraftServer server) {
      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
         if (!AeroGogglesItem.isEnabled(player)) {
            MOTION_SENT.remove(player.getUUID());MeshTransfer.forget(player.getUUID());
         } else {
            Map<UUID, AeroOverlaySync.MotionSent> sent = MOTION_SENT.computeIfAbsent(player.getUUID(), idx -> new HashMap<>());
            Set<UUID> visible = new HashSet<>();

            for (AeroRegistry.ShipAero ship : AeroRegistry.all()) {
               ServerSubLevel sub = ship.subLevel;
               if (sub != null
                  && !sub.isRemoved()
                  && sub.getLevel() == player.level()
                  && ship.logic.aeroEnabled() && ship.aerodynamicVisible() && ship.controller != null
                  && sub.getTrackingPlayers().contains(player.getUUID())) {
                  List<SailWing> moving=ship.topologyDirty ? List.of() : movingWings(ship);
                  UUID id = sub.getUniqueId();
                  AeroOverlaySync.MotionSent previous = sent.get(id);
                  if (!moving.isEmpty() || !ship.movingHulls.isEmpty() || previous != null) {
                     visible.add(id);
                     ResourceLocation dimension = player.level().dimension().location();
                     boolean full = previous == null
                        || previous.blob() != ship.skinBlob
                        || previous.movingEpoch()!=ship.movingEpoch
                        || !previous.wings().equals(moving)
                        || !previous.dimension().equals(dimension);
                     ArrayList<AeroOverlayPayloads.WingFrame> frames = new ArrayList<>();

                     int meshIndex=0;
                     for (SailWing wing : moving) {
                        if(full){byte[] mesh=WING_BLOBS.get(wing);if(mesh!=null)MeshTransfer.send(player,dimension,id,2+meshIndex,mesh);}meshIndex++;
                        Pose3d pose = wing.pose(1.0F);
                        Vector3d pos = pose.position();
                        Quaterniond q = pose.orientation();
                        Vector3d pivot = pose.rotationPoint();
                        Vector3d scale = pose.scale();
                        frames.add(
                           new AeroOverlayPayloads.WingFrame(
                              new byte[0],
                              new double[]{pos.x, pos.y, pos.z, q.x, q.y, q.z, q.w, pivot.x, pivot.y, pivot.z, scale.x, scale.y, scale.z},MeshTransfer.generation(WING_BLOBS.get(wing))
                           )
                        );
                     }

                     for(var hull:ship.movingHulls)if(!ship.topologyDirty&&hull.mesh.tCount>0&&!hull.occluded()&&hull.contraption.sable$isValid()
                           && (!NativePropeller.owns(hull.contraption) || !ship.controller.passiveNativePropellers())) {
                        if(full)MeshTransfer.send(player,dimension,id,2+meshIndex,hull.blob);meshIndex++;
                        frames.add(new AeroOverlayPayloads.WingFrame(new byte[0],PlannerSelection.pose(hull.pose(1)),MeshTransfer.generation(hull.blob)));
                     }

                     PacketDistributor.sendToPlayer(
                        player, new AeroOverlayPayloads.WingMotion(player.level().dimension().location(), id, List.copyOf(frames)), new CustomPacketPayload[0]
                     );
                     sent.put(id, new AeroOverlaySync.MotionSent(dimension, ship.skinBlob, moving,ship.movingEpoch));
                  }
               }
            }

            sent.keySet().retainAll(visible);
         }
      }
   }

   private static void publicMach(ServerPlayer player) {
      Map<UUID, ResourceLocation> sent = MACH_SENT.computeIfAbsent(player.getUUID(), idx -> new HashMap<>());
      HashSet<UUID> visible = new HashSet<>();

      for (AeroRegistry.ShipAero ship : AeroRegistry.all()) {
         ServerSubLevel sub = ship.subLevel;
         if (sub != null
            && !sub.isRemoved()
            && sub.getLevel() == player.level()
            && sub.getTrackingPlayers().contains(player.getUUID())
            && ship.logic.aeroEnabled() && ship.aerodynamicVisible()
            && ship.geometry != null
           ) {
            Vector3d velocity = sub.latestLinearVelocity == null ? null : new Vector3d(sub.latestLinearVelocity);
            FlightSnapshot snapshot = ship.physicsSnapshot;
            AeroCore.Flow flow;
            if (velocity != null) {
               sub.logicalPose().transformNormalInverse(velocity);
               var position=sub.logicalPose().position();
               flow=Atmosphere.sample(sub.getLevel(),position).flow(velocity.x,velocity.y,velocity.z,AeroConfig.INSTANCE.referenceDensity.get());
            } else {
               if (snapshot == null) {
                  continue;
               }

               flow = snapshot.flow();
            }

            Condensation.Definition volume = CloudSources.build(ship, flow);
            if (!volume.emitters().isEmpty()) {
               UUID id = sub.getUniqueId();
               ResourceLocation dim = player.level().dimension().location();
               visible.add(id);
               sent.put(id, dim);
               PacketDistributor.sendToPlayer(player, new AeroOverlayPayloads.PublicMach(dim, id, null, volume), new CustomPacketPayload[0]);
            }
         }
      }

      sent.entrySet().removeIf(e -> {
         if (visible.contains(e.getKey())) {
            return false;
         } else {
            PacketDistributor.sendToPlayer(player, new AeroOverlayPayloads.PublicMach(e.getValue(), e.getKey(), null), new CustomPacketPayload[0]);
            return true;
         }
      });
   }

   public static void tickShocks(MinecraftServer server) {
      ShockSync.begin();
      HashSet<UUID> online = new HashSet<>();

      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
         online.add(player.getUUID());
         HashSet<UUID> visible = new HashSet<>();
         boolean enabled = AeroGogglesItem.isEnabled(player) && AeroGogglesItem.flag(AeroGogglesItem.worn(player), "ShocksVisible", true);
         if (enabled) {
            for (AeroRegistry.ShipAero ship : AeroRegistry.all()) {
               ServerSubLevel sub = ship.subLevel;
               if (sub != null
                  && !sub.isRemoved()
                  && sub.getLevel() == player.level()
                  && ship.logic.aeroEnabled() && AssemblyDiagnostics.visible(ship)
                  && ship.controller != null
                  && !ship.controller.isRemoved()
                  && sub.getTrackingPlayers().contains(player.getUUID())
                  && ship.managedBy==null
                  && ShockSync.send(player, ship, ship.physicsSnapshot)) {
                  visible.add(sub.getUniqueId());
               }
            }
         }

         ShockSync.finishPlayer(player, visible);
      }

      ShockSync.finish(online);
   }

   public static void tickClouds(MinecraftServer server) {
      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
         publicMach(player);
      }
   }

   public static void tick(MinecraftServer server) {
      tickClouds(server);
      tickShocks(server);
      Set<UUID> online = new HashSet<>();

      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
         online.add(player.getUUID());
         Map<UUID, AeroOverlaySync.Sent> sent = SENT.computeIfAbsent(player.getUUID(), idx -> new HashMap<>());
         Set<UUID> visible = new HashSet<>();
         boolean goggles = AeroGogglesItem.isEnabled(player);
         ItemStack gogglesStack = AeroGogglesItem.worn(player);
         boolean shocksVisible = goggles && AeroGogglesItem.flag(gogglesStack, "ShocksVisible", true);
         boolean skinVisible = goggles && AeroGogglesItem.flag(gogglesStack, "SkinVisible", true);
         boolean edgesVisible = goggles && AeroGogglesItem.flag(gogglesStack, "EdgesVisible", true);
         boolean centersVisible = goggles && AeroGogglesItem.flag(gogglesStack, "CentersVisible", true);
         boolean axesVisible = goggles && AeroGogglesItem.flag(gogglesStack, "AxesVisible", true);
         boolean forcesVisible = goggles && AeroGogglesItem.flag(gogglesStack, "ForcesVisible", true);

         for (AeroRegistry.ShipAero ship : AeroRegistry.all()) {
            ServerSubLevel sub = ship.subLevel;
            if (sub != null
               && !sub.isRemoved()
               && sub.getLevel() == player.level()
               && ship.logic.aeroEnabled() && AssemblyDiagnostics.visible(ship)
               && ship.skinBlob != null && !ship.topologyDirty
               && goggles
               && ship.controller != null
               && !ship.controller.isRemoved()
               && (skinVisible || edgesVisible || centersVisible || axesVisible || forcesVisible || shocksVisible)
               && sub.getTrackingPlayers().contains(player.getUUID())) {
               int skinColor = ship.controller.overlayColor();
               int edgeColor = ship.controller.edgeColor();
               boolean showForces = forcesVisible && System.nanoTime() - ship.lastSolveNanos < 1000000000L;
               UUID id = sub.getUniqueId();
               ResourceLocation dim = player.level().dimension().location();
               visible.add(id);
               AeroOverlaySync.Sent previous = sent.get(id);
               if (previous == null || previous.blob != ship.hullBlob || previous.occluded!=ship.occluded || !previous.dimension.equals(dim)) {
                  MeshTransfer.send(player,dim,id,0,ship.occluded?BodyInteraction.EMPTY:(ship.hullBlob == null ? ship.skinBlob : ship.hullBlob));
                  sent.put(id, new AeroOverlaySync.Sent(dim, ship.hullBlob,ship.occluded));
               }

               byte[] wingBlob = ship.occluded?BodyInteraction.EMPTY:ship.wingBlob;
               if (wingBlob != null) {
                  Map<UUID, byte[]> wingSent = WINGSENT.computeIfAbsent(player.getUUID(), key -> new HashMap<>());
                  if (wingSent.get(id) != wingBlob) {
                     MeshTransfer.send(player,dim,id,1,wingBlob);
                     wingSent.put(id, wingBlob);
                  }
                  visible.add(id);
               }

               var shipBodies = ship.bodyBlobs;
               if (shipBodies != null && !shipBodies.isEmpty()) {
                  Map<UUID, java.util.Map<UUID, byte[]>> bodySent = BODYSENT.computeIfAbsent(player.getUUID(), key -> new HashMap<>());
                  if (bodySent.get(id) != shipBodies) {
                     var frames = new ArrayList<AeroOverlayPayloads.BodyFrame>();
                     for (var be : shipBodies.entrySet()) frames.add(new AeroOverlayPayloads.BodyFrame(be.getKey(), be.getValue(), BODY_TINT));
                     PacketDistributor.sendToPlayer(player, new AeroOverlayPayloads.BodySkin(dim, id, List.copyOf(frames)), new CustomPacketPayload[0]);
                     bodySent.put(id, shipBodies);
                  }
                  visible.add(id);
               }

               var root=AssemblyDiagnostics.root(ship);boolean separate=AeroGogglesItem.flag(gogglesStack,"SeparateBodies",false);boolean diagnostics=separate||root==ship;
               var wrench=separate?AssemblyDiagnostics.local(ship):AssemblyDiagnostics.aggregate(root);
               Vector3d cg=wrench.cg();boolean massValid=wrench.massValid();boolean focusValid=wrench.centerValid();Vector3d cp=wrench.center(),force=wrench.force();boolean forceValid=force.isFinite();
               double[] bodyBasis=AssemblyDiagnostics.basis(root,ship);
               PacketDistributor.sendToPlayer(
                  player,
                  new AeroOverlayPayloads.State(
                     dim,
                     id,
                     true,
                     skinVisible ? skinColor : 0,
                     edgesVisible ? edgeColor : 0,
                     edgesVisible,
                     centersVisible&&diagnostics,
                     axesVisible&&diagnostics,
                     forcesVisible&&diagnostics,
                     forceValid ? force.x : 0.0,
                     forceValid ? force.y : 0.0,
                     forceValid ? force.z : 0.0,
                     massValid,
                     massValid ? cg.x() : 0.0,
                     massValid ? cg.y() : 0.0,
                     massValid ? cg.z() : 0.0,
                     focusValid,
                     focusValid ? cp.x() : 0.0,
                     focusValid ? cp.y() : 0.0,
                     focusValid ? cp.z() : 0.0,
                     ship.forwardX,
                     ship.forwardZ,
                     ship.controller.axisUp(),
                     ship.controller.leftHanded(),
                     skinVisible && wingBlob != null ? WING_TINT : 0,bodyBasis,true
                  ),
                  new CustomPacketPayload[0]
               );
            }
         }

         sent.entrySet().removeIf(entry -> {
            if (visible.contains(entry.getKey())) {
               return false;
            } else {
               PacketDistributor.sendToPlayer(player, AeroOverlayPayloads.State.hidden(entry.getValue().dimension, entry.getKey()), new CustomPacketPayload[0]);
               return true;
            }
         });
         WINGSENT.computeIfAbsent(player.getUUID(), key -> new HashMap<>()).keySet().retainAll(visible);
         BODYSENT.computeIfAbsent(player.getUUID(), key -> new HashMap<>()).keySet().retainAll(visible);
      }

      SENT.keySet().retainAll(online);
      MACH_SENT.keySet().retainAll(online);
   }

   private static record MotionSent(ResourceLocation dimension, byte[] blob, List<SailWing> wings,long movingEpoch) {
   }

   private static record Sent(ResourceLocation dimension, byte[] blob,boolean occluded) {
   }
}
