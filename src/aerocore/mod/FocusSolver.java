// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3dc;

/** 焦点只在五tick诊断路径求解，差分不触碰任何冲量或物理作用点。 */
public final class FocusSolver {
    private FocusSolver(){}
    public record Evaluation(AeroCore.Result total,AerodynamicCenter.Point focus){}
    public static Evaluation evaluate(FlightSnapshot snapshot) {
        var flow=snapshot.flow();double n=Math.hypot(flow.vx(),flow.vz());
        double fx=n>1e-9?flow.vx()/n:0,fz=n>1e-9?flow.vz()/n:0;
        var point=AerodynamicCenter.calculate(snapshot.geometry(),flow,fx,fz,snapshot::solve);
        var g=snapshot.geometry();double reach=Math.max(1,g.chord);
        for(int i=0;i<g.count;i++)reach=Math.max(reach,Math.abs((g.cx[i]-g.cgX)*fx+(g.cz[i]-g.cgZ)*fz));
        for(var w:snapshot.wings())reach=Math.max(reach,Math.abs((w.surface().x()-snapshot.mass().x())*fx+(w.surface().z()-snapshot.mass().z())*fz)+w.surface().chord()+w.surface().span());
        for(var part:snapshot.bodies()){var p=part.geometry();for(int i=0;i<p.count;i++)reach=Math.max(reach,Math.abs((p.cx[i]-p.cgX)*fx+(p.cz[i]-p.cgZ)*fz)+p.chord);}
        if(point.valid()&&Math.abs((point.x()-g.cgX)*fx+(point.z()-g.cgZ)*fz)>reach*3)
            point=new AerodynamicCenter.Point(g.cgX,g.cgY,g.cgZ,false);
        return new Evaluation(AerodynamicCenter.withCenter(snapshot.geometry(),snapshot.solve(flow),point,fx,fz),point);
    }
    public static Evaluation evaluate(AeroRegistry.ShipAero ship,ServerSubLevel sub,AeroCore.Flow flow,Vector3dc omega) {
        var snapshot=PhysicsSnapshot.capture(ship,sub,flow,omega,PhysicsSettings.DEFAULT);
        if(snapshot==null)throw new IllegalArgumentException("mass snapshot invalid");
        return evaluate(snapshot);
    }
    public static void update(AeroRegistry.ShipAero ship) {
        var snapshot=ship.physicsSnapshot;
        if(snapshot==null||!ship.logic.aeroEnabled()||System.nanoTime()-ship.lastSolveNanos>1_000_000_000L) {
            ship.lastAerodynamicCenter=null;ship.displayedFocus=null;return;
        }
        var evaluation=evaluate(snapshot);var p=evaluation.focus();var g=snapshot.geometry();
        synchronized(ship) {
            if(ship.physicsSnapshot!=snapshot)return;
            if(!p.valid()){
                ship.lastAerodynamicCenter=null;ship.displayedFocus=null;ship.displaySampleTime=0;
                return;
            }
            var next=new org.joml.Vector3d(p.x()+g.originX,p.y()+g.originY,p.z()+g.originZ);
            double dt=ship.displaySampleTime==0?.25:Math.min(.5,(System.nanoTime()-ship.displaySampleTime)/1e9);
            if(ship.displayedFocus==null)ship.displayedFocus=next;
            else {
                var delta=new org.joml.Vector3d(next).sub(ship.displayedFocus);
                double max=Math.max(1,g.chord)*dt;
                if(delta.length()>max)delta.normalize(max);
                ship.displayedFocus.add(delta.mul(1-Math.exp(-dt/.25)));
            }
            ship.lastAerodynamicCenter=new AerodynamicCenter.Point(ship.displayedFocus.x,ship.displayedFocus.y,ship.displayedFocus.z,true);
            ship.displaySampleTime=System.nanoTime();
            // Diagnostic focus never overwrites the physical force/CL shown in the HUD.
        }
    }
}
