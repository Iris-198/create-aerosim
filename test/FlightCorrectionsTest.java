// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import aerocore.mod.gpu.VortexTrail;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class FlightCorrectionsTest {
    private static final PhysicsSettings SIM=PhysicsSettings.DEFAULT.withMode(AeroMode.SIMULATION,288.15,1);
    private static final Point ZERO=new Point(0,0,0);
    private static int count;

    public static void main(String[] args){
        forceMoments();
        reverseFlow();
        segmentedWingAndPitchDamping();
        rotorWake();
        audio();
        check(FlightCorrectionsTest.class.getClassLoader().getResource("aerocore/mod/SonicBoomServer.class")==null,
            "legacy broadcast event is absent from the production JAR");
        System.out.println("FlightCorrectionsTest: "+count+" passed");
    }

    private static void segmentedWingAndPitchDamping(){
        var wing=new WingSurface(0,0,0,2,6,1,0,0,0,1,0,WingProfile.LAMINAR);
        var domain=WingAerodynamics.compile(wing,WingPartition.single());
        double area=domain.elements().stream().mapToDouble(WingAerodynamics.Element::area).sum();
        check(domain.elements().size()==36,"wing uses 12 span by 3 chord integration cells");
        check(Math.abs(area-wing.area())<1e-8,"chordwise segmentation conserves measured wing area");
        var flow=new AeroCore.Flow(50,-4,0,.1,343);
        var load=WingAerodynamics.solve(wing,domain,flow,0,0,0,SIM,Double.POSITIVE_INFINITY);
        var mass=new MassProperties(100,0,0,0,100,100,100,0,0,0);
        var memory=new UnsteadyFlow();
        var stationary=memory.apply("pitch",wing,flow,load,mass,.05,0,0,0);
        var rotating=memory.apply("pitch",wing,flow,load,mass,.05,0,0,1);
        check(rotating.tz()<stationary.tz(),"positive pitch rate receives opposing Cmq moment");
        var first=memory.lagDownwash("wake",0,0,0,.05,2,40);
        var delayed=memory.lagDownwash("wake",0,10,0,.05,2,40);
        check(delayed[1]>0&&delayed[1]<10,"downwash responds with a convective first-order lag");
    }

    private static void forceMoments(){
        var g=new AeroCore.Geometry(2).add(0,1,0,4,2,1,0).add(0,1,0,2,0,0,3);
        g.sRef=4;
        g.span=4;
        var translation=new Point(3,1,-2);
        for(boolean fitted:new boolean[]{false,true}){
            g.hullPressureModel=fitted;
            for(boolean induced:new boolean[]{false,true}){
                var f=new AeroCore.Flow(45,-45,0,.1,343);
                var old=AeroCore.solveForces(g,f,induced,0,0,0,SIM);
                var moved=AeroCore.solveForces(AeroCore.atCenter(g,3,1,-2),f,induced,0,0,0,SIM);
                var expected=new Point(old.tx(),old.ty(),old.tz()).minus(translation.cross(new Point(old.fx(),old.fy(),old.fz())));
                var actual=new Point(moved.tx(),moved.ty(),moved.tz());
                check(actual.minus(expected).length()<1e-9,"net force and torque share the same reference point");
            }
        }
    }

    private static void reverseFlow(){
        var wing=new WingSurface(0,0,0,2,6,1,0,0,0,1,0,WingProfile.LAMINAR).withMeasuredCamber(.025);
        var domain=WingAerodynamics.uniform(wing);
        var forward=new AeroCore.Flow(50,-5,0,.1,343);
        var backward=new AeroCore.Flow(-50,-5,0,.1,343);
        var f=WingAerodynamics.solve(wing,domain,forward,0,0,0,SIM,Double.POSITIVE_INFINITY);
        var b=WingAerodynamics.solve(wing,domain,backward,0,0,0,SIM,Double.POSITIVE_INFINITY);
        check(f.lift()>b.lift() && b.lift()>0,"reversed cambered section loses its forward-flow camber lift");
        check(f.tz()>0 && b.tz()<0,"pressure centre shifts towards the edge facing the flow");
        check(b.fx()*backward.vx()+b.fy()*backward.vy()<0,"reverse drag opposes motion");
        var mass=new MassProperties(100,0,0,0,100,100,100,0,0,0);
        var simple=SimpleAerodynamics.wing(wing,domain,backward,0,0,0,mass,PhysicsSettings.DEFAULT);
        var rotating=WingAerodynamics.solveRotating(wing,domain,backward,.01,0,0,0,0,0,SIM,Double.POSITIVE_INFINITY,List.of());
        check(simple.tz()<0 && rotating.tz()<0,"simple and rotating solvers share the reverse-edge force centre");
        var fore=WingAerodynamics.Incidence.of(.000001,20);
        var aft=WingAerodynamics.Incidence.of(-.000001,20);
        check(Math.abs(fore.alpha()-aft.alpha())<1e-6 && aft.reversed()<1e-10,"flow passes continuously through broadside");
    }

    private static void rotorWake(){
        var wing=new WingSurface(4,0,0,0,0,1,1,0,0,0,1,0,WingProfile.LAMINAR,WingPlanform.rectangle(1,3),.08).withInstallation(17,0);
        var domain=WingAerodynamics.compileBlade(wing,WingPartition.single(),4,false);
        var aeroWing=new FlightSnapshot.Wing(wing,0,0,-320,domain,Double.POSITIVE_INFINITY,0,80,0,true)
            .withTopology(-1,3,false,new UUID(2,3)).withRotor(new FlightSnapshot.Rotor(ZERO,new Point(0,1,0),80,1));
        var flow=new AeroCore.Flow(0,0,0,1.225,343);
        var mass=new MassProperties(100,0,0,0,100,100,100,0,0,0);
        var g=new AeroCore.Geometry(0);
        var snapshot=new FlightSnapshot(g,flow,0,0,0,mass,SIM,List.of(aeroWing));
        var air=new Condensation.Air(.98,288.15,1);
        var cloud=Condensation.build(snapshot,air,List.of(4.0));
        check(cloud.emitters().size()==1,"only the outer tip emits in hover");
        var e=cloud.emitters().getFirst();
        check(Condensation.rotorTip(e) && e.speed()>320 && Math.abs(e.axis().y())>.99,"tip uses local tangential speed and shaft direction");
        check(Condensation.build(snapshot,new Condensation.Air(0,288.15,1),List.of()).emitters().isEmpty(),"dry air has no condensation");
        var unrelated=new FlightSnapshot.Wing(wing,0,0,0,domain,Double.POSITIVE_INFINITY);
        var reordered=new FlightSnapshot(g,flow,0,0,0,mass,SIM,List.of(unrelated,aeroWing));
        check(Condensation.build(reordered,air,List.of()).emitters().getFirst().group()==e.group(),"rotor tip ID survives wing reorder");

        var trail=new VortexTrail(new UUID(2,9));
        var side=new Point(0,0,1);
        var wake=new Point(0,6,0);
        trail.update(0,List.of(new VortexTrail.Source(e.group(),ZERO,ZERO,side,.3,.8,150,1,wake)));
        var next=new Point(5,0,0);
        trail.update(.05,List.of(new VortexTrail.Source(e.group(),next,next,side,.3,.8,150,1,wake)));
        var segments=new ArrayList<VortexTrail.Segment>();
        trail.collect(.2,ZERO,segments,4);
        check(segments.size()==1 && segments.getFirst().a().y()>segments.getFirst().b().y(),
            "rotating tip stays connected across a five-block sample and advects axially");
    }

    private static void audio(){
        double spin=Math.TAU*6;
        check(FlightSoundModel.rotorPitch(spin,2)==1 && FlightSoundModel.rotorPitch(spin,3)==1.5,
            "source pitch follows blade passages per second");
        check(FlightSoundModel.airflow(100,false,4,0,0,0,.3)==0,"wind sound attenuates in vacuum");
        check(FlightSoundModel.airflow(100,false,4,1,.5,.3,1.2)>FlightSoundModel.airflow(100,false,4,1,0,0,.3),
            "incidence, sideslip and Mach feed the wind sound curve");
    }

    private static void check(boolean condition,String name){
        if(!condition)throw new AssertionError(name);
        count++;
        System.out.println("PASS "+name);
    }
}
