// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Bounded analytic lift and distributed damping without a regional shock solver. */
public final class SimpleAerodynamics {
    private SimpleAerodynamics(){}
    public static WingSurface.Load wing(WingSurface w,WingAerodynamics.Domain d,AeroCore.Flow f,
            double wx,double wy,double wz,MassProperties mass,PhysicsSettings settings){
        double fx=0,fy=0,fz=0,tx=0,ty=0,tz=0,lift=0,drag=0;
        var frame=w.aerodynamicAxes();var n=frame[2];var forward=frame[0];boolean stalled=false,shockSeparated=false;
        for(var e:d.elements()){
            double ox=e.chordPosition()*w.forwardX()+e.spanPosition()*w.spanX(),oy=e.chordPosition()*w.forwardY()+e.spanPosition()*w.spanY(),oz=e.chordPosition()*w.forwardZ()+e.spanPosition()*w.spanZ();
            double ux=f.vx()+wy*oz-wz*oy,uy=f.vy()+wz*ox-wx*oz,uz=f.vz()+wx*oy-wy*ox;
            double speed=Math.sqrt(ux*ux+uy*uy+uz*uz);if(speed<1e-7)continue;
            double vx=ux/speed,vy=uy/speed,vz=uz/speed;
            double normal=ux*n[0]+uy*n[1]+uz*n[2],along=ux*forward[0]+uy*forward[1]+uz*forward[2];
            var incidence = WingAerodynamics.Incidence.of(along,normal);
            var p=e.parameters();
            double mach=speed/Math.max(1,f.soundSpeed())*Math.cos(e.sweep());
            var section=WingCompressibility.section(w,e,incidence.alpha(),mach,settings,p.symmetric(w),incidence.reversed());
            double cl=StallEnvelope.limit(section.cl(),section.limit(),section.slope(),settings.stallRetention())*p.liftScale();
            stalled|=Math.abs(section.cl())>section.limit();
            double qa=.5*Math.max(0,f.density())*(along*along+normal*normal)*e.area()*e.exposure();
            double sin=Math.sin(incidence.alpha());
            double li=qa*cl,di=qa*((section.cd()+.012*cl*cl+.45*sin*sin)*p.dragScale()+cl*cl*d.inductionScale()/(Math.PI*Math.max(.3,w.aspectRatio())*WingAerodynamics.efficiency(d,settings)));
            double dot=n[0]*vx+n[1]*vy+n[2]*vz,lx=n[0]-dot*vx,ly=n[1]-dot*vy,lz=n[2]-dot*vz,len=Math.sqrt(lx*lx+ly*ly+lz*lz);
            if(len>1e-7){lx/=len;ly/=len;lz/=len;}else{lx=ly=lz=0;}
            double ax=li*lx-di*vx,ay=li*ly-di*vy,az=li*lz-di*vz;
            double separation=settings.solver()==0?0:WingCompressibility.separation(mach,incidence.alpha(),w.thicknessRatio(e.sectionChord()));
            shockSeparated|=separation>.5;
            double cp=WingCompressibility.offset(w,e,mach,incidence.reversed(),separation,settings);
            double rx=w.x()+ox+cp*w.forwardX()-mass.x(),ry=w.y()+oy+cp*w.forwardY()-mass.y(),rz=w.z()+oz+cp*w.forwardZ()-mass.z();
            fx+=ax;fy+=ay;fz+=az;tx+=ry*az-rz*ay;ty+=rz*ax-rx*az;tz+=rx*ay-ry*ax;lift+=li;drag+=di;
        }
        return new WingSurface.Load(fx,fy,fz,tx,ty,tz,lift,drag,stalled,shockSeparated);
    }
    public static AeroCore.Result hull(AeroCore.Geometry g,AeroCore.Flow f,double wx,double wy,double wz){
        return hull(g,f,wx,wy,wz,PhysicsSettings.DEFAULT);
    }

    static AeroCore.Result hull(AeroCore.Geometry g,AeroCore.Flow f,double wx,double wy,double wz,PhysicsSettings settings){
        double fx=0,fy=0,fz=0,tx=0,ty=0,tz=0,wet=0;
        for(int i=0;i<g.count;i++){
            double rx=g.cx[i]-g.cgX,ry=g.cy[i]-g.cgY,rz=g.cz[i]-g.cgZ;
            double ux=f.vx()+wy*rz-wz*ry,uy=f.vy()+wz*rx-wx*rz,uz=f.vz()+wx*ry-wy*rx;
            double speed=Math.sqrt(ux*ux+uy*uy+uz*uz);if(speed<1e-7)continue;
            double area=g.area[i]*(g.exposure==null?1:g.exposure[i]),dot=ux*g.nx[i]+uy*g.ny[i]+uz*g.nz[i];wet+=area;
            // Opposes local normal motion on both sides; this supplies passive roll/pitch/yaw damping.
            double pressure=-.5*Math.max(0,f.density())*.65*dot*Math.abs(dot)*area;
            if(g.seamLeak!=null)pressure*=1-.65*Math.clamp(g.seamLeak[i],0,1);
            double skin=-.5*Math.max(0,f.density())*.003*speed*area;
            if(g.seamDrag!=null)skin-=.5*Math.max(0,f.density())*g.seamDrag[i]*speed*area;
            double ax=pressure*g.nx[i]+skin*ux,ay=pressure*g.ny[i]+skin*uy,az=pressure*g.nz[i]+skin*uz;
            fx+=ax;fy+=ay;fz+=az;tx+=ry*az-rz*ay;ty+=rz*ax-rx*az;tz+=rx*ay-ry*ax;
        }
        double speed=Math.sqrt(f.vx()*f.vx()+f.vy()*f.vy()+f.vz()*f.vz());
        if(speed>1e-7){
            double k=.5*f.density()*speed*settings.waveDragScale()
                *g.waveDragArea(f.vx()/speed,f.vy()/speed,f.vz()/speed,speed/Math.max(1,f.soundSpeed()));
            fx-=k*f.vx();fy-=k*f.vy();fz-=k*f.vz();
        }
        return AerodynamicLoads.result(g,f,fx,fy,fz,tx,ty,tz,wet,false);
    }
}
