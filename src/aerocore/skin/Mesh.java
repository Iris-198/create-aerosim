// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.Arrays;

public final class Mesh {
   public double[] px = new double[1024];
   public double[] py = new double[1024];
   public double[] pz = new double[1024];
   public int vCount;
   public int[] tri = new int[6144];
   public int tCount;
   public int[] quad = new int[8192];
   public int qCount;

   public void addQuad(int a, int b, int c, int d) {
      this.addQuadIndices(a, b, c, d);
      this.addTri(a, b, c);
      this.addTri(a, c, d);
   }

   public void addQuadIndices(int a, int b, int c, int d) {
      if ((this.qCount + 1) * 4 > this.quad.length) {
         this.quad = Arrays.copyOf(this.quad, this.quad.length * 2);
      }

      int i = this.qCount++ * 4;
      this.quad[i] = a;
      this.quad[i + 1] = b;
      this.quad[i + 2] = c;
      this.quad[i + 3] = d;
   }

   public void rebuildTriangles() {
      this.tCount = 0;

      for (int i = 0; i < this.qCount; i++) {
         int q = i * 4;
         this.addTri(this.quad[q], this.quad[q + 1], this.quad[q + 2]);
         this.addTri(this.quad[q], this.quad[q + 2], this.quad[q + 3]);
      }
   }

   public void append(Mesh other) {
      int offset = this.vCount;

      for (int i = 0; i < other.vCount; i++) {
         this.addVertex(other.px[i], other.py[i], other.pz[i]);
      }

      for (int i = 0; i < other.tCount; i++) {
         this.addTri(offset + other.tri[i * 3], offset + other.tri[i * 3 + 1], offset + other.tri[i * 3 + 2]);
      }

      for (int i = 0; i < other.qCount; i++) {
         this.addQuadIndices(offset + other.quad[i * 4], offset + other.quad[i * 4 + 1], offset + other.quad[i * 4 + 2], offset + other.quad[i * 4 + 3]);
      }
   }

   public void translate(double x, double y, double z) {
      for (int i = 0; i < this.vCount; i++) {
         this.px[i] = this.px[i] + x;
         this.py[i] = this.py[i] + y;
         this.pz[i] = this.pz[i] + z;
      }
   }

   public void addVertex(double x, double y, double z) {
      if (this.vCount >= this.px.length) {
         int n = this.px.length * 2;
         this.px = grow(this.px, n);
         this.py = grow(this.py, n);
         this.pz = grow(this.pz, n);
      }

      this.px[this.vCount] = x;
      this.py[this.vCount] = y;
      this.pz[this.vCount] = z;
      this.vCount++;
   }

   public void addTri(int a, int b, int c) {
      if (this.tCount * 3 + 3 > this.tri.length) {
         int[] n = new int[this.tri.length * 2];
         System.arraycopy(this.tri, 0, n, 0, this.tCount * 3);
         this.tri = n;
      }

      this.tri[this.tCount * 3] = a;
      this.tri[this.tCount * 3 + 1] = b;
      this.tri[this.tCount * 3 + 2] = c;
      this.tCount++;
   }

   private static double[] grow(double[] a, int n) {
      double[] r = new double[n];
      System.arraycopy(a, 0, r, 0, a.length);
      return r;
   }

   public double[] bounds() {
      double[] b = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};

      for (int i = 0; i < this.vCount; i++) {
         b[0] = Math.min(b[0], this.px[i]);
         b[1] = Math.min(b[1], this.py[i]);
         b[2] = Math.min(b[2], this.pz[i]);
         b[3] = Math.max(b[3], this.px[i]);
         b[4] = Math.max(b[4], this.py[i]);
         b[5] = Math.max(b[5], this.pz[i]);
      }

      return b;
   }

   public double[] volumeAndCentroid() {
      double vol = 0.0;
      double cx = 0.0;
      double cy = 0.0;
      double cz = 0.0;

      for (int t = 0; t < this.tCount; t++) {
         int a = this.tri[t * 3];
         int b = this.tri[t * 3 + 1];
         int c = this.tri[t * 3 + 2];
         double ax = this.px[a] - this.px[0];
         double ay = this.py[a] - this.py[0];
         double az = this.pz[a] - this.pz[0];
         double bx = this.px[b] - this.px[0];
         double by = this.py[b] - this.py[0];
         double bz = this.pz[b] - this.pz[0];
         double dx = this.px[c] - this.px[0];
         double dy = this.py[c] - this.py[0];
         double dz = this.pz[c] - this.pz[0];
         double v = (ax * (by * dz - bz * dy) - ay * (bx * dz - bz * dx) + az * (bx * dy - by * dx)) / 6.0;
         vol += v;
         cx += v * (ax + bx + dx) / 4.0;
         cy += v * (ay + by + dy) / 4.0;
         cz += v * (az + bz + dz) / 4.0;
      }

      return Math.abs(vol) < 1.0E-12
         ? new double[]{0.0, 0.0, 0.0, 0.0}
         : new double[]{Math.abs(vol), cx / vol + this.px[0], cy / vol + this.py[0], cz / vol + this.pz[0]};
   }

   public double projectedArea(int axis) {
      double sum = 0.0;

      for (int t = 0; t < this.tCount; t++) {
         int a = this.tri[t * 3];
         int b = this.tri[t * 3 + 1];
         int c = this.tri[t * 3 + 2];
         double e1x = this.px[b] - this.px[a];
         double e1y = this.py[b] - this.py[a];
         double e1z = this.pz[b] - this.pz[a];
         double e2x = this.px[c] - this.px[a];
         double e2y = this.py[c] - this.py[a];
         double e2z = this.pz[c] - this.pz[a];
         double nx = e1y * e2z - e1z * e2y;
         double ny = e1z * e2x - e1x * e2z;
         double nz = e1x * e2y - e1y * e2x;
         double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
         if (!(len < 1.0E-12)) {
            double comp = switch (axis) {
               case 0 -> Math.abs(nx);
               case 1 -> Math.abs(ny);
               default -> Math.abs(nz);
            };
            sum += 0.5 * comp;
         }
      }

      return sum * 0.5;
   }

   public static Mesh loadObj(String path, boolean swapYZ) throws IOException {
      Mesh m = new Mesh();
      double[][] verts = new double[4][];
      int vn = 0;

      String line;
      try (BufferedReader r = new BufferedReader(new FileReader(path))) {
         while ((line = r.readLine()) != null) {
            line = line.trim();
            if (!line.isEmpty() && line.charAt(0) != '#') {
               if (line.startsWith("v ")) {
                  String[] p = line.split("\\s+");
                  double x = Double.parseDouble(p[1]);
                  double y = Double.parseDouble(p[2]);
                  double z = Double.parseDouble(p[3]);
                  if (swapYZ) {
                     double tmp = y;
                     y = z;
                     z = tmp;
                  }

                  if (vn >= verts.length) {
                     double[][] n = new double[verts.length * 2][];
                     System.arraycopy(verts, 0, n, 0, verts.length);
                     verts = n;
                  }

                  verts[vn++] = new double[]{x, y, z};
               } else if (line.startsWith("f ")) {
                  String[] px = line.split("\\s+");
                  int[] idx = new int[px.length - 1];

                  for (int i = 1; i < px.length; i++) {
                     String s = px[i];
                     int slash = s.indexOf(47);
                     if (slash >= 0) {
                        s = s.substring(0, slash);
                     }

                     int id = Integer.parseInt(s);
                     idx[i - 1] = id > 0 ? id - 1 : vn + id;
                  }

                  for (int i = 1; i + 1 < idx.length; i++) {
                     m.addTri(idx[0], idx[i], idx[i + 1]);
                  }
               }
            }
         }
      }

      for (int var18 = 0; var18 < vn; var18++) {
         m.addVertex(verts[var18][0], verts[var18][1], verts[var18][2]);
      }

      return m;
   }
}
