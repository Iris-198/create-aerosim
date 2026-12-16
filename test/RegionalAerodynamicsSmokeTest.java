// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.AeroCore.Geometry;
import aerocore.CompressionZones.Point;
import java.util.List;

import static aerocore.CompressibleFlightSmokeTest.SIMPLE;
import static aerocore.CompressibleFlightSmokeTest.SIMULATION;
import static aerocore.CompressibleFlightSmokeTest.check;
import static aerocore.CompressibleFlightSmokeTest.planar;

public final class RegionalAerodynamicsSmokeTest {
    public static void main(String[] args) {
        expansion();
        attachedCompressionDiagnostic();
        areaRule();
        rotorFit();
        System.out.println("RegionalAerodynamicsSmokeTest: regional expansion, separation fallback and cached area-rule drag passed");
    }

    private static void attachedCompressionDiagnostic() {
        var hull=planar(new double[]{10},new double[]{1});
        var fast=new Flow(600,0,0,.1,300);
        var slow=new Flow(200,0,0,.1,300);
        var mass=CompressibleFlightSmokeTest.MASS;
        var flight=new FlightSnapshot(hull,fast,0,0,0,mass,SIMULATION,List.of());
        flight.solveStep(fast,.01,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY);
        check(flight.memory().attachedCompression(),"The force step records observed attached compression");
        var fallback=new FlightSnapshot(hull,fast,0,0,0,mass,SIMPLE,List.of()).withMemory(flight.memory());
        fallback.solveStep(fast,.01,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY);
        check(flight.memory().attachedCompression(),"Fallback retains the last simulated compression diagnostic");
        flight.solveStep(slow,.01,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY);
        check(!flight.memory().attachedCompression(),"Resumed simulation refreshes the compression diagnostic");
    }

    private static void rotorFit() {
        var first=CompressibleFlightSmokeTest.rotor(30,8,8,0,new Point(0,0,0));
        var second=CompressibleFlightSmokeTest.rotor(52,20,8,Math.PI/4,new Point(5,2,9));
        check(first.domain()==second.domain(),"Matching blade shapes share neutral BEM strips across fit and placement");
        var larger=first.surface().withPlanform(WingPlanform.rectangle(.7,4));
        check(WingAerodynamics.compileUncut(larger,0,false,true)!=first.domain(),"Changed blade planform is fitted separately");
    }

    private static void expansion() {
        double cp=PrandtlMeyer.pressureCoefficient(2,Math.toRadians(10));
        // Isentropic Mach 2, 10 degree test: M2 ≈ 2.385, p2/p1 ≈ .548.
        check(Math.abs(cp+.1616)<.001,"Prandtl–Meyer Cp agrees with the reference turn");
        check(PrandtlMeyer.pressureCoefficient(2,Math.toRadians(15))<cp,"Larger attached turns reduce pressure");
        check(PrandtlMeyer.pressureCoefficient(.95,Math.toRadians(10))==0,"Subsonic flow skips the expansion solver");
        check(PrandtlMeyer.pressureCoefficient(10,Math.toRadians(60))>=-2/(AirState.GAMMA*100),"Pressure stays above vacuum");

        var flow=new Flow(600,0,0,.1,300);
        var hull=planar(new double[]{-10,-25,-35},new double[]{1,1,1});
        var state=hull.compression.evaluateSimulation(hull,flow);
        check(Math.abs(state.cp(0)-cp)<1e-6,"The selected region supplies the PM pressure");
        double fraction=state.attachmentAt(state.pressureIndex(1));
        check(fraction>0&&fraction<1,"Incipient separation blends into local pressure");
        check(Double.isNaN(state.cp(2)),"Separated region falls back to local pressure");
        check(Math.abs(hull.compression.evaluate(hull,flow).cp(0)-cp)>.01,"Legacy pressure does not use the refined solver");
        var subsonic=new Flow(280,0,0,.1,300);
        check(hull.compression.evaluateSimulation(hull,subsonic)==CompressionZones.State.EMPTY,"Subsonic hull uses local pressure");
        var memory=new UnsteadyFlow();
        memory.compression(hull,flow,.01);
        check(memory.compression(hull,subsonic,-1)==CompressionZones.State.EMPTY,"A subsonic diagnostic cannot reuse a supersonic state");
        var separated=planar(new double[]{-35},new double[]{1});
        var physics=AeroCore.solveForces(separated,flow,false,0,0,0,SIMULATION);
        separated.compression=CompressionZones.EMPTY;
        check(physics.equals(AeroCore.solveForces(separated,flow,false,0,0,0,SIMULATION)),"Fallback reaches the local force path");

        var shadowed=planar(new double[]{82,-10},new double[]{30,1});
        var bow=shadowed.compression.evaluateSimulation(shadowed,flow);
        check(bow.detached()&&Double.isNaN(bow.cp(1)),"A detached bow shock suppresses expansion at the downstream region center");
        var moving=CompressionZones.forMovingHull(new Geometry(0),flow,
                List.of(new FlightSnapshot.Body(hull,0,0,0,0,0,0)));
        check(Math.abs(moving[1].cp(0)-cp)<1e-6,"Moving hull uses the same expansion solver");
    }

    private static void areaRule() {
        Point[] box={new Point(-6,-1,-1),new Point(6,-1,-1),new Point(6,1,-1),new Point(-6,1,-1),
                new Point(-6,-1,1),new Point(6,-1,1),new Point(6,1,1),new Point(-6,1,1)};
        int[][] boxFaces={{3,2,1,0},{4,5,6,7},{0,1,5,4},{2,3,7,6},{3,0,4,7},{1,2,6,5}};
        Point[] tapered={new Point(-6,0,0),new Point(0,-1,-1),new Point(0,-1,1),new Point(0,1,1),
                new Point(0,1,-1),new Point(6,0,0)};
        int[][] taperedFaces={{0,2,1},{0,3,2},{0,4,3},{0,1,4},{5,1,2},{5,2,3},{5,3,4},{5,4,1}};
        double[][] directions={{1,0,0},{0,1,0},{0,0,1}};
        var abrupt=AreaRule.fitCached(box,boxFaces,directions);
        var streamlined=AreaRule.fitCached(tapered,taperedFaces,directions);
        var moved=java.util.Arrays.stream(box).map(p->p.plus(new Point(10,-4,7))).toArray(Point[]::new);
        check(AreaRule.fitCached(moved,boxFaces,directions)==abrupt,"Pure translation reuses the fitted table");
        check(AreaRule.fitCached(box.clone(),boxFaces.clone(),directions)==abrupt,"Refit of the same geometry reuses the fitted table");
        check(streamlined!=abrupt,"New geometry gets its own wave drag table");
        check(streamlined.simulationDragArea(1,0,0,1.3)>0&&
                streamlined.simulationDragArea(1,0,0,1.3)<abrupt.simulationDragArea(1,0,0,1.3),
                "Gradual area variation creates less wave drag than abrupt ends at equal length and peak section");
        check(abrupt.simulationDragArea(1,0,0,.8)==0,"Area-rule drag has a transonic onset");
        for(double mach:new double[]{.82,.95,1,1.04,1.16,1.3,1.6,2,3,5,8,12}){
            double below=abrupt.simulationDragArea(1,0,0,mach-1e-5),above=abrupt.simulationDragArea(1,0,0,mach+1e-5);
            check(Math.abs(above-below)<.001,"Wave drag is continuous at Mach "+mach);
        }

        var hull=planar(new double[]{10},new double[]{1});
        var flow=new Flow(480,0,0,.1,300);
        var before=AeroCore.solveForces(hull,flow,false,0,0,0,SIMULATION);
        var simpleBefore=AeroCore.solveForces(hull,flow,false,0,0,0,SIMPLE);
        hull.areaRule=abrupt;
        var after=AeroCore.solveForces(hull,flow,false,0,0,0,SIMULATION);
        var simpleAfter=AeroCore.solveForces(hull,flow,false,0,0,0,SIMPLE);
        double q=.5*.1*480*480;
        check(Math.abs(before.fx()-after.fx()-q*abrupt.simulationDragArea(1,0,0,1.6))<1e-6,
              "The simulation solver applies the refined drag table");
        check(Math.abs(simpleBefore.fx()-simpleAfter.fx()-q*SIMPLE.waveDragScale()*abrupt.dragArea(1,0,0,1.6))<1e-6,
              "The simple solver applies its existing inexpensive area estimate");
        var rotated=AeroCore.atCenter(hull,0,0,0);
        rotated.pressureFrame=new FlowFrame(new Point(12,0,5),new Point(0,0,1),new Point(0,1,0),new Point(-1,0,0));
        check(rotated.areaRule==abrupt&&rotated.simulationWaveDragArea(0,0,1,1.6)==hull.simulationWaveDragArea(1,0,0,1.6),
              "Moving geometry samples the same fitted table in local axes");
    }
}
