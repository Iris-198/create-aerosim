// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 补偿已实测的Rapier线性阻尼v/(1+d·dt)，不属于气动力或安全限幅预算。 */
public record UniversalDragCompensation(double ix,double iy,double iz) {
    public static final UniversalDragCompensation ZERO=new UniversalDragCompensation(0,0,0);
    public static UniversalDragCompensation calculate(double mass,double vx,double vy,double vz,double drag,double dt) {
        double speed=Math.sqrt(vx*vx+vy*vy+vz*vz),k=mass*drag*dt;
        if(!Double.isFinite(speed)||speed<.1||!Double.isFinite(k)||mass<=0||drag<0||dt<=0)return ZERO;
        double x=k*vx,y=k*vy,z=k*vz;
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z)?new UniversalDragCompensation(x,y,z):ZERO;
    }
}
