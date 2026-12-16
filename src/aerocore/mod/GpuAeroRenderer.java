// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroModel;
import aerocore.ShockField;
import aerocore.CompressionZones.Point;
import aerocore.Condensation.Emitter;
import aerocore.ShockField.Definition;
import aerocore.mod.gpu.CloudMotion;
import aerocore.mod.gpu.CloudPixelField;
import aerocore.mod.gpu.GpuPipeline;
import aerocore.mod.gpu.GpuState;
import aerocore.mod.gpu.VortexTrail;
import aerocore.mod.gpu.VortexTrail.Segment;
import aerocore.mod.gpu.VortexTrail.Source;
import aerocore.skin.Mesh;
import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class GpuAeroRenderer {
   private static GpuPipeline pipeline;
   private static boolean failed;
   private static final List<GpuAeroRenderer.SkinDraw> skins = new ArrayList<>();
   private static final List<GpuAeroRenderer.ShockDraw> shocks = new ArrayList<>();
   private static final List<GpuAeroRenderer.CloudDraw> clouds = new ArrayList<>();
   private static final Map<UUID, VortexTrail> trails = new HashMap<>();
   private static final CloudPixelField pixels = new CloudPixelField();
   private static final Map<UUID, CloudMotion> cloudMotion = new HashMap<>();
   private static long particleTick = Long.MIN_VALUE;
   private static int particleCursor;
   private static long frameAt;
   private static Matrix4f view;
   private static Matrix4f projection;
   private static Vec3 camera;
   private static Object level;

   private GpuAeroRenderer() {
   }

   public static boolean available() {
      if (failed) {
         return false;
      } else {
         if (pipeline == null) {
            try {
               GpuState guard = new GpuState();

               try {
                  pipeline = new GpuPipeline();
                  Aerodynamics.LOGGER.info("Aerodynamics GPU volume and skin programs initialized (standard + Iris)");
               } catch (Throwable var4) {
                  try {
                     guard.close();
                  } catch (Throwable var3) {
                     var4.addSuppressed(var3);
                  }

                  throw var4;
               }

               guard.close();
            } catch (RuntimeException | LinkageError var51) {
               failed = true;
               Aerodynamics.LOGGER.error("Aerodynamics GPU initialization failed; using CPU diagnostic fallback", var51);
            }
         }

         return !failed;
      }
   }

   static boolean capture(Matrix4f v, Matrix4f p, Vec3 eye) {
      skins.clear();
      shocks.clear();
      clouds.clear();
      Object currentLevel = Minecraft.getInstance().level;
      if (level != currentLevel) {
         pixels.clear();
         trails.clear();
         cloudMotion.clear();
         particleTick = Long.MIN_VALUE;
      }

      level = currentLevel;
      if (!available()) {
         return false;
      } else {
         view = new Matrix4f(v);
         projection = new Matrix4f(p);
         camera = eye;
         return true;
      }
   }

   static void skin(Mesh mesh, Pose3dc parent, Pose3dc local, int fill, int edge) {
      Matrix4d model = parent.bakeIntoMatrix(new Matrix4d());
      if (local != null) {
         model.mul(local.bakeIntoMatrix(new Matrix4d()));
      }

      skins.add(new GpuAeroRenderer.SkinDraw(mesh, model, fill, edge));
   }

   static Set<UUID> shockIds() {
      return pipeline == null ? Set.of() : pipeline.shockIds();
   }

   static void shock(UUID id, Definition field, Pose3dc parent, boolean far) {
      shocks.add(new GpuAeroRenderer.ShockDraw(id, field, parent.bakeIntoMatrix(new Matrix4d()), far));
   }

   private static Matrix4d shockModel(Matrix4d parent, Definition field) {
      Point d = field.downstream();
      Point u = ShockField.side(d);
      Point v = d.cross(u);
      Point o = field.origin();
      return new Matrix4d(parent)
         .mul(
            new Matrix4d().m00(d.x()).m01(d.y()).m02(d.z()).m10(u.x()).m11(u.y()).m12(u.z()).m20(v.x()).m21(v.y()).m22(v.z()).m30(o.x()).m31(o.y()).m32(o.z())
         );
   }

   static void cloud(UUID id, aerocore.Condensation.Definition definition, Pose3dc parent) {
      Point origin = definition.origin();
      clouds.add(
         new GpuAeroRenderer.CloudDraw(
            id, definition, parent.bakeIntoMatrix(new Matrix4d()).translate(origin.x(), origin.y(), origin.z()), new Quaterniond(parent.orientation())
         )
      );
   }

   private static Matrix4f mvp(Matrix4d model) {
      Matrix4d relative = new Matrix4d().translation(-camera.x, -camera.y, -camera.z).mul(model);
      return new Matrix4f(projection).mul(view).mul(new Matrix4f(relative));
   }

   public static void finishFrame() {
      Minecraft mc = Minecraft.getInstance();
      if (view != null && pipeline != null && level == mc.level && mc.player != null) {
         boolean iris = GpuAeroRenderer.IrisBridge.active();
         if (GpuAeroRenderer.IrisBridge.shadowPass()) {
            skins.clear();
            shocks.clear();
            clouds.clear();
         } else {
            try {
               GpuState guard = new GpuState();

               try {
                  RenderTarget target = mc.getMainRenderTarget();
                  long now = System.nanoTime();
                  float delta = frameAt == 0L ? 0.016666668F : (float)(now - frameAt) / 1.0E9F;
                  frameAt = now;
                  pipeline.begin(target.frameBufferId, target.width, target.height, iris, target.getDepthTextureId(), delta);
                  skins.sort(
                     Comparator.<GpuAeroRenderer.SkinDraw>comparingDouble(
                           s -> (s.model.m30() - camera.x) * (s.model.m30() - camera.x)
                                 + (s.model.m31() - camera.y) * (s.model.m31() - camera.y)
                                 + (s.model.m32() - camera.z) * (s.model.m32() - camera.z)
                        )
                        .reversed()
                  );

                  for (GpuAeroRenderer.SkinDraw draw : skins) {
                     Point o = pipeline.skinOrigin(draw.mesh);
                     Matrix4d model = new Matrix4d(draw.model).translate(o.x(), o.y(), o.z());
                     pipeline.skin(draw.mesh, mvp(model), draw.fill, draw.edge);
                  }

                  for (GpuAeroRenderer.ShockDraw draw : shocks) {
                     pipeline.shockLocal(draw.id, draw.field, draw.far, field -> mvp(shockModel(draw.model, field)));
                  }

                  float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
                  double angle = (double)mc.level.getSunAngle(partial);
                  Vector3d sun = new Vector3d(-Math.sin(angle), Math.cos(angle), 0.0)
                     .rotateX(Math.toRadians(iris ? (double)GpuAeroRenderer.IrisBridge.sunPath() : 0.0));
                  float altitude = (float)sun.y;
                  boolean sky = mc.level.dimensionType().hasSkyLight();
                  float rain = mc.level.getRainLevel(partial);
                  var lighting=aerocore.CloudLighting.sample(altitude,sky,rain,mc.level.getMoonBrightness());
                  float sunlight=lighting.sun(),ambient=lighting.ambient();
                  pipeline.moonlight(lighting.moon(),lighting.night());
                  if(lighting.moonDirection())sun.negate();
                  float time = ((float)(mc.level.getGameTime() % 1048576L) + partial) / 20.0F;
                  clouds.sort(
                     Comparator.<GpuAeroRenderer.CloudDraw>comparingDouble(
                           c -> c.model.getTranslation(new Vector3d()).distanceSquared(camera.x, camera.y, camera.z)
                        )
                        .reversed()
                  );
                  double flightTime = ((double)mc.level.getGameTime() + (double)partial) * 0.05;
                  emitCloudPixels(mc, mc.level.getGameTime(), flightTime);
                  cloudMotion.values().removeIf(motionx -> flightTime - motionx.lastSeen() > 1.0 || flightTime < motionx.lastSeen());
                  updateTrails(flightTime, new Point(sun.x, sun.y, sun.z), sunlight, ambient);

                  for (GpuAeroRenderer.CloudDraw draw : clouds) {
                     Vector3d localSun = new Matrix4d(draw.model).invert().transformDirection(new Vector3d(sun)).normalize();
                     Point angular = new Point(0.0, 0.0, 0.0);
                     Matrix4f textureFrame = new Matrix4f(draw.model).setTranslation(0.0F, 0.0F, 0.0F);
                     if (cloudMotion.size() < 64 || cloudMotion.containsKey(draw.id)) {
                        CloudMotion motion = cloudMotion.computeIfAbsent(draw.id, ignored -> new CloudMotion());
                        angular = motion.update(draw.orientation, flightTime);
                        textureFrame = motion.textureFrame(draw.model);
                     }

                     pipeline.cloud(
                        draw.id,
                        volumeOnly(draw.definition),
                        mvp(draw.model),
                        new Point(localSun.x, localSun.y, localSun.z),
                        time,
                        sunlight,
                        ambient,
                        draw.model.getTranslation(new Vector3d()).distance(camera.x, camera.y, camera.z) > 96.0,
                        angular,
                        textureFrame
                     );
                  }

                  Point eye = new Point(camera.x, camera.y, camera.z);
                  pipeline.cloudPixels(pixels.frame(flightTime, eye), new Matrix4f(projection).mul(view));
                  pipeline.end(target.frameBufferId);
               } catch (Throwable var32) {
                  try {
                     guard.close();
                  } catch (Throwable var31) {
                     var32.addSuppressed(var31);
                  }

                  throw var32;
               }

               guard.close();
            } catch (RuntimeException | LinkageError var33) {
               failed = true;
               Aerodynamics.LOGGER.error("Aerodynamics GPU draw failed; CPU fallback will resume next frame", var33);
               resetResources();
            } finally {
               skins.clear();
               shocks.clear();
               clouds.clear();
               view = null;
            }
         }
      } else {
         skins.clear();
         shocks.clear();
         clouds.clear();
      }
   }

   private static aerocore.Condensation.Definition volumeOnly(aerocore.Condensation.Definition source) {
      return source.emitters().stream().noneMatch(e -> e.kind() == 1)
         ? source
         : new aerocore.Condensation.Definition(source.origin(), source.emitters().stream().filter(e -> e.kind() != 1).toList());
   }

   private static void emitCloudPixels(Minecraft mc, long tick, double time) {
      if (tick != particleTick) {
         particleTick = tick;

         int budget = switch ((ParticleStatus)mc.options.particles().get()) {
            case ALL -> 22;
            case DECREASED -> 8;
            case MINIMAL -> 0;
            default -> throw new MatchException(null, null);
         };
         if (budget != 0 && !clouds.isEmpty()) {
            ArrayList<GpuAeroRenderer.PixelSource> candidates = new ArrayList<>();

            for (int i = clouds.size() - 1; i >= 0 && candidates.size() < 128; i--) {
               GpuAeroRenderer.CloudDraw cloud = clouds.get(i);
               if (!(cloud.model.getTranslation(new Vector3d()).distanceSquared(camera.x, camera.y, camera.z) > 5184.0)) {
                  for (Emitter emitter : cloud.definition.emitters()) {
                     if (emitter.density() > 0.035 && !aerocore.Condensation.rotorTip(emitter)) {
                        candidates.add(new GpuAeroRenderer.PixelSource(cloud, emitter));
                     }

                     if (candidates.size() == 128) {
                        break;
                     }
                  }
               }
            }

            if (!candidates.isEmpty()) {
               for (int ix = 0; ix < budget; ix++) {
                  GpuAeroRenderer.PixelSource choice = candidates.get(Math.floorMod(particleCursor++, candidates.size()));
                  Emitter emitter = choice.emitter;
                  long seed = choice.cloud.id.getLeastSignificantBits() ^ tick * -7046029254386353131L ^ (long)ix * 87123L;
                  Random random = new Random(seed);
                  if (!(random.nextDouble() > 0.24 + 0.76 * Math.min(1.0, emitter.density() / 0.48))) {
                     boolean body = emitter.kind() == 0;
                     boolean tip = emitter.kind() == 1;
                     double fraction = body
                        ? 0.18 + 0.58 * random.nextDouble()
                        : (tip ? 0.008 + 0.049 * random.nextDouble() : 0.075 + 0.72 * random.nextDouble());
                     double angle = random.nextDouble() * (Math.PI * 2);
                     Point axis = emitter.axis();
                     Point side = emitter.side();
                     Point up = axis.cross(side);
                     Point center = emitter.at().plus(axis.times(emitter.length() * fraction));
                     if (body) {
                        center = center.plus(up.times(emitter.circulation() * Math.min(1.0, fraction / 0.55)));
                     }

                     double spread = 0.55 + 1.1 * random.nextDouble();
                     Point radial = side.times(Math.cos(angle) * emitter.radius()).plus(up.times(Math.sin(angle) * emitter.radiusV()));
                     Point local = center.plus(radial.times(0.04 * random.nextDouble()));
                     Point velocity = radial.times(spread).plus(axis.times(Math.clamp(emitter.speed() * (tip ? 0.22 : 0.09), 0.65, tip ? 37.0 : 16.0)));
                     Vector3d world = choice.cloud.model.transformPosition(new Vector3d(local.x(), local.y(), local.z()));
                     Vector3d drift = choice.cloud.model.transformDirection(new Vector3d(velocity.x(), velocity.y(), velocity.z()));
                     pixels.emit(new Point(world.x, world.y, world.z), new Point(drift.x, drift.y, drift.z), time, emitter.density(), random);
                  }
               }
            }
         }
      }
   }

   private static void updateTrails(double time, Point sunDirection, float sun, float ambient) {
      Point eye = new Point(camera.x, camera.y, camera.z);
      HashSet<UUID> updated = new HashSet<>();

      for (GpuAeroRenderer.CloudDraw draw : clouds) {
         List<Emitter> tips = draw.definition
            .emitters()
            .stream()
            .filter(e -> e.kind() == 1)
            .sorted(
               Comparator.comparingInt(Emitter::group)
                  .thenComparingDouble(e -> e.at().x())
                  .thenComparingDouble(e -> e.at().y())
                  .thenComparingDouble(e -> e.at().z())
            )
            .toList();
         if (!tips.isEmpty()) {
            ArrayList<Source> emit = new ArrayList<>(tips.size());
            int group = -1;
            int index = 0;

            for (Emitter tip : tips) {
               if (group != tip.group()) {
                  group = tip.group();
                  index = 0;
               }

               Point at = tip.at();
               Point side = tip.side();
               Vector3d point = draw.model.transformPosition(new Vector3d(at.x(), at.y(), at.z()));
               Vector3d normal = draw.model.transformDirection(new Vector3d(side.x(), side.y(), side.z())).normalize();
               Point world = new Point(point.x, point.y, point.z);
               boolean rotor = aerocore.Condensation.rotorTip(tip);
               Point advection = null;
               if(rotor){
                  Point axis=tip.axis();
                  var wake=draw.model.transformDirection(new Vector3d(axis.x(),axis.y(),axis.z())).normalize();
                  advection=new Point(wake.x,wake.y,wake.z).times(tip.length()/aerocore.Condensation.TRAIL_LIFETIME);
               }
               if (!(world.minus(eye).length() > 174.0)) {
                  emit.add(
                     new Source(
                        rotor ? tip.group() : (group << 5 | index++),
                        at.plus(draw.definition.origin()),
                        world,
                        new Point(normal.x, normal.y, normal.z),
                        tip.radius(),
                        tip.density(),
                        tip.speed(),
                        tip.circulation(),
                        advection
                     )
                  );
               }
            }

            if (!emit.isEmpty() && (trails.containsKey(draw.id) || trails.size() < 32)) {
               trails.computeIfAbsent(draw.id, VortexTrail::new).update(time, emit);
               updated.add(draw.id);
            }
         }
      }

      ArrayList<Segment> segments = new ArrayList<>();

      for (Entry<UUID, VortexTrail> entry : trails.entrySet()) {
         VortexTrail trail = entry.getValue();
         if (!updated.contains(entry.getKey())) {
            trail.update(time, List.of());
         }

         int limit = segments.size() + 112;
         trail.collect(time, eye, segments, limit);
      }

      trails.values().removeIf(VortexTrail::empty);
      Comparator<Segment> distance = Comparator.comparingDouble(segment -> segment.a().plus(segment.b()).times(0.5).minus(eye).length());
      segments.sort(distance);
      if (segments.size() > 384) {
         segments.subList(384, segments.size()).clear();
      }

      segments.sort(distance.reversed());
      pipeline.trails(segments, new Matrix4f(projection).mul(view), eye, sunDirection, sun, ambient);
   }

   static void clear() {
      skins.clear();
      shocks.clear();
      clouds.clear();
      view = null;
      resetResources();
   }

   static void inactive() {
      if (pipeline != null) {
         clear();
      }
   }

   public static void reload() {
      clear();
      failed = false;
   }

   private static void resetResources() {
      trails.clear();
      pixels.clear();
      cloudMotion.clear();
      frameAt = 0L;
      particleTick = Long.MIN_VALUE;
      particleCursor = 0;
      if (pipeline != null) {
         GpuState guard = new GpuState();

         try {
            pipeline.close();
         } catch (Throwable var4) {
            try {
               guard.close();
            } catch (Throwable var3) {
               var4.addSuppressed(var3);
            }

            throw var4;
         }

         guard.close();
         pipeline = null;
      }
   }

   private static record CloudDraw(UUID id, aerocore.Condensation.Definition definition, Matrix4d model, Quaterniond orientation) {
   }

   static final class IrisBridge {
      private static Object api;
      private static Method active;
      private static Method shadow;
      private static Method sunPath;
      private static boolean checked;

      private static void init() {
         if (!checked) {
            checked = true;

            try {
               Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
               api = type.getMethod("getInstance").invoke(null);
               active = type.getMethod("isShaderPackInUse");
               shadow = type.getMethod("isRenderingShadowPass");

               try {
                  sunPath = type.getMethod("getSunPathRotation");
               } catch (NoSuchMethodException var2) {
               }
            } catch (ClassNotFoundException var3) {
            } catch (ReflectiveOperationException var41) {
               Aerodynamics.LOGGER.warn("Iris public API unavailable", var41);
            }
         }
      }

      static boolean active() {
         init();

         try {
            return api != null && Boolean.TRUE.equals(active.invoke(api));
         } catch (ReflectiveOperationException | RuntimeException var1) {
            return false;
         }
      }

      static float sunPath() {
         init();

         try {
            return api != null && sunPath != null ? ((Number)sunPath.invoke(api)).floatValue() : 0.0F;
         } catch (ReflectiveOperationException | RuntimeException var1) {
            return 0.0F;
         }
      }

      static boolean shadowPass() {
         init();

         try {
            return api != null && shadow != null && Boolean.TRUE.equals(shadow.invoke(api));
         } catch (ReflectiveOperationException | RuntimeException var1) {
            return false;
         }
      }
   }

   private static record PixelSource(GpuAeroRenderer.CloudDraw cloud, Emitter emitter) {
   }

   private static record ShockDraw(UUID id, Definition field, Matrix4d model, boolean far) {
   }

   private static record SkinDraw(Mesh mesh, Matrix4d model, int fill, int edge) {
   }
}
