// SPDX-License-Identifier: MPL-2.0

package aerocore;

/**
 * Aerodynamic laws. One Cp function, one compressibility softening, two clamps.
 * No separation, no vortices, no viscosity.
 */
public final class AeroModel {

    /** Wake pressure limit: gauge Cp will not go below -SUCTION_FLOOR. */
    public static final double SUCTION_FLOOR = 0.35;

    /** Air density is supplied by the caller (Sable's pressure model). */
    private AeroModel() {
    }

    public static double smoothstep(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * Softened compressibility factor.
     * Prandtl-Glauert below Mach 1, Ackeret above, blended through a finite
     * denominator so the slope never jumps at M = 1.
     */
    public static double liftSlope(double mach) {
        final double softness = 0.35;
        final double norm = Math.sqrt(1.0 + softness);
        double den = Math.sqrt(Math.abs(1.0 - mach * mach) + softness);
        return 2.0 * Math.PI * norm / den;
    }

    /** Maximum usable lift coefficient; dips in the transonic buffet band. */
    public static double clMaxAt(double mach) {
        return PhysicsSettings.DEFAULT.liftLimit(1.35,mach,0);
    }

    /**
     * Pressure coefficient for the signed windward-ness s = n . v.
     * Subsonic / transonic: odd function, compression on the windward side and
     * suction of equal magnitude on the leeward side.
     * Hypersonic: Newtonian, compression only (leeward is expanded / near vacuum).
     */
    public static double cp(double s, double mach) {
        double cpLin = 0.5 * liftSlope(mach) * s;
        // a separated wake cannot hold full suction: floor the negative side
        cpLin = Math.max(cpLin, -SUCTION_FLOOR);
        double cpHyp = s > 0.0 ? 2.0 * s * s : 0.0;
        double w = smoothstep(6.0, 11.0, mach);
        return (1.0 - w) * cpLin + w * cpHyp;
    }

    /** Induced drag coefficient from aspect ratio. */
    public static double inducedDrag(double cl, double aspectRatio, double oswald) {
        if (aspectRatio <= 1e-6) {
            return 0.0;
        }
        return cl * cl / (Math.PI * aspectRatio * oswald);
    }
}
