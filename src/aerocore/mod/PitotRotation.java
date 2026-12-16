// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

/** Tick-time, shortest-arc animation. Re-targeting starts from the visible angle. */
public final class PitotRotation {
    private double from,to,start,lastTime=Double.NaN;
    public double sample(double time,double target) {
        if(!Double.isFinite(lastTime)||time<lastTime) {from=to=target;start=time;}
        double angle=value(time);
        double delta=wrap(target-to);
        if(Math.abs(delta)>1e-6) {from=angle;to=angle+wrap(target-angle);start=time;}
        lastTime=time;
        return value(time);
    }
    private double value(double time) {
        double t=Math.max(0,Math.min(1,(time-start)/8.0));
        return from+(to-from)*t*t*(3-2*t);
    }
    private static double wrap(double angle) {return ((angle+180)%360+360)%360-180;}
}
