// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import java.util.HashMap;
import java.util.Map;

/**
 * Block body -> smooth skin.
 *   refine occupancy -> marching tetrahedra -> Taubin smoothing -> SDF projection
 */
public final class Skin {

    private Skin() {
    }

    /** Nearest-neighbour upsample of a coarse occupancy into a finer SDF grid. */
    public static Volume refine(Volume coarse, double fineH) {
        double pad = 4 * fineH;
        double minX = coarse.x0 - pad, minY = coarse.y0 - pad, minZ = coarse.z0 - pad;
        double maxX = coarse.x0 + coarse.nx * coarse.h + pad;
        double maxY = coarse.y0 + coarse.ny * coarse.h + pad;
        double maxZ = coarse.z0 + coarse.nz * coarse.h + pad;

        int nx = (int) Math.ceil((maxX - minX) / fineH);
        int ny = (int) Math.ceil((maxY - minY) / fineH);
        int nz = (int) Math.ceil((maxZ - minZ) / fineH);

        minX = (coarse.x0 * 2 + coarse.nx * coarse.h - nx * fineH) * 0.5;
        minY = (coarse.y0 * 2 + coarse.ny * coarse.h - ny * fineH) * 0.5;
        minZ = (coarse.z0 * 2 + coarse.nz * coarse.h - nz * fineH) * 0.5;

        Volume fine = new Volume(nx, ny, nz, minX, minY, minZ, fineH);
        boolean[] surface = new boolean[nx * ny * nz];

        for (int k = 0; k < nz; k++) {
            for (int j = 0; j < ny; j++) {
                for (int i = 0; i < nx; i++) {
                    double x = fine.centerX(i), y = fine.centerY(j), z = fine.centerZ(k);
                    int ci = (int) Math.floor((x - coarse.x0) / coarse.h);
                    int cj = (int) Math.floor((y - coarse.y0) / coarse.h);
                    int ck = (int) Math.floor((z - coarse.z0) / coarse.h);
                    boolean occupied = coarse.sampleSdf(x, y, z) < 0;
                    if (fineH > coarse.h) {
                        int x1 = (int) Math.floor((x - fineH * 0.5 - coarse.x0) / coarse.h);
                        int y1 = (int) Math.floor((y - fineH * 0.5 - coarse.y0) / coarse.h);
                        int z1 = (int) Math.floor((z - fineH * 0.5 - coarse.z0) / coarse.h);
                        int x2 = (int) Math.ceil((x + fineH * 0.5 - coarse.x0) / coarse.h) - 1;
                        int y2 = (int) Math.ceil((y + fineH * 0.5 - coarse.y0) / coarse.h) - 1;
                        int z2 = (int) Math.ceil((z + fineH * 0.5 - coarse.z0) / coarse.h) - 1;
                        for (int zz = z1; zz <= z2 && !occupied; zz++) {
                            for (int yy = y1; yy <= y2 && !occupied; yy++) {
                                for (int xx = x1; xx <= x2 && !occupied; xx++) {
                                    occupied = coarse.solidAt(xx, yy, zz);
                                }
                            }
                        }
                    }
                    fine.solid[fine.idx(i, j, k)] = occupied;
                }
            }
        }

        for (int k = 0; k < nz; k++) {
            for (int j = 0; j < ny; j++) {
                for (int i = 0; i < nx; i++) {
                    int id = fine.idx(i, j, k);
                    if (!fine.solid[id]) {
                        continue;
                    }
                    boolean border = i == 0 || j == 0 || k == 0 || i == nx - 1 || j == ny - 1 || k == nz - 1
                            || !fine.solidAt(i + 1, j, k) || !fine.solidAt(i - 1, j, k)
                            || !fine.solidAt(i, j + 1, k) || !fine.solidAt(i, j - 1, k)
                            || !fine.solidAt(i, j, k + 1) || !fine.solidAt(i, j, k - 1);
                    if (border) {
                        surface[id] = true;
                    }
                }
            }
        }

        fine.buildSdfPublic(surface);
        return fine;
    }

    /** Marching tetrahedra over the SDF; produces a closed, consistently wound mesh. */
    public static Mesh marchingTets(Volume v, double iso) {
        Mesh m = new Mesh();
        Map<Long, Integer> weld = new HashMap<>(1 << 14);

        int[] corner = new int[8];
        double[] val = new double[8];

        for (int k = 0; k < v.nz - 1; k++) {
            for (int j = 0; j < v.ny - 1; j++) {
                for (int i = 0; i < v.nx - 1; i++) {
                    for (int c = 0; c < 8; c++) {
                        int dx = c & 1, dy = (c >> 1) & 1, dz = (c >> 2) & 1;
                        corner[c] = v.idx(i + dx, j + dy, k + dz);
                        val[c] = v.sdf[corner[c]];
                    }
                    for (int[] tet : TETS) {
                        emitTet(m, weld, v, i, j, k, tet, val, iso);
                    }
                }
            }
        }
        orientOutward(m, v);
        return m;
    }

    private static final int[][] TETS = {
            { 0, 1, 3, 7 }, { 0, 3, 2, 7 }, { 0, 2, 6, 7 },
            { 0, 6, 4, 7 }, { 0, 4, 5, 7 }, { 0, 5, 1, 7 }
    };

    private static final int[] TET_EDGES = { 0, 1, 0, 2, 0, 3, 1, 2, 1, 3, 2, 3 };

    private static void emitTet(Mesh m, Map<Long, Integer> weld, Volume v,
                                int ci, int cj, int ck, int[] tet, double[] val, double iso) {
        boolean[] in = new boolean[4];
        int insideCount = 0;
        for (int t = 0; t < 4; t++) {
            in[t] = val[tet[t]] < iso;
            if (in[t]) {
                insideCount++;
            }
        }
        if (insideCount == 0 || insideCount == 4) {
            return;
        }

        int[] pts = new int[4];
        int pc = 0;
        for (int e = 0; e < TET_EDGES.length; e += 2) {
            int a = TET_EDGES[e], b = TET_EDGES[e + 1];
            if (in[a] == in[b]) {
                continue;
            }
            if (pc >= 4) {
                break;
            }
            pts[pc++] = edgeVertex(m, weld, v, ci, cj, ck, tet[a], tet[b], val, iso);
        }
        if (pc < 3) {
            return;
        }
        if (pc == 3) {
            m.addTri(pts[0], pts[1], pts[2]);
        } else {
            m.addTri(pts[0], pts[1], pts[2]);
            m.addTri(pts[0], pts[2], pts[3]);
        }
    }

    private static int edgeVertex(Mesh m, Map<Long, Integer> weld, Volume v,
                                  int ci, int cj, int ck, int a, int b, double[] val, double iso) {
        int ax = a & 1, ay = (a >> 1) & 1, az = (a >> 2) & 1;
        int bx = b & 1, by = (b >> 1) & 1, bz = (b >> 2) & 1;
        double va = val[a], vb = val[b];
        double t = Math.abs(vb - va) < 1e-12 ? 0.5 : (iso - va) / (vb - va);
        t = Math.max(0.0, Math.min(1.0, t));

        double x = v.x0 + (ci + 0.5 + ax + (bx - ax) * t) * v.h;
        double y = v.y0 + (cj + 0.5 + ay + (by - ay) * t) * v.h;
        double z = v.z0 + (ck + 0.5 + az + (bz - az) * t) * v.h;

        long key = quantKey(x, y, z);
        Integer existing = weld.get(key);
        if (existing != null) {
            return existing;
        }
        int id = m.vCount;
        m.addVertex(x, y, z);
        weld.put(key, id);
        return id;
    }

    private static long quantKey(double x, double y, double z) {
        long ix = Math.round(x * 10000.0);
        long iy = Math.round(y * 10000.0);
        long iz = Math.round(z * 10000.0);
        return (ix & 0x1FFFFF) | ((iy & 0x1FFFFF) << 21) | ((iz & 0x1FFFFF) << 42);
    }

    /** Flip triangles so their normals point toward increasing SDF. */
    private static void orientOutward(Mesh m, Volume v) {
        for (int t = 0; t < m.tCount; t++) {
            int a = m.tri[t * 3], b = m.tri[t * 3 + 1], c = m.tri[t * 3 + 2];
            double e1x = m.px[b] - m.px[a], e1y = m.py[b] - m.py[a], e1z = m.pz[b] - m.pz[a];
            double e2x = m.px[c] - m.px[a], e2y = m.py[c] - m.py[a], e2z = m.pz[c] - m.pz[a];
            double nx = e1y * e2z - e1z * e2y;
            double ny = e1z * e2x - e1x * e2z;
            double nz = e1x * e2y - e1y * e2x;

            double cx = (m.px[a] + m.px[b] + m.px[c]) / 3.0;
            double cy = (m.py[a] + m.py[b] + m.py[c]) / 3.0;
            double cz = (m.pz[a] + m.pz[b] + m.pz[c]) / 3.0;
            double[] g = v.sdfGradient(cx, cy, cz);

            if (nx * g[0] + ny * g[1] + nz * g[2] < 0) {
                m.tri[t * 3 + 1] = c;
                m.tri[t * 3 + 2] = b;
            }
        }
    }

    /** Taubin smoothing: lambda/mu pair keeps the volume while removing stair steps. */
    public static void taubin(Mesh m, int iterations, double lambda, double mu) {
        int[][] adj = adjacency(m);
        for (int it = 0; it < iterations; it++) {
            laplacian(m, adj, lambda);
            laplacian(m, adj, mu);
        }
    }

    private static void laplacian(Mesh m, int[][] adj, double factor) {
        double[] nx = new double[m.vCount];
        double[] ny = new double[m.vCount];
        double[] nz = new double[m.vCount];
        for (int i = 0; i < m.vCount; i++) {
            int[] nb = adj[i];
            if (nb.length == 0) {
                nx[i] = m.px[i];
                ny[i] = m.py[i];
                nz[i] = m.pz[i];
                continue;
            }
            double sx = 0, sy = 0, sz = 0;
            for (int n : nb) {
                sx += m.px[n];
                sy += m.py[n];
                sz += m.pz[n];
            }
            sx /= nb.length;
            sy /= nb.length;
            sz /= nb.length;
            nx[i] = m.px[i] + factor * (sx - m.px[i]);
            ny[i] = m.py[i] + factor * (sy - m.py[i]);
            nz[i] = m.pz[i] + factor * (sz - m.pz[i]);
        }
        System.arraycopy(nx, 0, m.px, 0, m.vCount);
        System.arraycopy(ny, 0, m.py, 0, m.vCount);
        System.arraycopy(nz, 0, m.pz, 0, m.vCount);
    }

    private static int[][] adjacency(Mesh m) {
        @SuppressWarnings("unchecked")
        java.util.Set<Integer>[] neighbours = new java.util.Set[m.vCount];
        for (int i = 0; i < m.vCount; i++) neighbours[i] = new java.util.TreeSet<>();
        int faceSize = m.qCount > 0 ? 4 : 3;
        int count = m.qCount > 0 ? m.qCount : m.tCount;
        int[] indices = m.qCount > 0 ? m.quad : m.tri;
        for (int face = 0; face < count; face++) {
            for (int i = 0; i < faceSize; i++) {
                int a = indices[face * faceSize + i], b = indices[face * faceSize + (i + 1) % faceSize];
                if (a != b) { neighbours[a].add(b); neighbours[b].add(a); }
            }
        }
        int[][] result = new int[m.vCount][];
        for (int i = 0; i < m.vCount; i++) result[i] = neighbours[i].stream().mapToInt(Integer::intValue).toArray();
        return result;
    }

    /** Push every vertex that sits inside the body out to the clearance offset. */
    public static void projectOutside(Mesh m, Volume v, double clearance) {
        for (int i = 0; i < m.vCount; i++) {
            double d = v.sampleSdf(m.px[i], m.py[i], m.pz[i]);
            if (d >= clearance) {
                continue;
            }
            double[] g = v.sdfGradient(m.px[i], m.py[i], m.pz[i]);
            double push = clearance - d;
            m.px[i] += g[0] * push;
            m.py[i] += g[1] * push;
            m.pz[i] += g[2] * push;
        }
    }

    /** Full pipeline at a fixed fine resolution. */
    /** Smoothing beyond this eats thin protrusions such as stairs and fins. */
    public static final int MAX_SMOOTH = 10;

    public static Mesh fit(Volume coarse, double fineH, int smoothIterations, double clearance) {
        Volume fine = refine(coarse, fineH);
        Mesh m = SurfaceNets.extract(fine, 0.0);
        taubin(m, Math.min(smoothIterations, MAX_SMOOTH), 0.5, -0.53);
        projectOutside(m, fine, clearance);
        return m;
    }

    /** Pick the finest resolution whose triangle count stays within budget. */
    public static Mesh fitWithBudget(Volume coarse, double budget, int smoothIterations,
                                     double clearance, double[] usedH) {
        double length = Math.max(coarse.nx, Math.max(coarse.ny, coarse.nz)) * coarse.h;
        double[] fractions = { 0.200, 0.160, 0.120, 0.100, 0.080, 0.060, 0.045, 0.034, 0.026, 0.020, 0.015, 0.011 };

        Mesh best = null;
        for (double f : fractions) {
            double h = length * f;
            Mesh m = fit(coarse, h, smoothIterations, clearance);
            if (m.tCount == 0) {
                continue;
            }
            if (m.tCount > budget) {
                break;
            }
            best = m;
            usedH[0] = h;
        }
        if (best == null) {
            for (int i = 0; i < fractions.length; i++) {
                double h = length * fractions[i];
                Mesh m = fit(coarse, h, smoothIterations, clearance);
                if (m.tCount > 0 && m.tCount <= budget) {
                    best = m;
                    usedH[0] = h;
                    break;
                }
            }
        }
        return best;
    }
}

