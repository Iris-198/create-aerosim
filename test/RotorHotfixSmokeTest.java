// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class RotorHotfixSmokeTest {
    public static void main(String[] args) {
        heldCollective();
        require(!PitchControllerBlockEntity.withinSpeedLimit(0, 256) && !PitchControllerBlockEntity.withinSpeedLimit(257, 256)
             && !PitchControllerBlockEntity.withinSpeedLimit(Double.POSITIVE_INFINITY, 256)
             && PitchControllerBlockEntity.withinSpeedLimit(-256, 256), "Stopped, corrupt or overspeed shafts are blocked");
        bindingClaims();
        bindingOverlayWire();

        var token = new UUID(0, 1);
        var plan = RotorWingPlan.example(Direction.NORTH).view;
        var initial = new PlannerRotorPitch.State(new UUID(0, 2), new UUID(0, 3), true, true, -24, plan);
        var paused = new PlannerRotorPitch.State(initial.ship(), initial.wing(), true, false, -24, plan);
        var manual = new PlannerRotorPitch.State(initial.ship(), initial.wing(), true, false, -23, plan);
        var resumed = new PlannerRotorPitch.State(initial.ship(), initial.wing(), true, true, -21, plan);
        var first = wire(initial.payload(7, token, null));
        var unlocked = wire(paused.payload(7, token, initial));
        var adjusted = wire(manual.payload(7, token, paused));
        var delta = wire(resumed.payload(7, token, manual));
        require(first.rotor() && first.controlled() && first.angle() == -24 && first.geometry() != null && first.token().equals(token),
            "Opening a controlled wing needs its effective angle and geometry");
        require(unlocked.rotor() && !unlocked.controlled() && unlocked.angle() == -24 && unlocked.geometry() == null,
            "Losing drive releases edit ownership without clearing the displayed angle or preview");
        require(!adjusted.controlled() && adjusted.angle() == -23, "An unowned rotor must still report manual edits");
        require(delta.controlled() && delta.angle() == -21 && delta.geometry() == null,
            "Resuming control relocks the planner and keeps the selected rotor plan");
        require(!Arrays.equals(first.geometry().vertices(first.angle()), first.geometry().vertices(delta.angle())),
            "The shared plan must visibly respond to the synchronized pitch");
        for (int action : new int[]{2, 3, 4, 5, 7, 11, 12, 17, 24, 25, 26, 27, 28, 29, 36})
            require(PlannerRotorPitch.isAngleEdit(action), "Missing angle lock: " + action);
        require(!PlannerRotorPitch.isAngleEdit(20) && !PlannerRotorPitch.isAngleEdit(14),
            "Normal wing profile and confirmation workflows must remain available");
        System.out.println("RotorHotfixSmokeTest: held collective, manual handoff, binding and planner lock passed");
    }

    private static void heldCollective() {
        var bearing = new CompoundTag();
        require(BearingCollective.read(bearing) == 0, "Older bearings start at their neutral offset");
        require(BearingCollective.write(bearing, -24), "A powered drive can change the bearing's actual angle");
        var reloaded = bearing.copy();
        require(BearingCollective.read(reloaded) == -24, "The bearing survives a disabled interval and save reload");
        require(BearingCollective.write(reloaded, -23), "The planner can replace the held angle while drive is released");
        double resumed = BearingCollective.step(BearingCollective.read(reloaded), 30);
        require(resumed == -21, "Reactivation or takeover begins at the angle left by the planner");
        require(BearingCollective.step(29.5, 30) == 30, "The last step stops at the target");
        require(BearingCollective.step(2, -30) == 0, "Reverse crosses neutral at the same rate");
        require(BearingCollective.step(-23, Double.NaN) == -23 && !BearingCollective.write(reloaded, Double.NaN),
            "Invalid input cannot overwrite the held angle");
        require(!BearingCollective.write(reloaded, -23), "A settled rotor does not dirty its bearing again");
    }

    private static void bindingClaims() {
        var firstBearing = new UUID(1,1);
        var secondBearing = new UUID(1,2);
        var firstController = new UUID(2,1);
        var secondController = new UUID(2,2);
        var claims = new PitchBearingClaims();
        require(claims.claim(firstBearing,firstController) && claims.claim(secondBearing,secondController),
            "Independent claims must be accepted");
        require(!claims.claim(firstBearing,secondController) && secondController.equals(claims.owner(secondBearing)),
            "A rejected rebind must keep the previous claim");
        claims = PitchBearingClaims.load(claims.save(new CompoundTag(),RegistryAccess.EMPTY),RegistryAccess.EMPTY);
        require(!claims.claim(firstBearing,secondController),"An unloaded owner's claim must survive a save reload");
        require(!claims.transfer(firstBearing,new UUID(3,1),secondController),
            "A stale transfer cannot replace a different reservation");
        require(claims.transfer(firstBearing,firstController,secondController)
            && secondController.equals(claims.owner(firstBearing)) && claims.owner(secondBearing) == null,
            "An authorized transfer changes the exclusive claim and frees the new owner's previous bearing");
        claims.release(firstController);
        require(secondController.equals(claims.owner(firstBearing)), "Clearing the former controller leaves the new claim intact");
    }

    private static void bindingOverlayWire() {
        var controller = new BlockPos(1, 2, 3);
        var bound = new BlockPos(5, 6, 7);
        var state = new PitchControllerBindingState(true, controller, bound, List.of(
            new PitchControllerBindingState.Candidate(bound, true),
            new PitchControllerBindingState.Candidate(new BlockPos(8, 9, 10), false)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PitchControllerBindingState.CODEC.encode(buffer, state);
            require(state.equals(PitchControllerBindingState.CODEC.decode(buffer)) && !buffer.isReadable(),
                "Binding overlay must preserve controller, owner and unavailable candidates on the wire");
        } finally {
            buffer.release();
        }
    }

    private static PlannerRotorPitch wire(PlannerRotorPitch payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PlannerRotorPitch.CODEC.encode(buffer, payload);
            var result = PlannerRotorPitch.CODEC.decode(buffer);
            require(!buffer.isReadable(), "Unexpected rotor planner packet data");
            return result;
        } finally {
            buffer.release();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
