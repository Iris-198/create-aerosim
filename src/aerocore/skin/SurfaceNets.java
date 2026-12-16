// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

/**
 * Surface nets over a signed distance grid.
 * One vertex per sign-changing cell, one quad per sign-changing axis edge.
 * Produces a closed, manifold quad mesh; a quad becomes two triangles.
 */
public final class SurfaceNets {

    private SurfaceNets() {
    }

    private static final int[][] CORNERS = {
            { 0, 0, 0 }, { 1, 0, 0 }, { 0, 1, 0 }, { 1, 1, 0 },
            { 0, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 1, 1, 1 }
    };

    private static final int[][] EDGES = {
            { 0, 1 }, { 2, 3 }, { 4, 5 }, { 6, 7 },
            { 0, 2 }, { 1, 3 }, { 4, 6 }, { 5, 7 },
            { 0, 4 }, { 1, 5 }, { 2, 6 }, { 3, 7 }
    };

    public static Mesh extract(Volume v, double iso) {
        int nx = v.nx, ny = v.ny, nz = v.nz;
        int cx = nx - 1, cy = ny - 1, cz = nz - 1;
        if (cx <= 0 || cy <= 0 || cz <= 0) {
            return new Mesh();
        }

        int[] cellVertex = new int[cx * cy * cz];
        java.util.Arrays.fill(cellVertex, -1);

        Mesh m = new Mesh();
        double[] val = new double[8];

        for (int k = 0; k < cz; k++) {
            for (int j = 0; j < cy; j++) {
                for (int i = 0; i < cx; i++) {
                    int inside = 0;
                    for (int c = 0; c < 8; c++) {
                        int[] o = CORNERS[c];
                        val[c] = v.sdf[v.idx(i + o[0], j + o[1], k + o[2])];
                        if (val[c] < iso) {
                            inside++;
                        }
                    }
                    if (inside == 0 || inside == 8) {
                        continue;
                    }

                    double sx = 0, sy = 0, sz = 0;
                    int count = 0;
                    for (int[] e : EDGES) {
                        double a = val[e[0]], b = val[e[1]];
                        if ((a < iso) == (b < iso)) {
                            continue;
                        }
                        double t = Math.abs(b - a) < 1e-12 ? 0.5 : (iso - a) / (b - a);
                        int[] ca = CORNERS[e[0]];
                        int[] cb = CORNERS[e[1]];
                        sx += (ca[0] + (cb[0] - ca[0]) * t);
                        sy += (ca[1] + (cb[1] - ca[1]) * t);
                        sz += (ca[2] + (cb[2] - ca[2]) * t);
                        count++;
                    }
                    if (count == 0) {
                        continue;
                    }

                    double x = v.x0 + (i + 0.5 + sx / count) * v.h;
                    double y = v.y0 + (j + 0.5 + sy / count) * v.h;
                    double z = v.z0 + (k + 0.5 + sz / count) * v.h;

                    int id = m.vCount;
                    m.addVertex(x, y, z);
                    cellVertex[(k * cy + j) * cx + i] = id;
                }
            }
        }

        emitQuadsX(v, iso, cx, cy, cz, cellVertex, m);
        emitQuadsY(v, iso, cx, cy, cz, cellVertex, m);
        emitQuadsZ(v, iso, cx, cy, cz, cellVertex, m);

        orient(m, v);
        return m;
    }

    private static void emitQuadsX(Volume v, double iso, int cx, int cy, int cz, int[] cv, Mesh m) {
        for (int k = 1; k < cz; k++) {
            for (int j = 1; j < cy; j++) {
                for (int i = 0; i < cx; i++) {
                    double a = v.sdf[v.idx(i, j, k)];
                    double b = v.sdf[v.idx(i + 1, j, k)];
                    if ((a < iso) == (b < iso)) {
                        continue;
                    }
                    int q0 = cv[(k * cy + j) * cx + i];
                    int q1 = cv[((k) * cy + (j - 1)) * cx + i];
                    int q2 = cv[((k - 1) * cy + (j - 1)) * cx + i];
                    int q3 = cv[((k - 1) * cy + j) * cx + i];
                    quad(m, q0, q1, q2, q3);
                }
            }
        }
    }

    private static void emitQuadsY(Volume v, double iso, int cx, int cy, int cz, int[] cv, Mesh m) {
        for (int k = 1; k < cz; k++) {
            for (int j = 0; j < cy; j++) {
                for (int i = 1; i < cx; i++) {
                    double a = v.sdf[v.idx(i, j, k)];
                    double b = v.sdf[v.idx(i, j + 1, k)];
                    if ((a < iso) == (b < iso)) {
                        continue;
                    }
                    int q0 = cv[(k * cy + j) * cx + i];
                    int q1 = cv[((k - 1) * cy + j) * cx + i];
                    int q2 = cv[((k - 1) * cy + j) * cx + (i - 1)];
                    int q3 = cv[(k * cy + j) * cx + (i - 1)];
                    quad(m, q0, q1, q2, q3);
                }
            }
        }
    }

    private static void emitQuadsZ(Volume v, double iso, int cx, int cy, int cz, int[] cv, Mesh m) {
        for (int k = 0; k < cz; k++) {
            for (int j = 1; j < cy; j++) {
                for (int i = 1; i < cx; i++) {
                    double a = v.sdf[v.idx(i, j, k)];
                    double b = v.sdf[v.idx(i, j, k + 1)];
                    if ((a < iso) == (b < iso)) {
                        continue;
                    }
                    int q0 = cv[(k * cy + j) * cx + i];
                    int q1 = cv[(k * cy + j) * cx + (i - 1)];
                    int q2 = cv[(k * cy + (j - 1)) * cx + (i - 1)];
                    int q3 = cv[(k * cy + (j - 1)) * cx + i];
                    quad(m, q0, q1, q2, q3);
                }
            }
        }
    }

    private static void quad(Mesh m, int a, int b, int c, int d) {
        if (a < 0 || b < 0 || c < 0 || d < 0) {
            return;
        }
        m.addQuad(a, b, c, d);
    }

    private static void orient(Mesh m, Volume v) {
        for (int q = 0; q < m.qCount; q++) {
            int i = q * 4;
            int a = m.quad[i], b = m.quad[i + 1], c = m.quad[i + 2], d = m.quad[i + 3];
            double nx = (m.py[a] - m.py[c]) * (m.pz[b] - m.pz[d]) - (m.pz[a] - m.pz[c]) * (m.py[b] - m.py[d]);
            double ny = (m.pz[a] - m.pz[c]) * (m.px[b] - m.px[d]) - (m.px[a] - m.px[c]) * (m.pz[b] - m.pz[d]);
            double nz = (m.px[a] - m.px[c]) * (m.py[b] - m.py[d]) - (m.py[a] - m.py[c]) * (m.px[b] - m.px[d]);
            double[] gradient = v.sdfGradient((m.px[a] + m.px[b] + m.px[c] + m.px[d]) / 4,
                    (m.py[a] + m.py[b] + m.py[c] + m.py[d]) / 4,
                    (m.pz[a] + m.pz[b] + m.pz[c] + m.pz[d]) / 4);
            if (nx * gradient[0] + ny * gradient[1] + nz * gradient[2] < 0) {
                m.quad[i + 1] = d; m.quad[i + 3] = b;
            }
        }
        m.rebuildTriangles();
    }
}
