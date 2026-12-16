// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import java.nio.ByteBuffer;

public final class SkinCodec {
   private static final int MAGIC = 1095977777;
   private static final int VERSION = 6;
   private static final double QUANT = 16.0;
   private static final int WIDE_INDICES = 1;
   private static final int QUAD_TRIANGLES = 2;

   private SkinCodec() {
   }

   public static byte[] encode(Mesh m) {
      double[] b = m.bounds();
      double ox = (b[0] + b[3]) * 0.5;
      double oy = (b[1] + b[4]) * 0.5;
      double oz = (b[2] + b[5]) * 0.5;
      boolean wide = m.vCount > 65535;
      int indexBytes = wide ? 4 : 2;
      boolean deriveTriangles = canDeriveTriangles(m);
      int storedTriangles = deriveTriangles ? 0 : m.tCount;
      ByteBuffer buf = ByteBuffer.allocate(sizeOf(m, storedTriangles, indexBytes));
      buf.putInt(MAGIC);
      buf.putInt(VERSION);
      buf.putInt(m.vCount);
      buf.putInt(m.tCount);
      buf.putDouble(ox);
      buf.putDouble(oy);
      buf.putDouble(oz);
      buf.putInt((wide ? WIDE_INDICES : 0) | (deriveTriangles ? QUAD_TRIANGLES : 0));
      buf.putInt(m.qCount);

      for (int i = 0; i < m.vCount; i++) {
         writeOffset(buf, m.px[i] - ox);
         writeOffset(buf, m.py[i] - oy);
         writeOffset(buf, m.pz[i] - oz);
      }

      for (int t = 0; t < storedTriangles; t++) {
         for (int k = 0; k < 3; k++) {
            int idx = m.tri[t * 3 + k];
            if (wide) {
               buf.putInt(idx);
            } else {
               buf.putShort((short)idx);
            }
         }
      }

      for (int q = 0; q < m.qCount * 4; q++) {
         if (wide) {
            buf.putInt(m.quad[q]);
         } else {
            buf.putShort((short)m.quad[q]);
         }
      }

      return buf.array();
   }

   public static Mesh decode(byte[] data) {
      if (data != null && data.length >= 32) {
         ByteBuffer buf = ByteBuffer.wrap(data);
         int magic = buf.getInt();
         if (magic != 1095977777) {
            throw new IllegalArgumentException("bad skin magic");
         } else {
            int version = buf.getInt();
            if ((version >= 1 && version <= 3) || version == VERSION) {
               int header = version == 1 ? 32 : (version == 2 ? 44 : 48);
               if (data.length < header) {
                  throw new IllegalArgumentException("truncated skin header");
               } else {
                  int vCount = buf.getInt();
                  int tCount = buf.getInt();
                  double ox = version == 1 ? (double)buf.getFloat() : buf.getDouble();
                  double oy = version == 1 ? (double)buf.getFloat() : buf.getDouble();
                  double oz = version == 1 ? (double)buf.getFloat() : buf.getDouble();
                  int indexMode = buf.getInt();
                  boolean wide = (indexMode & WIDE_INDICES) != 0;
                  boolean deriveTriangles = version == VERSION && (indexMode & QUAD_TRIANGLES) != 0;
                  int allowedModes = version == VERSION ? WIDE_INDICES | QUAD_TRIANGLES : WIDE_INDICES;
                  int quads = version >= 3 ? buf.getInt() : 0;
                  int storedTriangles = deriveTriangles ? 0 : tCount;
                  int vertexBytes = version == VERSION ? 24 : 6;
                  long expected = (long)header + (long)vCount * vertexBytes
                        + ((long)storedTriangles * 3L + (long)quads * 4L) * (wide ? 4 : 2);
                  if (vCount >= 0
                     && tCount >= 0
                     && quads >= 0
                     && (indexMode & ~allowedModes) == 0
                     && (!deriveTriangles || tCount == 2L * quads)
                     && expected == (long)data.length
                     && Double.isFinite(ox)
                     && Double.isFinite(oy)
                     && Double.isFinite(oz)) {
                     Mesh m = new Mesh();

                     for (int i = 0; i < vCount; i++) {
                        double x = ox + readOffset(buf, version);
                        double y = oy + readOffset(buf, version);
                        double z = oz + readOffset(buf, version);
                        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                           throw new IllegalArgumentException("invalid skin vertex");
                        }
                        m.addVertex(x, y, z);
                     }

                     for (int t = 0; t < storedTriangles; t++) {
                        int a = wide ? buf.getInt() : buf.getShort() & '\uffff';
                        int b = wide ? buf.getInt() : buf.getShort() & '\uffff';
                        int c = wide ? buf.getInt() : buf.getShort() & '\uffff';
                        if (a < 0 || b < 0 || c < 0 || a >= vCount || b >= vCount || c >= vCount) {
                           throw new IllegalArgumentException("skin triangle index out of range");
                        }

                        m.addTri(a, b, c);
                     }

                     for (int q = 0; q < quads; q++) {
                        int[] v = new int[4];

                        for (int k = 0; k < 4; k++) {
                           v[k] = wide ? buf.getInt() : buf.getShort() & '\uffff';
                           if (v[k] < 0 || v[k] >= vCount) {
                              throw new IllegalArgumentException("quad index out of range");
                           }
                        }

                        m.addQuadIndices(v[0], v[1], v[2], v[3]);
                     }

                     if (deriveTriangles) m.rebuildTriangles();
                     return m;
                  } else {
                     throw new IllegalArgumentException("invalid skin counts, origin or length");
                  }
               }
            } else {
               throw new IllegalArgumentException("unsupported skin version " + version);
            }
         }
      } else {
         throw new IllegalArgumentException("truncated skin header");
      }
   }

   public static int sizeOf(Mesh m) {
      return sizeOf(m, canDeriveTriangles(m) ? 0 : m.tCount, m.vCount > 65535 ? 4 : 2);
   }

   private static int sizeOf(Mesh m, int storedTriangles, int indexBytes) {
      return Math.toIntExact(48L + m.vCount * 24L + (storedTriangles * 3L + m.qCount * 4L) * indexBytes);
   }

   private static boolean canDeriveTriangles(Mesh m) {
      if (m.qCount == 0 || m.tCount != 2L * m.qCount) return false;
      for (int i = 0; i < m.qCount; i++) {
         int q = 4 * i, t = 6 * i;
         if (m.tri[t] != m.quad[q] || m.tri[t + 1] != m.quad[q + 1] || m.tri[t + 2] != m.quad[q + 2]
               || m.tri[t + 3] != m.quad[q] || m.tri[t + 4] != m.quad[q + 2] || m.tri[t + 5] != m.quad[q + 3]) return false;
      }
      return true;
   }

   private static void writeOffset(ByteBuffer buf, double offset) {
      if (!Double.isFinite(offset)) throw new IllegalArgumentException("invalid skin vertex");
      buf.putDouble(offset);
   }

   private static double readOffset(ByteBuffer buf, int version) {
      return version == VERSION ? buf.getDouble() : buf.getShort() / QUANT;
   }
}
