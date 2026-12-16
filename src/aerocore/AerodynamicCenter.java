// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.function.Function;

/** Local aerodynamic focus: the longitudinal point whose pitching-moment
 * derivative with respect to incidence is zero at fixed Mach and geometry.
 * Y/Z are the plane through the mass centre; a single pitch derivative does
 * not identify a unique unrestricted 3-D point. No pressure centroid is used. */
public final class AerodynamicCenter {
    private AerodynamicCenter(){}
    public record Point(double x,double y,double z,boolean valid) { }
    private static final double STEP=Math.toRadians(.5);

    public static Point calculate(AeroCore.Geometry g,AeroCore.Flow flow,double forwardX,double forwardZ,
            Function<AeroCore.Flow,AeroCore.Result> solver) {
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        double n=Math.hypot(forwardX,forwardZ);
        if(speed<2||!Double.isFinite(speed)||n<1e-9)return new Point(g.cgX,g.cgY,g.cgZ,false);
        double fx=forwardX/n,fz=forwardZ/n;
        var plus=solver.apply(incidence(flow,fx,fz,STEP));
        var minus=solver.apply(incidence(flow,fx,fz,-STEP));
        double plusCl=plus.cl(),minusCl=minus.cl();
        double dNormal=(plus.fy()-minus.fy())/(2*STEP);
        double dPitch=((-fz)*(plus.tx()-minus.tx())+fx*(plus.tz()-minus.tz()))/(2*STEP);
        // Flat derivatives in stall or purely spanwise flow have no identifiable focus.
        if(!Double.isFinite(dNormal)||!Double.isFinite(dPitch)||Math.abs(plusCl-minusCl)<.02 || Math.abs(dNormal)<1e-8)
            return new Point(g.cgX,g.cgY,g.cgZ,false);
        double along=dPitch/dNormal;
        if(!Double.isFinite(along))return new Point(g.cgX,g.cgY,g.cgZ,false);
        return new Point(g.cgX+fx*along,g.cgY,g.cgZ+fz*along,true);
    }

    /** Rotate only freestream incidence, preserving speed, sideslip and Mach. */
    public static AeroCore.Flow incidence(AeroCore.Flow flow,double fx,double fz,double delta) {
        double along=flow.vx()*fx+flow.vz()*fz,up=flow.vy(),c=Math.cos(delta),s=Math.sin(delta);
        double next=along*c+up*s,nextUp=up*c-along*s;
        return new AeroCore.Flow(flow.vx()+fx*(next-along),nextUp,flow.vz()+fz*(next-along),flow.density(),flow.soundSpeed());
    }

    public static AeroCore.Result withCenter(AeroCore.Geometry g,AeroCore.Result force,Point p,double fx,double fz) {
        double n=Math.hypot(fx,fz),along=p.valid()&&n>1e-9?((p.x()-g.cgX)*fx+(p.z()-g.cgZ)*fz)/n:0;
        return new AeroCore.Result(force.fx(),force.fy(),force.fz(),force.tx(),force.ty(),force.tz(),force.cl(),force.cd(),
                p.valid()?p.x():g.cgX,-along/Math.max(.001,g.chord),force.mach(),force.alphaDeg(),force.stalled(),
                force.liftArea(),force.frontalArea(),force.wettedArea(),force.dragArea(),force.bluntness());
    }
}
