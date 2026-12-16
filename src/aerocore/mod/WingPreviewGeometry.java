// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.Mesh;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import org.joml.Vector3d;

/** Captures published skin and existing wing display geometry in the selected wing's frame. */
final class WingPreviewGeometry {
    private record Face(float[] points, byte flags, double distance) {}
    private record Triangle(int a, int b, int c) {}
    private final Vector3d origin;
    private final Vector3d forward;
    private final Vector3d normal;
    private final Vector3d span;
    private final double[] bounds;
    private final double contextRange;
    private final WingFitDisplay.Installation installation;
    private final PriorityQueue<Face> context = new PriorityQueue<>(Comparator.comparingDouble(Face::distance).reversed());

    private WingPreviewGeometry(SailWing wing, Mesh mesh) {
        installation = new WingFitDisplay.Installation(wing);
        origin = installation.center;
        forward = installation.forward;
        normal = installation.normal;
        span = installation.span;
        bounds = bounds(vertices(mesh, new Pose3d()));
        double width = Math.max(bounds[3] - bounds[0], bounds[5] - bounds[2]);
        contextRange = Math.clamp(width * .65, 5, 96);
    }

    static WingPreviewPayload.Scene capture(WingPreviewPayload.Key key, AeroRegistry.ShipAero own, SailWing wing,
                                            List<AeroRegistry.ShipAero> members) {
        return capture(key, own, wing, members, null);
    }

    static WingPreviewPayload.Scene capture(WingPreviewPayload.Key key, AeroRegistry.ShipAero own, SailWing wing,
                                            List<AeroRegistry.ShipAero> members, PlannerPayloads.View view) {
        Mesh selected = WingFitDisplay.mesh(wing, own.settings());
        if (selected.tCount == 0 || selected.tCount > WingPreviewPayload.MAX_WING) {
            return new WingPreviewPayload.Scene(key, WingPreviewPayload.Mesh.EMPTY, WingPreviewPayload.Mesh.EMPTY);
        }
        var capture = new WingPreviewGeometry(wing, selected);
        var selectedMesh = capture.selected(selected, new Pose3d());
        var reference = BodyInteraction.compose(own.subLevel.logicalPose(), wing.pose(1));
        var family = WingRelations.group(own,wing);
        for (var ship : members) {
            // Preserve individual Sable and contraption transforms, even across independently moving bodies.
            var body = BodyInteraction.relative(reference, ship.subLevel.logicalPose());
            if (!ship.occluded && ship.fittedHull != null) capture.addContext(ship.fittedHull.mesh(), body, false);
            for (var moving : ship.movingHulls) {
                if (!moving.occluded() && moving.contraption.sable$isValid()) {
                    capture.addContext(moving.mesh, BodyInteraction.compose(body, moving.pose(1)), false);
                }
            }
            if (ship.occluded) continue;
            for (var other : ship.wings) {
                if (other == wing || !other.enabled() || ship.buriedWings.contains(other)) continue;
                if (other.contraption()!=null && !other.contraption().sable$isValid()) continue;
                var pose = BodyInteraction.compose(body, other.pose(1));
                var surface = other.surface();
                if (family.contains(new WingRelations.Segment(ship,other))) {
                    var mesh = WingFitDisplay.mesh(other,ship.settings());
                    if (mesh.tCount + selectedMesh.flags().length <= WingPreviewPayload.MAX_WING) {
                        selectedMesh = join(selectedMesh,capture.selected(mesh,pose));
                        continue;
                    }
                }
                var center = capture.local(pose, new Vector3d(surface.x(), surface.y(), surface.z()));
                double reach = capture.contextRange + surface.span() + surface.chord();
                if (capture.distance(center.x, center.y, center.z) <= reach) {
                    capture.addContext(WingFitDisplay.mesh(other, ship.settings()), pose, true);
                }
            }
        }
        return new WingPreviewPayload.Scene(key, selectedMesh, capture.contextMesh(), capture.guides(wing, view));
    }

    private static WingPreviewPayload.Mesh join(WingPreviewPayload.Mesh a, WingPreviewPayload.Mesh b) {
        float[] vertices = Arrays.copyOf(a.vertices(),a.vertices().length+b.vertices().length);
        byte[] flags = Arrays.copyOf(a.flags(),a.flags().length+b.flags().length);
        System.arraycopy(b.vertices(),0,vertices,a.vertices().length,b.vertices().length);
        System.arraycopy(b.flags(),0,flags,a.flags().length,b.flags().length);
        return new WingPreviewPayload.Mesh(vertices,flags);
    }

    private float[] guides(SailWing wing, PlannerPayloads.View view) {
        var lines = new java.util.ArrayList<Float>();
        var axes = List.of(installation.targetForward, installation.targetNormal, installation.targetSpan);
        double size = .22 * Math.max(bounds[3]-bounds[0], bounds[5]-bounds[2]);
        for (int i = 0; i < axes.size(); i++) {
            guide(lines, new Vector3d(origin), new Vector3d(origin).fma(size, axes.get(i)), i + 1);
        }
        if (view != null) {
            var s = wing.surface();
            for (var fit : view.partition().fits()) {
                for (var line : fit.quarter()) guide(lines, marker(s, line[0], line[1]), marker(s, line[2], line[3]), 4);
                var mean = marker(s, fit.meanQuarter(), fit.meanSpan());
                guide(lines, new Vector3d(mean).fma(-.14, installation.targetNormal), new Vector3d(mean).fma(.14, installation.targetNormal), 4);
            }
            for (var cut : view.partition().cuts()) guide(lines, marker(s, cut.ax(), cut.ay()), marker(s, cut.bx(), cut.by()), 5);
            for (var line : view.edges()) guide(lines, marker(s, line[0], line[1]), marker(s, line[2], line[3]), 6);
        }
        float[] packed = new float[lines.size()];
        for (int i = 0; i < packed.length; i++) packed[i] = lines.get(i);
        return packed;
    }

    private Vector3d marker(aerocore.WingSurface s, double chord, double station) {
        return installation.point(new Vector3d(s.x(), s.y(), s.z())
            .add(chord*s.forwardX()+station*s.spanX(), chord*s.forwardY()+station*s.spanY(), chord*s.forwardZ()+station*s.spanZ()));
    }

    private void guide(java.util.ArrayList<Float> out, Vector3d a, Vector3d b, int kind) {
        if (out.size() >= 7 * WingPreviewPayload.Scene.MAX_GUIDES) return;
        var pose = new Pose3d();
        local(pose, a);
        local(pose, b);
        for (double value : new double[]{a.x,a.y,a.z,b.x,b.y,b.z,kind}) out.add((float)value);
    }

    private Vector3d local(Pose3d pose, Vector3d point) {
        pose.transformPosition(point);
        point.sub(origin);
        return point.set(point.dot(forward), point.dot(normal), point.dot(span));
    }

    private float[] vertices(Mesh mesh, Pose3d pose) {
        float[] out = new float[mesh.vCount * 3];
        var point = new Vector3d();
        for (int i = 0; i < mesh.vCount; i++) {
            local(pose, point.set(mesh.px[i], mesh.py[i], mesh.pz[i]));
            out[3 * i] = (float)point.x;
            out[3 * i + 1] = (float)point.y;
            out[3 * i + 2] = (float)point.z;
        }
        return out;
    }

    private WingPreviewPayload.Mesh selected(Mesh mesh, Pose3d pose) {
        float[] positions = vertices(mesh, pose);
        float[] triangles = new float[mesh.tCount * 9];
        byte[] flags = edges(mesh);
        for (int i = 0; i < mesh.tCount; i++) {
            copyFace(mesh, i, positions, triangles, i * 9);
        }
        return new WingPreviewPayload.Mesh(triangles, flags);
    }

    private void addContext(Mesh mesh, Pose3d pose, boolean soft) {
        if (mesh.tCount == 0) return;
        float[] positions = vertices(mesh, pose);
        for (int triangle = 0; triangle < mesh.tCount; triangle++) {
            int a = 3 * mesh.tri[3 * triangle], b = 3 * mesh.tri[3 * triangle + 1], c = 3 * mesh.tri[3 * triangle + 2];
            double distance = Math.min(distance(positions[a], positions[a + 1], positions[a + 2]),
                Math.min(distance(positions[b], positions[b + 1], positions[b + 2]), distance(positions[c], positions[c + 1], positions[c + 2])));
            if (!Double.isFinite(distance) || distance > contextRange) continue;
            if (context.size() == WingPreviewPayload.MAX_CONTEXT) {
                if (distance >= context.peek().distance) continue;
                context.remove();
            }
            float[] points = new float[9];
            copyFace(mesh, triangle, positions, points, 0);
            if (!inRange(points)) continue;
            context.add(new Face(points, (byte)(soft ? WingPreviewPayload.SOFT_CONTEXT : 0), distance));
        }
    }

    private WingPreviewPayload.Mesh contextMesh() {
        int count = context.size();
        float[] triangles = new float[count * 9];
        byte[] flags = new byte[count];
        for (int i = count - 1; i >= 0; i--) {
            Face face = context.remove();
            System.arraycopy(face.points, 0, triangles, i * 9, 9);
            flags[i] = face.flags;
        }
        return new WingPreviewPayload.Mesh(triangles, flags);
    }

    private double distance(double x, double y, double z) {
        double dx = Math.max(0, Math.max(bounds[0] - x, x - bounds[3]));
        double dy = Math.max(0, Math.max(bounds[1] - y, y - bounds[4]));
        double dz = Math.max(0, Math.max(bounds[2] - z, z - bounds[5]));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean inRange(float[] points) {
        for (float point : points) if (!Float.isFinite(point) || Math.abs(point) > 1_000_000) return false;
        return true;
    }

    private static double[] bounds(float[] points) {
        double[] result = new double[6];
        Arrays.fill(result, 0, 3, Double.POSITIVE_INFINITY);
        Arrays.fill(result, 3, 6, Double.NEGATIVE_INFINITY);
        for (int i = 0; i < points.length; i++) {
            int axis = i % 3;
            result[axis] = Math.min(result[axis], points[i]);
            result[axis + 3] = Math.max(result[axis + 3], points[i]);
        }
        return result;
    }

    private static void copyFace(Mesh mesh, int face, float[] positions, float[] triangles, int offset) {
        for (int i = 0; i < 3; i++) System.arraycopy(positions, 3 * mesh.tri[3 * face + i], triangles, offset + 3 * i, 3);
    }

    static byte[] edges(Mesh mesh) {
        var quadTriangles = new HashMap<Triangle, Byte>();
        for (int i = 0; i < mesh.qCount * 4; i += 4) {
            int a = mesh.quad[i], b = mesh.quad[i + 1], c = mesh.quad[i + 2], d = mesh.quad[i + 3];
            // Bits select edges opposite vertices A/B/C. Omit the diagonal between a and c.
            quadTriangles.put(new Triangle(a, b, c), (byte)5);
            quadTriangles.put(new Triangle(a, c, d), (byte)3);
        }
        byte[] result = new byte[mesh.tCount];
        for (int i = 0; i < mesh.tCount; i++) {
            int vertex = 3 * i;
            result[i] = quadTriangles.getOrDefault(new Triangle(mesh.tri[vertex], mesh.tri[vertex + 1], mesh.tri[vertex + 2]), (byte)7);
        }
        return result;
    }
}
