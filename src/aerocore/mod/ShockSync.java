// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.CompressionZones;
import aerocore.FlightSnapshot;
import aerocore.ShockField;
import aerocore.WingSurface;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaterniond;

final class ShockSync {
   private static final long PER_SHIP = 45000000L;
   private static final Map<UUID, ShockSync.Track> TRACKS = new LinkedHashMap<>();
   private static final Map<UUID, Long> STARTS = new HashMap<>();
   private static final Map<UUID, Map<UUID, ShockSync.Sent>> VIEWERS = new HashMap<>();
   private static final Executor EXECUTOR = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "aero-shock-sources");
      t.setDaemon(true);
      return t;
   });

   private ShockSync() {
   }

   static void clear() {
      TRACKS.clear();
      VIEWERS.clear();
      STARTS.clear();
   }

   static void forget(UUID player) {
      VIEWERS.remove(player);
   }

   static void begin() {
      for (ShockSync.Track track : TRACKS.values()) {
         track.wanted = null;
         if (track.pending != null && track.pending.isDone()) {
            try {
               track.definition = track.pending.join();
               track.built = track.started;
            } catch (RuntimeException var3) {
               Aerodynamics.LOGGER.warn("Failed to compile shock sources", var3);
            }

            track.pending = null;
            track.started = null;
         }
      }
   }

   static boolean send(ServerPlayer player, AeroRegistry.ShipAero ship, FlightSnapshot snapshot) {
      if (snapshot != null && ship.managedBy==null && System.nanoTime() - ship.lastSolveNanos < 1000000000L) {
         double mach = ShockField.mach(snapshot.flow());
         if (Double.isFinite(mach) && !(mach <= 1.0)) {
            UUID id = ship.subLevel.getUniqueId();
            ResourceLocation dimension = player.level().dimension().location();
            ShockSync.Track track = TRACKS.computeIfAbsent(id, key -> new ShockSync.Track());
            if (track.wanted == null) {
               Pose3d pose = ship.subLevel.logicalPose();
               Quaterniond orientation = pose == null ? new Quaterniond() : new Quaterniond(pose.orientation());
               track.wanted = new ShockSync.Demand(ship, snapshot, ship.definitionEpoch, mach, ShockField.downstream(snapshot.flow()), orientation,AssemblyShock.capture(ship,snapshot));
            }

            Map<UUID, ShockSync.Sent> previousByShip = VIEWERS.computeIfAbsent(player.getUUID(), key -> new HashMap<>());
            ShockSync.Sent previous = previousByShip.get(id);
            ShockField.Definition current = track.built != null && track.built.epoch == ship.definitionEpoch ? track.definition : null;
            int bucket = (int)Math.round(mach * 100.0);
            if (current == null) {
               if (previous == null) {
                  return true;
               } else {
                  PacketDistributor.sendToPlayer(player, new ShockUpdate(previous.dimension, id, 0.0F, null), new CustomPacketPayload[0]);
                  previousByShip.remove(id);
                  return true;
               }
            } else {
               if (previous == null || !previous.dimension.equals(dimension) || previous.definition != current || previous.machBucket != bucket) {
                  boolean full = previous == null || previous.definition != current || !previous.dimension.equals(dimension);
                  PacketDistributor.sendToPlayer(player, new ShockUpdate(dimension, id, (float)mach, full ? current : null), new CustomPacketPayload[0]);
                  previousByShip.put(id, new ShockSync.Sent(dimension, current, bucket));
               }

               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   static void finishPlayer(ServerPlayer player, Set<UUID> visible) {
      Map<UUID, ShockSync.Sent> sent = VIEWERS.get(player.getUUID());
      if (sent != null) {
         sent.entrySet().removeIf(e -> {
            if (visible.contains(e.getKey())) {
               return false;
            } else {
               PacketDistributor.sendToPlayer(player, new ShockUpdate(e.getValue().dimension, e.getKey(), 0.0F, null), new CustomPacketPayload[0]);
               return true;
            }
         });
         if (sent.isEmpty()) {
            VIEWERS.remove(player.getUUID());
         }
      }
   }

   static void finish(Set<UUID> online) {
      VIEWERS.keySet().retainAll(online);
      TRACKS.entrySet().removeIf(e -> e.getValue().wanted == null);
      long now = System.nanoTime();
      STARTS.entrySet().removeIf(e -> now - e.getValue() >= 45000000L);

      for (Entry<UUID, ShockSync.Track> entry : TRACKS.entrySet()) {
         ShockSync.Track track = entry.getValue();
         long previous = STARTS.getOrDefault(entry.getKey(), -4611686018427387904L);
         if (now - previous >= 45000000L && track.pending == null && changed(track.built, track.wanted)) {
            ShockSync.Demand request = track.wanted;
            STARTS.put(entry.getKey(), now);
            track.started = request;
            track.pending = CompletableFuture.supplyAsync(() -> AssemblyShock.build(request.scene), EXECUTOR);
         }
      }
   }

   private static boolean changed(ShockSync.Demand old, ShockSync.Demand next) {
      if (old != null && old.epoch == next.epoch) {
         if(AssemblyShock.changed(old.scene,next.scene))return true;
         if (old.mach <= 1.0 != next.mach <= 1.0) {
            return true;
         } else if (Math.abs(old.mach - next.mach) > 5.0E-4) {
            return true;
         } else if (!(old.flow.dot(next.flow) < 0.99999999) && !(Math.abs(old.pose.dot(next.pose)) < 0.99999999)) {
            List<FlightSnapshot.Wing> oldWings = old.snapshot.wings();
            List<FlightSnapshot.Wing> nextWings = next.snapshot.wings();
            if (oldWings.size() != nextWings.size()) {
               return true;
            } else {
               for (int i = 0; i < oldWings.size(); i++) {
                  WingSurface a = oldWings.get(i).surface();
                  WingSurface b = nextWings.get(i).surface();
                  if (a.nx() * b.nx() + a.ny() * b.ny() + a.nz() * b.nz() < 0.99999999
                     || a.forwardX() * b.forwardX() + a.forwardY() * b.forwardY() + a.forwardZ() * b.forwardZ() < 0.99999999
                     || Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()) > 1.0E-4) {
                     return true;
                  }
               }

               List<FlightSnapshot.Body> a = old.snapshot.bodies();
               List<FlightSnapshot.Body> b = next.snapshot.bodies();
               if (a.size() != b.size()) {
                  return true;
               } else {
                  for (int ix = 0; ix < a.size(); ix++) {
                     AeroCore.Geometry ga = a.get(ix).geometry();
                     AeroCore.Geometry gb = b.get(ix).geometry();
                     if (Math.abs(ga.originX - gb.originX) + Math.abs(ga.originY - gb.originY) + Math.abs(ga.originZ - gb.originZ) > 1.0E-4) {
                        return true;
                     }

                     if (ga.count != gb.count) {
                        return true;
                     }

                     for (int j = 0; j < ga.count; j += Math.max(1, ga.count / 8)) {
                        if ((double)(ga.nx[j] * gb.nx[j] + ga.ny[j] * gb.ny[j] + ga.nz[j] * gb.nz[j]) < 0.99999999) {
                           return true;
                        }
                     }
                  }

                  return false;
               }
            }
         } else {
            return true;
         }
      } else {
         return true;
      }
   }

   private static record Demand(AeroRegistry.ShipAero ship, FlightSnapshot snapshot, long epoch, double mach, CompressionZones.Point flow, Quaterniond pose,AssemblyShock.Scene scene) {
   }

   private static record Sent(ResourceLocation dimension, ShockField.Definition definition, int machBucket) {
   }

   private static final class Track {
      ShockSync.Demand wanted;
      ShockSync.Demand built;
      ShockSync.Demand started;
      ShockField.Definition definition;
      CompletableFuture<ShockField.Definition> pending;
   }
}
