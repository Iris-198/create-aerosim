// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.CompressionZones.State;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Deflection polar for fitted control surfaces. Body axes and the actual lever determine the kind of moment. */
public final class ControlSurfaceAerodynamics {
    private static final double ALPHA_CHANGE=Math.toRadians(2);
    private static final double DEFLECTION_CHANGE=Math.toRadians(2.5);
    private static final double DIFFERENCE=Math.toRadians(.5);
    private static final double MACH_CHANGE=.06;
    private static final int REFRESH_LIMIT=4;

    private ControlSurfaceAerodynamics(){}

    /** Neutral may include the fitted installation angle. A trailing control turns the stream less than an all-moving wing. */
    public record Input(WingSurface neutral,boolean trailing) {
        double effectiveness(){return trailing?.72:1;}
    }

    public record Derivative(double clPerRadian,double cdPerRadian){}

    record Geometry(double area,double chordCentre,double spanCentre,double cellChord,double chord,double aspect,
                    double thickness,double camber,double sweepCos,double clMax,double cd0,double liftScale,double dragScale) {
        static Geometry fit(WingSurface surface,List<WingAerodynamics.Element> elements,WingPlanform shape) {
            double area=0,c=0,s=0,cell=0,chord=0,t=0,camber=0,sweep=0,cl=0,cd=0,liftScale=0,dragScale=0;
            for(var element:elements){
                double weight=element.area()*element.exposure();
                var parameters=element.parameters();
                var profile=parameters.profile(surface);
                area+=weight;c+=weight*element.chordPosition();s+=weight*element.spanPosition();
                cell+=weight*element.chord();chord+=weight*element.sectionChord();
                t+=weight*surface.thicknessRatio(element.sectionChord());
                if(!parameters.symmetric(surface))camber+=weight*surface.measuredCamber();
                sweep+=weight*Math.cos(element.sweep());cl+=weight*profile.clMax;cd+=weight*profile.cd0;
                liftScale+=weight*parameters.liftScale();dragScale+=weight*parameters.dragScale();
            }
            double weight=Math.max(area,1e-9);
            double span=shape==null?surface.span():shape.spanMax()-shape.spanMin();
            double aspect=span*span/Math.max(1e-9,shape==null?surface.area():shape.area());
            return new Geometry(area,c/weight,s/weight,cell/weight,chord/weight,aspect,t/weight,
                camber/weight,sweep/weight,cl/weight,cd/weight,liftScale/weight,dragScale/weight);
        }
    }

    private record Sample(double cl,double cd,double separation,boolean stalled){}
    private record Tangent(double alpha,double delta,double mach,double reversed,PhysicsSettings settings,
                           double effectiveness,Sample centre,double liftSlope,double dragSlope) {
        boolean matches(double a,double d,double m,double r,PhysicsSettings setting,double effectiveness) {
            return settings.stallRetention()==setting.stallRetention()&&settings.clScale()==setting.clScale()
                &&settings.waveDragScale()==setting.waveDragScale()&&this.effectiveness==effectiveness&&Math.abs(alpha-a)<ALPHA_CHANGE
                &&Math.abs(delta-d)<DEFLECTION_CHANGE&&Math.abs(mach-m)<MACH_CHANGE&&Math.abs(reversed-r)<.08
                &&region(mach)==region(m);
        }

        Sample at(double a,double d,double reversalDrag,double separation,boolean stalled) {
            double change=(a-alpha)+effectiveness*(d-delta);
            return new Sample(centre.cl+liftSlope*change,
                Math.max(.001,centre.cd+dragSlope*change+reversalDrag),separation,stalled);
        }

        Derivative deflection(){return new Derivative(liftSlope*effectiveness,dragSlope*effectiveness);}
    }

    public static final class Cache {
        private final Map<Object,Entry> surfaces=new ConcurrentHashMap<>();
        private int remaining;
        private long refreshes;

        private static final class Entry {
            volatile List<WingAerodynamics.Element> elements;
            final Geometry geometry;
            volatile Tangent tangent;
            Entry(List<WingAerodynamics.Element> elements,Geometry geometry){this.elements=elements;this.geometry=geometry;}
        }

        void begin(){remaining=REFRESH_LIMIT;}
        void clear(){surfaces.clear();remaining=0;refreshes=0;}
        void retain(Collection<?> keys){surfaces.keySet().retainAll(keys);}
        long refreshes(){return refreshes;}
        Derivative derivative(Object key){
            var entry=surfaces.get(key);var tangent=entry==null?null:entry.tangent;
            return tangent==null?null:tangent.deflection();
        }

        private Entry geometry(Object key,WingSurface surface,WingAerodynamics.Domain domain,boolean live) {
            var old=surfaces.get(key);
            if(old!=null&&(old.elements==domain.elements()||old.elements.equals(domain.elements()))){
                if(live)old.elements=domain.elements();
                return old;
            }
            var fitted=domain.controlGeometry();
            var entry=new Entry(domain.elements(),fitted==null?Geometry.fit(surface,domain.elements(),domain.shape()):fitted);
            if(live)surfaces.put(key,entry);
            return entry;
        }

        private Tangent tangent(Entry entry,double alpha,double delta,double mach,double reversed,
                                PhysicsSettings settings,double effectiveness,boolean live) {
            var previous=entry.tangent;
            if(previous!=null&&previous.matches(alpha,delta,mach,reversed,settings,effectiveness))return previous;
            if(!live||remaining<=0)return null;
            remaining--;
            refreshes++;
            double angle=alpha+effectiveness*delta;
            var centre=polar(entry.geometry,angle,mach,reversed,settings);
            var before=polar(entry.geometry,angle-DIFFERENCE,mach,reversed,settings);
            var after=polar(entry.geometry,angle+DIFFERENCE,mach,reversed,settings);
            var tangent=new Tangent(alpha,delta,mach,reversed,settings,effectiveness,centre,
                (after.cl-before.cl)/(2*DIFFERENCE),(after.cd-before.cd)/(2*DIFFERENCE));
            entry.tangent=tangent;
            return tangent;
        }
    }

    static WingSurface.Load solve(FlightSnapshot.Wing wing,WingAerodynamics.Domain domain,Flow flow,MassProperties mass,
                                  PhysicsSettings settings,List<State> compressions,Cache cache,boolean live) {
        var input=wing.controlInput();
        if(input==null||settings.solver()==0)return null;
        var surface=wing.surface();
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        if(!(speed>1e-6)||flow.density()<=0)return new WingSurface.Load(0,0,0,0,0,0,0,0,false);
        var frame=surface.aerodynamicAxes();var neutral=input.neutral.aerodynamicAxes();
        double along=dot(flow,frame[0]),normal=dot(flow,frame[2]);
        var actual=WingAerodynamics.Incidence.of(along,normal);
        var atRest=WingAerodynamics.Incidence.of(dot(flow,neutral[0]),dot(flow,neutral[2]));
        // Entering a different flow-facing edge needs the full section model at the actual pose.
        if(Math.abs(actual.reversed()-atRest.reversed())>.35)return null;
        var entry=cache.geometry(wing.identity(),surface,domain,live);
        var g=entry.geometry;
        double pressureRatio=1,mach=speed/Math.max(1,flow.soundSpeed());
        CompressionZones.Cone strongest=null;double upstream=mach;
        for(var compression:compressions){
            var cone=compression.at(surface.x(),surface.y(),surface.z());
            if(cone!=null&&(strongest==null||cone.pressure()>strongest.pressure())){
                strongest=cone;upstream=compression.mach();
            }
        }
        if(strongest!=null){
            double weight=AeroCore.compressionWeight(upstream);
            mach+=(strongest.machAfter()-mach)*weight;
            pressureRatio+=weight*(Shock.dynamicPressureRatio(upstream,strongest.machAfter(),strongest.pressure())-1);
        }
        mach*=g.sweepCos;
        double effectiveDelta=Math.clamp(actual.alpha()-atRest.alpha(),-Math.PI/2,Math.PI/2);
        double effectiveness=input.effectiveness(),angle=atRest.alpha()+effectiveDelta*effectiveness;
        double reversedDrag=actual.extraDrag()*g.dragScale;
        var tangent=settings.simulation()?cache.tangent(entry,atRest.alpha(),effectiveDelta,mach,actual.reversed(),settings,effectiveness,live):null;
        Sample load;
        if(tangent==null){
            var exact=polar(g,angle,mach,actual.reversed(),settings);
            load=new Sample(exact.cl,exact.cd+reversedDrag,exact.separation,exact.stalled);
        }else{
            double separation=WingCompressibility.separation(mach,angle,g.thickness);
            double correctedDrag=reversedDrag+settings.waveDragScale()*(WingCompressibility.waveDrag(mach,g.thickness)
                -WingCompressibility.waveDrag(tangent.mach,g.thickness))*g.dragScale;
            load=tangent.at(atRest.alpha(),effectiveDelta,correctedDrag,separation,tangent.centre.stalled);
        }
        double q=.5*flow.density()*(along*along+normal*normal)*pressureRatio;
        double lift=load.cl*q*g.area;
        double induced=load.cl*load.cl*domain.inductionScale()*WingAerodynamics.groundFactor(wing.groundHeight(),surface.span())
            /(Math.PI*Math.max(.3,g.aspect)*WingAerodynamics.efficiency(domain,settings));
        double drag=(load.cd+induced)*q*g.area;
        double vx=flow.vx()/speed,vy=flow.vy()/speed,vz=flow.vz()/speed;
        var n=frame[2];double projection=normal/speed;
        double lx=n[0]-projection*vx,ly=n[1]-projection*vy,lz=n[2]-projection*vz;
        double length=Math.sqrt(lx*lx+ly*ly+lz*lz),scale=length>1e-6?lift/length:0;
        double fx=scale*lx-drag*vx,fy=scale*ly-drag*vy,fz=scale*lz-drag*vz;
        double cp=g.chordCentre+(1-2*actual.reversed())*(.25*g.cellChord
            -(WingCompressibility.focusShift(mach,g.thickness)+.035*load.separation)*g.chord);
        double rx=surface.x()+cp*surface.forwardX()+g.spanCentre*surface.spanX()-mass.x();
        double ry=surface.y()+cp*surface.forwardY()+g.spanCentre*surface.spanY()-mass.y();
        double rz=surface.z()+cp*surface.forwardZ()+g.spanCentre*surface.spanZ()-mass.z();
        return new WingSurface.Load(fx,fy,fz,ry*fz-rz*fy,rz*fx-rx*fz,rx*fy-ry*fx,lift,drag,load.stalled,load.separation>.5);
    }

    /** Linear lift derivative with the same CLmax, thickness and separated-flow behavior as the measured wing. */
    private static Sample polar(Geometry g,double angle,double mach,double reversed,PhysicsSettings settings) {
        double slope=WingCompressibility.liftSlope(mach,g.aspect);
        double separation=WingCompressibility.separation(mach,angle,g.thickness);
        double raw=slope*(angle+WingCompressibility.camberIncidence(mach,g.camber,reversed))*(1-.33*separation)*g.liftScale;
        double limit=Math.max(.01,g.clMax*settings.clScale());
        double cl=StallEnvelope.limit(raw,limit,slope,settings.stallRetention());
        double sine=Math.sin(angle);
        double cd=(g.cd0+settings.waveDragScale()*WingCompressibility.waveDrag(mach,g.thickness)+.16*separation
            +.012*cl*cl+(.45+.65*WingCompressibility.stallDrag(raw,limit,settings))*sine*sine)*g.dragScale;
        return new Sample(cl,cd,separation,Math.abs(raw)>limit);
    }

    private static int region(double mach){return mach<.8?0:mach<1?1:mach<1.28?2:3;}
    private static double dot(Flow flow,double[] direction){
        return flow.vx()*direction[0]+flow.vy()*direction[1]+flow.vz()*direction[2];
    }
}
