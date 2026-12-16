// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.List;
import java.util.function.DoubleFunction;

/** Time and rotor-phase sampling followed by one final impulse budget. */
public final class DynamicSampling {
    public static final double INTERVAL=.025;
    private DynamicSampling(){}
    public record Sample(FlightSnapshot snapshot,FlightSnapshot.Step step,int count){}
    public static Sample solve(AeroCore.Flow flow,double dt,double linearLimit,double angularLimit,DoubleFunction<FlightSnapshot> capture){
        return solve(flow,dt,linearLimit,angularLimit,0,capture);
    }

    public static Sample solve(AeroCore.Flow flow,double dt,double linearLimit,double angularLimit,
                               double rotorRate,DoubleFunction<FlightSnapshot> capture){
        return solve(flow,dt,linearLimit,angularLimit,rotorRate,16,capture);
    }
    public static Sample solve(AeroCore.Flow flow,double dt,double linearLimit,double angularLimit,
                               double rotorRate,int sampleLimit,DoubleFunction<FlightSnapshot> capture){
        int temporal=(int)Math.ceil(dt/INTERVAL-1e-9);
        int azimuth=azimuthSamples(rotorRate,dt);
        int count=Math.clamp(Math.max(temporal,azimuth),1,Math.clamp(sampleLimit,1,16));
        double step=dt/count;
        AeroCore.Result sum=null;FlightSnapshot last=null;
        for(int i=0;i<count;i++){
            double partial=Math.clamp(1-(count-1-i+(azimuth>1?.5:0))*step*20,0,1);last=capture.apply(partial);if(last==null)return null;
            var r=last.solveStep(flow,step,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY).requested();sum=sum==null?r:AeroTotals.addBody(sum,r);
        }
        var average=AeroUnits.scaleLoad(sum,1.0/count);
        if(azimuth>1){
            last=capture.apply(1);
            if(last==null)return null;
        }
        var result=AeroTotals.combine(last.geometry(),average,List.of(),flow,0);
        return new Sample(last,new FlightSnapshot.Step(result,ImpulseBudget.apply(result,last.mass(),dt,1,linearLimit,angularLimit)),count);
    }

    public static int azimuthSamples(double rate,double dt){
        return Math.clamp((int)Math.ceil(Math.abs(rate)*dt/Math.toRadians(15)-1e-9),1,16);
    }
}
