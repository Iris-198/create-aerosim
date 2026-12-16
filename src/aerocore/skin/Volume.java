// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

/**
 * Voxel occupancy of a block body plus its signed distance field.
 * Coordinates stay in model units; h is the cell size in those units.
 */
public final class Volume {

    public final int nx, ny, nz;
    public final double x0, y0, z0, h;
    public final boolean[] solid;
    public float[] sdf;

    Volume(int nx, int ny, int nz, double x0, double y0, double z0, double h) {
        this.nx = nx;
        this.ny = ny;
        this.nz = nz;
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.h = h;
        this.solid = new boolean[nx * ny * nz];
    }

    public int idx(int x, int y, int z) {
        return (z * ny + y) * nx + x;
    }

    public boolean solidAt(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz) {
            return false;
        }
        return solid[idx(x, y, z)];
    }

    public double centerX(int x) {
        return x0 + (x + 0.5) * h;
    }

    public double centerY(int y) {
        return y0 + (y + 0.5) * h;
    }

    public double centerZ(int z) {
        return z0 + (z + 0.5) * h;
    }

    /** Trilinear sample of the signed distance (model units, negative inside). */
    public double sampleSdf(double x, double y, double z) {
        double fx = (x - x0) / h - 0.5;
        double fy = (y - y0) / h - 0.5;
        double fz = (z - z0) / h - 0.5;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fy), k = (int) Math.floor(fz);
        double tx = fx - i, ty = fy - j, tz = fz - k;
        double c000 = sdfAt(i, j, k), c100 = sdfAt(i + 1, j, k);
        double c010 = sdfAt(i, j + 1, k), c110 = sdfAt(i + 1, j + 1, k);
        double c001 = sdfAt(i, j, k + 1), c101 = sdfAt(i + 1, j, k + 1);
        double c011 = sdfAt(i, j + 1, k + 1), c111 = sdfAt(i + 1, j + 1, k + 1);
        double c00 = c000 + (c100 - c000) * tx;
        double c10 = c010 + (c110 - c010) * tx;
        double c01 = c001 + (c101 - c001) * tx;
        double c11 = c011 + (c111 - c011) * tx;
        double c0 = c00 + (c10 - c00) * ty;
        double c1 = c01 + (c11 - c01) * ty;
        return c0 + (c1 - c0) * tz;
    }

    public double[] sdfGradient(double x, double y, double z) {
        double e = h * 0.5;
        double gx = sampleSdf(x + e, y, z) - sampleSdf(x - e, y, z);
        double gy = sampleSdf(x, y + e, z) - sampleSdf(x, y - e, z);
        double gz = sampleSdf(x, y, z + e) - sampleSdf(x, y, z - e);
        double len = Math.sqrt(gx * gx + gy * gy + gz * gz);
        if (len < 1e-9) {
            return new double[] { 0, 1, 0 };
        }
        return new double[] { gx / len, gy / len, gz / len };
    }

    private double sdfAt(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz) {
            return h * 4;
        }
        return sdf[idx(x, y, z)];
    }

    /** Build a signed distance volume directly from an occupancy mask. */
    public static Volume fromOccupancy(int nx, int ny, int nz,
                                       double x0, double y0, double z0, double h,
                                       boolean[] occupancy) {
        Volume v = new Volume(nx, ny, nz, x0, y0, z0, h);
        System.arraycopy(occupancy, 0, v.solid, 0, Math.min(occupancy.length, v.solid.length));

        boolean[] surface = new boolean[v.solid.length];
        for (int k = 0; k < nz; k++) {
            for (int j = 0; j < ny; j++) {
                for (int i = 0; i < nx; i++) {
                    if (!v.solid[v.idx(i, j, k)]) {
                        continue;
                    }
                    boolean border = i == 0 || j == 0 || k == 0 || i == nx - 1 || j == ny - 1 || k == nz - 1
                            || !v.solidAt(i + 1, j, k) || !v.solidAt(i - 1, j, k)
                            || !v.solidAt(i, j + 1, k) || !v.solidAt(i, j - 1, k)
                            || !v.solidAt(i, j, k + 1) || !v.solidAt(i, j, k - 1);
                    if (border) {
                        surface[v.idx(i, j, k)] = true;
                    }
                }
            }
        }
        v.buildSdf(surface);
        return v;
    }

    /** Rasterise a triangle mesh into a solid occupancy grid, then build the SDF. */
    public static Volume fromMesh(Mesh m, double h, int pad) {
        double[] b = m.bounds();
        double minX = b[0] - pad * h, minY = b[1] - pad * h, minZ = b[2] - pad * h;
        double maxX = b[3] + pad * h, maxY = b[4] + pad * h, maxZ = b[5] + pad * h;
        int nx = Math.max(4, (int) Math.ceil((maxX - minX) / h));
        int ny = Math.max(4, (int) Math.ceil((maxY - minY) / h));
        int nz = Math.max(4, (int) Math.ceil((maxZ - minZ) / h));

        Volume v = new Volume(nx, ny, nz, minX, minY, minZ, h);
        boolean[] surface = new boolean[nx * ny * nz];
        v.markSurface(m, surface);
        v.floodOutside(surface);
        v.buildSdf(surface);
        return v;
    }

    private void markSurface(Mesh m, boolean[] surface) {
        double radius = h * 0.866;
        for (int t = 0; t < m.tCount; t++) {
            int a = m.tri[t * 3], bb = m.tri[t * 3 + 1], c = m.tri[t * 3 + 2];
            double ax = m.px[a], ay = m.py[a], az = m.pz[a];
            double bx = m.px[bb], by = m.py[bb], bz = m.pz[bb];
            double cx = m.px[c], cy = m.py[c], cz = m.pz[c];

            int i0 = clamp((int) Math.floor((Math.min(ax, Math.min(bx, cx)) - radius - x0) / h), nx);
            int i1 = clamp((int) Math.floor((Math.max(ax, Math.max(bx, cx)) + radius - x0) / h), nx);
            int j0 = clamp((int) Math.floor((Math.min(ay, Math.min(by, cy)) - radius - y0) / h), ny);
            int j1 = clamp((int) Math.floor((Math.max(ay, Math.max(by, cy)) + radius - y0) / h), ny);
            int k0 = clamp((int) Math.floor((Math.min(az, Math.min(bz, cz)) - radius - z0) / h), nz);
            int k1 = clamp((int) Math.floor((Math.max(az, Math.max(bz, cz)) + radius - z0) / h), nz);

            for (int k = k0; k <= k1; k++) {
                for (int j = j0; j <= j1; j++) {
                    for (int i = i0; i <= i1; i++) {
                        double d = pointTriangleDistance(centerX(i), centerY(j), centerZ(k),
                                ax, ay, az, bx, by, bz, cx, cy, cz);
                        if (d <= radius) {
                            surface[idx(i, j, k)] = true;
                        }
                    }
                }
            }
        }
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    private void floodOutside(boolean[] surface) {
        boolean[] outside = new boolean[solid.length];
        int[] queue = new int[solid.length];
        int head = 0, tail = 0;

        for (int k = 0; k < nz; k++) {
            for (int j = 0; j < ny; j++) {
                for (int i = 0; i < nx; i++) {
                    boolean edge = i == 0 || j == 0 || k == 0 || i == nx - 1 || j == ny - 1 || k == nz - 1;
                    if (edge) {
                        int id = idx(i, j, k);
                        if (!surface[id] && !outside[id]) {
                            outside[id] = true;
                            queue[tail++] = id;
                        }
                    }
                }
            }
        }

        int[] dxs = { 1, -1, 0, 0, 0, 0 };
        int[] dys = { 0, 0, 1, -1, 0, 0 };
        int[] dzs = { 0, 0, 0, 0, 1, -1 };

        while (head < tail) {
            int id = queue[head++];
            int i = id % nx;
            int j = (id / nx) % ny;
            int k = id / (nx * ny);
            for (int d = 0; d < 6; d++) {
                int ni = i + dxs[d], nj = j + dys[d], nk = k + dzs[d];
                if (ni < 0 || nj < 0 || nk < 0 || ni >= nx || nj >= ny || nk >= nz) {
                    continue;
                }
                int nid = idx(ni, nj, nk);
                if (outside[nid] || surface[nid]) {
                    continue;
                }
                outside[nid] = true;
                queue[tail++] = nid;
            }
        }

        int interior = 0;
        for (int i = 0; i < solid.length; i++) {
            solid[i] = !outside[i];
            if (solid[i]) {
                interior++;
            }
        }
        if (interior == 0) {
            throw new IllegalStateException("voxelisation produced an empty body");
        }
    }

    public void buildSdfPublic(boolean[] surface) {
        buildSdf(surface);
    }

    private void buildSdf(boolean[] surface) {
        // Exact separable squared-Euclidean distance transform. Unlike a pair
        // of directional chamfer sweeps, the result has no scan-direction bias.
        sdf = new float[solid.length];
        for (int i = 0; i < sdf.length; i++) {
            sdf[i] = surface[i] ? 0 : Float.POSITIVE_INFINITY;
        }
        int longest = Math.max(nx, Math.max(ny, nz));
        float[] input = new float[longest], output = new float[longest];
        int[] sites = new int[longest];
        double[] breaks = new double[longest + 1];
        for (int k = 0; k < nz; k++) {
            for (int j = 0; j < ny; j++) {
                for (int i = 0; i < nx; i++) input[i] = sdf[idx(i, j, k)];
                transformLine(input, output, nx, sites, breaks);
                for (int i = 0; i < nx; i++) sdf[idx(i, j, k)] = output[i];
            }
        }
        for (int k = 0; k < nz; k++) {
            for (int i = 0; i < nx; i++) {
                for (int j = 0; j < ny; j++) input[j] = sdf[idx(i, j, k)];
                transformLine(input, output, ny, sites, breaks);
                for (int j = 0; j < ny; j++) sdf[idx(i, j, k)] = output[j];
            }
        }
        for (int j = 0; j < ny; j++) {
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) input[k] = sdf[idx(i, j, k)];
                transformLine(input, output, nz, sites, breaks);
                for (int k = 0; k < nz; k++) sdf[idx(i, j, k)] = output[k];
            }
        }
        for (int i = 0; i < sdf.length; i++) {
            double distance = Float.isFinite(sdf[i]) ? Math.sqrt(sdf[i]) * h : h * 1e6;
            sdf[i] = (float) (solid[i] ? -(distance + h * 0.5) : Math.max(0, distance - h * 0.5));
        }
    }

    private static void transformLine(float[] input, float[] output, int count, int[] sites, double[] breaks) {
        int last = -1;
        for (int q = 0; q < count; q++) {
            if (!Float.isFinite(input[q])) continue;
            double intersection = Double.NEGATIVE_INFINITY;
            while (last >= 0) {
                int p = sites[last];
                intersection = ((double) input[q] + (double) q * q - input[p] - (double) p * p) / (2.0 * (q - p));
                if (intersection > breaks[last]) break;
                last--;
            }
            last++;
            sites[last] = q;
            breaks[last] = last == 0 ? Double.NEGATIVE_INFINITY : intersection;
            breaks[last + 1] = Double.POSITIVE_INFINITY;
        }
        if (last < 0) {
            java.util.Arrays.fill(output, 0, count, Float.POSITIVE_INFINITY);
            return;
        }
        int envelope = 0;
        for (int q = 0; q < count; q++) {
            while (envelope < last && breaks[envelope + 1] < q) envelope++;
            double delta = q - sites[envelope];
            output[q] = (float) (delta * delta + input[sites[envelope]]);
        }
    }

    /** Squared distance from point p to triangle abc. */
    public static double pointTriangleDistance(double px, double py, double pz,
                                               double ax, double ay, double az,
                                               double bx, double by, double bz,
                                               double cx, double cy, double cz) {
        double abx = bx - ax, aby = by - ay, abz = bz - az;
        double acx = cx - ax, acy = cy - ay, acz = cz - az;
        double apx = px - ax, apy = py - ay, apz = pz - az;

        double d1 = abx * apx + aby * apy + abz * apz;
        double d2 = acx * apx + acy * apy + acz * apz;
        if (d1 <= 0 && d2 <= 0) {
            return Math.sqrt(apx * apx + apy * apy + apz * apz);
        }

        double bpx = px - bx, bpy = py - by, bpz = pz - bz;
        double d3 = abx * bpx + aby * bpy + abz * bpz;
        double d4 = acx * bpx + acy * bpy + acz * bpz;
        if (d3 >= 0 && d4 <= d3) {
            return Math.sqrt(bpx * bpx + bpy * bpy + bpz * bpz);
        }

        double vc = d1 * d4 - d3 * d2;
        if (vc <= 0 && d1 >= 0 && d3 <= 0) {
            double v = d1 / (d1 - d3);
            double qx = ax + v * abx, qy = ay + v * aby, qz = az + v * abz;
            return Math.sqrt(sq(px - qx) + sq(py - qy) + sq(pz - qz));
        }

        double cpx = px - cx, cpy = py - cy, cpz = pz - cz;
        double d5 = abx * cpx + aby * cpy + abz * cpz;
        double d6 = acx * cpx + acy * cpy + acz * cpz;
        if (d6 >= 0 && d5 <= d6) {
            return Math.sqrt(cpx * cpx + cpy * cpy + cpz * cpz);
        }

        double vb = d5 * d2 - d1 * d6;
        if (vb <= 0 && d2 >= 0 && d6 <= 0) {
            double w = d2 / (d2 - d6);
            double qx = ax + w * acx, qy = ay + w * acy, qz = az + w * acz;
            return Math.sqrt(sq(px - qx) + sq(py - qy) + sq(pz - qz));
        }

        double va = d3 * d6 - d5 * d4;
        if (va <= 0 && (d4 - d3) >= 0 && (d5 - d6) >= 0) {
            double w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            double qx = bx + w * (cx - bx), qy = by + w * (cy - by), qz = bz + w * (cz - bz);
            return Math.sqrt(sq(px - qx) + sq(py - qy) + sq(pz - qz));
        }

        double denom = 1.0 / (va + vb + vc);
        double v = vb * denom;
        double w = vc * denom;
        double qx = ax + abx * v + acx * w;
        double qy = ay + aby * v + acy * w;
        double qz = az + abz * v + acz * w;
        return Math.sqrt(sq(px - qx) + sq(py - qy) + sq(pz - qz));
    }

    private static double sq(double v) {
        return v * v;
    }
}
