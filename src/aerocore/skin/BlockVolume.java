// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import java.util.List;

/**
 * Turns block geometry in ship coordinates into the occupancy volume used by QuadSkin.
 */
public final class BlockVolume {

    /** One axis-aligned box, ship-local coordinates, one block = 1 unit. */
    public record Box(double minX, double minY, double minZ,
                      double maxX, double maxY, double maxZ) {

        public double volume() {
            return (maxX - minX) * (maxY - minY) * (maxZ - minZ);
        }
    }

    private BlockVolume() {
    }

    /** Minimum overlap fraction for a cell to count as solid (keeps thin plates). */
    public static final double FILL_EPSILON = 0.02;

    public static Volume build(List<Box> boxes, double h, int pad) {
        return build(boxes, List.of(), h, pad);
    }

    public static Volume build(List<Box> boxes, List<HullSolid> solids, double h, int pad) {
        if (boxes.isEmpty() && solids.isEmpty()) {
            throw new IllegalArgumentException("no blocks");
        }

        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        var bounds = new java.util.ArrayList<>(boxes);
        for (HullSolid solid : solids) bounds.add(solid.bounds());
        for (Box b : bounds) {
            minX = Math.min(minX, b.minX());
            minY = Math.min(minY, b.minY());
            minZ = Math.min(minZ, b.minZ());
            maxX = Math.max(maxX, b.maxX());
            maxY = Math.max(maxY, b.maxY());
            maxZ = Math.max(maxZ, b.maxZ());
        }

        double x0 = minX - pad * h;
        double y0 = minY - pad * h;
        double z0 = minZ - pad * h;
        int nx = (int) Math.ceil((maxX - minX + 2 * pad * h) / h);
        int ny = (int) Math.ceil((maxY - minY + 2 * pad * h) / h);
        int nz = (int) Math.ceil((maxZ - minZ + 2 * pad * h) / h);

        // Split ceil's spare space evenly; a minimum-anchored lattice breaks
        // mirror symmetry whenever an extent is not an exact multiple of h.
        x0 = (minX + maxX - nx * h) * 0.5;
        y0 = (minY + maxY - ny * h) * 0.5;
        z0 = (minZ + maxZ - nz * h) * 0.5;

        boolean[] occ = new boolean[Math.multiplyExact(Math.multiplyExact(nx, ny), nz)];
        double cellVol = h * h * h;

        for (Box b : boxes) {
            int i0 = clamp((int) Math.floor((b.minX() - x0) / h) - 1, nx);
            int i1 = clamp((int) Math.ceil((b.maxX() - x0) / h) + 1, nx);
            int j0 = clamp((int) Math.floor((b.minY() - y0) / h) - 1, ny);
            int j1 = clamp((int) Math.ceil((b.maxY() - y0) / h) + 1, ny);
            int k0 = clamp((int) Math.floor((b.minZ() - z0) / h) - 1, nz);
            int k1 = clamp((int) Math.ceil((b.maxZ() - z0) / h) + 1, nz);

            for (int k = k0; k <= k1; k++) {
                double cz0 = z0 + k * h;
                double oz = overlap(cz0, cz0 + h, b.minZ(), b.maxZ());
                if (oz <= 0) {
                    continue;
                }
                for (int j = j0; j <= j1; j++) {
                    double cy0 = y0 + j * h;
                    double oy = overlap(cy0, cy0 + h, b.minY(), b.maxY());
                    if (oy <= 0) {
                        continue;
                    }
                    for (int i = i0; i <= i1; i++) {
                        double cx0 = x0 + i * h;
                        double ox = overlap(cx0, cx0 + h, b.minX(), b.maxX());
                        if (ox <= 0) {
                            continue;
                        }
                        if (ox * oy * oz / cellVol >= FILL_EPSILON) {
                            occ[(k * ny + j) * nx + i] = true;
                        }
                    }
                }
            }
        }

        // Intersect each cell with the visual half-spaces on the original 1/4 block lattice.
        double filledVolume = cellVol * FILL_EPSILON;
        for (HullSolid solid : solids) {
            Box b = solid.bounds();
            int i0 = clamp((int)Math.floor((b.minX()-x0)/h), nx);
            int i1 = clamp((int)Math.ceil((b.maxX()-x0)/h)-1, nx);
            int j0 = clamp((int)Math.floor((b.minY()-y0)/h), ny);
            int j1 = clamp((int)Math.ceil((b.maxY()-y0)/h)-1, ny);
            int k0 = clamp((int)Math.floor((b.minZ()-z0)/h), nz);
            int k1 = clamp((int)Math.ceil((b.maxZ()-z0)/h)-1, nz);
            for (int k=k0; k<=k1; k++) for (int j=j0; j<=j1; j++) for (int i=i0; i<=i1; i++) {
                int cell=(k*ny+j)*nx+i;
                if (!occ[cell]) {
                    var center = new HullSolid.Point(x0+(i+.5)*h,y0+(j+.5)*h,z0+(k+.5)*h);
                    occ[cell] = solid.overlapVolume(center, h) >= filledVolume-1e-12*cellVol;
                }
            }
        }
        return Volume.fromOccupancy(nx, ny, nz, x0, y0, z0, h, occ);
    }

    private static double overlap(double a0, double a1, double b0, double b1) {
        return Math.min(a1, b1) - Math.max(a0, b0);
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }
}
