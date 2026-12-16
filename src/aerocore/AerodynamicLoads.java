// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Recompute diagnostics in wind axes after adding a physical load, never change a force for display. */
public final class AerodynamicLoads {
    private AerodynamicLoads(){}
    public static AeroCore.Result result(AeroCore.Geometry g,AeroCore.Flow f,double fx,double fy,double fz,double tx,double ty,double tz,double wet,boolean stalled){
        double speed=Math.sqrt(f.vx()*f.vx()+f.vy()*f.vy()+f.vz()*f.vz()),q=.5*Math.max(0,f.density())*speed*speed;
        double vx=speed>1e-8?f.vx()/speed:1,vy=speed>1e-8?f.vy()/speed:0,vz=speed>1e-8?f.vz()/speed:0;
        double lx=-vy*vx,ly=1-vy*vy,lz=-vy*vz,len=Math.sqrt(lx*lx+ly*ly+lz*lz);
        double lift=len>1e-8?(fx*lx+fy*ly+fz*lz)/len:0,drag=-(fx*vx+fy*vy+fz*vz),den=q*Math.max(.001,g.sRef);
        return new AeroCore.Result(fx,fy,fz,tx,ty,tz,den>1e-9?lift/den:0,den>1e-9?drag/den:0,g.cgX,0,speed/Math.max(1,f.soundSpeed()),Math.toDegrees(Math.atan2(-f.vy(),Math.hypot(f.vx(),f.vz()))),stalled,0,0,wet,q>1e-9?drag/q:0,0);
    }
}
