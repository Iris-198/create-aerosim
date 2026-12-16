// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.AeroMode;
import aerocore.FlightSnapshot;
import aerocore.ImpulseBudget;
import aerocore.api.AeroShipState;
import aerocore.api.AeroShipState.Sample;
import aerocore.api.AeroShipState.Solution;
import aerocore.api.AeroShipState.Vector;
import aerocore.api.AeroShipState.Wrench;
import aerocore.api.AeroSolveEvent;
import java.util.Optional;
import java.util.UUID;
import net.neoforged.bus.api.IEventBus;

/** Freezes the adapter's readout before invoking any external listener. */
final class AeroSolveReadout {
    private static long lastListenerError;

    private AeroSolveReadout() {}

    static AeroShipState begin(UUID structure, UUID owner, String dimension, long serverTick,
                               AeroMode requested, FlightSnapshot flight, double dt) {
        var flow = flight.flow();
        var mass = flight.mass();
        var sample = new Sample(structure, owner, dimension, serverTick, System.nanoTime(), requested,
            flight.settings().simulation() ? AeroMode.SIMULATION : AeroMode.SIMPLE, dt,
            new Vector(flow.vx(), flow.vy(), flow.vz()), new Vector(flight.wx(), flight.wy(), flight.wz()),
            flow.density(), flow.soundSpeed(), mass.mass(), new Vector(mass.x(), mass.y(), mass.z()));
        return new AeroShipState(sample, Optional.empty());
    }

    static AeroShipState accepted(AeroShipState input, AeroCore.Result result, ImpulseBudget impulse, long solvedAtNanos) {
        double dt = input.sample().stepSeconds();
        var force = new Vector(result.fx(), result.fy(), result.fz());
        var moment = new Vector(result.tx(), result.ty(), result.tz());
        var requested = new Wrench(force, moment);
        var limited = new Wrench(new Vector(impulse.ix()/dt, impulse.iy()/dt, impulse.iz()/dt),
                                  new Vector(impulse.ax()/dt, impulse.ay()/dt, impulse.az()/dt));
        var center = input.sample().centerOfMass();
        double forceSquared = force.x()*force.x()+force.y()*force.y()+force.z()*force.z();
        var point = forceSquared<=1e-18 ? center : new Vector(
            center.x()+(force.y()*moment.z()-force.z()*moment.y())/forceSquared,
            center.y()+(force.z()*moment.x()-force.x()*moment.z())/forceSquared,
            center.z()+(force.x()*moment.y()-force.y()*moment.x())/forceSquared);
        var output = new Solution(requested, limited, impulse.linearRatio(), impulse.angularRatio(), point,
            result.mach(), result.alphaDeg(), result.cl(), result.cd(), result.stalled(), solvedAtNanos);
        return new AeroShipState(input.sample(), Optional.of(output));
    }

    static void post(IEventBus bus, AeroSolveEvent event) {
        try {
            bus.post(event);
        } catch (RuntimeException e) {
            long now = System.nanoTime();
            if (lastListenerError==0 || now-lastListenerError>=30_000_000_000L) {
                lastListenerError=now;
                Aerodynamics.LOGGER.warn("AeroSolveEvent listener failed for {}",event.state().sample().structure(),e);
            }
        }
    }
}
