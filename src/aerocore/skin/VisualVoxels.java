// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.skin.BlockVolume.Box;
import aerocore.skin.HullSolid.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** Fine, block-local voxelization of closed visual surfaces. */
public final class VisualVoxels {
    private static final int CELLS_PER_BLOCK = 32;
    private static final double H = 1.0 / CELLS_PER_BLOCK;

    public record Triangle(Point a, Point b, Point c) { }
    public record Geometry(List<Box> boxes, List<HullSolid> solids, int patches) {
        public boolean isEmpty() { return boxes.isEmpty() && solids.isEmpty(); }
    }
    private record Crossing(double x, int sign) { }
    private record Edge(Point from, Point to) { }
    private record Plane(long x,long y,long z,long offset) { }

    private VisualVoxels() { }

    public static Geometry geometry(List<Triangle> triangles) {
        List<Box> voxels = rasterize(triangles);
        int patches = patchCount(triangles);
        if (voxels.isEmpty() || triangles.size() > 128) return new Geometry(voxels, List.of(),patches);
        var edges = new HashMap<Edge, Integer>();
        var faces = new ArrayList<List<Point>>();
        for (Triangle triangle : triangles) {
            Point a = triangle.a, b = triangle.b, c = triangle.c;
            Point cross = b.minus(a).cross(c.minus(a));
            if (cross.dot(cross) <= 1e-16) continue;
            faces.add(List.of(a, b, c));
            balance(edges, a, b);
            balance(edges, b, c);
            balance(edges, c, a);
        }
        if (!edges.isEmpty() || faces.size() < 4) return new Geometry(voxels, List.of(),patches);
        HullSolid solid = HullSolid.fromPolygons(faces);
        for (Point p : solid.vertices) if (solid.planeDistance(p) > 1e-6) return new Geometry(voxels, List.of(),patches);
        // Only recover a continuous plane from a sealed convex mesh. Voxel error is one cell.
        for (Box b : voxels) {
            Point centre = new Point((b.minX()+b.maxX())*.5, (b.minY()+b.maxY())*.5, (b.minZ()+b.maxZ())*.5);
            if (solid.planeDistance(centre) > H) return new Geometry(voxels, List.of(),patches);
        }
        if (solid.faces.stream().allMatch(f -> Math.abs(f.normal().x())+Math.abs(f.normal().y())+Math.abs(f.normal().z()) < 1+1e-8)) {
            return new Geometry(List.of(solid.bounds()), List.of(),6);
        }
        return new Geometry(List.of(), List.of(solid),solid.planeCount());
    }

    private static int patchCount(List<Triangle> triangles){
        var edges = new HashMap<Plane,HashMap<Edge,Integer>>();
        int[] parents=new int[triangles.size()];
        java.util.Arrays.fill(parents,-1);
        int patches=0;
        for(int i=0;i<triangles.size();i++){
            Triangle t=triangles.get(i);
            Point normal=t.b.minus(t.a).cross(t.c.minus(t.a));
            double length=Math.sqrt(normal.dot(normal));
            if(length<1e-8)continue;
            normal=normal.scale(1/length);
            Plane plane=new Plane(q(normal.x()),q(normal.y()),q(normal.z()),q(normal.dot(t.a)));
            var group=edges.computeIfAbsent(plane,key->new HashMap<>());
            parents[i]=i;
            patches++;
            for(Edge edge:List.of(new Edge(t.a,t.b),new Edge(t.b,t.c),new Edge(t.c,t.a))){
                Integer old=group.get(new Edge(edge.to,edge.from));
                if(old!=null){
                    int a=root(parents,old),b=root(parents,i);
                    if(a!=b){parents[b]=a;patches--;}
                }
                group.putIfAbsent(edge,i);
            }
        }
        return patches;
    }
    private static long q(double d){return Math.round(d*1e6);}
    private static int root(int[] parents,int i){
        while(parents[i]!=i){parents[i]=parents[parents[i]];i=parents[i];}
        return i;
    }

    private static void balance(HashMap<Edge, Integer> edges, Point a, Point b) {
        Edge opposite = new Edge(b, a);
        Integer count = edges.get(opposite);
        if (count == null) edges.merge(new Edge(a,b), 1, Integer::sum);
        else if (count == 1) edges.remove(opposite);
        else edges.put(opposite, count-1);
    }

    public static List<Box> rasterizeSolids(List<HullSolid> solids) {
        if (solids.isEmpty()) return List.of();
        var triangles = new ArrayList<Triangle>();
        for (HullSolid s : solids) for (var f : s.faces) {
            List<Point> p = f.corners();
            for (int i = 1; i + 1 < p.size(); i++) triangles.add(new Triangle(p.getFirst(), p.get(i), p.get(i + 1)));
        }
        return rasterize(triangles);
    }

    public static List<Box> rasterize(List<Triangle> triangles) {
        if (triangles.isEmpty() || triangles.size() > 4096) return List.of();
        var points = triangles.stream().flatMap(t -> java.util.stream.Stream.of(t.a, t.b, t.c)).toList();
        double[] bounds = HullSolid.bounds(points);
        for (double c : bounds) if (!Double.isFinite(c) || c < -1 || c > 2) return List.of();
        int y0 = (int) Math.floor(bounds[1] / H), y1 = (int) Math.ceil(bounds[4] / H);
        int z0 = (int) Math.floor(bounds[2] / H), z1 = (int) Math.ceil(bounds[5] / H);
        var occupied = new ArrayList<Box>();
        for (int z = z0; z < z1; z++) for (int y = y0; y < y1; y++) {
            double py = (y + .5000013) * H, pz = (z + .5000029) * H;
            var crossings = new ArrayList<Crossing>();
            for (Triangle t : triangles) {
                Crossing crossing = crossing(t, py, pz);
                if (crossing != null) crossings.add(crossing);
            }
            crossings.sort(Comparator.comparingDouble(Crossing::x));
            int winding = 0, begin = 0;
            for (int at = 0; at < crossings.size();) {
                Crossing first = crossings.get(at);
                int next = winding;
                do { next += crossings.get(at++).sign; }
                while (at < crossings.size() && Math.abs(crossings.get(at).x - first.x) < 1e-7);
                if (winding == 0 && next != 0) begin = (int) Math.floor(first.x / H + .5);
                if (winding != 0 && next == 0) {
                    int end = Math.max(begin + 1, (int) Math.floor(first.x / H + .5));
                    occupied.add(new Box(begin * H, y * H, z * H, end * H, (y + 1) * H, (z + 1) * H));
                }
                winding = next;
            }
            // An unclosed model is not an authoritative solid.
            if (winding != 0) return List.of();
        }
        return occupied.isEmpty() ? List.of() : BoxSdf.compact(occupied);
    }

    private static Crossing crossing(Triangle t, double y, double z) {
        Point u = t.b.minus(t.a), v = t.c.minus(t.a);
        double det = u.y() * v.z() - u.z() * v.y();
        if (Math.abs(det) < 1e-12) return null;
        y -= t.a.y(); z -= t.a.z();
        double a = (y * v.z() - z * v.y()) / det, b = (u.y() * z - u.z() * y) / det;
        if (a < 0 || b < 0 || a + b > 1) return null;
        return new Crossing(t.a.x() + a * u.x() + b * v.x(), det > 0 ? 1 : -1);
    }
}
