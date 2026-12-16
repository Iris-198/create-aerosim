// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import aerocore.mod.gpu.VortexTrail.Segment;
import java.nio.FloatBuffer;
import java.util.List;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;

final class GpuVortexPass implements AutoCloseable {
    float moonIntensity,nightFill;

   static final int MAX_SEGMENTS = 384;
   private final int texture = GL33C.glGenTextures();
   private final int buffer = GL33C.glGenBuffers();
   private final FloatBuffer packed = BufferUtils.createFloatBuffer(4608);
   private final GpuProgram[] programs = new GpuProgram[2];
   private int warmStep;

   void warm(int overlay, int depth, int vao) {
      if (this.warmStep != 4) {
         int mode = this.warmStep / 2;
         if (this.warmStep % 2 == 0) {
            this.programs[mode] = new GpuProgram(mode == 1, "vortex_trail.vert", null, "vortex_trail.frag");
         } else {
            GL33C.glBindFramebuffer(36160, overlay);
            GL33C.glViewport(0, 0, 1, 1);
            GL33C.glDisable(3042);
            this.drawBatch(
               List.of(new Segment(new Point(-0.25, 0.0, 0.0), new Point(0.25, 0.0, 0.0), 0.25F, 0.25F, 0.0F, 0.0F, 0.0F, 0.5F)),
               new Matrix4f(),
               new Point(0.0, 0.0, 0.0),
               depth,
               vao,
               mode == 1,
               new Point(0.0, 1.0, 0.0),
               0.0F,
               0.0F
            );
         }

         this.warmStep++;
      }
   }

   void draw(List<Segment> segments, Matrix4f projection, Point camera, int depth, int vao, boolean iris, Point sunDirection, float sun, float ambient) {
      if (this.warmStep >= (iris ? 4 : 2) && !segments.isEmpty()) {
         this.drawBatch(segments, projection, camera, depth, vao, iris, sunDirection, sun, ambient);
      }
   }

   private void drawBatch(
      List<Segment> segments, Matrix4f projection, Point camera, int depth, int vao, boolean iris, Point sunDirection, float sun, float ambient
   ) {
      GpuProgram shader = this.programs[iris ? 1 : 0];
      int count = Math.min(384, segments.size());
      this.packed.clear();

      for (int i = 0; i < count; i++) {
         Segment s = segments.get(i);
         this.put(s.a().minus(camera), s.ra());
         this.put(s.b().minus(camera), s.rb());
         this.packed.put(s.coverageA()).put(s.coverageB()).put(s.phaseA()).put(s.phaseB());
      }

      this.packed.flip();
      GL33C.glBindVertexArray(vao);
      GL33C.glActiveTexture(33984);
      GL33C.glBindBuffer(35882, this.buffer);
      GL33C.glBufferData(35882, this.packed, 35040);
      GL33C.glBindTexture(35882, this.texture);
      GL33C.glTexBuffer(35882, 34836, this.buffer);
      GL33C.glActiveTexture(33985);
      GL33C.glBindTexture(3553, depth);
      GL33C.glActiveTexture(33984);
      shader.use();
      shader.integer("Segments", 0);
      shader.integer("SceneDepth", 1);
      shader.matrix("Projection", projection);
      shader.matrix("InverseProjection", new Matrix4f(projection).invert());
      shader.vec3("SunDirection", (float)sunDirection.x(), (float)sunDirection.y(), (float)sunDirection.z());
      shader.scalar("MoonIntensity",moonIntensity);shader.scalar("NightFill",nightFill);
      shader.scalar("Daylight", sun);
      shader.scalar("Ambient", ambient);
      GL33C.glDrawArraysInstanced(5, 0, 4, count);
   }

   private void put(Point p, float radius) {
      this.packed.put((float)p.x()).put((float)p.y()).put((float)p.z()).put(radius);
   }

   @Override
   public void close() {
      for (GpuProgram p : this.programs) {
         if (p != null) {
            p.close();
         }
      }

      GL33C.glDeleteTextures(this.texture);
      GL33C.glDeleteBuffers(this.buffer);
   }
}
