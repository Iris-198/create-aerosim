// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.CompressionZones;
import aerocore.Condensation;
import aerocore.FlightSnapshot;
import aerocore.ShockField;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biome.ClimateSettings;
import org.joml.Vector3d;

final class CloudSources {
   private static final long MIN_INTERVAL = 200000000L;
   private static final long MAX_INTERVAL = 500000000L;
   private static final Map<AeroRegistry.ShipAero, CloudSources.Cached> CACHE = new WeakHashMap<>();

   private CloudSources() {
   }

   static void clear() {
      CACHE.clear();
   }

   static Condensation.Air atmosphere(AeroRegistry.ShipAero ship) {
      ServerSubLevel sub = ship.subLevel;
      Vector3d p = sub.logicalPose().position();
      double humidity = 0.65;
      double temperature = 288.15;
      double pressure = 1.0;
      ServerLevel level = sub.getLevel();
      BlockPos pos = BlockPos.containing(p.x, p.y, p.z);
      if (level != null && level.hasChunkAt(pos)) {
         Biome biome = (Biome)level.getBiome(pos).value();
         ClimateSettings climate = biome.getModifiedClimateSettings();
         double moisture = (double)Math.clamp(climate.downfall(), 0.0F, 1.0F);
         humidity = Math.clamp(0.44 + 0.43 * moisture + 0.15 * (double)level.getRainLevel(1.0F), 0.44, 0.99);
         temperature = Math.clamp(288.15 + ((double)biome.getBaseTemperature() - 0.8) * 9.0 - Math.max(0.0, p.y - 64.0) * 0.0065, 190.0, 325.0);
      }

      pressure = Atmosphere.pressureFactor(sub,p);

      return new Condensation.Air(humidity, temperature, pressure);
   }

   static Condensation.Definition build(AeroRegistry.ShipAero ship, AeroCore.Flow fallback) {
      long now = System.nanoTime();
      CloudSources.Cached cache = CACHE.computeIfAbsent(ship, k -> new CloudSources.Cached());
      boolean changed = cache.geometry != ship.geometry;
      if (!changed && cache.displayed != null && now - cache.updated < 38000000L) {
         return cache.displayed;
      } else {
         long salt = ship.subLevel.getUniqueId().getLeastSignificantBits();
         double dt = cache.updated == 0L ? 0.05 : Math.clamp((double)(now - cache.updated) / 1.0E9, 0.0, 0.5);
         cache.updated = now;
         double speed = Math.sqrt(fallback.vx() * fallback.vx() + fallback.vy() * fallback.vy() + fallback.vz() * fallback.vz());
         double mach = speed / Math.max(1.0, fallback.soundSpeed());
         double currentWindow = Condensation.transonicWindow(mach);
         cache.visibleWindow = Math.max(currentWindow, cache.visibleWindow * Math.exp(-dt / (mach > 1.0 ? 0.32 : 0.16)));
         if (changed || cache.target == null || now >= cache.nextSample) {
            cache.geometry = ship.geometry;
            cache.nextSample = now + sampleInterval(salt, cache.sequence++);
            Condensation.Definition old = cache.target;
            cache.target = sample(ship, fallback);
            cache.sampledMach = mach;
            if (old != null && !old.origin().equals(cache.target.origin())) {
               cache.clouds.clear();
            }
         }

         HashSet<Integer> live = new HashSet<>();
         ArrayList<Condensation.Emitter> result = new ArrayList<>();

         for (Condensation.Emitter raw : cache.target.emitters()) {
            if (speed < 5.0 || Condensation.rotorTip(raw)) continue;

            if (raw.kind() != Condensation.BODY && raw.kind() != Condensation.POCKET) {
               result.add(raw);
            } else {
               Condensation.Emitter target = raw.group() == 0 ? alignMain(raw, fallback, cache.sampledMach, mach) : raw;
               live.add(target.group());
               CloudSources.HullCloud cloud = cache.clouds
                  .computeIfAbsent(target.group(), k -> new CloudSources.HullCloud(target, salt ^ (long)k.intValue() * -7046029254386353131L));
               cloud.missed = 0.0;
               double desired = target.density();
               if (target.group() == 0) {
                  desired *= Math.min(1.4, currentWindow / Math.max(0.04, Condensation.transonicWindow(cache.sampledMach)));
               }

               double tau = desired >= cloud.emitter.density() ? cloud.rise : cloud.fall;
               double density = cloud.emitter.density() + (desired - cloud.emitter.density()) * (1.0 - Math.exp(-dt / Math.max(0.1, tau * (target.kind()==Condensation.BODY?1.0:0.72))));
               double geometryStep = 1.0 - Math.exp(-dt / (target.group() == 0 ? 0.12 : 0.29));
               cloud.emitter = withDensity(CloudFrame.mix(cloud.emitter, target, geometryStep), density);
            }
         }

         cache.clouds.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey())) {
               return false;
            } else {
               CloudSources.HullCloud cloudx = entry.getValue();
               cloudx.missed += dt;
               double hold = !(speed < 5.0) && entry.getKey() != 0 ? cloudx.hold : 0.0;
               if (cloudx.missed > hold) {
                  double fall = speed < 5.0 ? Math.min(0.48, cloudx.fall) : cloudx.fall * (entry.getKey()==0?1.0:.85);
                  cloudx.emitter = withDensity(cloudx.emitter, cloudx.emitter.density() * Math.exp(-dt / fall));
               }

               return cloudx.emitter.density() < 0.008;
            }
         });
         List<Condensation.Emitter> retained = cache.clouds
            .values()
            .stream()
            .map(c -> c.emitter)
            .map(e -> e.group() == 0 ? withDensity(e, Math.min(e.density(), cache.visibleWindow * 0.91)) : e)
            .filter(e -> e.density() > 0.008)
            .sorted(
               Comparator.<Condensation.Emitter>comparingInt(e -> e.group() == 0 ? 0 : 1)
                  .thenComparing(Comparator.comparingDouble(Condensation.Emitter::density).reversed())
                  .thenComparingInt(Condensation.Emitter::group)
            )
            .limit(Condensation.POCKET_SLOTS+1L)
            .toList();
         result.addAll(0, retained);
         var snapshot=ship.physicsSnapshot;
         if(snapshot!=null && now-ship.lastSolveNanos<=1_000_000_000L && snapshot.wings().stream().anyMatch(w -> w.rotor()!=null)){
            var air=atmosphere(ship);
            var local=new AeroCore.Flow(fallback.vx(),fallback.vy(),fallback.vz(),1.225*air.pressure(),fallback.soundSpeed());
            result.addAll(Condensation.rotorTips(snapshot,local,air,cache.target.origin()));
         }
         if (result.size() > 64) {
            result = new ArrayList<>(Condensation.budget(result, 64));
         }

         cache.displayed = new Condensation.Definition(cache.target.origin(), result);
         return cache.displayed;
      }
   }

   static long sampleInterval(long salt, long sequence) {
      long mixed = salt + sequence * -7046029254386353131L;
      mixed = (mixed ^ mixed >>> 30) * -4658895280553007687L;
      mixed = (mixed ^ mixed >>> 27) * -7723592293110705685L;
      return 200000000L + Math.floorMod(mixed ^ mixed >>> 31, 300000001L);
   }

   private static Condensation.Definition sample(AeroRegistry.ShipAero ship, AeroCore.Flow fallback) {
      FlightSnapshot snapshot = ship.physicsSnapshot;
      Condensation.Air air = atmosphere(ship);
      AeroCore.Flow flow = new AeroCore.Flow(fallback.vx(), fallback.vy(), fallback.vz(), 1.225 * air.pressure(), fallback.soundSpeed());
      if ((snapshot == null || System.nanoTime() - ship.lastSolveNanos >= 1000000000L) && !ship.wings.isEmpty()) {
         ServerSubLevel sub = ship.subLevel;
         Vector3d angular = new Vector3d();
         if (sub.latestAngularVelocity != null) {
            angular.set(sub.latestAngularVelocity);
         }

         FlightSnapshot fresh = snapshot == null
            ? PhysicsSnapshot.capture(ship, sub, flow, angular, PhysicsSnapshot.settings())
            : PhysicsSnapshot.capture(ship, sub, flow, angular, snapshot.settings(), snapshot.mass());
         if (fresh != null) {
            snapshot = fresh.withLoadScale(snapshot == null ? 1.0 : snapshot.loadScale());
         }
      }

      ArrayList<Double> offsets = new ArrayList<>();

      for (SailWing w : ship.wings) {
         if (w.enabled() && (w.contraption() == null || w.contraption().sable$isValid())) {
            offsets.add(w.centerOffset());
         }
      }

      return snapshot != null
         ? Condensation.build(snapshot, flow, air, offsets)
         : Condensation.build(ship.geometry, List.of(), flow, PhysicsSnapshot.settings(), air, 1.0);
   }

   private static Condensation.Emitter alignMain(Condensation.Emitter e, AeroCore.Flow flow, double sampledMach, double mach) {
      CompressionZones.Point axis = ShockField.downstream(flow);
      CompressionZones.Point side = new CompressionZones.Point(0.0, 1.0, 0.0).cross(axis);
      if (side.length() < 1.0E-4) {
         side = new CompressionZones.Point(1.0, 0.0, 0.0).cross(axis);
      }

      double sample = Condensation.coneStretch(sampledMach);
      double live = Condensation.coneStretch(mach);
      double radius = (1.0 - 0.57 * live) / (1.0 - 0.57 * sample);
      double length = (1.0 + 0.44 * live) / (1.0 + 0.44 * sample);
      return new Condensation.Emitter(
         e.kind(),
         e.group(),
         e.at(),
         axis,
         side.unit(),
         e.radius() * radius,
         e.radiusV() * radius,
         e.length() * length,
         e.density(),
         e.circulation(),
         e.speed()
      );
   }

   private static Condensation.Emitter withDensity(Condensation.Emitter e, double density) {
      return new Condensation.Emitter(e.kind(), e.group(), e.at(), e.axis(), e.side(), e.radius(), e.radiusV(), e.length(), density, e.circulation(), e.speed());
   }

   private static final class Cached {
      long updated;
      long nextSample;
      long sequence;
      double sampledMach;
      double visibleWindow;
      Object geometry;
      Condensation.Definition target;
      Condensation.Definition displayed;
      final Map<Integer, CloudSources.HullCloud> clouds = new TreeMap<>();
   }

   private static final class HullCloud {
      Condensation.Emitter emitter;
      final double rise;
      final double hold;
      final double fall;
      double missed;

      HullCloud(Condensation.Emitter e, long seed) {
         Random random = new Random(seed);
         this.rise = e.kind()==Condensation.BODY ? 1.25 + .65 * random.nextDouble() : .32 + .45 * random.nextDouble();
         this.hold = 0.65 + .80 * random.nextDouble();
         this.fall = .85 + 1.15 * random.nextDouble();
         this.emitter = CloudSources.withDensity(e, 0.0);
      }
   }
}
