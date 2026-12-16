// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.skin.BlockVolume.Box;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

public final class BoxSdf {
   private final BoxSdf.Node root;
   public final double[] bounds;
   public final double thin;

   public BoxSdf(List<Box> input) {
      if (input.isEmpty()) {
         throw new IllegalArgumentException("no collision boxes");
      } else {
         ArrayList<Box> boxes = new ArrayList<>();
         double minimum = Double.POSITIVE_INFINITY;

         for (Box b : input) {
            for (double v : new double[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()}) {
               if (!Double.isFinite(v)) {
                  throw new IllegalArgumentException("invalid collision box");
               }
            }

            if (b.minX() >= b.maxX() || b.minY() >= b.maxY() || b.minZ() >= b.maxZ()) {
               throw new IllegalArgumentException("empty collision box");
            }

            boxes.add(b);
            minimum = Math.min(minimum, Math.min(b.maxX() - b.minX(), Math.min(b.maxY() - b.minY(), b.maxZ() - b.minZ())));
         }

         this.root = build(boxes);
         this.bounds = (double[])this.root.b.clone();
         this.thin = minimum;
      }
   }

   public static double distance(Box b, double x, double y, double z) {
      double qx = Math.max(b.minX() - x, x - b.maxX());
      double qy = Math.max(b.minY() - y, y - b.maxY());
      double qz = Math.max(b.minZ() - z, z - b.maxZ());
      return Math.sqrt(Math.max(0.0, qx) * Math.max(0.0, qx) + Math.max(0.0, qy) * Math.max(0.0, qy) + Math.max(0.0, qz) * Math.max(0.0, qz))
         + Math.min(0.0, Math.max(qx, Math.max(qy, qz)));
   }

   private static double distance(double[] b, double x, double y, double z) {
      double qx = Math.abs(x - (b[0] + b[3]) * 0.5) - (b[3] - b[0]) * 0.5;
      double qy = Math.abs(y - (b[1] + b[4]) * 0.5) - (b[4] - b[1]) * 0.5;
      double qz = Math.abs(z - (b[2] + b[5]) * 0.5) - (b[5] - b[2]) * 0.5;
      return Math.sqrt(Math.max(0.0, qx) * Math.max(0.0, qx) + Math.max(0.0, qy) * Math.max(0.0, qy) + Math.max(0.0, qz) * Math.max(0.0, qz))
         + Math.min(0.0, Math.max(qx, Math.max(qy, qz)));
   }

   private static BoxSdf.Node build(List<Box> boxes) {
      BoxSdf.Node n = new BoxSdf.Node();
      n.b = new double[]{1.0E30, 1.0E30, 1.0E30, -1.0E30, -1.0E30, -1.0E30};

      for (Box b : boxes) {
         double[] a = new double[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()};

         for (int i = 0; i < 3; i++) {
            n.b[i] = Math.min(n.b[i], a[i]);
            n.b[i + 3] = Math.max(n.b[i + 3], a[i + 3]);
         }
      }

      if (boxes.size() <= 8) {
         n.boxes = boxes.toArray(Box[]::new);
         return n;
      } else {
         int axis = 0;

         for (int i = 1; i < 3; i++) {
            if (n.b[i + 3] - n.b[i] > n.b[axis + 3] - n.b[axis]) {
               axis = i;
            }
         }

         int at = axis;
         boxes.sort(Comparator.comparingDouble(b -> at == 0 ? b.minX() + b.maxX() : (at == 1 ? b.minY() + b.maxY() : b.minZ() + b.maxZ())));
         int split = boxes.size() / 2;
         n.left = build(new ArrayList<>(boxes.subList(0, split)));
         n.right = build(new ArrayList<>(boxes.subList(split, boxes.size())));
         return n;
      }
   }

   public double distance(double x, double y, double z) {
      return nearest(this.root, x, y, z, Double.POSITIVE_INFINITY);
   }

   private static double nearest(BoxSdf.Node n, double x, double y, double z, double best) {
      if (distance(n.b, x, y, z) > best) {
         return best;
      } else if (n.boxes == null) {
         double a = distance(n.left.b, x, y, z);
         double b = distance(n.right.b, x, y, z);
         if (a < b) {
            best = nearest(n.left, x, y, z, best);
            return nearest(n.right, x, y, z, best);
         } else {
            best = nearest(n.right, x, y, z, best);
            return nearest(n.left, x, y, z, best);
         }
      } else {
         for (Box b : n.boxes) {
            best = Math.min(best, distance(b, x, y, z));
         }

         return best;
      }
   }

   public double smooth(double x, double y, double z, double radius) {
      double min = this.distance(x, y, z);
      if (radius <= 0.0) {
         return min;
      } else {
         double k = localRadius(this.root, x, y, z, min + radius, radius);
         return k < 1.0E-7 ? min : min - k * 0.25 * Math.log(Math.max(1.0, weights(this.root, x, y, z, min, k)));
      }
   }

   private static double localRadius(BoxSdf.Node n, double x, double y, double z, double limit, double k) {
      if (distance(n.b, x, y, z) > limit) {
         return k;
      } else if (n.boxes != null) {
         for (Box b : n.boxes) {
            if (distance(b, x, y, z) <= limit) {
               k = Math.min(k, 0.12 * Math.min(b.maxX() - b.minX(), Math.min(b.maxY() - b.minY(), b.maxZ() - b.minZ())));
            }
         }

         return k;
      } else {
         return localRadius(n.right, x, y, z, limit, localRadius(n.left, x, y, z, limit, k));
      }
   }

   private static double weights(BoxSdf.Node n, double x, double y, double z, double min, double k) {
      if (distance(n.b, x, y, z) > min + k * 3.0) {
         return 0.0;
      } else if (n.boxes != null) {
         double sum = 0.0;

         for (Box b : n.boxes) {
            double d = (distance(b, x, y, z) - min) / k;
            if (d < 3.0) {
               sum += Math.exp(-4.0 * d);
            }
         }

         return sum;
      } else {
         return weights(n.left, x, y, z, min, k) + weights(n.right, x, y, z, min, k);
      }
   }

   public static List<Box> compact(List<Box> input) {
      ArrayList<Box> boxes = new ArrayList<>(input);

      for (int repeat = 0; repeat < 3; repeat++) {
         for (int axis = 0; axis < 3; axis++) {
            int a = axis;
            TreeMap<String, List<Box>> grouped = new TreeMap<>();

            for (Box b : boxes) {
               double[] p = new double[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()};
               StringBuilder key = new StringBuilder();

               for (int i = 0; i < 6; i++) {
                  if (i % 3 != a) {
                     key.append(p[i]).append(':');
                  }
               }

               grouped.computeIfAbsent(key.toString(), k -> new ArrayList<>()).add(b);
            }

            ArrayList<Box> next = new ArrayList<>();

            for (List<Box> row : grouped.values()) {
               row.sort(Comparator.comparingDouble(bx -> a == 0 ? bx.minX() : (a == 1 ? bx.minY() : bx.minZ())));
               Box current = null;

               for (Box b : row) {
                  if (current == null) {
                     current = b;
                  } else {
                     double[] p = new double[]{current.minX(), current.minY(), current.minZ(), current.maxX(), current.maxY(), current.maxZ()};
                     double lo = a == 0 ? b.minX() : (a == 1 ? b.minY() : b.minZ());
                     double hi = a == 0 ? b.maxX() : (a == 1 ? b.maxY() : b.maxZ());
                     if (lo <= p[a + 3]) {
                        p[a + 3] = Math.max(p[a + 3], hi);
                        current = new Box(p[0], p[1], p[2], p[3], p[4], p[5]);
                     } else {
                        next.add(current);
                        current = b;
                     }
                  }
               }

               if (current != null) {
                  next.add(current);
               }
            }

            boxes = next;
         }
      }

      return List.copyOf(boxes);
   }

   public List<Box> overlapping(double[] b) {
      ArrayList<Box> out = new ArrayList<>();
      overlap(this.root, b, out);
      return out;
   }

   private static void overlap(BoxSdf.Node n, double[] b, List<Box> out) {
      for (int i = 0; i < 3; i++) {
         if (n.b[i] > b[i + 3] || n.b[i + 3] < b[i]) {
            return;
         }
      }

      if (n.boxes != null) {
         for (Box box : n.boxes) {
            double[] a = new double[]{box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()};
            boolean yes = true;

            for (int ix = 0; ix < 3; ix++) {
               yes &= a[ix] <= b[ix + 3] && a[ix + 3] >= b[ix];
            }

            if (yes) {
               out.add(box);
            }
         }
      } else {
         overlap(n.left, b, out);
         overlap(n.right, b, out);
      }
   }

   private static final class Node {
      double[] b;
      BoxSdf.Node left;
      BoxSdf.Node right;
      Box[] boxes;
   }
}
