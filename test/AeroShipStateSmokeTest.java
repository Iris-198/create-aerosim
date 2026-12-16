// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.AeroMode;
import aerocore.FlightSnapshot;
import aerocore.MassProperties;
import aerocore.PhysicsSettings;
import aerocore.api.AeroShipState;
import aerocore.api.AeroSolveEvent;
import aerocore.api.AerodynamicLoads;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.ICancellableEvent;

public final class AeroShipStateSmokeTest {
    public static void main(String[] args) {
        UUID id = new UUID(10, 1), owner = new UUID(10, 2);
        var geometry = new AeroCore.Geometry(1);
        geometry.add(1, 0, 0, 1, 0, 1, 0);
        var flow = new AeroCore.Flow(300, 0, 0, .1, 340);
        var mass = new MassProperties(2, 0, 0, 0, 1, 1, 1, 0, 0, 0);
        var settings = PhysicsSettings.DEFAULT.withMode(AeroMode.SIMPLE, 288.15);
        var flight = new FlightSnapshot(geometry, flow, 0, 0, 0, mass, settings, List.of());
        var bus = BusBuilder.builder().build();
        var order = new ArrayList<String>();
        bus.addListener(AeroSolveEvent.Before.class, before -> {
            order.add("before");
            check(before.state().solution().isEmpty(), "The pre-solve event exposes only input");
            check(!ICancellableEvent.class.isInstance(before), "Observers cannot cancel the solve");
        });
        bus.addListener(AeroSolveEvent.After.class, after -> {
            order.add(after.state().solution().isPresent() ? "accepted" : "rejected");
            check(!ICancellableEvent.class.isInstance(after), "Observers cannot cancel the result");
        });

        var input = AeroSolveReadout.begin(id, owner, "minecraft:overworld", 7, AeroMode.SIMULATION, flight, .05);
        AeroSolveReadout.post(bus, new AeroSolveEvent.Before(input));
        check(input.sample().actualMode()==AeroMode.SIMPLE && input.sample().requestedMode()==AeroMode.SIMULATION,
            "A fallback must expose both modes separately");
        check(AeroShipState.latest(id).isEmpty(), "Unregistered structures do not have a published solve");
        var step = flight.solveStep(flow, .05, 1, 1);
        var output = AeroSolveReadout.accepted(input, step.requested(), step.applied(), 20);
        var ship = AeroRegistry.of(id);
        ship.publicState = output;
        AeroSolveReadout.post(bus, new AeroSolveEvent.After(output));
        check(AeroShipState.latest(id).orElseThrow()==output && output.sample()==input.sample(),
            "Polling and completion share one immutable solve sample");
        var loads = output.solution().orElseThrow();
        check(loads.requested().force().x()==step.requested().fx() && loads.limited().force().x()==step.applied().ix()/.05
            && Math.abs(loads.limited().force().x()) < Math.abs(loads.requested().force().x()),
            "Requested and accepted load must use the actual pre- and post-limit values");
        check(Math.abs(loads.applicationPoint().y()-1)<1e-9, "Wrench application point follows the offset pressure panel");
        check(AerodynamicLoads.latest(id).orElseThrow().forceX()==loads.requested().force().x(),
            "Legacy read-only load callers see the same completed sample");
        AeroSolveReadout.post(bus, new AeroSolveEvent.Before(input));
        AeroSolveReadout.post(bus, new AeroSolveEvent.After(input));
        check(order.equals(List.of("before", "accepted", "before", "rejected")), "Events pair accepted and rejected solves");
        ship.clearPhysics(null);
        check(AeroShipState.latest(id).isEmpty() && AeroShipState.latest(null).isEmpty(), "Invalidation clears state from the query");
        check(output.solution().orElseThrow()==loads && input.sample().airVelocity().x()==300, "Existing snapshots stay immutable");
        System.out.println("AeroShipStateSmokeTest: immutable samples, accepted loads and solve events passed");
    }

    private static void check(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }
}
