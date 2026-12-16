// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** A perfect-gas state sampled once from the world's pressure field. */
public record AirState(double pressureRatio, double temperature, double density, double soundSpeed, double viscosity) {
    public static final double GAMMA = 1.4;
    public static final double GAS_CONSTANT = 287.05;
    public static final double REFERENCE_PRESSURE = 101_325;
    public static final double STANDARD_DENSITY = 1.225;

    public static AirState fromPressure(double ratio, double referenceTemperature) {
        double p = Double.isFinite(ratio) ? Math.max(0, ratio) : 0;
        double reference = Double.isFinite(referenceTemperature) ? Math.clamp(referenceTemperature, 170, 400) : 288.15;
        double t = Math.clamp(reference * Math.pow(p, (GAMMA - 1) / GAMMA), 170, 400);
        return new AirState(p, t, REFERENCE_PRESSURE * p / (GAS_CONSTANT * t),
            Math.sqrt(GAMMA * GAS_CONSTANT * t), AirViscosity.dynamic(t));
    }

    public double pressure() { return pressureRatio * REFERENCE_PRESSURE; }

    /** Apply the existing game-mass calibration to the ideal-gas density. */
    public double densityInGame(double referenceDensity) {
        return density * Math.max(0, referenceDensity) / STANDARD_DENSITY;
    }

    public AeroCore.Flow flow(double x, double y, double z, double referenceDensity) {
        return new AeroCore.Flow(x, y, z, densityInGame(referenceDensity), soundSpeed);
    }
}
