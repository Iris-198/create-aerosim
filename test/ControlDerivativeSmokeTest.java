// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class ControlDerivativeSmokeTest {
    private static final Flow AIR=new Flow(90,0,0,.1,343);
    private static final MassProperties MASS=CompressibleFlightSmokeTest.MASS;
    private static final double DT=.01;
    private static volatile double benchmarkMoment;

    public static void main(String[] args) {
        for(var settings:List.of(CompressibleFlightSmokeTest.SIMPLE,CompressibleFlightSmokeTest.SIMULATION)){
            signedLoads(settings);
            collective(settings);
        }
        cache();
        System.out.println("ControlDerivativeSmokeTest: elevator, ailerons, rudder, flaps, collective and cached updates passed");
        benchmark(CompressibleFlightSmokeTest.SIMPLE);
        benchmark(CompressibleFlightSmokeTest.SIMULATION);
    }

    private static void signedLoads(PhysicsSettings settings) {
        var elevator=surface(-4,0,false);
        var up=load(settings,AIR,new UnsteadyFlow(),input(elevator,8,"elevator",false));
        var down=load(settings,AIR,new UnsteadyFlow(),input(elevator,-8,"elevator",false));
        check(up.fy()>0&&up.tz()<0&&down.fy()<0&&down.tz()>0,"Elevator exchanges lift for opposing tail pitch moment");
        var positive=load(settings,AIR,new UnsteadyFlow(),input(surface(0,-4,false),8,"left",true),input(surface(0,4,false),-8,"right",true));
        var negative=load(settings,AIR,new UnsteadyFlow(),input(surface(0,-4,false),-8,"left",true),input(surface(0,4,false),8,"right",true));
        check(Math.abs(positive.fy())<1e-6&&positive.tx()>0&&negative.tx()<0,"Ailerons produce a signed roll couple");
        var rudder=surface(-4,0,true);
        var right=load(settings,AIR,new UnsteadyFlow(),input(rudder,8,"rudder",false));
        var left=load(settings,AIR,new UnsteadyFlow(),input(rudder,-8,"rudder",false));
        check(right.fz()>0&&right.ty()>0&&left.fz()<0&&left.ty()<0,"Rudder produces signed side force and yaw");
        var flapLeft=surface(0,-4,false);var flapRight=surface(0,4,false);
        var stowed=load(settings,AIR,new UnsteadyFlow(),input(flapLeft,0,"left",true),input(flapRight,0,"right",true));
        var deployed=load(settings,AIR,new UnsteadyFlow(),input(flapLeft,10,"left",true),input(flapRight,10,"right",true));
        check(deployed.fy()>stowed.fy()&&deployed.fx()<stowed.fx()&&Math.abs(deployed.tx())<1e-6,"Flaps increase lift and drag without differential roll");
        var zero=load(settings,new Flow(90,0,0,0,343),new UnsteadyFlow(),input(elevator,8,"tail",false));
        check(zero.fy()==0&&zero.tz()==0,"Deflection cannot produce forces in vacuum");
    }

    private static void cache() {
        var control=surface(-4,0,false);
        var domain=WingAerodynamics.compileUncut(control,0,false,false);
        var history=new UnsteadyFlow();
        var simulation=CompressibleFlightSmokeTest.SIMULATION;
        load(simulation,AIR,history,input(control,5,"tail",false,domain));
        var derivative=history.controls().derivative("tail");
        check(history.controls().refreshes()==1&&derivative.clPerRadian()>0&&derivative.cdPerRadian()>0,"Simulation stores signed derivatives");
        var a=load(simulation,AIR,history,input(control,5.1,"tail",false,domain));
        var b=load(simulation,AIR,new UnsteadyFlow(),input(control,5.1,"tail",false,domain));
        check(history.controls().refreshes()==1&&Math.abs(a.fy()/b.fy()-1)<.02,"Sub-threshold deflection reuses the local tangent");
        var atmosphere=simulation.withMode(AeroMode.SIMULATION,287.9,.97);
        load(atmosphere,AIR,history,input(control,5.1,"tail",false,domain));
        check(history.controls().refreshes()==1,"Pressure and temperature changes reuse the tangent inside its Mach region");
        load(simulation,AIR,history,input(control,9,"tail",false,domain));
        check(history.controls().refreshes()==2,"Deflection crosses its threshold");
        load(simulation,new Flow(90,-7,0,.1,343),history,input(control,9,"tail",false,domain));
        check(history.controls().refreshes()==3,"Angle of attack crosses its threshold");
        load(simulation,new Flow(161,-12.522222,0,.1,343),history,input(control,9,"tail",false,domain));
        check(history.controls().refreshes()==4,"Mach crosses its threshold");

        var simple=new UnsteadyFlow();
        load(CompressibleFlightSmokeTest.SIMPLE,AIR,simple,input(control,9,"tail",false,domain));
        check(simple.controls().refreshes()==0,"Simple mode uses the analytic lift derivative");

        var controls=new ArrayList<FlightSnapshot.Wing>();
        for(int i=0;i<8;i++)controls.add(input(control,8,"tail "+i,false,domain));
        var many=new UnsteadyFlow();
        var snapshot=snapshot(simulation,AIR,many,controls);
        snapshot.solve(new Flow(150,10,0,.1,343));
        check(many.controls().refreshes()==0,"Hypothetical diagnostic solves leave the derivative cache alone");
        var result=snapshot.solveStep(AIR,DT,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY).requested();
        check(many.controls().refreshes()==4&&result.fy()>0,"Refresh budget defers work and keeps all control loads");
        snapshot.solveStep(AIR,DT,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY);
        check(many.controls().refreshes()==8,"Deferred controls receive their own fit on a later step");
        many.retain(List.of("tail 0"));
        check(many.controls().derivative("tail 7")==null,"Removing a wing discards its derivatives");
    }

    private static void collective(PhysicsSettings settings) {
        var rotor=CompressibleFlightSmokeTest.rotor(42,12,8,0);
        var flow=new Flow(rotor.vx(),0,rotor.vz(),.1,343);
        var derivative=RotorAerodynamics.collectiveDerivative(rotor,flow,MASS,settings,List.of());
        check(derivative.axialForcePerRadian()>0&&derivative.shaftTorquePerRadian()<0,
            "Collective sensitivity reflects signed BEM thrust and resisting shaft torque");
    }

    private static void benchmark(PhysicsSettings settings){
        var memory=new UnsteadyFlow();
        var passes=new FlightSnapshot[6];
        var tail=surface(-4,0,false);var rudder=surface(-4,0,true);
        var left=surface(0,-4,false);var right=surface(0,4,false);
        var domain=WingAerodynamics.compileUncut(tail,0,false,false);
        for(int i=0;i<passes.length;i++){
            double angle=2+2*i;
            passes[i]=snapshot(settings,AIR,memory,List.of(input(tail,angle,"elevator",false,domain),
                input(rudder,angle,"rudder",false,domain),input(left,-angle,"left",true,domain),input(right,angle,"right",true,domain)));
        }
        var samples=new long[2048];
        for(int i=-4096;i<samples.length;i++){
            var pass=passes[Math.floorMod(i/8,passes.length)];
            long start=System.nanoTime();
            benchmarkMoment=pass.solveStep(AIR,DT,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY).requested().tz();
            if(i>=0)samples[i]=System.nanoTime()-start;
        }
        check(Double.isFinite(benchmarkMoment)&&benchmarkMoment!=0,"Control workload produces a moment");
        Arrays.sort(samples);
        System.out.printf(Locale.ROOT,"ControlDerivativeBenchmark %s: four_controls_p95_ms=%.4f%n",
            settings.simple()?"SIMPLE":"SIMULATION",samples[(int)Math.ceil(samples.length*.95)-1]/1e6);
    }

    private static WingSurface surface(double x,double z,boolean vertical) {
        return new WingSurface(x,0,z,1,0,0,0,vertical?1:0,vertical?0:1,0,vertical?0:1,vertical?1:0,
            WingProfile.LOW_SPEED,WingPlanform.rectangle(1,2),.1).withSymmetric(true);
    }

    private static FlightSnapshot.Wing input(WingSurface neutral,double angle,String id,boolean trailing) {
        return input(neutral,angle,id,trailing,WingAerodynamics.compileUncut(neutral,0,false,false));
    }

    private static FlightSnapshot.Wing input(WingSurface neutral,double angle,String id,boolean trailing,WingAerodynamics.Domain domain) {
        return new FlightSnapshot.Wing(neutral.withInstallation(angle,0),0,0,0,domain,Double.POSITIVE_INFINITY)
            .withTopology(-1,3,true,id).withControlInput(new ControlSurfaceAerodynamics.Input(neutral,trailing));
    }

    private static AeroCore.Result load(PhysicsSettings settings,Flow flow,UnsteadyFlow memory,FlightSnapshot.Wing... controls){
        return snapshot(settings,flow,memory,List.of(controls)).solveStep(flow,DT,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY).requested();
    }

    private static FlightSnapshot snapshot(PhysicsSettings settings,Flow flow,UnsteadyFlow memory,List<FlightSnapshot.Wing> controls) {
        return new FlightSnapshot(new AeroCore.Geometry(0),flow,0,0,0,MASS,settings,controls,List.of(),1,memory);
    }

    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
