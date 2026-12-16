// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.skin.BlockVolume.Box;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;

/** Convex volume in the same local coordinates as the collision boxes. */
public final class HullSolid {
    public record Point(double x, double y, double z) {
        public double at(int axis) { return axis == 0 ? x : axis == 1 ? y : z; }
        public Point add(Point p) { return new Point(x + p.x, y + p.y, z + p.z); }
        public Point minus(Point p) { return new Point(x - p.x, y - p.y, z - p.z); }
        public Point scale(double s) { return new Point(s * x, s * y, s * z); }
        public double dot(Point p) { return x * p.x + y * p.y + z * p.z; }
        public Point cross(Point p) { return new Point(y * p.z - z * p.y, z * p.x - x * p.z, x * p.y - y * p.x); }
    }

    record Face(Point normal, double offset, List<Point> corners) { }

    final List<Face> faces;
    final List<Point> vertices;
    private final Box bounds;

    private HullSolid(List<List<Point>> polygons) {
        vertices = polygons.stream().flatMap(List::stream).distinct().toList();
        Point centre = average(vertices);
        var boundary = new ArrayList<Face>();
        for (List<Point> polygon : polygons) {
            var corners = new ArrayList<>(polygon.stream().distinct().toList());
            if (corners.size() < 3) continue;
            Point origin = corners.getFirst();
            Point normal = new Point(0, 0, 0);
            for (int i = 1; i + 1 < corners.size(); i++) {
                normal = normal.add(corners.get(i).minus(origin).cross(corners.get(i + 1).minus(origin)));
            }
            double length = Math.sqrt(normal.dot(normal));
            if (length < 1e-12) continue;
            normal = normal.scale(1 / length);
            if (normal.dot(centre.minus(origin)) > 0) {
                Collections.reverse(corners);
                normal = normal.scale(-1);
            }
            boundary.add(new Face(normal, normal.dot(origin), List.copyOf(corners)));
        }
        if (boundary.size() < 4) throw new IllegalArgumentException("empty hull solid");
        faces = List.copyOf(boundary);
        double[] b = bounds(vertices);
        bounds = new Box(b[0], b[1], b[2], b[3], b[4], b[5]);
    }

    public static HullSolid prism(List<Point> outline, Point extrusion) {
        List<Point> other = outline.stream().map(p -> p.add(extrusion)).toList();
        List<List<Point>> polygons = new ArrayList<>();
        polygons.add(outline);
        polygons.add(other);
        for (int i = 0; i < outline.size(); i++) {
            int j = (i + 1) % outline.size();
            polygons.add(List.of(outline.get(i), outline.get(j), other.get(j), other.get(i)));
        }
        return new HullSolid(polygons);
    }

    static HullSolid fromPolygons(List<List<Point>> polygons) { return new HullSolid(polygons); }

    public static HullSolid pyramid(List<Point> base,Point apex){
        var faces=new ArrayList<List<Point>>();
        faces.add(base);
        for(int i=0;i<base.size();i++)faces.add(List.of(base.get(i),base.get((i+1)%base.size()),apex));
        return new HullSolid(faces);
    }

    public static HullSolid roof(List<Point> base,Point front,Point back){
        Point a=base.get(0),b=base.get(1),c=base.get(2),d=base.get(3);
        return new HullSolid(List.of(base,List.of(a,b,front),List.of(b,c,back,front),
                List.of(c,d,back),List.of(d,a,front,back)));
    }

    public HullSolid truncate(int axis,double high){
        Point normal=new Point(axis==0?1:0,axis==1?1:0,axis==2?1:0);
        return new HullSolid(clip(faces.stream().map(Face::corners).toList(),normal,high,1e-10));
    }

    public static HullSolid box(Box b) {
        return prism(List.of(new Point(b.minX(), b.minY(), b.minZ()), new Point(b.maxX(), b.minY(), b.minZ()),
                new Point(b.maxX(), b.minY(), b.maxZ()), new Point(b.minX(), b.minY(), b.maxZ())),
                new Point(0, b.maxY() - b.minY(), 0));
    }

    public HullSolid transform(UnaryOperator<Point> transformation) {
        return new HullSolid(faces.stream().map(f -> f.corners.stream().map(transformation).toList()).toList());
    }

    public HullSolid translate(double x, double y, double z) {
        Point offset = new Point(x, y, z);
        return transform(p -> p.add(offset));
    }

    public Box bounds() { return bounds; }
    public List<Point> corners() { return vertices; }

    public boolean isAxisAlignedBox() {
        return faces.size() == 6 && faces.stream().allMatch(f ->
                Math.max(Math.abs(f.normal.x), Math.max(Math.abs(f.normal.y), Math.abs(f.normal.z))) > 1-1e-12);
    }

    public boolean contains(Point p) {
        for (Face face : faces) if (face.normal.dot(p) > face.offset + 1e-9) return false;
        return true;
    }

    double planeDistance(Point p) {
        double distance = Double.NEGATIVE_INFINITY;
        for (Face face : faces) distance = Math.max(distance, face.normal.dot(p) - face.offset);
        return distance;
    }

    public int planeCount() {
        var planes = new ArrayList<Face>();
        for (Face face : faces) if (planes.stream().noneMatch(other ->
                face.normal.dot(other.normal)>1-1e-9 && Math.abs(face.offset-other.offset)<1e-8)) planes.add(face);
        return planes.size();
    }

    public double[] span(int axis, Point p) {
        double lo = Double.NEGATIVE_INFINITY, hi = Double.POSITIVE_INFINITY;
        for (Face face : faces) {
            double direction = face.normal.at(axis);
            double d = face.offset-face.normal.dot(p);
            if (direction > 1e-10) hi = Math.min(hi, d/direction);
            else if (direction < -1e-10) lo = Math.max(lo, d/direction);
            else if (d < -1e-9) return null;
        }
        return lo <= hi ? new double[]{lo,hi} : null;
    }

    /** Exact intersection volume of this convex solid and a grid cell. */
    double overlapVolume(Point center, double size) {
        double half = size*.5;
        List<List<Point>> cell = null;
        for (Face face : faces) {
            Point normal = face.normal;
            double offset = face.offset-normal.dot(center);
            double reach = half*(Math.abs(normal.x)+Math.abs(normal.y)+Math.abs(normal.z));
            if (offset <= -reach) return 0;
            if (offset >= reach) continue;
            if (cell == null) {
                var unit = box(new Box(-half,-half,-half,half,half,half));
                cell = unit.faces.stream().map(Face::corners).toList();
            }
            cell = clip(cell, normal, offset, size*1e-10);
            if (cell.isEmpty()) return 0;
        }
        if (cell == null) return size*size*size;
        double signed = 0;
        for (List<Point> polygon : cell) {
            Point a = polygon.getFirst();
            for (int i=1; i+1<polygon.size(); i++)
                signed += a.dot(polygon.get(i).cross(polygon.get(i+1)));
        }
        return Math.abs(signed)/6;
    }

    private static List<List<Point>> clip(List<List<Point>> polyhedron,Point n,double offset,double epsilon) {
        var result = new ArrayList<List<Point>>();
        var rim = new ArrayList<Point>();
        for (List<Point> polygon : polyhedron) {
            var face = new ArrayList<Point>();
            Point a = polygon.getLast();
            double da = n.dot(a)-offset;
            for (Point b : polygon) {
                double db = n.dot(b)-offset;
                if ((da>epsilon)!=(db>epsilon)) {
                    Point hit = a.add(b.minus(a).scale(Math.clamp(da/(da-db),0,1)));
                    face.add(hit);
                    if (rim.stream().noneMatch(p->near(p,hit,epsilon))) rim.add(hit);
                }
                if (db<=epsilon) face.add(b);
                a=b;da=db;
            }
            if (face.size()>=3) result.add(face);
        }
        if (rim.size()>=3) {
            Point center = average(rim);
            Point axis = Math.abs(n.x)<.8?new Point(1,0,0):new Point(0,1,0);
            Point u = n.cross(axis), v = n.cross(u);
            rim.sort(java.util.Comparator.comparingDouble(p -> Math.atan2(p.minus(center).dot(v),p.minus(center).dot(u))));
            result.add(rim);
        }
        return result;
    }

    private static boolean near(Point a,Point b,double epsilon) {
        Point delta=a.minus(b);
        return delta.dot(delta)<=epsilon*epsilon;
    }

    public boolean crossesRay(double x, double y, double z, double dx, double dy, double dz, double range) {
        double start = .02, end = range;
        for (Face face : faces) {
            Point n = face.normal;
            double distance = face.offset - (n.x * x + n.y * y + n.z * z);
            double speed = n.x * dx + n.y * dy + n.z * dz;
            if (Math.abs(speed) < 1e-12) {
                if (distance < 0) return false;
            } else if (speed > 0) end = Math.min(end, distance / speed);
            else start = Math.max(start, distance / speed);
            if (end < start) return false;
        }
        return true;
    }

    static Point average(List<Point> points) {
        Point sum = new Point(0, 0, 0);
        for (Point p : points) sum = sum.add(p);
        return sum.scale(1.0 / points.size());
    }

    static double[] bounds(List<Point> points) {
        double[] b = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (Point p : points) for (int axis = 0; axis < 3; axis++) {
            b[axis] = Math.min(b[axis], p.at(axis));
            b[axis + 3] = Math.max(b[axis + 3], p.at(axis));
        }
        return b;
    }
}
