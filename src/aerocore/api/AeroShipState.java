// SPDX-License-Identifier: MPL-2.0

package aerocore.api;

import aerocore.AeroMode;
import aerocore.mod.AeroRegistry;
import java.util.Optional;
import java.util.UUID;

/** Server-side rigid-body aerodynamic sample. Coordinates and loads use Sable body-local axes. */
public record AeroShipState(Sample sample, Optional<Solution> solution) {
    public record Vector(double x, double y, double z) {}

    /** Wrench evaluated about the center of mass, in AeroSim force and force-block units. */
    public record Wrench(Vector force, Vector moment) {}

    /** The captured inputs of a full body solve, before any internal dynamic subsampling. */
    public record Sample(UUID structure, UUID simulationOwner, String dimension, long serverTick, long startedAtNanos,
                         AeroMode requestedMode, AeroMode actualMode, double stepSeconds,
                         Vector airVelocity, Vector angularVelocity, double density, double soundSpeed,
                         double mass, Vector centerOfMass) {}

    /** Accepted aerodynamic load, excluding drag compensation and separate native rotor callbacks. */
    public record Solution(Wrench requested, Wrench limited, double linearRetention, double angularRetention,
                           Vector applicationPoint, double mach, double alphaDegrees, double liftCoefficient,
                           double dragCoefficient, boolean stalled, long solvedAtNanos) {}

    /** Most recent completed solve of a currently registered server structure. */
    public static Optional<AeroShipState> latest(UUID structure) {
        return AeroRegistry.latestState(structure);
    }
}
