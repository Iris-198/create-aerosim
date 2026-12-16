// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones;
import aerocore.ShockField.Definition;
import aerocore.skin.Mesh;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL33C;

public final class GpuPipeline implements AutoCloseable {
   private final GpuPipeline.Programs[] programs = new GpuPipeline.Programs[2];
   private final Map<Mesh, GpuPipeline.SkinBuffer> meshes = new IdentityHashMap<>();
   private final Set<Mesh> used = Collections.newSetFromMap(new IdentityHashMap<>());
   private GpuShockPass shocks;
   private GpuVortexPass vortices;
   private GpuCloudPixels cloudPixels;
   private int warmClock;
   private float delta;
   private int vao;
   private int framebuffer;
   private int depthFramebuffer;
   private int colour;
   private int depth;
   private int depthSampler;
   private int width;
   private int height;
   private GpuPipeline.Programs current;
   private boolean closed;
   private GpuCloudPass clouds;
   private boolean iris;

   public GpuPipeline() {
      try {
         this.programs[0] = new GpuPipeline.Programs(false);
         this.programs[1] = new GpuPipeline.Programs(true);
         this.clouds = new GpuCloudPass();
         this.shocks = new GpuShockPass();
         this.vortices = new GpuVortexPass();
         this.cloudPixels = new GpuCloudPixels();
         this.vao = GL33C.glGenVertexArrays();
         this.framebuffer = GL33C.glGenFramebuffers();
         this.depthFramebuffer = GL33C.glGenFramebuffers();
         this.colour = GL33C.glGenTextures();
         this.depth = GL33C.glGenTextures();
         this.depthSampler = GL33C.glGenSamplers();
         GL33C.glSamplerParameteri(this.depthSampler, 10241, 9728);
         GL33C.glSamplerParameteri(this.depthSampler, 10240, 9728);
         GL33C.glSamplerParameteri(this.depthSampler, 34892, 0);
         GL33C.glSamplerParameteri(this.depthSampler, 10242, 33071);
         GL33C.glSamplerParameteri(this.depthSampler, 10243, 33071);
      } catch (RuntimeException var2) {
         this.close();
         throw var2;
      }
   }

   public void begin(int mainFramebuffer, int w, int h, boolean iris) {
      GL33C.glBindFramebuffer(36008, mainFramebuffer);
      int sceneDepth = GL33C.glGetFramebufferAttachmentParameteri(36008, 36096, 36049);
      this.begin(mainFramebuffer, w, h, iris, sceneDepth);
   }

   public void begin(int mainFramebuffer, int w, int h, boolean iris, int sceneDepth) {
      begin(mainFramebuffer,w,h,iris,sceneDepth,1/60f);
   }

   public void begin(int mainFramebuffer,int w,int h,boolean iris,int sceneDepth,float dt) {
      if (this.closed) {
         throw new IllegalStateException("closed GPU pipeline");
      } else {
         GpuState.prepare();
         this.iris = iris;
         this.current = this.programs[iris ? 1 : 0];
         this.used.clear();
         this.delta=Math.clamp(dt,0,.10f);
         this.shocks.begin();
         boolean shockWarm=!this.shocks.warmEnough()&&(this.clouds.warmEnough()||this.warmClock++%2==0);
         this.clouds.begin(!shockWarm);
         GL33C.glActiveTexture(33984);
         if (this.width != w || this.height != h) {
            this.width = w;
            this.height = h;
            texture2d(this.colour, 34842, 6408, 5131, w, h);
            texture2d(this.depth, 33326, 6403, 5126, w, h);
            GL33C.glBindFramebuffer(36160, this.framebuffer);
            GL33C.glFramebufferTexture2D(36160, 36064, 3553, this.colour, 0);
            complete("overlay");
            GL33C.glBindFramebuffer(36160, this.depthFramebuffer);
            GL33C.glFramebufferTexture2D(36160, 36064, 3553, this.depth, 0);
            complete("scene depth copy");
         }

         GL33C.glBindFramebuffer(36160, this.depthFramebuffer);
         GL33C.glViewport(0, 0, w, h);
         GL33C.glBindTexture(3553, sceneDepth);
         GL33C.glBindSampler(0, this.depthSampler);
         GL33C.glBindVertexArray(this.vao);
         this.current.copyDepth.use();
         this.current.copyDepth.integer("SceneDepth", 0);
         GL33C.glDrawArrays(4, 0, 3);
         GL33C.glBindSampler(0, 0);
         if(shockWarm)this.shocks.warm(this.framebuffer,this.depth,this.vao);
         else if(this.clouds.warmEnough()&&this.shocks.warmEnough()){
            if(this.warmClock++%2==0)this.vortices.warm(this.framebuffer,this.depth,this.vao);
            else this.cloudPixels.warm(this.framebuffer,this.depth);
         }
         GL33C.glDisable(3089);
         GL33C.glBindFramebuffer(36160, this.framebuffer);
         GL33C.glViewport(0, 0, w, h);
         GL33C.glClearBufferfv(6144, 0, new float[]{0.0F, 0.0F, 0.0F, 0.0F});
         this.overlayState();
      }
   }

   private void overlayState() {
      GL33C.glBindFramebuffer(36160, this.framebuffer);
      GL33C.glViewport(0, 0, this.width, this.height);
      GL33C.glDisable(2929);
      GL33C.glDepthMask(false);
      GL33C.glDisable(2884);
      GL33C.glEnable(3042);
      GL33C.glBlendEquation(32774);
      GL33C.glBlendFuncSeparate(1, 771, 1, 771);
      GL33C.glActiveTexture(33985);
      GL33C.glBindTexture(3553, this.depth);
      GL33C.glActiveTexture(33984);
   }

   public void skin(Mesh mesh, Matrix4f mvp, int fill, int edge) {
      if (fill >>> 24 != 0 || edge >>> 24 != 0) {
         this.used.add(mesh);
         GpuPipeline.SkinBuffer buffer = this.meshes.computeIfAbsent(mesh, GpuPipeline.SkinBuffer::new);
         GpuProgram shader = this.current.skin;
         shader.use();
         shader.matrix("MVP", mvp);
         shader.colour("SkinColour", fill);
         shader.colour("EdgeColour", edge);
         shader.integer("SceneDepth", 1);
         shader.vec3("Viewport", (float)this.width, (float)this.height, 0.0F);
         GL33C.glBindVertexArray(buffer.vao);
         GL33C.glDrawArrays(4, 0, buffer.vertices);
      }
   }

   public CompressionZones.Point skinOrigin(Mesh mesh) {
      this.used.add(mesh);
      return this.meshes.computeIfAbsent(mesh, GpuPipeline.SkinBuffer::new).origin;
   }

   public Set<UUID> shockIds(){return this.shocks.ids();}

   public void shock(UUID ship,Definition definition,Matrix4f mvp,boolean far){
      submitShock(ship,definition,far,ignored->mvp);
   }

   public void shockLocal(UUID ship,Definition definition,boolean far,java.util.function.Function<Definition,Matrix4f> transform){
      submitShock(ship,definition,far,transform);
   }

   private void submitShock(UUID ship,Definition definition,boolean far,java.util.function.Function<Definition,Matrix4f> transform){
      this.overlayState();
      this.shocks.submit(ship,definition,far,this.vao,this.width,this.height,this.iris,this.delta,transform,this.framebuffer,this.depth);
   }

   public void trails(java.util.List<VortexTrail.Segment> segments,Matrix4f relativeViewProjection,
                      CompressionZones.Point camera,float sunlight,float ambient){
      trails(segments,relativeViewProjection,camera,new CompressionZones.Point(0,1,0),sunlight,ambient);
   }

   public void trails(java.util.List<VortexTrail.Segment> segments,Matrix4f relativeViewProjection,
                      CompressionZones.Point camera,CompressionZones.Point sunDirection,float sunlight,float ambient){
      if(segments.isEmpty())return;
      this.overlayState();
      this.vortices.draw(segments,relativeViewProjection,camera,this.depth,this.vao,this.iris,sunDirection,sunlight,ambient);
   }

   public void moonlight(float intensity,float night){
      clouds.moonIntensity=vortices.moonIntensity=Math.clamp(intensity,0,1);
      clouds.nightFill=vortices.nightFill=Math.clamp(night,0,1);
   }

   public void cloudPixels(java.nio.FloatBuffer pixels, Matrix4f viewProjection) {
      if (!pixels.hasRemaining()) return;
      this.overlayState();
      this.cloudPixels.draw(pixels, viewProjection, this.width, this.height, this.depth, this.iris);
   }

   public void end(int mainFramebuffer) {
      this.clouds.end();
      this.shocks.end(this.vao,this.iris);
      GL33C.glDisable(3089);
      GL33C.glBindFramebuffer(36160, mainFramebuffer);
      GL33C.glViewport(0, 0, this.width, this.height);
      GL33C.glDisable(2929);
      GL33C.glDepthMask(false);
      GL33C.glEnable(3042);
      GL33C.glBlendEquation(32774);
      GL33C.glBlendFuncSeparate(1, 771, 1, 771);
      this.current.composite.use();
      this.current.composite.integer("Overlay", 0);
      GL33C.glActiveTexture(33984);
      GL33C.glBindTexture(3553, this.colour);
      GL33C.glBindVertexArray(this.vao);
      GL33C.glDrawArrays(4, 0, 3);
      this.meshes.entrySet().removeIf(e -> {
         if (this.used.contains(e.getKey())) {
            return false;
         } else {
            e.getValue().close();
            return true;
         }
      });
   }

   public void cloud(
      UUID id,
      aerocore.Condensation.Definition definition,
      Matrix4f mvp,
      CompressionZones.Point sunLocal,
      float time,
      float sunlight,
      float ambient,
      boolean far
   ) {
      this.cloud(id, definition, mvp, sunLocal, time, sunlight, ambient, far, new CompressionZones.Point(0,0,0));
   }

   public void cloud(UUID id, aerocore.Condensation.Definition definition, Matrix4f mvp,
                     CompressionZones.Point sunLocal, float time, float sunlight, float ambient,
                     boolean far, CompressionZones.Point angularVelocity) {
      cloud(id,definition,mvp,sunLocal,time,sunlight,ambient,far,angularVelocity,new Matrix4f());
   }

   public void cloud(UUID id, aerocore.Condensation.Definition definition, Matrix4f mvp,
                     CompressionZones.Point sunLocal, float time, float sunlight, float ambient,
                     boolean far, CompressionZones.Point angularVelocity, Matrix4f noiseFrame) {
      this.clouds.draw(id,definition,mvp,sunLocal,time,sunlight,ambient,far,this.iris,
              this.framebuffer,this.width,this.height,this.depth,angularVelocity,noiseFrame);
      this.overlayState();
   }

   private static void texture2d(int id, int internal, int format, int type, int w, int h) {
      GL33C.glBindTexture(3553, id);
      GL33C.glTexImage2D(3553, 0, internal, w, h, 0, format, type, 0L);
      GL33C.glTexParameteri(3553, 10241, 9728);
      GL33C.glTexParameteri(3553, 10240, 9728);
      GL33C.glTexParameteri(3553, 10242, 33071);
      GL33C.glTexParameteri(3553, 10243, 33071);
      GL33C.glTexParameteri(3553, 34892, 0);
   }

   private static void complete(String label) {
      int status = GL33C.glCheckFramebufferStatus(36160);
      if (status != 36053) {
         throw new IllegalStateException(label + " framebuffer: 0x" + Integer.toHexString(status));
      }
   }

   @Override
   public void close() {
      if (!this.closed) {
         this.closed = true;
         if (this.clouds != null) {
            this.clouds.close();
         }

         for (GpuPipeline.Programs p : this.programs) {
            if (p != null) {
               p.close();
            }
         }

         for (GpuPipeline.SkinBuffer s : this.meshes.values()) {
            s.close();
         }

         if(this.shocks!=null)this.shocks.close();
         if(this.vortices!=null)this.vortices.close();
         if(this.cloudPixels!=null)this.cloudPixels.close();
         this.meshes.clear();
         GL33C.glDeleteVertexArrays(this.vao);
         GL33C.glDeleteFramebuffers(this.framebuffer);
         GL33C.glDeleteFramebuffers(this.depthFramebuffer);
         GL33C.glDeleteTextures(this.colour);
         GL33C.glDeleteTextures(this.depth);
         GL33C.glDeleteSamplers(this.depthSampler);
      }
   }

   private static final class Programs implements AutoCloseable {
      GpuProgram skin;
      GpuProgram composite;
      GpuProgram copyDepth;

      Programs(boolean iris) {
         try {
            this.skin = new GpuProgram(iris, "skin.vert", null, "skin.frag");
            this.composite = new GpuProgram(iris, "fullscreen.vert", null, "composite.frag");
            this.copyDepth = new GpuProgram(iris, "fullscreen.vert", null, "copy_depth.frag");
         } catch (RuntimeException var3) {
            this.close();
            throw var3;
         }
      }

      @Override
      public void close() {
         for (GpuProgram p : new GpuProgram[]{this.skin, this.composite, this.copyDepth}) {
            if (p != null) {
               p.close();
            }
         }
      }
   }

   private static final class SkinBuffer implements AutoCloseable {
      final int vao = GL33C.glGenVertexArrays();
      final int vbo = GL33C.glGenBuffers();
      final int vertices;
      final CompressionZones.Point origin;

      SkinBuffer(Mesh mesh) {
         GpuGeometry.Skin packed = GpuGeometry.skin(mesh);
         this.origin = packed.origin();
         this.vertices = packed.data().length / 9;
         GL33C.glBindVertexArray(this.vao);
         GL33C.glBindBuffer(34962, this.vbo);
         GL33C.glBufferData(34962, packed.data(), 35044);

         for (int i = 0; i < 3; i++) {
            GL33C.glEnableVertexAttribArray(i);
            GL33C.glVertexAttribPointer(i, 3, 5126, false, 36, (long)i * 12L);
         }
      }

      @Override
      public void close() {
         GL33C.glDeleteBuffers(this.vbo);
         GL33C.glDeleteVertexArrays(this.vao);
      }
   }

}
