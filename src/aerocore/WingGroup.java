// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** One finite-wing induced load for a parent and its attached controls. Own pressure/polar loads keep real levers. */
public final class WingGroup {
    private WingGroup(){}
    public static void apply(List<FlightSnapshot.Wing> wings,List<WingSurface.Load> loads,AeroCore.Flow flow,MassProperties mass,PhysicsSettings settings){
        for(int root=0;root<wings.size();root++){
            if(wings.get(root).group()!=root)continue;
            var main=wings.get(root);double total=0,area=0;
            for(int j=0;j<wings.size();j++)if(wings.get(j).group()==root){
                var member=wings.get(j);double align=member.surface().nx()*main.surface().nx()+member.surface().ny()*main.surface().ny()+member.surface().nz()*main.surface().nz();
                total+=loads.get(j).lift()*(align<0?-1:1);area+=member.surface().area();
            }
            double ux=flow.vx()+main.vx(),uy=flow.vy()+main.vy(),uz=flow.vz()+main.vz(),speed=Math.sqrt(ux*ux+uy*uy+uz*uz);
            double q=.5*Math.max(0,flow.density())*speed*speed;if(q<1e-9||area<=0)continue;
            double drag=total*total/(q*Math.PI*main.surface().span()*main.surface().span()*WingAerodynamics.efficiency(main.domain(),settings));
            drag*=WingAerodynamics.groundFactor(main.groundHeight(),main.surface().span());
            for(int j=0;j<wings.size();j++)if(wings.get(j).group()==root){
                var s=wings.get(j).surface();var old=loads.get(j);double share=drag*s.area()/area;
                double fx=-share*ux/speed,fy=-share*uy/speed,fz=-share*uz/speed;
                double rx=s.x()-mass.x(),ry=s.y()-mass.y(),rz=s.z()-mass.z();
                loads.set(j,new WingSurface.Load(old.fx()+fx,old.fy()+fy,old.fz()+fz,old.tx()+ry*fz-rz*fy,old.ty()+rz*fx-rx*fz,old.tz()+rx*fy-ry*fx,old.lift(),old.drag()+share,old.stalled()));
            }
        }
    }
}
