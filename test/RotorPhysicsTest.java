// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.List;

public final class RotorPhysicsTest {
    private static final Point SHAFT = new Point(0, 1, 0);
    private static final MassProperties MASS = new MassProperties(20,0,0,0,10,10,10,0,0,0);
    private static int checks;

    public static void main(String[] args) {
        double re = AirViscosity.reynolds(40, 2, .1, 288);
        check(Math.abs(re - 8/AirViscosity.dynamic(288)) < 1e-8, "Re uses flow density");
        check(AirViscosity.reynolds(40, 2, 0, 288) == 0, "vacuum has zero Re");
        check(RotorAerodynamics.loss(3, 1, 5, 1, .3) < .1, "root loss");
        check(RotorAerodynamics.loss(3, 1, 5, 5, .3) < .1, "tip loss");
        check(RotorAerodynamics.loss(4, 1, 5, 4, .3) > RotorAerodynamics.loss(2, 1, 5, 4, .3), "blade count changes tip loss");
        double induced = RotorAerodynamics.induction(-10, 16);
        check(Math.abs(induced * Math.abs(-10 + induced) - 16) < 1e-8, "signed momentum in through-flow");
        var hover = rotor(40, 18, .1);
        var reverse = rotor(-40, -18, .1);
        var coarse = rotor(65, 18, .1);
        check(hover.fy() > 0 && hover.ty() < 0, "positive pitch produces thrust and resisting torque");
        check(reverse.fy() > 0 && reverse.ty() > 0, "inverted pitch at reverse rotation preserves thrust and reverses torque");
        check(rotor(40, -18, .1).fy() < 0, "negative pitch inverts thrust");
        check(coarse.fy() > 1.5 * hover.fy(), "above 25 rad/s aerodynamic thrust still responds to speed");
        check(rotor(40, 18, 0).fy() == 0, "no thrust in vacuum");
        check(rotor(0, 18, .1).fy() == 0, "no thrust for a stopped rotor in calm air");
        check(DynamicSampling.azimuthSamples(40, .05) == 8 && DynamicSampling.azimuthSamples(-40, .05) == 8, "azimuth count follows absolute rotation");
        check(DynamicSampling.azimuthSamples(1000, .05) == 16, "azimuth substep work is bounded");
        var plate = new AeroCore.Geometry(2);
        plate.add(0,1,0,2,2,0,0).add(0,-1,0,2,2,0,0);
        var air = new AeroCore.Flow(0,0,0,.1,343);
        check(Math.abs(AeroCore.solveForces(plate,air,true,0,0,60,PhysicsSettings.DEFAULT).tz()) >
              Math.abs(AeroCore.solveForces(plate,air,true,0,0,30,PhysicsSettings.DEFAULT).tz()), "hull rotation uses rates above 25 rad/s");
        System.out.println("RotorPhysicsTest: " + checks + " passed");
    }

    private static WingSurface.Load rotor(double rate, double pitch, double density) {
        var wing = new WingSurface(3,0,0,0,0,-1,1,0,0,0,1,0, WingProfile.LOW_SPEED,
            WingPlanform.rectangle(.6,4), .1).withSymmetric(true).withInstallation(pitch,0);
        var domain = WingAerodynamics.compileBlade(wing, WingPartition.single(),0,false);
        check(domain.elements().size()==24, "blade has 24 elements");
        var rotor = new FlightSnapshot.Rotor(new Point(0,0,0), SHAFT.times(rate<0?-1:1), Math.abs(rate),1,2);
        var sample = new FlightSnapshot.Wing(wing,0,0,-rate*3,domain,Double.POSITIVE_INFINITY,0,rate,0,true).withRotor(rotor);
        return RotorAerodynamics.solve(sample,domain,new AeroCore.Flow(0,0,-rate*3,density,343),MASS,PhysicsSettings.DEFAULT,List.of());
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
        checks++;
    }
}
