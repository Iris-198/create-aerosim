// SPDX-License-Identifier: MPL-2.0

package aerocore.api;

import java.util.Optional;
import java.util.UUID;

/** Compatibility view over the latest read-only ship state. */
@Deprecated(forRemoval = false)
public final class AerodynamicLoads {
    private AerodynamicLoads() {}

    public record Load(UUID structure,
                       double forceX,double forceY,double forceZ,
                       double momentX,double momentY,double momentZ,
                       double referenceX,double referenceY,double referenceZ,
                       double applicationX,double applicationY,double applicationZ,
                       long solvedAtNanos) {
        public double magnitude(){return Math.sqrt(forceX*forceX+forceY*forceY+forceZ*forceZ);}
        public double directionX(){double m=magnitude();return m>1e-12?forceX/m:0;}
        public double directionY(){double m=magnitude();return m>1e-12?forceY/m:0;}
        public double directionZ(){double m=magnitude();return m>1e-12?forceZ/m:0;}
    }

    /** Returns the most recent requested aerodynamic wrench in Sable body-local axes. */
    public static Optional<Load> latest(UUID structure){
        return AeroShipState.latest(structure).flatMap(state -> state.solution().map(solution -> {
            var force = solution.requested().force();
            var moment = solution.requested().moment();
            var center = state.sample().centerOfMass();
            var point = solution.applicationPoint();
            return new Load(structure,force.x(),force.y(),force.z(),moment.x(),moment.y(),moment.z(),
                center.x(),center.y(),center.z(),point.x(),point.y(),point.z(),solution.solvedAtNanos());
        }));
    }
}
