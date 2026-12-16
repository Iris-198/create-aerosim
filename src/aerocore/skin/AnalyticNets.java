// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

/**
 * Surface nets over a signed distance grid.
 * One vertex per sign-changing cell, one quad per sign-changing axis edge.
 * Produces a closed, manifold quad mesh; a quad becomes two triangles.
 */
final class AnalyticNets {

    private AnalyticNets() {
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

    public static Mesh extract(Volume v, double iso, double[][] coordinates) {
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

                    double x = coordinates[0][i] + sx/count*(coordinates[0][i+1]-coordinates[0][i]);
                    double y = coordinates[1][j] + sy/count*(coordinates[1][j+1]-coordinates[1][j]);
                    double z = coordinates[2][k] + sz/count*(coordinates[2][k+1]-coordinates[2][k]);

                    int id = m.vCount;
                    m.addVertex(x, y, z);
                    cellVertex[(k * cy + j) * cx + i] = id;
                }
            }
        }

        emitQuadsX(v, iso, cx, cy, cz, cellVertex, m);
        emitQuadsY(v, iso, cx, cy, cz, cellVertex, m);
        emitQuadsZ(v, iso, cx, cy, cz, cellVertex, m);

        // Sign on each grid edge defines the outward winding independently of metric.
        for(int q=0;q<m.qCount;q++){
            int off=q*4,a=m.quad[off],b=m.quad[off+1],c=m.quad[off+2];
            double x=(m.px[a]+m.px[b]+m.px[c])/3,y=(m.py[a]+m.py[b]+m.py[c])/3,z=(m.pz[a]+m.pz[b]+m.pz[c])/3;
            double normalX=(m.py[b]-m.py[a])*(m.pz[c]-m.pz[a])-(m.pz[b]-m.pz[a])*(m.py[c]-m.py[a]);
            double normalY=(m.pz[b]-m.pz[a])*(m.px[c]-m.px[a])-(m.px[b]-m.px[a])*(m.pz[c]-m.pz[a]);
            double normalZ=(m.px[b]-m.px[a])*(m.py[c]-m.py[a])-(m.py[b]-m.py[a])*(m.px[c]-m.px[a]);
            double e=1e-5;double gx=sample(v,coordinates,x+e,y,z)-sample(v,coordinates,x-e,y,z),gy=sample(v,coordinates,x,y+e,z)-sample(v,coordinates,x,y-e,z),gz=sample(v,coordinates,x,y,z+e)-sample(v,coordinates,x,y,z-e);
            if(normalX*gx+normalY*gy+normalZ*gz<0){int d=m.quad[off+3];m.quad[off+3]=b;m.quad[off+1]=d;}
        }
        m.rebuildTriangles();
        return m;
    }

    private static double sample(Volume v,double[][] c,double x,double y,double z){
        double[] p={x,y,z},t=new double[3];int[] lo=new int[3];
        for(int axis=0;axis<3;axis++){int k=java.util.Arrays.binarySearch(c[axis],p[axis]);if(k<0)k=-k-2;k=Math.max(0,Math.min(c[axis].length-2,k));lo[axis]=k;t[axis]=Math.clamp((p[axis]-c[axis][k])/(c[axis][k+1]-c[axis][k]),0,1);}
        double sum=0;for(int a=0;a<8;a++){int i=a&1,j=(a>>1)&1,k=(a>>2)&1;sum+=v.sdf[v.idx(lo[0]+i,lo[1]+j,lo[2]+k)]*(i==0?1-t[0]:t[0])*(j==0?1-t[1]:t[1])*(k==0?1-t[2]:t[2]);}return sum;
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

}
