// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones;
import aerocore.ShockField;
import aerocore.ShockField.Definition;
import aerocore.ShockField.Source;
import aerocore.skin.Mesh;
import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;

public final class GpuGeometry {
   private GpuGeometry() {
   }

   public static GpuGeometry.Skin skin(Mesh mesh) {
      double[] b = mesh.bounds();
      CompressionZones.Point o = new CompressionZones.Point((b[0] + b[3]) * 0.5, (b[1] + b[4]) * 0.5, (b[2] + b[5]) * 0.5);
      float[] data = new float[mesh.tCount * 27];
      int at = 0;
      var diagonals=new java.util.HashMap<Triangle,Integer>();
      for(int i=0;i<mesh.qCount;i++){
         int atQuad=4*i,a=mesh.quad[atQuad],bb=mesh.quad[atQuad+1],c=mesh.quad[atQuad+2],d=mesh.quad[atQuad+3];
         diagonals.put(new Triangle(a,bb,c),1);
         diagonals.put(new Triangle(a,c,d),2);
      }

      for (int i = 0; i < mesh.tCount; i++) {
         int diagonal=diagonals.getOrDefault(new Triangle(mesh.tri[i*3],mesh.tri[i*3+1],mesh.tri[i*3+2]),-1);

         for (int j = 0; j < 3; j++) {
            int v = mesh.tri[i * 3 + j];
            data[at++] = (float)(mesh.px[v] - o.x());
            data[at++] = (float)(mesh.py[v] - o.y());
            data[at++] = (float)(mesh.pz[v] - o.z());

            for (int k = 0; k < 3; k++) {
               data[at++] = j == k ? 1.0F : 0.0F;
            }

            for (int k = 0; k < 3; k++) {
               data[at++] = k==diagonal?0:1;
            }
         }
      }

      return new GpuGeometry.Skin(o, data);
   }

   private record Triangle(int a,int b,int c) { }

   public static GpuGeometry.Volume volume(Definition d, boolean far) {
      CompressionZones.Point axis = d.downstream();
      CompressionZones.Point side = ShockField.side(axis);
      CompressionZones.Point up = axis.cross(side);
      double extra = Math.clamp(1.8 * d.length(), 18.0, 80.0);
      double end = d.maximum().x() + extra;
      double minU = d.minimum().y() - 3.0;
      double maxU = d.maximum().y() + 3.0;
      double minV = d.minimum().z() - 3.0;
      double maxV = d.maximum().z() + 3.0;
      FloatBuffer sources = BufferUtils.createFloatBuffer(Math.max(12, d.sources().size() * 12));

      for (Source s : d.sources()) {
         CompressionZones.Point p = project(s.nose(), axis, side, up);
         CompressionZones.Point a = project(s.axis(), axis, side, up);
         double along = Math.max(0.0, end - p.x());
         double tan = Math.tan(s.mu());
         double radius = s.beta() > 1.5707953267948966
            ? Math.sqrt(along * along * tan * tan + 2.0 * s.radius() * along)
            : along * tan + Math.max(0.2, 4.0 * s.radius()) * (Math.tan(s.beta()) - tan) * (1.0 - Math.exp(-along / Math.max(0.2, 4.0 * s.radius())));
         double reach = Math.min(Math.max(8.0, d.length()), radius + Math.abs(a.y()) * along + Math.abs(a.z()) * along + 3.0);
         minU = Math.min(minU, p.y() - reach);
         maxU = Math.max(maxU, p.y() + reach);
         minV = Math.min(minV, p.z() - reach);
         maxV = Math.max(maxV, p.z() + reach);
         sources.put((float)p.x()).put((float)p.y()).put((float)p.z()).put((float)s.radius());
         sources.put((float)a.x()).put((float)a.y()).put((float)a.z()).put((float)s.beta());
         sources.put((float)s.mu()).put((float)s.pressure()).put(1.0F).put(0.0F);
      }

      sources.flip();
      CompressionZones.Point min = new CompressionZones.Point(d.minimum().x() - 3.0, minU, minV);
      CompressionZones.Point max = new CompressionZones.Point(end, maxU, maxV);
      double spacing = !far && !(d.length() > 64.0) ? (d.length() < 12.0 ? 0.25 : 0.5) : 1.0;
      int budget = Math.min(far ? 196608 : 524288, 28_000_000 / Math.max(1,d.sources().size()));
      int axisLimit = far ? 256 : 384;

      while (true) {
         int nx = Math.clamp((long)((int)Math.ceil((max.x() - min.x()) / spacing) + 1), 4, axisLimit);
         int ny = Math.clamp((long)((int)Math.ceil((max.y() - min.y()) / spacing) + 1), 4, axisLimit);
         int nz = Math.clamp((long)((int)Math.ceil((max.z() - min.z()) / spacing) + 1), 4, axisLimit);
         if ((long)nx * (long)ny * (long)nz <= (long)budget) {
            float cell = (float)Math.max(
               (max.x() - min.x()) / (double)(nx - 1), Math.max((max.y() - min.y()) / (double)(ny - 1), (max.z() - min.z()) / (double)(nz - 1))
            );

            for (int i = 0; i < d.sources().size(); i++) {
               sources.put(i * 12 + 10, cell);
            }

            return new GpuGeometry.Volume(min, max, nx, ny, nz, (float)(d.maximum().x() + extra * 0.12), (float)end, sources);
         }

         spacing *= 1.12;
      }
   }

   private static CompressionZones.Point project(CompressionZones.Point p, CompressionZones.Point a, CompressionZones.Point u, CompressionZones.Point v) {
      return new CompressionZones.Point(p.dot(a), p.dot(u), p.dot(v));
   }

   public static record Skin(CompressionZones.Point origin, float[] data) {
   }

   public static record Volume(
      CompressionZones.Point min, CompressionZones.Point max, int nx, int ny, int nz, float tailStart, float tailEnd, FloatBuffer sources
   ) {
   }
}
