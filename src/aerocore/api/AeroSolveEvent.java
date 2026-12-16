// SPDX-License-Identifier: MPL-2.0

package aerocore.api;

import net.neoforged.bus.api.Event;

/** Informational events on the NeoForge game bus, delivered synchronously on the server physics thread. */
public abstract sealed class AeroSolveEvent extends Event permits AeroSolveEvent.Before, AeroSolveEvent.After {
    private final AeroShipState state;

    private AeroSolveEvent(AeroShipState state) {
        this.state = state;
    }

    public final AeroShipState state() {
        return state;
    }

    /** Dispatched after input capture and before the first aerodynamic calculation. */
    public static final class Before extends AeroSolveEvent {
        public Before(AeroShipState state) { super(state); }
    }

    /** Dispatched once per Before. The solution is present only when the adapter accepted the load. */
    public static final class After extends AeroSolveEvent {
        public After(AeroShipState state) { super(state); }
    }
}
