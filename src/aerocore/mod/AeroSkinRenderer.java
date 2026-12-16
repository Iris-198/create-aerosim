// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroDisplay;
import aerocore.Condensation;
import aerocore.DisplayGeometry;
import aerocore.skin.Mesh;
import aerocore.skin.SkinCodec;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font.DisplayMode;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.MultiBufferSource.BufferSource;
import net.minecraft.client.renderer.RenderType.CompositeState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent.Post;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage;
import org.joml.Matrix4f;
import org.joml.Vector3d;

@EventBusSubscriber(
   modid = "aerodynamics",
   bus = Bus.GAME,
   value = {Dist.CLIENT}
)
public final class AeroSkinRenderer {
   private static final RenderType SKIN = type("aero_skin", false);
   private static final RenderType MARKERS = type("aero_centers", true);
   private static final RenderType SHOCK = RenderType.create(
      "aero_shock",
      DefaultVertexFormat.POSITION_COLOR,
      Mode.TRIANGLES,
      65536,
      false,
      false,
      CompositeState.builder()
         .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
         .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
         .setCullState(RenderStateShard.NO_CULL)
         .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
         .setWriteMaskState(RenderStateShard.COLOR_WRITE)
         .createCompositeState(false)
   );
   private static final Map<UUID, AeroSkinRenderer.Entry> ENTRIES = new HashMap<>();
   private static Object levelIdentity;
   private static final CpuCloudFallback CPU_CLOUDS=new CpuCloudFallback();
   private static final Map<UUID, AeroSkinRenderer.PublicCloud> PUBLIC_CONES = new HashMap<>();

   private AeroSkinRenderer() {
   }

   private static RenderType type(String name, boolean throughWalls) {
      return RenderType.create(
         name,
         DefaultVertexFormat.POSITION_COLOR,
         throughWalls ? Mode.TRIANGLES : Mode.QUADS,
         65536,
         false,
         false,
         CompositeState.builder()
            .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setCullState(RenderStateShard.NO_CULL)
            .setDepthTestState(throughWalls ? RenderStateShard.NO_DEPTH_TEST : RenderStateShard.LEQUAL_DEPTH_TEST)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
            .createCompositeState(false)
      );
   }

   private static boolean matches(ResourceLocation dimension) {
      ClientLevel level = Minecraft.getInstance().level;
      if (level != levelIdentity) {
         ENTRIES.clear();CHUNKS.clear();
         PUBLIC_CONES.clear();CPU_CLOUDS.clear();
         ShockRender.clear();
         GpuAeroRenderer.clear();
         levelIdentity = level;
      }

      return level != null && level.dimension().location().equals(dimension);
   }

   private static final MeshTransfer.Receiver CHUNKS=new MeshTransfer.Receiver();
   public static void receiveChunk(MeshTransfer.Chunk packet){
      if(!matches(packet.dimension()))return;
      try{var mesh=CHUNKS.accept(packet);if(mesh==null)return;var e=ENTRIES.computeIfAbsent(packet.ship(),id->new Entry());e.dimension=packet.dimension();e.receivedAt=System.nanoTime();
         if(packet.kind()==0)e.mesh=mesh;else if(packet.kind()==1)e.wingMesh=mesh.tCount==0?null:mesh;else{if(e.motionMeshes.size()>256)e.motionMeshes.clear();e.motionMeshes.put(packet.generation(),mesh);applyMotion(e);}
      }catch(RuntimeException ex){Aerodynamics.LOGGER.warn("discarding invalid mesh chunk",ex);}
   }
   public static void receiveMesh(AeroOverlayPayloads.MeshData packet) {
      if (matches(packet.dimension())) {
         try {
            Mesh mesh = SkinCodec.decode(packet.blob());
            AeroSkinRenderer.Entry entry = ENTRIES.computeIfAbsent(packet.ship(), id -> new AeroSkinRenderer.Entry());
            entry.mesh = mesh;
            entry.dimension = packet.dimension();
            entry.receivedAt = System.nanoTime();
         } catch (RuntimeException var31) {
            ENTRIES.remove(packet.ship());CHUNKS.forget(packet.dimension(),packet.ship());
            Aerodynamics.LOGGER.warn("discarding invalid skin overlay", var31);
         }
      }
   }

   public static void receiveWingSkin(AeroOverlayPayloads.WingSkin packet) {
      if (matches(packet.dimension())) {
         try {
            Mesh mesh = SkinCodec.decode(packet.blob());
            AeroSkinRenderer.Entry entry = ENTRIES.computeIfAbsent(packet.ship(), id -> new AeroSkinRenderer.Entry());
            entry.wingMesh = mesh.tCount == 0 ? null : mesh;
            entry.dimension = packet.dimension();
         } catch (RuntimeException var3) {
            Aerodynamics.LOGGER.warn("discarding invalid wing skin overlay", var3);
         }
      }
   }

   public static void receiveBodySkins(AeroOverlayPayloads.BodySkin packet) {
      if (matches(packet.dimension())) {
         Entry entry = ENTRIES.computeIfAbsent(packet.ship(), id -> new Entry());
         entry.dimension = packet.dimension();
         java.util.LinkedHashMap<UUID, Mesh> meshes = new java.util.LinkedHashMap<>();
         java.util.LinkedHashMap<UUID, Integer> colors = new java.util.LinkedHashMap<>();
         for (AeroOverlayPayloads.BodyFrame frame : packet.bodies()) {
            try {
               Mesh m = SkinCodec.decode(frame.blob());
               if (m.tCount != 0) { meshes.put(frame.bodyId(), m); colors.put(frame.bodyId(), frame.color()); }
            } catch (RuntimeException e) {
               Aerodynamics.LOGGER.warn("discarding invalid sub-body skin", e);
            }
         }
         entry.bodyMeshes = meshes;
         entry.bodyColors = colors;
      }
   }

   public static void receivePublicMach(AeroOverlayPayloads.PublicMach packet) {
      if (matches(packet.dimension())) {
         Condensation.Definition cloud = packet.volume();
         if (cloud != null && !cloud.emitters().isEmpty()) {
            AeroSkinRenderer.PublicCloud old = PUBLIC_CONES.get(packet.ship());
            if (old != null && old.dimension.equals(packet.dimension())) {
               old.stopped = 0L;
               old.frame.update(cloud);
            } else {
               PUBLIC_CONES.put(packet.ship(), new AeroSkinRenderer.PublicCloud(packet.dimension(), new CloudFrame(cloud)));
            }
         } else {
            AeroSkinRenderer.PublicCloud previous = PUBLIC_CONES.get(packet.ship());
            if (previous != null && previous.stopped == 0L) {
               previous.stopped = System.nanoTime();
            }
         }
      }
   }

   public static void receiveShocks(ShockUpdate packet) {
      if (matches(packet.dimension())) {
         ShockRender.receive(packet);
      }
   }

   public static void receiveState(AeroOverlayPayloads.State packet) {
      if (matches(packet.dimension())) {
         if (!packet.visible()) {
            ENTRIES.remove(packet.ship());CHUNKS.forget(packet.dimension(),packet.ship());
            ShockRender.remove(packet.ship());
         } else {
            AeroSkinRenderer.Entry entry = ENTRIES.computeIfAbsent(packet.ship(), id -> new Entry());
            entry.dimension=packet.dimension();
            if (entry != null) {
               if (!packet.focusValid()) {
                  entry.displayedFocus = null;
               }

               if (packet.forceX() == 0.0 && packet.forceY() == 0.0 && packet.forceZ() == 0.0) {
                  entry.displayedForce = new Vector3d();
               }

               entry.state = packet;
               entry.receivedAt = System.nanoTime();
            }
         }
      }
   }

   public static void receiveMotion(AeroOverlayPayloads.WingMotion packet){
      if(!matches(packet.dimension()))return;var e=ENTRIES.computeIfAbsent(packet.ship(),id->new Entry());e.dimension=packet.dimension();e.pendingMotion=packet.frames();applyMotion(e);
   }
   private static void applyMotion(Entry entry){
      var frames=entry.pendingMotion;if(frames==null)return;
      for(var frame:frames)if(frame.generation()>0&&!entry.motionMeshes.containsKey(frame.generation()))return;
      var next=new ArrayList<Moving>();
      for(int i=0;i<frames.size();i++){
         var frame=frames.get(i);Moving moving=null;
         if(frame.generation()>0){for(var old:entry.moving)if(old.generation==frame.generation()){moving=old;break;}}
         else if(i<entry.moving.size())moving=entry.moving.get(i);
         boolean fresh=moving==null;if(fresh)moving=new Moving();moving.generation=frame.generation();
         if(frame.generation()>0)moving.mesh=entry.motionMeshes.get(frame.generation());else if(frame.blob().length>0)moving.mesh=SkinCodec.decode(frame.blob());
         moving.previous.set(moving.target);double[] p=frame.pose();moving.target.position().set(p[0],p[1],p[2]);moving.target.orientation().set(p[3],p[4],p[5],p[6]);moving.target.rotationPoint().set(p[7],p[8],p[9]);moving.target.scale().set(p[10],p[11],p[12]);if(fresh)moving.previous.set(moving.target);next.add(moving);
      }
      entry.moving=next;
   }

   @SubscribeEvent
   public static void tick(Post event) {
      ClientLevel level = Minecraft.getInstance().level;
      if (level != levelIdentity) {
         ENTRIES.clear();CHUNKS.clear();
         PUBLIC_CONES.clear();CPU_CLOUDS.clear();
         ShockRender.clear();
         GpuAeroRenderer.clear();
         levelIdentity = level;
      }
   }

   @SubscribeEvent
   public static void render(RenderLevelStageEvent event) {
      if (event.getStage() == Stage.AFTER_LEVEL) {
         Minecraft minecraft = Minecraft.getInstance();
         ClientLevel level = minecraft.level;
         if (level != null && minecraft.player != null) {
            boolean showAero = AeroGogglesItem.isEnabled(minecraft.player);
            PUBLIC_CONES.values().removeIf(c -> c.stopped != 0L && System.nanoTime() - c.stopped > 650000000L);
            ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container != null) {
               Vec3 camera = event.getCamera().getPosition();
               float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
               ArrayList<AeroSkinRenderer.Face> faces = new ArrayList<>();
               ArrayList<AeroSkinRenderer.Face> edges = new ArrayList<>();
               List<ShockRender.Face> shockFaces = ShockRender.faces();
               boolean gpu = GpuAeroRenderer.capture(event.getModelViewMatrix(), event.getProjectionMatrix(), camera);
               ArrayList<AeroSkinRenderer.Arrow> arrows = new ArrayList<>();
               ArrayList<AeroSkinRenderer.Arrow> arrowTriangles = new ArrayList<>();
               ArrayList<AeroSkinRenderer.Marker> markers = new ArrayList<>();
               Vector3d temp = new Vector3d();

               if(!gpu){
                  double angle=level.getSunAngle(partial);var sun=new Vector3d(-Math.sin(angle),Math.cos(angle),0).rotateX(Math.toRadians(GpuAeroRenderer.IrisBridge.active()?GpuAeroRenderer.IrisBridge.sunPath():0));
                  var light=aerocore.CloudLighting.sample((float)sun.y,level.dimensionType().hasSkyLight(),level.getRainLevel(partial),level.getMoonBrightness());if(light.moonDirection())sun.negate();
                  CPU_CLOUDS.begin((level.getGameTime()+partial)*.05,new aerocore.CompressionZones.Point(camera.x,camera.y,camera.z),light,new aerocore.CompressionZones.Point(sun.x,sun.y,sun.z));
               }else CPU_CLOUDS.clear();
               for (Map.Entry<UUID, AeroSkinRenderer.PublicCloud> item : PUBLIC_CONES.entrySet()) {
                  AeroSkinRenderer.PublicCloud cloud = item.getValue();
                  if (level.dimension().location().equals(cloud.dimension)) {
                     SubLevel sub = container.getSubLevel(item.getKey());
                     if(!gpu&&sub instanceof ClientSubLevel cs&&!sub.isRemoved()){
                        double fade=cloud.stopped==0?1:Math.max(0,1-(System.nanoTime()-cloud.stopped)/650000000.0);
                        CPU_CLOUDS.submit(item.getKey(),cloud.frame.sample(),cs.renderPose(partial),fade);
                     }
                     if (gpu && sub instanceof ClientSubLevel) {
                        ClientSubLevel clientSub = (ClientSubLevel)sub;
                        if (!sub.isRemoved()) {
                           GpuAeroRenderer.cloud(
                              item.getKey(),
                              cloud.stopped == 0L ? cloud.frame.sample() : new Condensation.Definition(cloud.frame.sample().origin(), List.of()),
                              clientSub.renderPose(partial)
                           );
                        }
                     }
                  }
               }

               boolean showShock = showAero && AeroGogglesItem.flag(AeroGogglesItem.worn(minecraft.player), "ShocksVisible", true);
               if (showShock && !gpu) {
                  ShockRender.step(id -> {
                     SubLevel sub = container.getSubLevel(id);
                     if (sub instanceof ClientSubLevel clientSubx && !sub.isRemoved()) {
                        double distance = clientSubx.renderPose(partial).position().distance(camera.x, camera.y, camera.z);
                        double threshold = ShockRender.isFar(id) ? 72.0 : 88.0;
                        return new ShockRender.Context(null, List.of(), distance > threshold);
                     }

                     return null;
                  });
               }

               for (Map.Entry<UUID, AeroSkinRenderer.Entry> itemx : ENTRIES.entrySet()) {
                  if (!showAero) {
                     break;
                  }

                  AeroSkinRenderer.Entry entry = itemx.getValue();
                  AeroOverlayPayloads.State state = entry.state;
                  if (entry.mesh != null && state != null && state.visible() && level.dimension().location().equals(entry.dimension)) {
                     SubLevel sub = container.getSubLevel(itemx.getKey());
                     if (sub instanceof ClientSubLevel clientSub && !sub.isRemoved()) {
                        Pose3dc pose = clientSub.renderPose(partial);
                        long now = System.nanoTime();
                        double dt = entry.renderedAt == 0L ? 0.05 : Math.min(0.1, (double)(now - entry.renderedAt) / 1.0E9);
                        entry.renderedAt = now;
                        double blend = 1.0 - Math.exp(-dt / 0.12);
                        Vector3d targetForce = new Vector3d(state.forceX(), state.forceY(), state.forceZ());
                        if (entry.displayedForce == null) {
                           entry.displayedForce = targetForce;
                        } else {
                           entry.displayedForce.lerp(targetForce, blend);
                        }

                        Vector3d targetFocus = new Vector3d(state.acX(), state.acY(), state.acZ());
                        if (state.focusValid()) {
                           if (entry.displayedFocus == null) {
                              entry.displayedFocus = targetFocus;
                           } else {
                              entry.displayedFocus.lerp(targetFocus, blend);
                           }
                        }

                        if (gpu) {
                           GpuAeroRenderer.skin(entry.mesh, pose, null, state.color(), state.edges() ? state.edgeColor() : 0);
                        } else {
                           appendSurface(
                              faces, edges, entry.mesh, pose, null, camera, state.color(), state.edges() ? state.edgeColor() : 0, event.getModelViewMatrix()
                           );
                        }

                        if (entry.wingMesh != null && (state.wingColor()!=0 || state.edges())) {
                           int wingFill = state.wingColor();
                           if (gpu) {
                              GpuAeroRenderer.skin(entry.wingMesh, pose, null, wingFill, state.edges() ? state.edgeColor() : 0);
                           } else {
                              appendSurface(
                                 faces, edges, entry.wingMesh, pose, null, camera, wingFill, state.edges() ? state.edgeColor() : 0, event.getModelViewMatrix()
                              );
                           }
                        }

                        if (!entry.bodyMeshes.isEmpty()) {
                           for (var bodyEntry : entry.bodyMeshes.entrySet()) {
                              SubLevel bodySub = container.getSubLevel(bodyEntry.getKey());
                              if (!(bodySub instanceof ClientSubLevel clientBody) || bodySub.isRemoved()) continue;
                              Pose3dc bodyPose = clientBody.renderPose(partial);
                              int bodyColor = entry.bodyColors.getOrDefault(bodyEntry.getKey(), 0x353A28C8);
                              if (gpu) {
                                 GpuAeroRenderer.skin(bodyEntry.getValue(), bodyPose, null, bodyColor, state.edges() ? state.edgeColor() : 0);
                              } else {
                                 appendSurface(faces, edges, bodyEntry.getValue(), bodyPose, null, camera, bodyColor,
                                         state.edges() ? state.edgeColor() : 0, event.getModelViewMatrix());
                              }
                           }
                        }

                        for (AeroSkinRenderer.Moving moving : entry.moving) {
                           if (moving.mesh != null) {
                              Pose3d local = new Pose3d(moving.previous).lerp(moving.target, (double)partial);
                              if (gpu) {
                                 GpuAeroRenderer.skin(moving.mesh, pose, local, state.wingColor(), state.edges() ? state.edgeColor() : 0);
                              } else {
                                 appendSurface(
                                    faces,
                                    edges,
                                    moving.mesh,
                                    pose,
                                    local,
                                    camera,
                                    state.wingColor(),
                                    state.edges() ? state.edgeColor() : 0,
                                    event.getModelViewMatrix()
                                 );
                              }
                           }
                        }

                        Vector3d cg = new Vector3d(state.cgX(), state.cgY(), state.cgZ());
                        Vector3d cp = entry.displayedFocus == null ? targetFocus : new Vector3d(entry.displayedFocus);
                        if (state.massValid() && state.axes() && cg.isFinite()) {
                           double[][] basis=state.bodyBasis().length==9?new double[][]{java.util.Arrays.copyOfRange(state.bodyBasis(),0,3),java.util.Arrays.copyOfRange(state.bodyBasis(),3,6),java.util.Arrays.copyOfRange(state.bodyBasis(),6,9)}:AeroDisplay.bodyAxes(state.forwardX(),state.forwardZ(),state.axisUp(),state.leftHanded());
                           int[] colors = new int[]{-45747, -11665550, -11696385};

                           for (int axis = 0; axis < 3; axis++) {
                              double[] d = basis[axis];
                              double length = DisplayGeometry.reach(entry.mesh, cg.x, cg.y, cg.z, d[0], d[1], d[2]);

                              for (AeroSkinRenderer.Moving movingx : entry.moving) {
                                 if (movingx.mesh != null) {
                                    Pose3d local = new Pose3d(movingx.previous).lerp(movingx.target, (double)partial);

                                    for (int v = 0; v < movingx.mesh.vCount; v++) {
                                       temp.set(movingx.mesh.px[v], movingx.mesh.py[v], movingx.mesh.pz[v]);
                                       local.transformPosition(temp);
                                       length = Math.max(length, 1.0 + (temp.x - cg.x) * d[0] + (temp.y - cg.y) * d[1] + (temp.z - cg.z) * d[2]);
                                    }
                                 }
                              }

                              arrows.add(new AeroSkinRenderer.Arrow(DisplayGeometry.arrow(cg.x, cg.y, cg.z, d[0], d[1], d[2], length, 0.055), colors[axis]));
                           }
                        }

                        if (state.centers() && state.massValid() && finite(state.cgX(), state.cgY(), state.cgZ())) {
                           temp.set(state.cgX(), state.cgY(), state.cgZ());
                           pose.transformPosition(temp);
                           markers.add(
                              new AeroSkinRenderer.Marker(
                                 new Vector3d(temp).sub(camera.x, camera.y, camera.z), state.focusValid() ? "CG 质心" : "CG 质心 · AC —", -11147777
                              )
                           );
                        }

                        if (state.centers() && state.focusValid() && finite(state.acX(), state.acY(), state.acZ())) {
                           temp.set(cp);
                           pose.transformPosition(temp);
                           markers.add(new AeroSkinRenderer.Marker(new Vector3d(temp).sub(camera.x, camera.y, camera.z), state.equivalent()?"AC 等效气动中心":"AC 焦点（气动中心）", -16822));
                        }

                        if (state.forces() && state.massValid() && cp.isFinite() && entry.displayedForce.isFinite()) {
                           if(!state.focusValid())cp.set(cg);
                           double magnitude = entry.displayedForce.length();
                           double length = AeroDisplay.forceArrowLength(magnitude);
                           if (length > 0.0) {
                              arrows.add(
                                 new AeroSkinRenderer.Arrow(
                                    DisplayGeometry.arrow(
                                       cp.x, cp.y, cp.z, entry.displayedForce.x, entry.displayedForce.y, entry.displayedForce.z, length, 0.025
                                    ),
                                    -16822
                                 )
                              );
                           }
                        }

                        for (int i = 0; i < arrows.size(); i++) {
                           AeroSkinRenderer.Arrow arrow = arrows.get(i);

                           for (int v = 0; v < arrow.mesh.vCount; v++) {
                              temp.set(arrow.mesh.px[v], arrow.mesh.py[v], arrow.mesh.pz[v]);
                              pose.transformPosition(temp);
                              arrow.mesh.px[v] = temp.x - camera.x;
                              arrow.mesh.py[v] = temp.y - camera.y;
                              arrow.mesh.pz[v] = temp.z - camera.z;
                           }
                        }

                        arrowTriangles.addAll(arrows);
                        arrows.clear();
                     }
                  }
               }

               if (gpu) {
                  HashSet<UUID> shockIds = new HashSet<>(GpuAeroRenderer.shockIds());
                  if (showShock) {
                     shockIds.addAll(ShockRender.sourceIds());
                  }

                  for (UUID id : shockIds) {
                     SubLevel sub = container.getSubLevel(id);
                     if (sub instanceof ClientSubLevel) {
                        ClientSubLevel clientSub = (ClientSubLevel)sub;
                        if (!sub.isRemoved()) {
                           Pose3dc posex = clientSub.renderPose(partial);
                           GpuAeroRenderer.shock(
                              id, showShock ? ShockRender.targetDefinition(id) : null, posex, posex.position().distance(camera.x, camera.y, camera.z) > 80.0
                           );
                        }
                     }
                  }
               }

               if (showShock && !gpu) {
                  for (UUID idx : ShockRender.renderableIds()) {
                     SubLevel sub = container.getSubLevel(idx);
                     if (sub instanceof ClientSubLevel) {
                        ClientSubLevel clientSub = (ClientSubLevel)sub;
                        if (!sub.isRemoved()) {
                           ShockRender.append(shockFaces, idx, clientSub.renderPose(partial), camera, event.getModelViewMatrix());
                        }
                     }
                  }
               }

               if(!gpu)for(var f:CPU_CLOUDS.finish()){
                  var a=f.a().minus(new aerocore.CompressionZones.Point(camera.x,camera.y,camera.z));var b=f.b().minus(new aerocore.CompressionZones.Point(camera.x,camera.y,camera.z));
                  var c=f.c().minus(new aerocore.CompressionZones.Point(camera.x,camera.y,camera.z));var d=f.d().minus(new aerocore.CompressionZones.Point(camera.x,camera.y,camera.z));
                  float depth=(float)(event.getModelViewMatrix().m02()*(a.x()+b.x()+c.x()+d.x())*.25+event.getModelViewMatrix().m12()*(a.y()+b.y()+c.y()+d.y())*.25+event.getModelViewMatrix().m22()*(a.z()+b.z()+c.z()+d.z())*.25);
                  faces.add(new Face((float)a.x(),(float)a.y(),(float)a.z(),(float)b.x(),(float)b.y(),(float)b.z(),(float)c.x(),(float)c.y(),(float)c.z(),(float)d.x(),(float)d.y(),(float)d.z(),depth,f.colour()));
               }
               appendSelection(event, faces, edges, camera, partial);
               if (!faces.isEmpty() || !edges.isEmpty() || !markers.isEmpty() || !arrowTriangles.isEmpty() || !shockFaces.isEmpty()) {
                  faces.sort(Comparator.comparingDouble(AeroSkinRenderer.Face::depth));
                  edges.sort(Comparator.comparingDouble(AeroSkinRenderer.Face::depth));
                  ByteBufferBuilder memory = new ByteBufferBuilder(65536);

                  try {
                     BufferSource buffers = MultiBufferSource.immediate(memory);
                     Matrix4f view = event.getModelViewMatrix();
                     if (!faces.isEmpty()) {
                        VertexConsumer consumer = buffers.getBuffer(SKIN);

                        for (AeroSkinRenderer.Face f : faces) {
                           consumer.addVertex(view, f.ax, f.ay, f.az).setColor(f.color);
                           consumer.addVertex(view, f.bx, f.by, f.bz).setColor(f.color);
                           consumer.addVertex(view, f.cx, f.cy, f.cz).setColor(f.color);
                           consumer.addVertex(view, f.dx, f.dy, f.dz).setColor(f.color);
                        }

                        buffers.endBatch(SKIN);
                     }

                     if (!shockFaces.isEmpty()) {
                        ShockRender.draw(shockFaces, buffers.getBuffer(SHOCK), view);
                        buffers.endBatch(SHOCK);
                     }

                     if (!edges.isEmpty()) {
                        VertexConsumer consumer = buffers.getBuffer(SKIN);

                        for (AeroSkinRenderer.Face f : edges) {
                           consumer.addVertex(view, f.ax, f.ay, f.az).setColor(f.color);
                           consumer.addVertex(view, f.bx, f.by, f.bz).setColor(f.color);
                           consumer.addVertex(view, f.cx, f.cy, f.cz).setColor(f.color);
                           consumer.addVertex(view, f.dx, f.dy, f.dz).setColor(f.color);
                        }

                        buffers.endBatch(SKIN);
                     }

                     if (!arrowTriangles.isEmpty()) {
                        VertexConsumer consumer = buffers.getBuffer(MARKERS);

                        for (AeroSkinRenderer.Arrow arrow : arrowTriangles) {
                           for (int triangle = 0; triangle < arrow.mesh.tCount; triangle++) {
                              for (int corner = 0; corner < 3; corner++) {
                                 int v = arrow.mesh.tri[triangle * 3 + corner];
                                 consumer.addVertex(view, (float)arrow.mesh.px[v], (float)arrow.mesh.py[v], (float)arrow.mesh.pz[v]).setColor(arrow.color);
                              }
                           }
                        }

                        buffers.endBatch(MARKERS);
                     }

                     if (!markers.isEmpty()) {
                        VertexConsumer consumer = buffers.getBuffer(MARKERS);

                        for (AeroSkinRenderer.Marker marker : markers) {
                           drawMarker(consumer, view, marker);
                        }

                        buffers.endBatch(MARKERS);

                        for (AeroSkinRenderer.Marker marker : markers) {
                           PoseStack stack = new PoseStack();
                           stack.mulPose(view);
                           stack.translate(marker.point.x, marker.point.y + (marker.label.startsWith("CG") ? 0.45 : 0.8), marker.point.z);
                           stack.mulPose(event.getCamera().rotation());
                           stack.scale(-0.02F, -0.02F, 0.02F);
                           minecraft.font
                              .drawInBatch(
                                 Component.literal(marker.label),
                                 (float)(-minecraft.font.width(marker.label)) / 2.0F,
                                 0.0F,
                                 marker.color,
                                 false,
                                 stack.last().pose(),
                                 buffers,
                                 DisplayMode.SEE_THROUGH,
                                 1879048192,
                                 15728880
                              );
                        }

                        buffers.endBatch();
                     }
                  } catch (Throwable var441) {
                     try {
                        memory.close();
                     } catch (Throwable var431) {
                        var441.addSuppressed(var431);
                     }

                     throw var441;
                  }

                  memory.close();
                  if (gpu) {
                     GpuAeroRenderer.finishFrame();
                  }
               } else if (gpu) {
                  GpuAeroRenderer.finishFrame();
               }
            }
         }
      }
   }

   private static Mesh boxMesh(double x0, double y0, double z0, double x1, double y1, double z1, double grow) {
      Mesh box = new Mesh();
      for (int z = 0; z < 2; z++) for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++)
         box.addVertex((x == 0 ? x0 : x1) + (x == 0 ? -grow : grow), (y == 0 ? y0 : y1) + (y == 0 ? -grow : grow), (z == 0 ? z0 : z1) + (z == 0 ? -grow : grow));
      box.addQuad(0, 1, 3, 2); box.addQuad(4, 6, 7, 5); box.addQuad(0, 4, 5, 1);
      box.addQuad(2, 3, 7, 6); box.addQuad(0, 2, 6, 4); box.addQuad(1, 5, 7, 3);
      return box;
   }

   private static void appendSelection(
      RenderLevelStageEvent event, List<AeroSkinRenderer.Face> faces, List<AeroSkinRenderer.Face> edges, Vec3 camera, float partial
   ) {
      PlannerPayloads.PickState state = WingSelectionClient.state();
      ClientSubLevel sub = WingSelectionClient.sub();
      if (state != null && sub != null) {
         if(state.inspect()){
            var mesh=WingSelectionClient.inspection();if(mesh!=null){float pulse=.5f+.5f*(float)Math.sin(System.nanoTime()*1e-9*3);
               appendSurface(faces,edges,mesh,sub.renderPose(partial),WingSelectionClient.local(),camera,((0x50+Math.round(pulse*0x28))<<24)|0xFFD24A,0xFFFFE080,event.getModelViewMatrix());}
            return;
         }
         var target = WingSelectionClient.target(partial);
         var frames = WingSelectionClient.frames();
         for (int i = 0; i < frames.size(); i++) {
            var frame = frames.get(i);
            var body = WingSelectionClient.sub(frame.ship());
            if (body == null) continue;
            var selected = new HashSet<Long>();
            for (long key : frame.selected()) selected.add(key);
            var parent = body.renderPose(partial);
            var local = PlannerSelection.pose(frame.pose());
            var center = new Vector3d();
            Long hover = target != null && target.frame() == i ? target.position() : null;
            for (long key : frame.candidates()) {
            BlockPos p = BlockPos.of(key);
            center.set((double)p.getX() + 0.5, (double)p.getY() + 0.5, (double)p.getZ() + 0.5);
            local.transformPosition(center);
            parent.transformPosition(center);
            if (!(center.distanceSquared(camera.x, camera.y, camera.z) > 1024.0)) {
               Mesh box = new Mesh();
               double e = 0.012;

               for (int z = 0; z < 2; z++) {
                  for (int y = 0; y < 2; y++) {
                     for (int x = 0; x < 2; x++) {
                        box.addVertex(
                           (double)p.getX() + (x == 0 ? -e : 1.0 + e), (double)p.getY() + (y == 0 ? -e : 1.0 + e), (double)p.getZ() + (z == 0 ? -e : 1.0 + e)
                        );
                     }
                  }
               }

               box.addQuad(0, 1, 3, 2);
               box.addQuad(4, 6, 7, 5);
               box.addQuad(0, 4, 5, 1);
               box.addQuad(2, 3, 7, 6);
               box.addQuad(0, 2, 6, 4);
               box.addQuad(1, 5, 7, 3);
               // Animated, dithered transparency makes the selected blocks read clearly without hiding the structure.
               boolean hovered = hover != null && hover == key;
               boolean isSelected = selected.contains(key);
               float phase = (float)((System.nanoTime() % 2_000_000_000L) / 2_000_000_000.0);
               float pulse = 0.5f + 0.5f * (float)Math.sin(phase * 6.2831853);
               int base = hovered ? 0xFFFFFF : (isSelected ? 0xFFD24A : 0x42DEEF);
               int fillAlpha;
               int edgeAlpha;
               if (hovered) {
                  fillAlpha = 0x6C + Math.round(pulse * 0x24);
                  edgeAlpha = 0xFF;
               } else if (isSelected) {
                  fillAlpha = 0x3C + Math.round(pulse * 0x30);
                  edgeAlpha = 0xE6 + Math.round(pulse * (0xFF - 0xE6));
                  // Checker dither across distinct selected blocks reads as a moving texture on the fill.
                  fillAlpha = Math.max(0, Math.min(255, fillAlpha + (((p.getX() + p.getY() + p.getZ()) & 1) == 0 ? 0x12 : -0x12)));
               } else {
                  fillAlpha = 0x12;
                  edgeAlpha = 0x88;
               }
               if(isSelected||hovered)appendSurface(faces,edges,selectionPattern(box,phase),parent,local,camera,0x58000000|base,0,event.getModelViewMatrix());
               appendSurface(faces, edges, box, parent, local, camera, (fillAlpha << 24) | (base & 0xFFFFFF), (edgeAlpha << 24) | (base & 0xFFFFFF), event.getModelViewMatrix());
            }
         }
      }
      }
   }

   /** Sliding translucent bars on each selected face; the block remains visible through them. */
   private static Mesh selectionPattern(Mesh box,float phase) {
      Mesh m=new Mesh();
      for(int face=0;face<box.qCount;face++)for(int stripe=0;stripe<3;stripe++) {
         double start=(stripe/3.0+phase)%1.0,end=Math.min(1,start+.065);
         int a=box.quad[face*4],b=box.quad[face*4+1],c=box.quad[face*4+2],d=box.quad[face*4+3],first=m.vCount;
         for(int k=0;k<4;k++) {
            double u=k==0||k==3?start:end;int v0=k<2?a:d,v1=k<2?b:c;
            m.addVertex(box.px[v0]*(1-u)+box.px[v1]*u,box.py[v0]*(1-u)+box.py[v1]*u,box.pz[v0]*(1-u)+box.pz[v1]*u);
         }
         m.addQuad(first,first+1,first+2,first+3);
      }
      return m;
   }

   private static void appendSurface(
      List<AeroSkinRenderer.Face> faces,
      List<AeroSkinRenderer.Face> edges,
      Mesh mesh,
      Pose3dc parent,
      Pose3dc local,
      Vec3 camera,
      int color,
      int edgeColor,
      Matrix4f view
   ) {
      if (color >>> 24 != 0 || edgeColor >>> 24 != 0) {
         float[] vertices = new float[mesh.vCount * 3];
         Vector3d temp = new Vector3d();

         for (int v = 0; v < mesh.vCount; v++) {
            temp.set(mesh.px[v], mesh.py[v], mesh.pz[v]);
            if (local != null) {
               local.transformPosition(temp);
            }

            if(parent!=null)parent.transformPosition(temp);
            vertices[v * 3] = (float)(temp.x - camera.x);
            vertices[v * 3 + 1] = (float)(temp.y - camera.y);
            vertices[v * 3 + 2] = (float)(temp.z - camera.z);
         }

         int size = mesh.qCount > 0 ? 4 : 3;
         int count = mesh.qCount > 0 ? mesh.qCount : mesh.tCount;
         int[] indices = mesh.qCount > 0 ? mesh.quad : mesh.tri;

         for (int face = 0; face < count; face++) {
            int a = indices[face * size] * 3;
            int b = indices[face * size + 1] * 3;
            int c = indices[face * size + 2] * 3;
            int d = indices[face * size + size - 1] * 3;
            float x = (vertices[a] + vertices[b] + vertices[c] + vertices[d]) * 0.25F;
            float y = (vertices[a + 1] + vertices[b + 1] + vertices[c + 1] + vertices[d + 1]) * 0.25F;
            float z = (vertices[a + 2] + vertices[b + 2] + vertices[c + 2] + vertices[d + 2]) * 0.25F;
            float depth = view.m02() * x + view.m12() * y + view.m22() * z;
            if (color >>> 24 != 0) {
               faces.add(
                  new AeroSkinRenderer.Face(
                     vertices[a],
                     vertices[a + 1],
                     vertices[a + 2],
                     vertices[b],
                     vertices[b + 1],
                     vertices[b + 2],
                     vertices[c],
                     vertices[c + 1],
                     vertices[c + 2],
                     vertices[d],
                     vertices[d + 1],
                     vertices[d + 2],
                     depth,
                     color
                  )
               );
            }

            if (edgeColor >>> 24 != 0) {
               int[] corners = size == 4 ? new int[]{a, b, c, d} : new int[]{a, b, c};

               for (int i = 0; i < corners.length; i++) {
                  int u = corners[i];
                  int v = corners[(i + 1) % corners.length];
                  float ux = vertices[u];
                  float uy = vertices[u + 1];
                  float uz = vertices[u + 2];
                  float vx = vertices[v];
                  float vy = vertices[v + 1];
                  float vz = vertices[v + 2];
                  float tu = (float)Math.min(
                     0.45, 0.025 / Math.max(1.0E-6, Math.sqrt((double)((x - ux) * (x - ux) + (y - uy) * (y - uy) + (z - uz) * (z - uz))))
                  );
                  float tv = (float)Math.min(
                     0.45, 0.025 / Math.max(1.0E-6, Math.sqrt((double)((x - vx) * (x - vx) + (y - vy) * (y - vy) + (z - vz) * (z - vz))))
                  );
                  edges.add(
                     new AeroSkinRenderer.Face(
                        ux,
                        uy,
                        uz,
                        vx,
                        vy,
                        vz,
                        vx + (x - vx) * tv,
                        vy + (y - vy) * tv,
                        vz + (z - vz) * tv,
                        ux + (x - ux) * tu,
                        uy + (y - uy) * tu,
                        uz + (z - uz) * tu,
                        depth,
                        edgeColor
                     )
                  );
               }
            }
         }

         if (mesh.qCount > 0) {
            for (int t = mesh.qCount * 2; t < mesh.tCount; t++) {
               int ax = mesh.tri[t * 3] * 3;
               int bx = mesh.tri[t * 3 + 1] * 3;
               int cx = mesh.tri[t * 3 + 2] * 3;
               float xx = (vertices[ax] + vertices[bx] + vertices[cx]) / 3.0F;
               float yx = (vertices[ax + 1] + vertices[bx + 1] + vertices[cx + 1]) / 3.0F;
               float zx = (vertices[ax + 2] + vertices[bx + 2] + vertices[cx + 2]) / 3.0F;
               float depthx = view.m02() * xx + view.m12() * yx + view.m22() * zx;
               if (color >>> 24 != 0) {
                  faces.add(
                     new AeroSkinRenderer.Face(
                        vertices[ax],
                        vertices[ax + 1],
                        vertices[ax + 2],
                        vertices[bx],
                        vertices[bx + 1],
                        vertices[bx + 2],
                        vertices[cx],
                        vertices[cx + 1],
                        vertices[cx + 2],
                        vertices[cx],
                        vertices[cx + 1],
                        vertices[cx + 2],
                        depthx,
                        color
                     )
                  );
               }

               if (edgeColor >>> 24 != 0) {
                  int[] corners = new int[]{ax, bx, cx};

                  for (int i = 0; i < 3; i++) {
                     int u = corners[i];
                     int v = corners[(i + 1) % 3];
                     float ux = vertices[u];
                     float uy = vertices[u + 1];
                     float uz = vertices[u + 2];
                     float vx = vertices[v];
                     float vy = vertices[v + 1];
                     float vz = vertices[v + 2];
                     float tu = (float)Math.min(
                        0.45, 0.025 / Math.max(1.0E-6, Math.sqrt((double)((xx - ux) * (xx - ux) + (yx - uy) * (yx - uy) + (zx - uz) * (zx - uz))))
                     );
                     float tv = (float)Math.min(
                        0.45, 0.025 / Math.max(1.0E-6, Math.sqrt((double)((xx - vx) * (xx - vx) + (yx - vy) * (yx - vy) + (zx - vz) * (zx - vz))))
                     );
                     edges.add(
                        new AeroSkinRenderer.Face(
                           ux,
                           uy,
                           uz,
                           vx,
                           vy,
                           vz,
                           vx + (xx - vx) * tv,
                           vy + (yx - vy) * tv,
                           vz + (zx - vz) * tv,
                           ux + (xx - ux) * tu,
                           uy + (yx - uy) * tu,
                           uz + (zx - uz) * tu,
                           depthx,
                           edgeColor
                        )
                     );
                  }
               }
            }
         }
      }
   }

   private static boolean finite(double x, double y, double z) {
      return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
   }

   private static void drawMarker(VertexConsumer consumer, Matrix4f view, AeroSkinRenderer.Marker marker) {
      float x = (float)marker.point.x;
      float y = (float)marker.point.y;
      float z = (float)marker.point.z;
      float r = 0.19F;
      float[][] p = new float[][]{{x + r, y, z}, {x, y, z + r}, {x - r, y, z}, {x, y, z - r}};

      for (int i = 0; i < 4; i++) {
         int j = i + 1 & 3;

         for (float top : new float[]{-r, r}) {
            consumer.addVertex(view, x, y + top, z).setColor(marker.color);
            consumer.addVertex(view, p[i][0], p[i][1], p[i][2]).setColor(marker.color);
            consumer.addVertex(view, p[j][0], p[j][1], p[j][2]).setColor(marker.color);
         }
      }
   }

   private static record Arrow(Mesh mesh, int color) {
   }

   private static record CloudFace(
      float ax,
      float ay,
      float az,
      float bx,
      float by,
      float bz,
      float cx,
      float cy,
      float cz,
      float dx,
      float dy,
      float dz,
      float depth,
      float alphaA,
      float alphaB,
      float alphaC,
      float alphaD
   ) {
   }

   private static final class Entry {
      Mesh mesh;
      Mesh wingMesh;
      java.util.Map<UUID, Mesh> bodyMeshes = java.util.Map.of();
      java.util.Map<UUID, Integer> bodyColors = java.util.Map.of();
      ResourceLocation dimension;
      AeroOverlayPayloads.State state;
      long receivedAt;
      Vector3d displayedForce;
      Vector3d displayedFocus;
      long renderedAt;
      List<AeroSkinRenderer.Moving> moving = new ArrayList<>();
      Map<Long,Mesh> motionMeshes=new HashMap<>();
      List<AeroOverlayPayloads.WingFrame> pendingMotion;
   }

   private static record Face(
      float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, float depth, int color
   ) {
   }

   private static record Marker(Vector3d point, String label, int color) {
   }

   private static final class Moving {
      long generation;
      Mesh mesh;
      Pose3d previous = new Pose3d();
      Pose3d target = new Pose3d();
   }

   private static final class PublicCloud {
      final ResourceLocation dimension;
      final CloudFrame frame;
      long stopped;

      PublicCloud(ResourceLocation d, CloudFrame f) {
         this.dimension = d;
         this.frame = f;
      }
   }
}
