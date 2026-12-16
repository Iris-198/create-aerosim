// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.CompressionZones.Point;
import java.util.List;

/** Annular blade-element/momentum equilibrium with signed inflow and Prandtl loss. */
public final class RotorAerodynamics {
    private static final int ITERATIONS=12;
    private static final int SIMPLE_ROTOR_SEGMENTS=40;
    private static final WingSurface.Load ZERO=new WingSurface.Load(0,0,0,0,0,0,0,0,false);

    private RotorAerodynamics() {}

    public static WingSurface.Load solve(FlightSnapshot.Wing blade, WingAerodynamics.Domain domain, Flow centre,
                                  MassProperties mass, PhysicsSettings settings, List<CompressionZones.State> shocks) {
        return solve(blade,domain,centre,mass,settings,shocks,Math.max(1,64/blade.rotor().blades()));
    }

    public static WingSurface.Load solve(FlightSnapshot.Wing blade,WingAerodynamics.Domain domain,Flow centre,
            MassProperties mass,PhysicsSettings settings,List<CompressionZones.State> shocks,int segmentBudget) {
        if (settings.simple() || settings.simulation()) return solveMeasured(blade,domain,centre,mass,settings,shocks,segmentBudget);
        var rotor=blade.rotor();
        var wing=blade.surface();
        var span=new Point(wing.spanX(),wing.spanY(),wing.spanZ());
        var chord=new Point(wing.forwardX(),wing.forwardY(),wing.forwardZ());
        var centrePoint=new Point(wing.x(),wing.y(),wing.z());
        var axis=rotor.axis();
        var omega=new Point(blade.wx(),blade.wy(),blade.wz());
        var shape=domain.shape()==null?wing.planform():domain.shape();
        var bounds=shape.bounds();
        var radialCentre=centrePoint.minus(rotor.hub());
        double root=radius(axis,radialCentre.plus(span.times(bounds[1])));
        double tip=radius(axis,radialCentre.plus(span.times(bounds[3])));
        if(root>tip){double swap=root;root=tip;tip=swap;}
        double centreDensity=centre.density();
        if(centreDensity<=0 || tip-root<.01)return ZERO;
        var result=ZERO;
        var baseVelocity=new Point(centre.vx(),centre.vy(),centre.vz());
        for(var element:domain.elements()){
            var offset=chord.times(element.chordPosition()).plus(span.times(element.spanPosition()));
            var radial=radialCentre.plus(offset);
            double radius=radius(axis,radial);
            if(radius<.01)continue;
            var tangent=axis.cross(radial).unit();
            var velocity=baseVelocity.plus(omega.cross(offset));
            double axial=velocity.dot(axis), rotation=velocity.dot(tangent);
            double width=Math.max(.001,element.area()/element.chord());
            var strip=domain.withElements(List.of(element)).withInduction(0).withVortex(0);
            double axialInduced=0, swirl=0;
            double annulus=4*Math.PI*centreDensity*radius*width;
            double bound=Math.max(2,.75*Math.abs(rotor.rate()*radius));
            for(int i=0;i<ITERATIONS;i++){
                var load=section(wing,strip,velocity.plus(axis.times(axialInduced)).minus(tangent.times(swirl)),centre,mass,settings,blade.groundHeight(),shocks);
                var force=new Point(load.fx(),load.fy(),load.fz());
                double demand=force.dot(axis)*rotor.blades()/annulus;
                double axialTarget=Math.clamp(induction(axial,demand),-bound,bound);
                double swirlTarget=-force.dot(tangent)*rotor.blades()
                    /(annulus*Math.max(.05*Math.abs(rotation)+.25,Math.abs(axial+axialInduced)));
                swirlTarget=Math.clamp(swirlTarget,-.5*Math.abs(rotation),.5*Math.abs(rotation));
                axialInduced+=.30*(axialTarget-axialInduced);
                swirl+=.25*(swirlTarget-swirl);
            }
            var finalVelocity=velocity.plus(axis.times(axialInduced)).minus(tangent.times(swirl));
            double loss=loss(rotor.blades(),root,tip,radius,Math.atan2(Math.abs(finalVelocity.dot(axis)),Math.abs(finalVelocity.dot(tangent))));
            result=add(result,section(wing,strip,finalVelocity,centre,mass,settings,blade.groundHeight(),shocks),loss);
        }
        return result;
    }

    public static double tipMach(double angularRate, double radius, double axialSpeed, double soundSpeed) {
        return Math.hypot(angularRate * radius, axialSpeed) / Math.max(1, soundSpeed);
    }

    public record CollectiveDerivative(double axialForcePerRadian,double shaftTorquePerRadian){}

    /** Optional local analysis using the same BEM as the force step. Installation is the blade's signed pitch. */
    public static CollectiveDerivative collectiveDerivative(FlightSnapshot.Wing blade,Flow centre,MassProperties mass,
                                                             PhysicsSettings settings,List<CompressionZones.State> shocks) {
        var surface=blade.surface();
        double angle=.5;
        var low=blade.withSurface(surface.withInstallation(surface.pitch()-angle,surface.roll()));
        var high=blade.withSurface(surface.withInstallation(surface.pitch()+angle,surface.roll()));
        var before=solve(low,blade.domain(),centre,mass,settings,shocks);
        var after=solve(high,blade.domain(),centre,mass,settings,shocks);
        double divisor=Math.toRadians(2*angle);
        var force=new Point(after.fx()-before.fx(),after.fy()-before.fy(),after.fz()-before.fz());
        var moment=new Point(after.tx()-before.tx(),after.ty()-before.ty(),after.tz()-before.tz());
        var rotor=blade.rotor();
        var lever=rotor.hub().minus(new Point(mass.x(),mass.y(),mass.z()));
        return new CollectiveDerivative(force.dot(rotor.axis())/divisor,moment.minus(lever.cross(force)).dot(rotor.axis())/divisor);
    }

    private static WingSurface.Load solveMeasured(FlightSnapshot.Wing blade, WingAerodynamics.Domain domain,
            Flow flow, MassProperties mass, PhysicsSettings settings, List<CompressionZones.State> shocks,int segmentBudget) {
        if (flow.density() <= 0 || domain.elements().isEmpty()) return ZERO;
        var rotor = blade.rotor();
        var wing = blade.surface();
        var axis = rotor.axis();
        var centre = new Point(wing.x(), wing.y(), wing.z());
        var relative = centre.minus(rotor.hub());
        var chord = new Point(wing.forwardX(), wing.forwardY(), wing.forwardZ());
        var span = new Point(wing.spanX(), wing.spanY(), wing.spanZ());
        var basis = wing.aerodynamicAxes();
        var forward = new Point(basis[0][0], basis[0][1], basis[0][2]);
        var normal = new Point(basis[2][0], basis[2][1], basis[2][2]);
        var shape=domain.shape()==null?wing.planform():domain.shape();
        double a=radius(axis,relative.plus(span.times(shape.spanMin())));
        double b=radius(axis,relative.plus(span.times(shape.spanMax())));
        double root = Math.min(a, b), tip = Math.max(a, b);
        if (tip - root < .01) return ZERO;
        double ax=axis.x(),ay=axis.y(),az=axis.z(),wx=blade.wx(),wy=blade.wy(),wz=blade.wz();
        double tipMach=tipMach(rotor.rate(),tip,flow.vx()*ax+flow.vy()*ay+flow.vz()*az,flow.soundSpeed());
        var elements = domain.elements();
        int perBlade=settings.simple()?Math.min(6,Math.max(1,SIMPLE_ROTOR_SEGMENTS/Math.max(1,rotor.blades()))):24;
        int budget = Math.min(perBlade,Math.max(1,segmentBudget));
        int groups = Math.min(elements.size(), budget);
        var trial = new SectionLoad();
        double fx=0,fy=0,fz=0,tx=0,ty=0,tz=0,lift=0,drag=0;
        boolean stalled = false, shockSeparated=false;
        for (int group = 0; group < groups; group++) {
            int from = group * elements.size() / groups, to = (group + 1) * elements.size() / groups;
            var element = elements.get((from + to - 1) / 2);
            double area = 0, chordMoment = 0, spanMoment = 0;
            for (int i = from; i < to; i++) {
                var part = elements.get(i);
                double weight = part.area() * part.exposure();
                area += weight;
                chordMoment += weight * part.chordPosition();
                spanMoment += weight * part.spanPosition();
            }
            if (area <= 1e-8) continue;
            double u=chordMoment/area,v=spanMoment/area;
            double ox=chord.x()*u+span.x()*v,oy=chord.y()*u+span.y()*v,oz=chord.z()*u+span.z()*v;
            double radX=relative.x()+ox,radY=relative.y()+oy,radZ=relative.z()+oz;
            double tangentX=ay*radZ-az*radY,tangentY=az*radX-ax*radZ,tangentZ=ax*radY-ay*radX;
            double r=Math.sqrt(tangentX*tangentX+tangentY*tangentY+tangentZ*tangentZ);
            if (r < .01) continue;
            tangentX/=r;tangentY/=r;tangentZ/=r;
            double ux=flow.vx()+wy*oz-wz*oy,uy=flow.vy()+wz*ox-wx*oz,uz=flow.vz()+wx*oy-wy*ox;
            double axial=ux*ax+uy*ay+uz*az,rotation=ux*tangentX+uy*tangentY+uz*tangentZ;
            double momentumArea = 4 * Math.PI * flow.density() * r * Math.max(.001, area / element.sectionChord());
            double bound = Math.max(2, .75 * Math.abs(rotor.rate() * r));
            double vi = 0, swirl = 0;
            double bandMach = tipMach * r / tip;
            double stationX=centre.x()+ox,stationY=centre.y()+oy,stationZ=centre.z()+oz;
            double upstream = 0;
            CompressionZones.Cone shock = null;
            if (settings.simulation()) for (var state : shocks) {
                var candidate = state.at(stationX,stationY,stationZ);
                if (candidate != null && (shock == null || candidate.pressure() > shock.pressure())) {
                    shock = candidate;
                    upstream = state.mach();
                }
            }
            double shockWeight = shock == null ? 0 : AeroCore.compressionWeight(upstream);
            double pressure = shock == null ? 1 : 1 + shockWeight * (Shock.dynamicPressureRatio(upstream, shock.machAfter(), shock.pressure()) - 1);
            double viscous = settings.simulation() ? 2 * (AirViscosity.cf(Math.sqrt(ux*ux+uy*uy+uz*uz), element.sectionChord(),
                bandMach, settings.airDensity(), settings.temperature()) - .003) : 0;
            trial.prepare(wing,element,settings,bandMach,viscous);
            int iterations = settings.simple() ? 2 : 4;
            for (int i = 0; i <= iterations; i++) {
                trial.evaluate(settings,forward,normal,ux+ax*vi-tangentX*swirl,
                    uy+ay*vi-tangentY*swirl,uz+az*vi-tangentZ*swirl,
                    flow,pressure*area,bandMach,shockWeight,shock==null?0:shock.machAfter());
                if (i == iterations) break;
                double demand=(trial.fx*ax+trial.fy*ay+trial.fz*az)*rotor.blades()/momentumArea;
                double spinForce=trial.fx*tangentX+trial.fy*tangentY+trial.fz*tangentZ;
                double target = -spinForce * rotor.blades() /
                    (momentumArea * Math.max(.05 * Math.abs(rotation) + .25, Math.abs(axial + vi)));
                vi += .46 * (Math.clamp(induction(axial,demand),-bound,bound) - vi);
                swirl += .40 * (Math.clamp(target,-.5*Math.abs(rotation),.5*Math.abs(rotation)) - swirl);
            }
            double axialSpeed=axial+vi,tangentialSpeed=rotation-swirl;
            double planeSpeedSquared=axialSpeed*axialSpeed+tangentialSpeed*tangentialSpeed;
            double inflowSine=planeSpeedSquared>0?Math.abs(axialSpeed)/Math.sqrt(planeSpeedSquared):0;
            double prandtl = lossFromSine(rotor.blades(),root,tip,r,inflowSine);
            double x = trial.fx * prandtl, y = trial.fy * prandtl, z = trial.fz * prandtl;
            double cp = WingCompressibility.offset(wing, element, trial.mach, trial.reversed,trial.separation,settings);
            double rx=stationX+chord.x()*cp-mass.x(),ry=stationY+chord.y()*cp-mass.y(),rz=stationZ+chord.z()*cp-mass.z();
            fx+=x;fy+=y;fz+=z;tx+=ry*z-rz*y;ty+=rz*x-rx*z;tz+=rx*y-ry*x;
            lift+=trial.lift*prandtl;drag+=trial.drag*prandtl;stalled|=trial.stalled;
            shockSeparated|=trial.separation>.5;
        }
        return new WingSurface.Load(fx,fy,fz,tx,ty,tz,lift,drag,stalled,shockSeparated);
    }

    private static final class SectionLoad {
        double fx,fy,fz,lift,drag,mach,reversed,separation;
        boolean stalled;
        private double thickness,aspect,sweepCos,camber,limit,cd0,liftScale,dragScale;
        private double fixedMach,fixedSlope,fixedCd,fixedPenalty;

        void prepare(WingSurface wing,WingAerodynamics.Element element,PhysicsSettings settings,double bandMach,double viscous){
            var p=element.parameters();
            var profile=p.profile(wing);
            thickness=wing.thicknessRatio(element.sectionChord());aspect=wing.aspectRatio();
            sweepCos=Math.cos(element.sweep());camber=p.symmetric(wing)?0:wing.measuredCamber();
            limit=settings.clScale()*profile.clMax;cd0=profile.cd0+viscous;
            liftScale=p.liftScale();dragScale=p.dragScale();
            if(settings.simple()){
                fixedMach=bandMach*sweepCos;
                fixedSlope=WingCompressibility.liftSlope(fixedMach,aspect);
                fixedCd=cd0+settings.waveDragScale()*WingCompressibility.waveDrag(fixedMach,thickness);
                fixedPenalty=AeroModel.smoothstep(.82,1.16,Math.max(bandMach,fixedMach));
            }
        }

        void evaluate(PhysicsSettings settings,Point f,Point n,double x,double y,double z,Flow air,
                      double area,double bandMach,double shockWeight,double machAfter){
            double speed = Math.sqrt(x*x+y*y+z*z);
            if (speed < 1e-6) { fx=fy=fz=lift=drag=mach=reversed=separation=0; stalled=false; return; }
            double along=x*f.x()+y*f.y()+z*f.z(), vertical=x*n.x()+y*n.y()+z*n.z();
            double alpha=WingAerodynamics.Incidence.angle(along,vertical);
            double planeSpeedSquared=along*along+vertical*vertical;
            reversed=along>=0?0:AeroModel.smoothstep(0,.5,-along/Math.sqrt(planeSpeedSquared));
            double slope,cd,penalty;
            if(settings.simple()){
                mach=fixedMach;slope=fixedSlope;cd=fixedCd;penalty=fixedPenalty;
            }else{
                double local=speed/Math.max(1,air.soundSpeed());
                mach=(local+(machAfter-local)*shockWeight)*sweepCos;
                slope=WingCompressibility.liftSlope(mach,aspect);
                cd=cd0+settings.waveDragScale()*WingCompressibility.waveDrag(mach,thickness);
                penalty=AeroModel.smoothstep(.82,1.16,Math.max(bandMach,mach));
            }
            separation=WingCompressibility.separation(mach,alpha,thickness);
            double incidence=camber==0?alpha:alpha+WingCompressibility.camberIncidence(mach,camber,reversed);
            double raw=slope*incidence*(1-.33*separation)*liftScale;
            double cl=StallEnvelope.limit(raw,limit,slope,settings.stallRetention());
            double vx=x/speed,vy=y/speed,vz=z/speed,dot=vertical/speed;
            double lx=n.x()-dot*vx,ly=n.y()-dot*vy,lz=n.z()-dot*vz,l=Math.sqrt(lx*lx+ly*ly+lz*lz);
            double qa=.5*air.density()*planeSpeedSquared*area;
            lift=cl*qa*(1-.27*penalty);
            stalled=Math.abs(raw)>limit;
            double sineSquared=planeSpeedSquared==0?0:vertical*vertical/planeSpeedSquared;
            drag=Math.max(.001,cd+.16*separation+reversed*(.018+.22*sineSquared)+.012*cl*cl+.095*penalty
                +1.1*WingCompressibility.stallDrag(raw,limit,settings)*sineSquared)*qa*dragScale;
            double scale=l>1e-6?lift/l:0;
            fx=scale*lx-drag*vx;fy=scale*ly-drag*vy;fz=scale*lz-drag*vz;
        }
    }

    static double loss(int blades,double root,double tip,double radius,double angle){
        return lossFromSine(blades,root,tip,radius,Math.abs(Math.sin(angle)));
    }

    private static double lossFromSine(int blades,double root,double tip,double radius,double inflowSine){
        double sine=Math.max(.025,inflowSine);
        double outer=prandtl(.5*blades*Math.max(0,tip-radius)/(Math.max(.01,radius)*sine));
        double inner=root<=.01?1:prandtl(.5*blades*Math.max(0,radius-root)/(root*sine));
        return Math.max(.04,outer*inner);
    }

    private static double prandtl(double f){return 2/Math.PI*Math.acos(Math.exp(-f));}
    private static double radius(Point axis,Point position){return axis.cross(position).length();}

    // Steady momentum, demand = vi * |axial + vi|. Select the small
    // perturbation branch in clean through-flow and bound the recirculation region.
    static double induction(double axial,double demand){
        if(demand==0)return 0;
        double sign=Math.signum(demand), load=Math.abs(demand), upstream=axial*sign;
        if(upstream>=0)return sign*2*load/(upstream+Math.sqrt(upstream*upstream+4*load));
        double inflow=-upstream, ratio=load/(inflow*inflow);
        if(ratio<.23)return sign*2*load/(inflow+Math.sqrt(inflow*inflow-4*load));
        double reversed=.5*(inflow+Math.sqrt(inflow*inflow+4*load));
        double blend=AeroModel.smoothstep(.23,.60,ratio);
        return sign*(inflow*(1-Math.sqrt(.08))*.5*(1-blend)+reversed*blend);
    }

    private static WingSurface.Load section(WingSurface wing,WingAerodynamics.Domain strip,Point velocity,Flow ambient,
                                            MassProperties mass,PhysicsSettings settings,double height,List<CompressionZones.State> shocks){
        var flow=new Flow(velocity.x(),velocity.y(),velocity.z(),ambient.density(),ambient.soundSpeed());
        return WingAerodynamics.solve(wing,strip,flow,mass.x(),mass.y(),mass.z(),settings,height,shocks);
    }

    public static WingSurface.Load add(WingSurface.Load a,WingSurface.Load b,double scale){
        return new WingSurface.Load(a.fx()+b.fx()*scale,a.fy()+b.fy()*scale,a.fz()+b.fz()*scale,
            a.tx()+b.tx()*scale,a.ty()+b.ty()*scale,a.tz()+b.tz()*scale,
            a.lift()+b.lift()*scale,a.drag()+b.drag()*scale,a.stalled()||b.stalled(),a.shockSeparated()||b.shockSeparated());
    }
}
