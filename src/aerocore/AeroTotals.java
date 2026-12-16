// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.Collection;

/** 汇总蒙皮和机翼的力矩与系数，焦点诊断由整机导数求解器计算，不重复施力。 */
public final class AeroTotals {
    private AeroTotals(){ }
    /** 各机身域的载荷先按同一质心相加，最终系数只在combine中用整机参考量重新求。 */
    public static AeroCore.Result addBody(AeroCore.Result a,AeroCore.Result b){return new AeroCore.Result(a.fx()+b.fx(),a.fy()+b.fy(),a.fz()+b.fz(),a.tx()+b.tx(),a.ty()+b.ty(),a.tz()+b.tz(),0,0,a.acX(),0,a.mach(),a.alphaDeg(),a.stalled()||b.stalled(),a.liftArea()+b.liftArea(),a.frontalArea()+b.frontalArea(),a.wettedArea()+b.wettedArea(),a.dragArea()+b.dragArea(),a.bluntness());}
    public static AeroCore.Result combine(AeroCore.Geometry g,AeroCore.Result body,Collection<WingSurface.Load> loads,
            AeroCore.Flow flow,double wingArea) {
        double fx=body.fx(),fy=body.fy(),fz=body.fz(),tx=body.tx(),ty=body.ty(),tz=body.tz();boolean stall=body.stalled();
        for(var load:loads){fx+=load.fx();fy+=load.fy();fz+=load.fz();tx+=load.tx();ty+=load.ty();tz+=load.tz();stall|=load.stalled();}
        double v=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        double vx=v>1e-6?flow.vx()/v:1,vy=v>1e-6?flow.vy()/v:0,vz=v>1e-6?flow.vz()/v:0;
        double drag=-(fx*vx+fy*vy+fz*vz),lx=-vy*vx,ly=1-vy*vy,lz=-vy*vz;
        double ll=Math.sqrt(lx*lx+ly*ly+lz*lz);double lift=ll>1e-6?(fx*lx+fy*ly+fz*lz)/ll:0;
        double q=.5*flow.density()*v*v,area=Math.max(.001,g.sRef),den=Math.max(1e-9,q*area);
        return new AeroCore.Result(fx,fy,fz,tx,ty,tz,q>1e-9?lift/den:0,q>1e-9?Math.max(0,drag/den):0,body.acX(),body.staticMargin(),
                v/Math.max(1e-6,flow.soundSpeed()),Math.toDegrees(Math.atan2(-flow.vy(),Math.hypot(flow.vx(),flow.vz()))),stall,body.liftArea()+2*wingArea,body.frontalArea(),
                body.wettedArea()+2*wingArea,q>1e-9?Math.max(0,drag/q):0,body.bluntness());
    }
}
