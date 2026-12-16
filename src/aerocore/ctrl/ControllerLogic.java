// SPDX-License-Identifier: MPL-2.0

package aerocore.ctrl;

/**
 * State machine for the aerodynamic controller block.
 *
 * The skin is a thin membrane, not a solid volume. Placement rules therefore
 * follow the membrane:
 *   - a cell entirely inside the membrane  -> allowed, skin unaffected (decoration)
 *   - a cell the membrane passes through   -> refused (cannot build through it)
 *   - a cell entirely outside the membrane -> allowed, but invalidates the skin
 *
 * Bodies without an ACTIVE controller keep the stock Aeronautics model.
 */
public final class ControllerLogic {

    public enum State {
        /** No controller, or the player switched it off: stock physics. */
        OFFLINE,
        /** Controller on, skin exists, but the body changed since the fit. */
        STALE,
        /** Skin is valid, aero forces and HUD are live. */
        ACTIVE
    }

    /** Boundary policy when a cell straddles the membrane. */
    public enum Boundary {
        /** Any cell the membrane crosses is refused. */
        STRICT,
        /** Only cells that are mostly inside the body are refused. */
        LENIENT
    }

    /** Signed distance to the skin membrane: negative inside, positive outside. */
    public interface SkinField {
        double sdf(double x, double y, double z);
    }

    private State state = State.OFFLINE;
    private SkinField skin;
    private Boundary boundary = Boundary.STRICT;
    private double[] shipBounds = new double[6];
    private double influenceRadius = 4.0;
    private int fitCount;
    private int staleCount;

    public State state() {
        return state;
    }

    public boolean aeroEnabled() {
        return state == State.ACTIVE;
    }

    public boolean hudVisible() {
        return state == State.ACTIVE || state == State.STALE;
    }

    public int fitCount() {
        return fitCount;
    }

    public int staleCount() {
        return staleCount;
    }

    public void setBoundary(Boundary b) {
        boundary = b;
    }

    public void setShipBounds(double minX, double minY, double minZ,
                              double maxX, double maxY, double maxZ) {
        shipBounds[0] = minX;
        shipBounds[1] = minY;
        shipBounds[2] = minZ;
        shipBounds[3] = maxX;
        shipBounds[4] = maxY;
        shipBounds[5] = maxZ;
    }

    public void setInfluenceRadius(double blocks) {
        influenceRadius = blocks;
    }

    /** Bind a freshly fitted membrane. Only ever called from the activation path. */
    public void setSkin(SkinField skin) {
        this.skin = skin;
        fitCount++;
    }

    public void activate() {
        state = skin == null ? State.OFFLINE : State.ACTIVE;
    }

    /** Restore persisted counters and state without re-fitting. */
    public void restore(State state, int fits, int stales) {
        this.state = state == State.ACTIVE && skin == null ? State.STALE : state;
        this.fitCount = fits;
        this.staleCount = stales;
    }
    /** A nearby block changed: the fitted shape is no longer the flown shape. */
    public void markStale() {
        if (state == State.ACTIVE) {
            state = State.STALE;
            staleCount++;
        }
    }

    public void deactivate() {
        state = State.OFFLINE;
    }

    /**
     * Block placement guard. Coordinates are the centre of the 1x1x1 cell.
     *
     * @return true if the block may be placed
     */
    public boolean mayPlace(double x, double y, double z) {
        if (state != State.ACTIVE || skin == null || !nearShip(x, y, z)) {
            return true;
        }
        return classify(x, y, z) != Cell.STRADDLE;
    }

    /**
     * A block change near the ship only breaks the fit if it touches the skin
     * or lies outside it. Interior decoration leaves the outer shape alone.
     *
     * @return true if the skin was invalidated
     */
    public boolean onBlockChanged(double x, double y, double z) {
        if (state != State.ACTIVE) {
            return false;
        }
        if (!nearShip(x, y, z)) {
            return false;
        }
        if (classify(x, y, z) == Cell.INSIDE) {
            return false;
        }
        state = State.STALE;
        staleCount++;
        return true;
    }

    private enum Cell { INSIDE, OUTSIDE, STRADDLE }

    /** Classify a cell by sampling the membrane distance at its eight corners. */
    private Cell classify(double x, double y, double z) {
        final double h = 0.5;
        int neg = 0;
        int pos = 0;
        for (int c = 0; c < 8; c++) {
            double sx = x + ((c & 1) == 0 ? -h : h);
            double sy = y + ((c & 2) == 0 ? -h : h);
            double sz = z + ((c & 4) == 0 ? -h : h);
            double d = skin.sdf(sx, sy, sz);
            if (d < 0) {
                neg++;
            } else {
                pos++;
            }
        }
        if (pos == 0) {
            return Cell.INSIDE;
        }
        if (neg == 0) {
            return Cell.OUTSIDE;
        }
        if (boundary == Boundary.LENIENT && neg >= 6) {
            return Cell.INSIDE;
        }
        return Cell.STRADDLE;
    }

    private boolean nearShip(double x, double y, double z) {
        return x >= shipBounds[0] - influenceRadius && x <= shipBounds[3] + influenceRadius
                && y >= shipBounds[1] - influenceRadius && y <= shipBounds[4] + influenceRadius
                && z >= shipBounds[2] - influenceRadius && z <= shipBounds[5] + influenceRadius;
    }
}
