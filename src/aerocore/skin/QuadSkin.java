// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

public final class QuadSkin {
   private QuadSkin() {
   }

   public static Mesh fit(Volume source, int budget, FitStyle style, double[] usedH) {
      return fit(source,budget,style,usedH,.08);
   }

   /** Sampling lower bound shared by the main hull and independent bodies. */
   public static Mesh fit(Volume source, int budget, FitStyle style, double[] usedH, double minimumSpacing) {
      Volume smooth = gaussian(source, style.sigma);
      double length = (double)Math.max(source.nx, Math.max(source.ny, source.nz)) * source.h;
      double[] fractions = minimumSpacing>.08 ? new double[]{.5,.4,.32,.25,.20,.16,.12,.09,.07,.055,.043,.034,.027,.021,.017,.013,.01,.0075,.005} : new double[]{0.16, 0.12, 0.09, 0.07, 0.055, 0.043, 0.034, 0.027, 0.021, 0.017, 0.013, 0.01, 0.0075, 0.005};
      Mesh best = null;

      for (double fraction : fractions) {
         double h = Math.max(minimumSpacing, length * fraction);
         Mesh mesh = SurfaceNets.extract(sample(smooth, h), 0.0);
         if (mesh.qCount != 0 && (minimumSpacing<=.08 || mesh.qCount>6)) {
            if (mesh.qCount > budget) {
               break;
            }

            best = mesh;
            usedH[0] = h;
         }
      }

      if (best == null) {
         throw new IllegalArgumentException("ship needs a larger panel budget");
      } else {
         Skin.taubin(best, style.passes, 0.35, -0.36);

         for (int pass = 0; pass < 4; pass++) {
            for (int i = 0; i < best.vCount; i++) {
               double d = source.sampleSdf(best.px[i], best.py[i], best.pz[i]);
               double target = Math.max(-style.penetration, Math.min(0.25, d));
               if (!(Math.abs(target - d) < 1.0E-6)) {
                  double[] normal = source.sdfGradient(best.px[i], best.py[i], best.pz[i]);
                  double move = Math.max(-usedH[0] * 0.15, Math.min(usedH[0] * 0.15, target - d));
                  best.px[i] = best.px[i] + normal[0] * move;
                  best.py[i] = best.py[i] + normal[1] * move;
                  best.pz[i] = best.pz[i] + normal[2] * move;
               }
            }

            Skin.taubin(best, 2, 0.15, -0.15);
         }

         return best;
      }
   }

   private static Volume sample(Volume source, double h) {
      int nx = (int)Math.ceil((double)source.nx * source.h / h) + 4;
      int ny = (int)Math.ceil((double)source.ny * source.h / h) + 4;
      int nz = (int)Math.ceil((double)source.nz * source.h / h) + 4;
      Volume field = new Volume(
         nx,
         ny,
         nz,
         source.x0 + ((double)source.nx * source.h - (double)nx * h) / 2.0,
         source.y0 + ((double)source.ny * source.h - (double)ny * h) / 2.0,
         source.z0 + ((double)source.nz * source.h - (double)nz * h) / 2.0,
         h
      );
      field.sdf = new float[field.solid.length];

      for (int k = 0; k < nz; k++) {
         for (int j = 0; j < ny; j++) {
            for (int i = 0; i < nx; i++) {
               int id = field.idx(i, j, k);
               field.sdf[id] = (float)source.sampleSdf(field.centerX(i), field.centerY(j), field.centerZ(k));
               if (h > source.h && field.sdf[id] >= 0.0F) {
                  double x = field.centerX(i);
                  double y = field.centerY(j);
                  double z = field.centerZ(k);
                  int x1 = (int)Math.floor((x - h * 0.5 - source.x0) / source.h);
                  int x2 = (int)Math.ceil((x + h * 0.5 - source.x0) / source.h) - 1;
                  int y1 = (int)Math.floor((y - h * 0.5 - source.y0) / source.h);
                  int y2 = (int)Math.ceil((y + h * 0.5 - source.y0) / source.h) - 1;
                  int z1 = (int)Math.floor((z - h * 0.5 - source.z0) / source.h);
                  int z2 = (int)Math.ceil((z + h * 0.5 - source.z0) / source.h) - 1;
                  boolean occupied = false;

                  for (int zz = z1; zz <= z2 && !occupied; zz++) {
                     for (int yy = y1; yy <= y2 && !occupied; yy++) {
                        for (int xx = x1; xx <= x2 && !occupied; xx++) {
                           occupied = source.solidAt(xx, yy, zz);
                        }
                     }
                  }

                  if (occupied) {
                     field.sdf[id] = (float)(-0.1 * source.h);
                  }
               }

               field.solid[id] = field.sdf[id] < 0.0F;
            }
         }
      }

      return field;
   }

   private static Volume gaussian(Volume source, double sigma) {
      int radius = Math.max(1, (int)Math.ceil(3.0 * sigma / source.h));
      double[] weights = new double[2 * radius + 1];
      double sum = 0.0;

      for (int i = -radius; i <= radius; i++) {
         weights[i + radius] = Math.exp(-0.5 * (double)i * (double)i * source.h * source.h / (sigma * sigma));
         sum += weights[i + radius];
      }

      for (int i = 0; i < weights.length; i++) {
         weights[i] /= sum;
      }

      float[] input = (float[])source.sdf.clone();
      float[] output = new float[input.length];

      for (int axis = 0; axis < 3; axis++) {
         for (int k = 0; k < source.nz; k++) {
            for (int j = 0; j < source.ny; j++) {
               for (int i = 0; i < source.nx; i++) {
                  double value = 0.0;

                  for (int d = -radius; d <= radius; d++) {
                     int x = Math.max(0, Math.min(source.nx - 1, i + (axis == 0 ? d : 0)));
                     int y = Math.max(0, Math.min(source.ny - 1, j + (axis == 1 ? d : 0)));
                     int z = Math.max(0, Math.min(source.nz - 1, k + (axis == 2 ? d : 0)));
                     value += (double)input[source.idx(x, y, z)] * weights[d + radius];
                  }

                  output[source.idx(i, j, k)] = (float)value;
               }
            }
         }

         float[] swap = input;
         input = output;
         output = swap;
      }

      Volume field = new Volume(source.nx, source.ny, source.nz, source.x0, source.y0, source.z0, source.h);
      field.sdf = input;

      for (int i = 0; i < input.length; i++) {
         if (source.solid[i]) {
            input[i] = Math.min(input[i], source.sdf[i] * 0.25F);
         }

         field.solid[i] = input[i] < 0.0F;
      }

      return field;
   }
}
