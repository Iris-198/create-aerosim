// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3d;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class RotorModesSmokeTest {
    public static void main(String[] args) throws IOException {
        checkViewPolicy();
        checkReactions();
        checkAuthority();
        checkSoundPacket();
        System.out.println("RotorModesSmokeTest: depth-safe visibility, independent mode routing, reactions and audio packet passed");
    }

    private static void checkViewPolicy() throws IOException {
        require(!RotorPitchState.visibleTo(false, true), "Turning off goggles must always hide rotor skin");
        require(!RotorPitchState.visibleTo(true, false), "The skin toggle must hide rotor skin even with goggles on");
        require(RotorPitchState.visibleTo(true, true), "Both display switches enable rotor skin");
        require(AeroControllerScreen.RIGHT - AeroControllerScreen.LEFT == 170 && AeroControllerScreen.COLUMN == 158,
            "Both controller columns need equal width and inset");
        var renderer = read("RotorWingRenderer");
        var writes = renderer.methods.stream().filter(method -> method.name.equals("<clinit>"))
            .flatMap(method -> java.util.Arrays.stream(method.instructions.toArray()))
            .filter(instruction -> instruction instanceof FieldInsnNode field && field.name.equals("COLOR_WRITE")).count();
        require(writes == 1, "Rotor overlays must have a color-only write mask");
    }

    private static void checkReactions() {
        var axis = new Vector3d(0, 1, 0);
        var parent = new Vector3d(1, 0, 0);
        require(KinematicRotorReaction.impulse(RotorReactionMode.OFF, 4, axis, 3, 10, parent, .05).lengthSquared() == 0,
            "Disabled reaction must add no torque");
        require(KinematicRotorReaction.impulse(RotorReactionMode.SPIN_ONLY, 4, axis, 0, 10, parent, .05).lengthSquared() == 0,
            "Steady RPM must add no spin reaction");
        require(KinematicRotorReaction.impulse(RotorReactionMode.SPIN_ONLY, 4, axis, 3, 10, parent, .05).y == -12,
            "Acceleration impulse must oppose increasing angular momentum");
        require(KinematicRotorReaction.impulse(RotorReactionMode.SPIN_ONLY, 4, axis, -3, 7, parent, .05).y == 12,
            "Deceleration must reverse the spin reaction");
        var combined = KinematicRotorReaction.impulse(RotorReactionMode.SPIN_AND_GYRO, 4, axis, 3, 10, parent, .05);
        require(combined.distance(new Vector3d(0, -12, 2)) < 1e-9, "Gyro impulse must add parent omega cross L");
        require(KinematicRotorReaction.impulse(RotorReactionMode.SPIN_AND_GYRO, 4, axis, 0, 10, axis, .05).lengthSquared() == 0,
            "Parent rotation along the shaft must add no gyroscopic moment");
        require(KinematicRotorReaction.impulse(RotorReactionMode.SPIN_AND_GYRO, 4, axis, 0, 10, new Vector3d(), .05)
            .lengthSquared() == 0, "Stationary parent must add no gyroscopic moment");
        require(NativePropeller.rotationAxis(Direction.Axis.X, Direction.WEST).x == 1
            && NativePropeller.rotationAxis(Direction.Axis.Y, Direction.DOWN).y == 1
            && NativePropeller.rotationAxis(Direction.Axis.Z, Direction.NORTH).z == 1,
            "The sign of Create's angle is relative to the rotation axis, independently of block facing");
        require(RotorReactionMode.from(-1) == RotorReactionMode.OFF && RotorReactionMode.SPIN_AND_GYRO.next() == RotorReactionMode.OFF,
            "Old or unknown saved settings default to OFF");
    }

    private static void checkAuthority() throws IOException {
        var forces = read("NativeRotorForces");
        int inputs = 0;
        boolean mode = false;
        for (var method : forces.methods) for (var instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode call)) continue;
            require(!call.owner.endsWith("/PitchControllerBlockEntity"),
                "Force takeover cannot call the pitch controller");
            if (call.owner.endsWith("/BearingCollective")) {
                require(method.name.equals("solve") && call.name.equals("read"),
                    "The load solver can only read the bearing angle");
                inputs++;
            }
            if (method.name.equals("aerodynamicController") && call.name.equals("passiveNativePropellers")) mode = true;
        }
        require(inputs == 1 && mode, "Force takeover must consult the aircraft mode; the solver must read pitch");
        var poses = read("RotorPitchState");
        for (var method : poses.methods) for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && method.name.equals("observe")
                    && call.owner.endsWith("/BearingCollective") && call.name.equals("read")) return;
        }
        throw new AssertionError("The world skin must read the same bearing angle as the solver");
    }

    private static ClassNode read(String name) throws IOException {
        var type = new ClassNode();
        try (var input = RotorModesSmokeTest.class.getResourceAsStream(name + ".class")) {
            new ClassReader(input).accept(type, 0);
        }
        return type;
    }

    private static void checkSoundPacket() {
        var air = new FlightSoundState.Source(new UUID(0, 1), 0, 1, 2, 3, 0, 0, 0, .2f, .8f, 64);
        var rotor = new FlightSoundState.Source(new UUID(0, 2), 1, 3, 2, 1, 0, 0, 0, .2f, 1, 128, 240, 4);
        var packet = new FlightSoundState(ResourceLocation.withDefaultNamespace("overworld"), List.of(air, rotor));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            FlightSoundState.CODEC.encode(buffer, packet);
            require(packet.equals(FlightSoundState.CODEC.decode(buffer)) && !buffer.isReadable(),
                "Fitted rotor RPM and blade count must survive the real mixed-source packet codec");
        } finally {
            buffer.release();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
