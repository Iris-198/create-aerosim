// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 先汇总再按秒限幅，记录保留比例与同向作用于船体的最终气动冲量。 */
public record ImpulseBudget(double ix,double iy,double iz,double ax,double ay,double az,double linearRatio,double angularRatio) {
    public static ImpulseBudget apply(AeroCore.Result r,MassProperties mass,double dt,double scale,double acceleration,double angularAcceleration) {
        if(!mass.valid()||!Double.isFinite(dt)||dt<=0||!Double.isFinite(scale)||scale<0)throw new IllegalArgumentException("invalid impulse input");
        double k=dt*scale,x=r.fx()*k,y=r.fy()*k,z=r.fz()*k,a=r.tx()*k,b=r.ty()*k,c=r.tz()*k;
        double magnitude=Math.sqrt(x*x+y*y+z*z),angular=mass.angularDelta(a,b,c);
        double linearRatio=magnitude>1e-12?Math.min(1,mass.mass()*acceleration*dt/magnitude):1;
        double angularRatio=angular>1e-12?Math.min(1,angularAcceleration*dt/angular):1;
        return new ImpulseBudget(x*linearRatio,y*linearRatio,z*linearRatio,a*angularRatio,b*angularRatio,c*angularRatio,linearRatio,angularRatio);
    }
}
