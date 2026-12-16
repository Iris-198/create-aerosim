// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.CompressionZones.Point;
import aerocore.FlightSnapshot;
import aerocore.MassProperties;
import aerocore.PhysicsSettings;
import aerocore.RotorAerodynamics;
import aerocore.WingAerodynamics;
import aerocore.WingPartition;
import aerocore.WingFit;
import aerocore.WingProfile;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class PitchRoutingSmokeTest {
    public static void main(String[] args) throws IOException {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        Bootstrap.bootStrap();
        fallbackProducesOpaquePixels();
        planRoundTripsAndKeepsItsShaftAxes();
        fittedPlannerUsesTheAssemblyFrame();
        irregularBladesCrossSectorAndLayerBoundaries();
        manualAndRedstoneFeedSignedLoads();
        editingDoesNotUseOutputAuthority();
        System.out.println("PitchRoutingSmokeTest: six-way fitted blades, shared pitch geometry, preview and signed loads passed");
    }

    private static void irregularBladesCrossSectorAndLayerBoundaries() {
        var bladeCells = List.of(new BlockPos(2, 0, 2), new BlockPos(3, 0, 2), new BlockPos(3, 0, 3),
            new BlockPos(3, 0, 4), new BlockPos(4, 0, 4), new BlockPos(5, 0, 5), new BlockPos(5, 0, 6));
        for (var facing : Direction.values()) {
            var shaft = RotorWingPlan.shaft(facing);
            var a = facing.getAxis() == Direction.Axis.X ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0);
            var b = shaft.cross(a, new Vector3d());
            var positions = new java.util.HashSet<Long>();
            var wanted = new java.util.HashSet<Long>();
            for (var p : bladeCells) {
                var radial = new Vector3d(a).mul(p.getX()).fma(p.getZ(), b);
                for (var sign : List.of(-1, 1)) {
                    long key = new BlockPos((int) radial.x * sign, (int) radial.y * sign, (int) radial.z * sign).asLong();
                    positions.add(key);
                    if (sign == 1) wanted.add(key);
                }
            }
            var plan = RotorWingPlan.fromSails(facing, positions);
            require(plan.blades.size() == 2 && plan.view.blades().size() == 2, "Two diagonal blades in " + facing);
            var blade = plan.blades.stream().filter(candidate -> candidate.positions().equals(wanted)).findFirst().orElseThrow();
            require(blade.span().dot(new Vector3d(a).add(b).normalize()) > .96,
                "Fit one near-diagonal span to the whole footprint");
            require(blade.bladeCount() == 2 && !Arrays.equals(plan.view.vertices(0), plan.view.vertices(21)),
                "The continuous diagonal plan reaches the animated skin and rotor count");
        }
        var stepped = Set.of(new BlockPos(2, 0, 2).asLong(), new BlockPos(3, 0, 3).asLong(),
            new BlockPos(4, 1, 4).asLong(), new BlockPos(5, 1, 5).asLong());
        require(RotorWingPlan.fromSails(Direction.UP, stepped).blades.getFirst().positions().equals(stepped),
            "A continuous stepped blade should remain one moving plan");
        var stacked = new java.util.HashSet<>(stepped);
        for (long key : stepped) stacked.add(BlockPos.of(key).above(3).asLong());
        require(RotorWingPlan.fromSails(Direction.UP, stacked).blades.size() == 2, "Separate rotor levels stay separate");
        var inclined = new java.util.HashMap<Long, WingThickness.Section>();
        for (int i = 2; i <= 5; i++) {
            inclined.put(new BlockPos(i, i - 2, i).asLong(), new WingThickness.Section(.125, 0));
        }
        var inclinedBlade = RotorWingPlan.fromSails(Direction.UP, inclined.keySet(), inclined.keySet(), inclined).blades.getFirst();
        require(inclinedBlade.span().dot(new Vector3d(1, 1, 1).normalize()) > .999
            && inclinedBlade.shaft().y() == 1, "Fit the three-dimensional span without tilting the rotor shaft");
        var twisted = new java.util.HashMap<Long, WingThickness.Section>();
        for (int i = 3; i <= 6; i++) for (int chord = 0; chord < 2; chord++) {
            twisted.put(new BlockPos(i, chord, -chord).asLong(), new WingThickness.Section(.125, 0));
        }
        var twistedBlade = RotorWingPlan.fromSails(Direction.UP, twisted.keySet(), twisted.keySet(), twisted).blades.getFirst();
        require(Math.abs(twistedBlade.neutralPitch() - 45) < 1e-6 && Math.abs(twistedBlade.span().y()) < 1e-6,
            "Resolve a 45-degree chord installation independently of its span direction");
        require(!RigidIslands.capturedTopologyCurrent(Set.of(), Set.of("assembled"))
            && !RigidIslands.capturedTopologyCurrent(Set.of("assembled"), Set.of())
            && RigidIslands.capturedTopologyCurrent(Set.of("assembled"), Set.of("assembled")),
            "Reject both pre-assembly and pre-disassembly capture generations");
    }

    private static void fittedPlannerUsesTheAssemblyFrame() {
        var positions = new java.util.HashSet<Long>();
        var sections = new java.util.HashMap<Long, WingThickness.Section>();
        for (int x=3;x<=5;x++) for (int z=0;z<2;z++) {
            long p = new BlockPos(x, 1, z).asLong();
            positions.add(p);
            sections.put(p, new WingThickness.Section(.125, z == 0 ? .22 : -.18));
        }
        var sails = new java.util.HashSet<>(positions);
        sails.remove(new BlockPos(5, 1, 1).asLong());
        var plan = RotorWingPlan.fromSails(Direction.UP, sails, positions, sections);
        var blade = plan.blades.getFirst();
        var planner = blade.plannerWing(null, WingProfile.LOW_SPEED);
        var neutral = blade.surface();
        require(blade.positions().equals(positions) && sails.contains(planner.leader()), "The attached wing block participates without becoming the sail anchor");
        require(Math.abs(neutral.pitch() - Math.toDegrees(Math.atan(.4))) < 1e-6, "Installation follows the measured chord slope");
        require(Math.abs(WingFit.meanQuarterChord(neutral.planform())[0])<1e-6,
            "The variable-pitch hinge uses the fitted quarter chord");
        require(planner.surface().y() > 1.5 && Math.abs(planner.centerOffset()-blade.hubOffset()) < 1e-8,
            "The planner uses the Create local half-block origin and the actual shaft for span stations");
        var legacy = new CompoundTag();
        legacy.putDouble("Pitch", -80);
        legacy.putDouble("Offset1", 4);
        legacy.putString("Name","right blade");
        var migrated = WingSettings.applyNativeBlade(planner.surface(), legacy);
        require(migrated.equals(planner.surface()) && legacy.getInt("Mode")==WingMode.BLADE.ordinal()
                && !legacy.contains("Offset1") && legacy.getString("Name").equals("right blade"),
            "Saved aircraft-relative axes migrate to the fitted blade frame and keep directory metadata");
        var selected = plan.plannerView(planner.leader());
        require(selected != null && selected.blades().size()==1, "The planner shows the selected blade rather than the whole assembly");
        float collective=17;
        var posed = selected.vertices(collective);
        var surface = RotorWingPlan.installed(neutral,collective);
        var f=surface.aerodynamicFrame()[0];
        var first=neutral.planform().patches()[0];
        var target=new Vector3d(surface.x()+.5,surface.y()+.5,surface.z()+.5)
            .fma(first[0],new Vector3d(f[0],f[1],f[2])).fma(first[1],blade.span());
        require(target.distance(posed[0],posed[1],posed[2])<1e-5,
            "Planner and world geometry pitch around the same fitted axis as the force solver");
    }

    private static void fallbackProducesOpaquePixels() {
        for (var status : List.of(PitchControllerPreview.Status.UNBOUND, PitchControllerPreview.Status.UNLOADED,
                PitchControllerPreview.Status.UNASSEMBLED, PitchControllerPreview.Status.UNRECOGNIZED)) {
            var fallback = PitchControllerPreview.schematic(5, status, Direction.EAST);
            var view = fallback.scene(27);
            require(fallback.plan().blades().size() == 2 && view.context().flags().length > 0, "Missing default rotor for " + status);
            var raster = new WingPreviewRaster();
            var withBlades = raster.render(view, 1, .5, 1, 1).clone();
            var empty = new WingPreviewPayload.Mesh(new float[0], new byte[0]);
            var blank = raster.render(new WingPreviewPayload.Scene(view.key(), empty, empty, new float[0]), 1, .5, 1, 1);
            int drawn = 0;
            for (int i = 0; i < withBlades.length; i++) {
                if (withBlades[i] == blank[i]) continue;
                int pixel = PitchControllerPreviewWidget.opaqueNativePixel(withBlades[i]);
                require((pixel >>> 24) == 255, "Raster must reach the GUI as an opaque pixel");
                drawn++;
            }
            require(drawn > 150, "Schematic must visibly render through the real rasterizer");
        }
        require(PitchControllerPreviewWidget.opaqueNativePixel(0x12ab34) == 0xff34ab12, "NativeImage uses opaque ABGR");
        var b = new BlockPos(2, 0, 0);
        var blocks = Map.of(0L, Blocks.IRON_BLOCK.defaultBlockState(), b.asLong(), Blocks.OAK_TRAPDOOR.defaultBlockState());
        var context = PitchControllerPreview.context(blocks, Set.of(b.asLong()));
        require(context.flags().length == 12, "Only the hub belongs in the assembled preview context");
    }

    private static void planRoundTripsAndKeepsItsShaftAxes() {
        for (var facing : Direction.values()) {
            var model = RotorWingPlan.example(facing);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                model.view.write(buffer);
                var decoded = RotorWingPlan.View.read(buffer);
                require(!buffer.isReadable(), "The plan codec must consume exactly its own geometry");
                for (int bladeIndex = 0; bladeIndex < model.blades.size(); bladeIndex++) {
                    var blade = decoded.blades().get(bladeIndex);
                    var geometry = model.blades.get(bladeIndex);
                    var points = blade.neutral();
                    var pitched = new float[points.length];
                    blade.pitch(30, pitched, 0);
                    require(!Arrays.equals(points, pitched), "Blade edges must pitch");
                    var shaft = RotorWingPlan.shaft(facing);
                    require(Math.abs(blade.span().dot(shaft)) < 1e-8, "Hinge remains perpendicular to the fixed shaft");
                    for (int i = 0; i < points.length; i += 3) {
                        var old = new Vector3d(points[i], points[i + 1], points[i + 2]).sub(blade.hinge());
                        var changed = new Vector3d(pitched[i], pitched[i + 1], pitched[i + 2]).sub(blade.hinge());
                        require(Math.abs(old.dot(blade.span()) - changed.dot(blade.span())) < 1e-5,
                            "Pitch must preserve each span station");
                        require(Math.abs(old.length() - changed.length()) < 1e-5, "Blade length must remain fixed");
                    }
                    var centre = geometry.surface();
                    require(new Vector3d(centre.x(), centre.y(), centre.z()).add(.5, .5, .5).distance(blade.hinge()) < 1e-5,
                        "The BEM surface and render patch must share the same fitted hinge");
                }
            } finally {
                buffer.release();
            }
        }
        require(RotorWingPlan.fromSails(Direction.UP, Set.of()).blades.isEmpty(), "A schematic cannot contribute flight geometry");
        var diagonal = RotorWingPlan.fromSails(Direction.UP, Set.of(new BlockPos(2, 0, 2).asLong(),
            new BlockPos(3, 0, 3).asLong(), new BlockPos(4, 0, 4).asLong())).blades.getFirst();
        require(diagonal.span().dot(new Vector3d(1, 0, 1).normalize()) > .999,
            "A diagonal wing needs a fitted diagonal hinge in the neutral rotor frame");
    }

    private static void manualAndRedstoneFeedSignedLoads() {
        double low = PitchControllerBlockEntity.effectivePitch(0, 45, false, 0, false, false, 12);
        double high = PitchControllerBlockEntity.effectivePitch(25, 45, false, 0, false, false, 12);
        double reverse = PitchControllerBlockEntity.effectivePitch(35, 45, false, 0, true, false, 12);
        double feather = PitchControllerBlockEntity.effectivePitch(35, 45, false, 0, true, true, 12);
        double signal = PitchControllerBlockEntity.effectivePitch(0, 30, true, 10, false, false, 12);
        require(low == 0 && high == 25 && reverse == -35 && feather == 0 && signal == 20, "Pitch settings must retain their signed commands");
        var blade = RotorWingPlan.fromSails(Direction.UP, Set.of(BlockPos.ZERO.east().asLong(),
            BlockPos.ZERO.relative(Direction.EAST, 2).asLong(), BlockPos.ZERO.relative(Direction.EAST, 3).asLong())).blades.getFirst();
        double neutralForce = load(blade, low), forwardForce = load(blade, high);
        require(Math.abs(forwardForce-neutralForce) > .1 && load(blade, reverse)*forwardForce < 0,
            "The same planform and RPM must produce distinct signed loads as collective changes");
    }

    private static double load(RotorWingPlan.Blade blade, double collective) {
        var neutral = blade.surface();
        var surface = RotorWingPlan.installed(neutral, collective);
        var domain = WingAerodynamics.compileBlade(surface, WingPartition.single(), 0, false);
        var rotor = new FlightSnapshot.Rotor(new Point(0, 0, 0), new Point(0, 1, 0), 40, 1, 2);
        double localSpeed = -40 * surface.x();
        var wing = new FlightSnapshot.Wing(surface, 0, 0, localSpeed, domain, Double.POSITIVE_INFINITY, 0, 40, 0, true).withRotor(rotor);
        var mass = new MassProperties(20, 0, 0, 0, 10, 10, 10, 0, 0, 0);
        return RotorAerodynamics.solve(wing, domain, new AeroCore.Flow(0, 0, localSpeed, .1, 343),
            mass, PhysicsSettings.DEFAULT, List.of()).fy();
    }

    private static void editingDoesNotUseOutputAuthority() throws IOException {
        var type = new ClassNode();
        try (var input = PitchControllerMenu.class.getResourceAsStream("PitchControllerMenu.class")) {
            new ClassReader(input).accept(type, 0);
        }
        for (var method : type.methods) {
            if (!Set.of("applySlider", "clickMenuButton", "pollPreview").contains(method.name)) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call)
                    require(!Set.of("findController", "outputAvailable", "hasPower").contains(call.name),
                        "Settings and preview cannot depend on stress authority: " + method.name);
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
