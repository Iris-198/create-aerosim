// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.AeroCore.Geometry;
import aerocore.CompressionZones.Point;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/** In-process timing with four loaded rotors and an active supersonic hull per ship. */
public final class FlightBudgetBenchmark {
    private static final int PANELS=1000, WARMUP=1400, STEPS=900;
    private static final int ROTORS=4, BLADES=8;
    private static final double DT=.01;
    private static volatile double force;

    public static void main(String[] args) {
        System.out.printf(Locale.ROOT,"FlightBudgetBenchmark fixture: panels_per_ship=%d rotors_per_ship=%d blades_per_rotor=%d%n",
                PANELS,ROTORS,BLADES);
        if(args.length==1&&args[0].equals("--preflight")){
            long start=System.nanoTime();
            aerocore.mod.FitStartup.prime();
            long ready=System.nanoTime();
            var first=fitSnapshot(CompressibleFlightSmokeTest.SIMPLE,new Flow(800,12,18,.1,343));
            CompressibleFlightSmokeTest.check(first.geometry().count==PANELS,"Preflight fixture used the same hull");
            System.out.printf(Locale.ROOT,"FlightBudgetBenchmark startup_preload_ms=%.3f first_fit_after_preload_ms=%.3f%n",
                (ready-start)/1e6,(System.nanoTime()-ready)/1e6);
            return;
        }
        long start=System.nanoTime();
        var cold=fitSnapshot(CompressibleFlightSmokeTest.SIMPLE,new Flow(800,12,18,.1,343));
        CompressibleFlightSmokeTest.check(cold.geometry().count==PANELS,"Benchmark panel count");
        System.out.printf(Locale.ROOT,"FlightBudgetBenchmark cold_fit_ms=%.3f%n",(System.nanoTime()-start)/1e6);
        if(args.length==1&&args[0].equals("--fit-only"))return;
        for(int i=0;i<8;i++)fitSnapshot(CompressibleFlightSmokeTest.SIMPLE,cold.flow());
        measure(CompressibleFlightSmokeTest.SIMPLE,4);
        measure(CompressibleFlightSmokeTest.SIMULATION,2);
        measure(CompressibleFlightSmokeTest.SIMULATION,4);
    }

    private static FlightSnapshot fitSnapshot(PhysicsSettings settings,Flow flow) {
        var geometry=fitHull();
        var wings=new ArrayList<FlightSnapshot.Wing>();
        wings.add(new FlightSnapshot.Wing(CompressibleFlightSmokeTest.wing(.2),0,0,0));
        for(int shaft=0;shaft<ROTORS;shaft++){
            var hub=new Point((shaft%2==0?1:-1)*5,1,6+shaft/2*12);
            for(int blade=0;blade<BLADES;blade++){
                var sample=CompressibleFlightSmokeTest.rotor(76,16,BLADES,blade*2*Math.PI/BLADES,hub);
                wings.add(sample.withTopology(-1,3,false,shaft*BLADES+blade));
            }
        }
        return new FlightSnapshot(geometry,flow,0,0,0,CompressibleFlightSmokeTest.MASS,settings,wings);
    }

    private static void measure(PhysicsSettings settings,int ships) {
        var snapshots=new FlightSnapshot[ships];
        var fitting=new long[ships];
        var initial=new Flow(800,12,18,.1,343);
        for(int ship=0;ship<ships;ship++){
            long start=System.nanoTime();
            snapshots[ship]=fitSnapshot(settings,initial);
            fitting[ship]=System.nanoTime()-start;
        }
        long[] perShip=new long[ships*STEPS], aggregate=new long[STEPS];
        long gcBefore=0;
        for(int step=-WARMUP;step<STEPS;step++){
            if(step==0)gcBefore=collectionTime();
            double pitch=.025*step;
            long total=0;
            for(int ship=0;ship<ships;ship++){
                long start=System.nanoTime();
                var air=AirState.fromPressure(.95+.04*Math.sin(pitch),288.15);
                var flow=air.flow(800,15*Math.sin(pitch),24*Math.cos(pitch),.1);
                var result=snapshots[ship].solveStep(flow,DT,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY).requested();
                force=result.fx()+result.fy()+result.tz();
                long elapsed=System.nanoTime()-start;
                total+=elapsed;
                if(step>=0)perShip[step*ships+ship]=elapsed;
            }
            if(step>=0)aggregate[step]=total;
        }
        long gcMillis=collectionTime()-gcBefore;
        long stepsOverFive=Arrays.stream(perShip).filter(nanos->nanos>5_000_000).count();
        CompressibleFlightSmokeTest.check(Double.isFinite(force)&&force!=0,"Benchmark retained real aerodynamic loads");
        Arrays.sort(perShip);Arrays.sort(aggregate);Arrays.sort(fitting);
        System.out.printf(Locale.ROOT,
            "FlightBudgetBenchmark %s: ships=%d ship_p95_ms=%.3f aggregate_p95_ms=%.3f aggregate_max_ms=%.3f fit_max_ms=%.3f ship_max_ms=%.3f gc_ms=%d over_5_ms=%d%n",
            settings.simple()?"SIMPLE":"SIMULATION",ships,p95(perShip),p95(aggregate),
            aggregate[aggregate.length-1]/1e6,fitting[fitting.length-1]/1e6,perShip[perShip.length-1]/1e6,gcMillis,stepsOverFive);
    }

    private static long collectionTime() {
        long total=0;
        for(var collector:ManagementFactory.getGarbageCollectorMXBeans())
            total+=Math.max(0,collector.getCollectionTime());
        return total;
    }

    private static double p95(long[] samples) {
        return samples[(int)Math.ceil(samples.length*.95)-1]/1e6;
    }

    private static Geometry fitHull() {
        var g=new Geometry(PANELS);
        var faces=new int[PANELS][4];
        var points=new Point[(PANELS/50)*102];
        for(int zone=0;zone<PANELS/50;zone++){
            double angle=Math.toRadians(zone%4==0?-8-zone*.5:10+zone*2.6);
            double x=Math.cos(angle),y=Math.sin(angle);
            int k=zone*102;
            for(int row=0;row<=50;row++){
                points[k+row*2]=new Point(0,0,zone+row*.1);
                points[k+row*2+1]=new Point(x,y,zone+row*.1);
                if(row==50)break;
                g.add((float)y,(float)-x,0,.1f,(float)(.5*x),(float)(.5*y),(float)(zone+row*.1));
                faces[zone*50+row]=new int[]{k+row*2,k+row*2+1,k+row*2+3,k+row*2+2};
            }
        }
        g.hullPressureModel=true;
        g.compression=CompressionZones.fitMeasured(g,faces,points);
        g.areaRule=AreaRule.fit(points,faces,new double[][]{{1,0,0},{0,1,0},{0,0,1}});
        return g;
    }
}
