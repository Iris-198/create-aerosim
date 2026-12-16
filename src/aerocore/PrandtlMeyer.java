// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Isentropic expansion of an attached supersonic flow around a convex turn. */
final class PrandtlMeyer {
    private static final double GAMMA = AirState.GAMMA;
    private static final double HALF_GAMMA_MINUS_ONE = (GAMMA - 1) / 2;
    private static final double ANGLE_FACTOR = Math.sqrt((GAMMA + 1) / (GAMMA - 1));
    private static final int MACH_INTERVALS = 32;
    private static final double[] ANGLES = buildAngles();

    private PrandtlMeyer() {}

    static double attachedFraction(double turn) {
        return 1 - AeroModel.smoothstep(Math.toRadians(18), Math.toRadians(32), turn);
    }

    static double pressureCoefficient(double mach, double turn) {
        if (!(mach > 1) || !Double.isFinite(mach) || !(turn > 0)) return 0;
        double target = angle(mach) + turn;
        double vacuum = -2 / (GAMMA * mach * mach);
        int last = ANGLES.length - 1;
        double downstream;
        if (target >= ANGLES[last]) {
            // Match the table at its end with the large-M form ν∞ − ν ≈ 2 / ((γ−1)M).
            double remaining = ANGLES[last] - target + 1 / (64 * HALF_GAMMA_MINUS_ONE);
            if (remaining <= 0) return vacuum;
            downstream = 1 / (HALF_GAMMA_MINUS_ONE * remaining);
        } else {
            int low = 0, high = last;
            while (high - low > 1) {
                int middle = (low + high) >>> 1;
                if (ANGLES[middle] <= target) low = middle;
                else high = middle;
            }
            double fraction = (target - ANGLES[low]) / (ANGLES[high] - ANGLES[low]);
            downstream = 1 + (low + fraction) / MACH_INTERVALS;
        }
        downstream = Math.max(mach, downstream);
        double temperatureRatio = (1 + HALF_GAMMA_MINUS_ONE * mach * mach)
                / (1 + HALF_GAMMA_MINUS_ONE * downstream * downstream);
        return vacuum * (1 - Math.pow(temperatureRatio, GAMMA / (GAMMA - 1)));
    }

    private static double[] buildAngles() {
        var angles = new double[63 * MACH_INTERVALS + 1]; // Mach 1 through 64.
        for (int i = 0; i < angles.length; i++) angles[i] = angle(1 + i / (double) MACH_INTERVALS);
        return angles;
    }

    private static double angle(double mach) {
        double radial = Math.sqrt(mach * mach - 1);
        return ANGLE_FACTOR * Math.atan(radial / ANGLE_FACTOR) - Math.atan(radial);
    }
}
