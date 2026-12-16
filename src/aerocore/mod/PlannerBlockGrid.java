// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingSurface;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;

final class PlannerBlockGrid {
   private PlannerBlockGrid() {
   }

   static double[][] edges(SailWing wing) {
      WingSurface s = wing.surface();
      if(wing.contraption() instanceof FlapCompatibility.SurfaceMotion){
         double c=s.chord()*.5,b=s.span()*.5;
         return new double[][]{{-c,-b,c,-b},{c,-b,c,b},{c,b,-c,b},{-c,b,-c,-b}};
      }
      int axis = Math.abs(s.nx()) > 0.9 ? 0 : (Math.abs(s.ny()) > 0.9 ? 1 : 2);
      int pa = axis == 0 ? 2 : 0;
      int pb = axis == 1 ? 2 : 1;
      TreeMap<Integer, TreeSet<Integer>> horizontal = new TreeMap<>();
      TreeMap<Integer, TreeSet<Integer>> vertical = new TreeMap<>();
      HashSet<Long> cells = new HashSet<>();

      for (long key : wing.positions()) {
         BlockPos p = BlockPos.of(key);
         int[] q = new int[]{p.getX(), p.getY(), p.getZ()};
         int a = q[pa];
         int b = q[pb];
         long cell = (long)a << 32 | (long)b & 4294967295L;
         if (cells.add(cell)) {
            for (int dy = 0; dy < 2; dy++) {
               horizontal.computeIfAbsent(b + dy, k -> new TreeSet<>()).add(a);
            }

            for (int dx = 0; dx < 2; dx++) {
               vertical.computeIfAbsent(a + dx, k -> new TreeSet<>()).add(b);
            }
         }
      }

      ArrayList<double[]> result = new ArrayList<>();
      collect(result, horizontal, false, wing, pa, pb);
      collect(result, vertical, true, wing, pa, pb);
      if (result.size() > 32768) {
         throw new IllegalArgumentException("方块投影过大，无法显示完整网格");
      } else {
         return result.toArray(double[][]::new);
      }
   }

   private static void collect(List<double[]> out, Map<Integer, TreeSet<Integer>> lines, boolean vertical, SailWing wing, int pa, int pb) {
      for (Entry<Integer, TreeSet<Integer>> line : lines.entrySet()) {
         int start = Integer.MIN_VALUE;
         int last = 0;

         for (int v : line.getValue()) {
            if (start != Integer.MIN_VALUE && v != last + 1) {
               add(out, start, last + 1, line.getKey(), vertical, wing, pa, pb);
               start = v;
            }

            if (start == Integer.MIN_VALUE) {
               start = v;
            }

            last = v;
         }

         if (start != Integer.MIN_VALUE) {
            add(out, start, last + 1, line.getKey(), vertical, wing, pa, pb);
         }
      }
   }

   private static void add(List<double[]> out, int lo, int hi, int at, boolean vertical, SailWing wing, int pa, int pb) {
      double[] a = local(vertical ? (double)at : (double)lo, vertical ? (double)lo : (double)at, wing, pa, pb);
      double[] b = local(vertical ? (double)at : (double)hi, vertical ? (double)hi : (double)at, wing, pa, pb);
      out.add(new double[]{a[0], a[1], b[0], b[1]});
   }

   private static double[] local(double a, double b, SailWing wing, int pa, int pb) {
      WingSurface s = wing.surface();
      double[] o = new double[]{s.x(), s.y(), s.z()};
      double[] f = new double[]{s.forwardX(), s.forwardY(), s.forwardZ()};
      double[] t = new double[]{s.spanX(), s.spanY(), s.spanZ()};
      a -= o[pa];
      b -= o[pb];
      double det = f[pa] * t[pb] - t[pa] * f[pb];
      return new double[]{(a * t[pb] - b * t[pa]) / det, (f[pa] * b - f[pb] * a) / det};
   }
}
