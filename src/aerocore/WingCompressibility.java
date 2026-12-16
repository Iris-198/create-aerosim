// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Continuous measured-section polar shared by both flight modes and the rotor solver. */
public final class WingCompressibility {
    private WingCompressibility() {}

    public static double criticalMach(double thicknessRatio) {
        return .88 - 1.6 * Math.clamp(thicknessRatio, 0, .5);
    }

    public static double focusShift(double mach, double thicknessRatio) {
        return Math.min(.25, .16 * Math.max(0, mach - criticalMach(thicknessRatio)));
    }

    public static double waveDrag(double mach, double thicknessRatio) {
        double onset = criticalMach(thicknessRatio);
        double rise = AeroModel.smoothstep(onset, 1.28, mach);
        double near = (.033 + .58 * thicknessRatio * thicknessRatio) * rise;
        double far = .024 + 4 * thicknessRatio * thicknessRatio / Math.sqrt(Math.max(1, mach * mach - 1));
        double blend = AeroModel.smoothstep(1.28, 1.8, mach);
        return near + blend * (far - near);
    }

    public static double separation(double mach, double alpha, double thicknessRatio) {
        double activation = AeroModel.smoothstep(Math.max(.72, criticalMach(thicknessRatio)), 1.08, mach);
        double onset = Math.toRadians(15 - 10 * thicknessRatio);
        return activation * AeroModel.smoothstep(onset, onset + Math.toRadians(15), Math.abs(alpha));
    }

    public static WingProfile.Section section(WingSurface wing, WingAerodynamics.Element element, double alpha, double mach,
                                             PhysicsSettings settings, boolean symmetric, double reversed) {
        var profile = element.parameters().profile(wing);
        if (!settings.simple() && !settings.simulation())
            return profile.section(alpha, mach, wing.aspectRatio(), settings, symmetric, reversed);
        double thickness = wing.thicknessRatio(element.sectionChord());
        double slope=liftSlope(mach,wing.aspectRatio());
        double camber = symmetric ? 0 : camberIncidence(mach,wing.measuredCamber(),reversed);
        double separated = separation(mach, alpha, thickness);
        return new WingProfile.Section(slope * (alpha + camber) * (1 - .33 * separated),
            profile.cd0 + settings.waveDragScale() * waveDrag(mach, thickness) + .16 * separated,
            settings.clScale() * profile.clMax, slope);
    }

    static double liftSlope(double mach,double aspectRatio) {
        double ar=Math.max(.3,aspectRatio);
        double subSlope = 2 * Math.PI * ar / (ar + 2) / Math.sqrt(Math.max(.42, 1 - mach * mach));
        double supSlope = 4 * ar / (ar + 1) / Math.sqrt(Math.max(.40, mach * mach - 1));
        double blend = AeroModel.smoothstep(.92, 1.32, mach);
        return subSlope+blend*(supSlope-subSlope);
    }

    static double camberIncidence(double mach,double camber,double reversed) {
        return 2*camber*(1-AeroModel.smoothstep(.92,1.32,mach))*(1-reversed);
    }

    static double offset(WingSurface wing, WingAerodynamics.Element element, double mach, double reversed,
                         double separated, PhysicsSettings settings) {
        if (!settings.simple() && !settings.simulation()) {
            double shift = element.chord() * Math.min(.25, .12 * Math.max(0, mach - element.parameters().profile(wing).criticalMach));
            double forward = .25 * element.chord() - shift;
            return forward + reversed * (-.25 * element.chord() - forward);
        }
        double backwards = focusShift(mach, wing.thicknessRatio(element.sectionChord()));
        return (1 - 2 * reversed) * (.25 * element.chord() - (backwards+.035*separated) * element.sectionChord());
    }

    static double stallDrag(double lift,double limit,PhysicsSettings settings) {
        if (settings.solver()==0) return Math.abs(lift)>limit?1:0;
        return AeroModel.smoothstep(limit,limit*1.2,Math.abs(lift));
    }
}
