// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingPlanform;
import aerocore.WingProfile;
import aerocore.WingSurface;
import aerocore.WingCamberFit;
import aerocore.WingFit;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Wing planforms in the assembled rotor's neutral coordinate system. The hub is outside the pitch transforms. */
final class RotorWingPlan {
    private static final int MAX_VIEW_TRIANGLES = 2048;
    private static final int MAX_VIEW_BLADES = 64;
    private static final Map<Contraption, Cached> PLANS = new WeakHashMap<>();
    private record Cached(Object reported, int blocks, int reportedCount, Direction direction,
                          Set<Long> selected, RotorWingPlan plan) {}
    private record Patch(int level, Set<Long> positions, long leader) {}

    record Blade(Vector3dc hinge, Vector3dc span, Vector3dc chord, Vector3dc shaft, WingPlanform outline, int bladeCount,
                 double thickness, double camber, double neutralPitch, Set<Long> positions, long leader) {
        WingSurface surface() {
            var normal = span.cross(chord, new Vector3d());
            return new WingSurface(hinge.x(), hinge.y(), hinge.z(), chord.x(), chord.y(), chord.z(),
                span.x(), span.y(), span.z(), normal.x, normal.y, normal.z,
                WingProfile.LOW_SPEED, outline, thickness).withMeasuredCamber(camber).withSymmetric(Math.abs(camber) < .001)
                .withInstallation(neutralPitch, 0);
        }

        double hubOffset() {
            return hinge.dot(span);
        }

        SailWing plannerWing(KinematicContraption motion, WingProfile profile) {
            return new SailWing(surface().withProfile(profile), positions, leader, motion, null, new Vector3d(.5, .5, .5))
                .translated(.5, .5, .5).withMeasuredThickness(thickness);
        }

        float[] triangles(int max) {
            var patches = outline.patches();
            int count = Math.min(patches.length, max / 2);
            var vertices = new float[count * 18];
            int index = 0;
            for (int i = 0; i < count; i++) {
                var q = patches[i];
                for (int corner : new int[]{0, 1, 2, 0, 2, 3}) {
                    var p = new Vector3d(hinge).fma(q[corner * 2], chord).fma(q[corner * 2 + 1], span);
                    vertices[index++] = (float) p.x + .5f;
                    vertices[index++] = (float) p.y + .5f;
                    vertices[index++] = (float) p.z + .5f;
                }
            }
            return vertices;
        }
    }

    record BladeView(Vector3dc hinge, Vector3dc span, float[] neutral) {
        void pitch(float degrees, float[] to, int offset) {
            double angle = Math.toRadians(degrees);
            double sin = Math.sin(angle), cos = Math.cos(angle);
            var relative = new Vector3d();
            var cross = new Vector3d();
            for (int i = 0; i < neutral.length; i += 3) {
                relative.set(neutral[i], neutral[i + 1], neutral[i + 2]).sub(hinge);
                double radial = relative.dot(span);
                span.cross(relative, cross);
                relative.mul(cos).fma(sin, cross).fma(radial * (1 - cos), span).add(hinge);
                to[offset + i] = (float) relative.x;
                to[offset + i + 1] = (float) relative.y;
                to[offset + i + 2] = (float) relative.z;
            }
        }
    }

    record View(List<BladeView> blades) {
        boolean empty() { return blades.isEmpty(); }

        float[] vertices(float angle) {
            float[] result = new float[blades.stream().mapToInt(blade -> blade.neutral().length).sum()];
            int offset = 0;
            for (var blade : blades) {
                blade.pitch(angle, result, offset);
                offset += blade.neutral().length;
            }
            return result;
        }

        void write(FriendlyByteBuf buffer) {
            buffer.writeVarInt(blades.size());
            for (var blade : blades) {
                writeVector(buffer, blade.hinge());
                writeVector(buffer, blade.span());
                buffer.writeVarInt(blade.neutral().length / 9);
                for (float v : blade.neutral()) buffer.writeFloat(v);
            }
        }

        static View read(FriendlyByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_VIEW_BLADES) throw new IllegalArgumentException("Rotor blade count");
            var result = new ArrayList<BladeView>(count);
            int remaining = MAX_VIEW_TRIANGLES;
            for (int i = 0; i < count; i++) {
                var hinge = readVector(buffer);
                var span = readVector(buffer);
                if (Math.abs(span.lengthSquared() - 1) > .01) throw new IllegalArgumentException("Rotor span axis");
                int tris = buffer.readVarInt();
                if (tris < 1 || tris > remaining) throw new IllegalArgumentException("Rotor triangle count");
                remaining -= tris;
                var vertices = new float[tris * 9];
                for (int j = 0; j < vertices.length; j++) vertices[j] = coordinate(buffer);
                result.add(new BladeView(hinge, span, vertices));
            }
            return new View(List.copyOf(result));
        }

        private static void writeVector(FriendlyByteBuf buffer, Vector3dc value) {
            buffer.writeFloat((float) value.x());
            buffer.writeFloat((float) value.y());
            buffer.writeFloat((float) value.z());
        }

        private static Vector3d readVector(FriendlyByteBuf buffer) {
            return new Vector3d(coordinate(buffer), coordinate(buffer), coordinate(buffer));
        }

        private static float coordinate(FriendlyByteBuf buffer) {
            float v = buffer.readFloat();
            if (!Float.isFinite(v) || Math.abs(v) > 4096) throw new IllegalArgumentException("Rotor vertex");
            return v;
        }
    }

    final List<Blade> blades;
    final View view;
    private final Map<Long, View> plannerViews;
    private final double radius;

    private RotorWingPlan(List<Blade> blades) {
        this.blades = List.copyOf(blades);
        double tipSquared = 0;
        for (var blade : blades) {
            var installed = installed(blade.surface(), 0);
            var chord = new Vector3d(installed.forwardX(), installed.forwardY(), installed.forwardZ());
            var corner = new Vector3d();
            for (var patch : blade.outline().patches()) for (int i = 0; i < patch.length; i += 2) {
                corner.set(blade.hinge()).fma(patch[i], chord).fma(patch[i + 1], blade.span());
                corner.fma(-corner.dot(blade.shaft()), blade.shaft());
                tipSquared = Math.max(tipSquared, corner.lengthSquared());
            }
        }
        radius = Math.sqrt(tipSquared);
        var views = new ArrayList<BladeView>();
        var byBlade = new java.util.HashMap<Long, View>();
        var visible = blades.stream().filter(b -> Math.abs(b.hinge().x()) < 4000
            && Math.abs(b.hinge().y()) < 4000 && Math.abs(b.hinge().z()) < 4000).limit(MAX_VIEW_BLADES).toList();
        for (var blade : visible) {
            var vertices = blade.triangles(MAX_VIEW_TRIANGLES / visible.size());
            if (vertices.length == 0) continue;
            var pivot = new Vector3d(blade.hinge()).add(.5, .5, .5);
            var patch = new BladeView(pivot, blade.span(), vertices);
            var installed = new float[vertices.length];
            patch.pitch((float) blade.neutralPitch(), installed, 0);
            var fitted = new BladeView(pivot, blade.span(), installed);
            views.add(fitted);
            byBlade.put(blade.leader(), new View(List.of(fitted)));
        }
        view = new View(List.copyOf(views));
        plannerViews = Map.copyOf(byBlade);
    }

    double radius() { return radius; }

    View plannerView(long leader) { return plannerViews.get(leader); }

    static synchronized RotorWingPlan of(BlockEntityPropeller bearing, ControlledContraptionEntity entity) {
        return fitted(bearing, entity, null);
    }

    /** Refit the assembly when the planner changes manually attached wing blocks. */
    static synchronized RotorWingPlan fitted(BlockEntityPropeller bearing, ControlledContraptionEntity entity, Set<Long> selection) {
        var assembly = entity.getContraption();
        Direction facing = bearing.getBlockDirection();
        var axis = entity.getRotationAxis();
        var direction = axis == null ? facing : Direction.fromAxisAndDirection(axis, facing.getAxisDirection());
        var reported = FlapCompatibility.field(bearing, "sailPositions");
        int reportedCount = reported instanceof java.util.Collection<?> list ? list.size() : 0;
        int blocks = assembly.getBlocks().size();
        var found = PLANS.get(assembly);
        boolean sameAssembly = found != null && found.reported() == reported && found.blocks() == blocks
            && found.reportedCount() == reportedCount && found.direction() == direction;
        if (sameAssembly && (selection == null || found.selected().equals(selection))) return found.plan();
        var selected = selection == null ? Set.<Long>of() : Set.copyOf(selection);
        var providers = (Object) entity instanceof KinematicContraption motion ? motion.sable$liftProviders().values()
            : List.<dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext>of();
        var material = NativePropeller.blocks(entity);
        var sails = NativePropeller.sails(bearing, material, providers).keySet();
        var positions = new HashSet<>(sails);
        for (long key : selected) if (material.containsKey(key)) positions.add(key);
        var sections = new java.util.HashMap<Long, WingThickness.Section>();
        var getter = entity instanceof KinematicContraption motion ? AssemblyBlocks.of(motion, material) : null;
        for (long key : positions) {
            var state=material.get(key);
            if (state!=null) sections.put(key,WingThickness.section(state,getter,BlockPos.of(key),direction.getAxis().ordinal()));
        }
        var plan = fromSails(direction, sails, positions, sections);
        PLANS.put(assembly, new Cached(reported, blocks, reportedCount, direction, selected, plan));
        return plan;
    }

    static Vector3d shaft(Direction direction) {
        return new Vector3d(direction.getStepX(), direction.getStepY(), direction.getStepZ());
    }

    /** Install the fitted chord itself so force stations and the rendered skin share the same pitch. */
    static WingSurface installed(WingSurface blade, double collective) {
        double angle = Math.toRadians(blade.pitch() + collective);
        double cos = Math.cos(angle), sin = Math.sin(angle);
        return blade.withPlacement(blade.x(), blade.y(), blade.z(),
            cos*blade.forwardX()+sin*blade.nx(), cos*blade.forwardY()+sin*blade.ny(), cos*blade.forwardZ()+sin*blade.nz(),
            cos*blade.nx()-sin*blade.forwardX(), cos*blade.ny()-sin*blade.forwardY(), cos*blade.nz()-sin*blade.forwardZ(),
            blade.spanX(), blade.spanY(), blade.spanZ()).resetAngles();
    }

    static RotorWingPlan fromSails(Direction direction, Set<Long> sails) {
        return fromSails(direction, sails, sails, Map.of());
    }

    static RotorWingPlan fromSails(Direction direction, Set<Long> sails, Set<Long> positions,
                                  Map<Long, WingThickness.Section> sections) {
        var shaft = shaft(direction);
        var a = direction.getAxis() == Direction.Axis.X ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0);
        var b = shaft.cross(a, new Vector3d());
        var patches = bladePatches(direction, sails, positions);
        var blades = new ArrayList<Blade>(patches.size());
        var counts = new java.util.HashMap<Integer, Integer>();
        for (var patch : patches) counts.merge(patch.level(), 1, Integer::sum);
        for (var patch : patches) {
            var cells = new HashSet<Long>();
            var point = new Vector3d();
            for (long key : patch.positions()) {
                var p = BlockPos.of(key);
                point.set(p.getX(), p.getY(), p.getZ());
                cells.add(WingPlanform.cell((int) point.dot(b), (int) point.dot(a)));
            }
            var outline = WingPlanform.grid(cells).transform(1, 0, 0, 1, -.5, -.5);
            var centroid = outline.centroid();
            double angle = spanAngle(cells, centroid);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            var radialSpan = new Vector3d(a).mul(cos).fma(sin, b);
            var fittedChord = shaft.cross(radialSpan, new Vector3d());
            var planform = outline.transform(cos, -sin, sin, cos,
                -centroid[0] * cos + centroid[1] * sin, -centroid[0] * sin - centroid[1] * cos);
            var quarter = WingFit.meanQuarterChord(planform);
            var hinge = new Vector3d(shaft).mul(patch.level()).fma(centroid[0], b).fma(centroid[1], a)
                .fma(quarter[0], fittedChord).fma(quarter[1], radialSpan);
            planform = planform.transform(1, 0, 0, 1, -quarter[0], -quarter[1]);
            var camber=new WingCamberFit();
            var bounds=planform.bounds();
            double chordLength=Math.max(.01,bounds[2]-bounds[0]), thickness=0;
            double n=0, sumX=0, sumY=0, sumZ=0, sumXX=0, sumXY=0, sumYY=0, sumXZ=0, sumYZ=0;
            var bladePositions = patch.positions();
            for (long key : new java.util.TreeSet<>(bladePositions)) {
                var sample = sections.get(key);
                if (sample == null || sample.thickness() <= 0) continue;
                var p = BlockPos.of(key);
                point.set(p.getX(), p.getY(), p.getZ()).sub(hinge);
                double x = point.dot(fittedChord), y = point.dot(radialSpan);
                double z = point.dot(shaft) + direction.getAxisDirection().getStep() * sample.center();
                thickness += sample.thickness();
                n++; sumX += x; sumY += y; sumZ += z;
                sumXX += x*x; sumXY += x*y; sumYY += y*y; sumXZ += x*z; sumYZ += y*z;
                camber.add((x-bounds[0])/chordLength,z/chordLength,1);
            }
            double xx = n*sumXX-sumX*sumX, yy = n*sumYY-sumY*sumY, xy = n*sumXY-sumX*sumY;
            double xz = n*sumXZ-sumX*sumZ, yz = n*sumYZ-sumY*sumZ;
            double det = xx*yy-xy*xy;
            double maxSlope = Math.tan(Math.toRadians(60));
            double spanSlope = Math.clamp(det > 1e-8 ? (xx*yz-xy*xz)/det : yy > 1e-8 ? yz/yy : 0, -maxSlope, maxSlope);
            double chordSlope = Math.clamp(det > 1e-8 ? (yy*xz-xy*yz)/det : yy <= 1e-8 && xx > 1e-8 ? xz/xx : 0,
                -maxSlope, maxSlope);
            double spanCos = 1/Math.hypot(1, spanSlope);
            var fittedSpan = new Vector3d(radialSpan).fma(spanSlope, shaft).mul(spanCos);
            double pitch = Math.atan(chordSlope*spanCos);
            if (n > 0) hinge.fma((sumZ-chordSlope*sumX-spanSlope*sumY)/n, shaft);
            // Invert the neutral blade's projection so collective zero still covers the actual footprint.
            planform = planform.transform(1/Math.cos(pitch), 0, Math.tan(pitch)*spanSlope, 1/spanCos, 0, 0);
            blades.add(new Blade(hinge, fittedSpan, fittedChord, shaft, planform, counts.get(patch.level()),
                n == 0 ? 0 : thickness/n * spanCos * Math.cos(pitch), camber.camber(),
                Math.toDegrees(pitch), bladePositions, patch.leader()));
        }
        return new RotorWingPlan(blades);
    }

    private static List<Patch> bladePatches(Direction direction, Set<Long> sails, Set<Long> positions) {
        var remaining = new HashSet<>(positions);
        var patches = new ArrayList<Patch>();
        var axis = direction.getAxis();
        var shaft = shaft(direction);
        var ordered = new java.util.TreeSet<>(sails);
        for (long seed : ordered) {
            var root = BlockPos.of(seed);
            if (!remaining.remove(seed) || radial(root, shaft).lengthSquared() == 0) continue;
            var queue = new java.util.ArrayDeque<BlockPos>();
            var members = new HashSet<Long>();
            queue.add(root);
            int levels = 0;
            while (!queue.isEmpty()) {
                var p = queue.removeFirst();
                members.add(p.asLong());
                levels += axis.choose(p.getX(), p.getY(), p.getZ()) * direction.getAxisDirection().getStep();
                var from = radial(p, shaft);
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    var next = p.offset(dx, dy, dz);
                    long key = next.asLong();
                    if (!remaining.contains(key)) continue;
                    int axial = axis.choose(dx, dy, dz);
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == Math.abs(axial)) continue;
                    // Keep stacked copies separate. Cross an axial step only where the two layer footprints meet.
                    if (axial != 0 && (positions.contains(next.relative(axis, -axial).asLong())
                            || positions.contains(p.relative(axis, axial).asLong()))) continue;
                    var to = radial(next, shaft);
                    double dot = from.dot(to);
                    if (dot <= 0 || dot * dot < .25 * from.lengthSquared() * to.lengthSquared()) continue;
                    remaining.remove(key);
                    queue.add(next);
                }
            }
            patches.add(new Patch((int) Math.round((double) levels / members.size()), Set.copyOf(members), seed));
        }
        return patches;
    }

    private static Vector3d radial(BlockPos p, Vector3dc shaft) {
        var point = new Vector3d(p.getX(), p.getY(), p.getZ());
        return point.fma(-point.dot(shaft), shaft);
    }

    private static double spanAngle(Set<Long> cells, double[] centre) {
        double radial = Math.atan2(centre[0], centre[1]);
        if (cells.size() < 2) return radial;
        double chordVariance = 0, spanVariance = 0, covariance = 0;
        for (long cell : cells) {
            double chord = (int) (cell >> 32) - centre[0];
            double span = (int) cell - centre[1];
            chordVariance += chord * chord;
            spanVariance += span * span;
            covariance += chord * span;
        }
        double anisotropy = Math.hypot(spanVariance - chordVariance, 2 * covariance);
        if (anisotropy < .15 * (chordVariance + spanVariance)) return radial;
        double angle = .5 * Math.atan2(2 * covariance, spanVariance - chordVariance);
        if (Math.cos(angle - radial) < 0) angle += Math.PI;
        return Math.cos(angle - radial) >= .5 ? angle : radial;
    }

    static RotorWingPlan example(Direction direction) {
        var main = direction.getAxis() == Direction.Axis.X ? Direction.UP : Direction.EAST;
        var cells = new HashSet<Long>();
        for (int distance = 1; distance <= 3; distance++) {
            cells.add(BlockPos.ZERO.relative(main, distance).asLong());
            cells.add(BlockPos.ZERO.relative(main.getOpposite(), distance).asLong());
        }
        return fromSails(direction, cells);
    }
}
