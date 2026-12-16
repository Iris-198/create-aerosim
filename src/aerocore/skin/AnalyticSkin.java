// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public final class AnalyticSkin {
   private AnalyticSkin() {
   }

   public static Mesh fit(List<BlockVolume.Box> boxes, int budget, FitStyle style, double[] usedH) {
      boxes = BoxSdf.compact(boxes);
      BoxSdf sdf = new BoxSdf(boxes);
      double clearance = Math.min(0.012, sdf.thin * 0.04);
      double length = Math.max(sdf.bounds[3] - sdf.bounds[0], Math.max(sdf.bounds[4] - sdf.bounds[1], sdf.bounds[5] - sdf.bounds[2]));
      Mesh best = null;
      double chosen = 0.0;

      for (double h : new double[]{
         Math.max(1.0, length),
         Math.max(0.75, length * 0.7),
         Math.max(0.5, length / 2.0),
         Math.max(0.5, length / 3.0),
         Math.max(0.5, length / 4.0),
         Math.max(0.5, length / 6.0),
         Math.max(0.5, length / 8.0),
         Math.max(0.5, length / 12.0),
         Math.max(0.3, length / 20.0),
         Math.max(0.18, length / 32.0),
         Math.max(0.1, length / 48.0)
      }) {
         double[][] c = coordinates(boxes, sdf.bounds, h, clearance);
         long cells = (long)c[0].length * (long)c[1].length * (long)c[2].length;
         if (cells > 2000000L) {
            if (best == null) {
               throw new IllegalArgumentException("collision feature grid exceeds 2000000 samples");
            }
            break;
         }

         Volume v = new Volume(c[0].length, c[1].length, c[2].length, 0.0, 0.0, 0.0, 1.0);
         v.sdf = new float[v.solid.length];
         double radius = style == FitStyle.CLOSE ? 0.0 : (style == FitStyle.BLENDED ? 0.12 : 0.4);

         for (int z = 0; z < v.nz; z++) {
            for (int y = 0; y < v.ny; y++) {
               for (int x = 0; x < v.nx; x++) {
                  v.sdf[v.idx(x, y, z)] = (float)(sdf.smooth(c[0][x], c[1][y], c[2][z], radius) - clearance);
               }
            }
         }

         Mesh m = AnalyticNets.extract(v, 0.0, c);
         if (m.qCount <= budget && m.qCount != 0) {
            best = m;
            chosen = h;
         }
      }

      if (best == null) {
         throw new IllegalArgumentException("collision details exceed panel budget; increase panelBudget");
      } else {
         for (int pass = 0; pass < style.passes; pass++) {
            Skin.taubin(best, 1, 0.22, -0.225);
            protect(best, sdf, clearance);
         }

         int i = 0;

         while (i < 24 && protect(best, sdf, clearance)) {
            i++;
         }

         if (intersections(best, sdf) > 0) {
            throw new IllegalArgumentException("unable to fit an exterior collision skin within budget");
         } else {
            usedH[0] = chosen;
            return best;
         }
      }
   }

   private static double[][] coordinates(List<BlockVolume.Box> boxes, double[] b, double h, double e) {
      double[][] c = new double[3][];

      for (int axis = 0; axis < 3; axis++) {
         TreeSet<Double> values = new TreeSet<>();
         double start = b[axis] - h - e * 4.0;
         double end = b[axis + 3] + h + e * 4.0;
         int n = (int)Math.ceil((end - start) / h);

         for (int i = 0; i <= n; i++) {
            values.add(start + (end - start) * (double)i / (double)n);
         }

         for (BlockVolume.Box box : boxes) {
            double lo = axis == 0 ? box.minX() : (axis == 1 ? box.minY() : box.minZ());
            double hi = axis == 0 ? box.maxX() : (axis == 1 ? box.maxY() : box.maxZ());
            values.add(lo - e * 2.0);
            values.add(lo + Math.min((hi - lo) / 2.0, e * 2.0));
            values.add((lo + hi) / 2.0);
            values.add(hi - Math.min((hi - lo) / 2.0, e * 2.0));
            values.add(hi + e * 2.0);
         }

         ArrayList<Double> compact = new ArrayList<>();

         for (double value : values) {
            if (compact.isEmpty() || value - compact.getLast() > 1.0E-8) {
               compact.add(value);
            }
         }

         c[axis] = compact.stream().mapToDouble(Double::doubleValue).toArray();
      }

      return c;
   }

   public static int intersections(Mesh m, BoxSdf sdf) {
      int count = 0;

      for (int t = 0; t < m.tCount; t++) {
         int a = m.tri[t * 3];
         int b = m.tri[t * 3 + 1];
         int c = m.tri[t * 3 + 2];

         for (BlockVolume.Box box : sdf.overlapping(bounds(m, a, b, c))) {
            if (crosses(m, a, b, c, box)) {
               count++;
               break;
            }
         }
      }

      return count;
   }

   private static double[] bounds(Mesh m, int a, int b, int c) {
      return new double[]{
         Math.min(m.px[a], Math.min(m.px[b], m.px[c])),
         Math.min(m.py[a], Math.min(m.py[b], m.py[c])),
         Math.min(m.pz[a], Math.min(m.pz[b], m.pz[c])),
         Math.max(m.px[a], Math.max(m.px[b], m.px[c])),
         Math.max(m.py[a], Math.max(m.py[b], m.py[c])),
         Math.max(m.pz[a], Math.max(m.pz[b], m.pz[c]))
      };
   }

   private static double[] boxBounds(BlockVolume.Box b) {
      return new double[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()};
   }

   private static boolean crosses(Mesh m, int a, int b, int c, BlockVolume.Box box) {
      ArrayList<double[]> polygon = new ArrayList<>();

      for (int i : new int[]{a, b, c}) {
         polygon.add(new double[]{m.px[i], m.py[i], m.pz[i]});
      }

      double[] bounds = boxBounds(box);

      for (int plane = 0; plane < 6 && !polygon.isEmpty(); plane++) {
         int axis = plane % 3;
         boolean low = plane < 3;
         double edge = bounds[plane] + (low ? 1.0E-7 : -1.0E-7);
         ArrayList<double[]> next = new ArrayList<>();
         double[] previous = polygon.getLast();
         double pd = (previous[axis] - edge) * (double)(low ? 1 : -1);

         for (double[] p : polygon) {
            double d = (p[axis] - edge) * (double)(low ? 1 : -1);
            if (d >= 0.0 != pd >= 0.0) {
               double f = pd / (pd - d);
               next.add(new double[]{previous[0] + f * (p[0] - previous[0]), previous[1] + f * (p[1] - previous[1]), previous[2] + f * (p[2] - previous[2])});
            }

            if (d >= 0.0) {
               next.add(p);
            }

            previous = p;
            pd = d;
         }

         polygon = next;
      }

      return !polygon.isEmpty();
   }

   private static boolean protect(Mesh m, BoxSdf sdf, double clearance) {
      double[][] delta = new double[3][m.vCount];
      boolean changed = false;

      for (int t = 0; t < m.tCount; t++) {
         int a = m.tri[t * 3];
         int b = m.tri[t * 3 + 1];
         int c = m.tri[t * 3 + 2];

         for (BlockVolume.Box box : sdf.overlapping(bounds(m, a, b, c))) {
            if (crosses(m, a, b, c, box)) {
               changed = true;
               double[] faces = boxBounds(box);
               double[] cost = new double[6];
               double minimum = Double.POSITIVE_INFINITY;

               for (int plane = 0; plane < 6; plane++) {
                  int axis = plane % 3;
                  double[] p = axis == 0 ? m.px : (axis == 1 ? m.py : m.pz);
                  double edge = faces[plane] + (plane < 3 ? -clearance : clearance);

                  for (int id : new int[]{a, b, c}) {
                     double d = plane < 3 ? Math.max(0.0, p[id] - edge) : Math.max(0.0, edge - p[id]);
                     cost[plane] += d * d;
                  }

                  minimum = Math.min(minimum, cost[plane]);
               }

               for (int plane = 0; plane < 6; plane++) {
                  if (cost[plane] <= minimum + 1.0E-12) {
                     int axis = plane % 3;
                     double[] p = axis == 0 ? m.px : (axis == 1 ? m.py : m.pz);
                     double edge = faces[plane] + (plane < 3 ? -clearance : clearance);

                     for (int id : new int[]{a, b, c}) {
                        double move = plane < 3 ? Math.min(0.0, edge - p[id]) : Math.max(0.0, edge - p[id]);
                        if (Math.abs(move) > Math.abs(delta[axis][id])) {
                           delta[axis][id] = move;
                        }
                     }
                  }
               }
            }
         }
      }

      for (int i = 0; i < m.vCount; i++) {
         m.px[i] = m.px[i] + delta[0][i];
         m.py[i] = m.py[i] + delta[1][i];
         m.pz[i] = m.pz[i] + delta[2][i];
      }

      return changed;
   }
}
