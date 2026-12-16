// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** Measured geometry is compiled once. Cells own polar settings, the continuous wing owns stall and induction. */
public final class WingAerodynamics {
    private static final UUID UNCUT_ID=new UUID(0,0);
    private static final WingPartition UNCUT=new WingPartition(List.of(
        new WingPartition.Cell(UNCUT_ID,List.of(new WingPartition.Region(List.of())))));
    private static final int UNCUT_BLADE_CACHE_LIMIT=16;
    private static final LinkedHashMap<UncutBlade,Domain> UNCUT_BLADES=new LinkedHashMap<>(16,.75f,true);
    private record UncutBlade(WingPlanform shape,double offset) {
        @Override public int hashCode() { return 31*shape.hashCode()+Double.hashCode(offset); }
        @Override public boolean equals(Object other) {
            return other instanceof UncutBlade key&&Double.compare(offset,key.offset)==0&&shape.equals(key.shape);
        }
    }
    private WingAerodynamics(){}

    // Wake/force calculations use the real velocity, while the attached polar is local to the incoming edge.
    static record Incidence(double alpha, double reversed) {
        static Incidence of(double along, double normal) {
            if (along == 0 && normal == 0) return new Incidence(0, 0);
            return new Incidence(angle(along,normal),reverse(along,normal));
        }

        static double angle(double along,double normal){return Math.atan2(-normal,Math.abs(along));}
        static double reverse(double along,double normal){
            return along>=0?0:AeroModel.smoothstep(0,.5,-along/Math.hypot(along,normal));
        }

        double shift(double chord, double forwardOffset) {
            return forwardOffset + reversed * (-.25 * chord - forwardOffset);
        }

        double extraDrag() {
            return extraDrag(reversed,Math.sin(alpha));
        }
        static double extraDrag(double reversed,double sine){return reversed*(.018+.22*sine*sine);}
    }
    public record Element(UUID id,double area,double chordPosition,double spanPosition,double chord,double sweep,WingPartition.Parameters parameters,double exposure,double sectionChord){
        public Element(UUID id,double area,double chordPosition,double spanPosition,double chord,double sweep,WingPartition.Parameters parameters,double exposure){
            this(id,area,chordPosition,spanPosition,chord,sweep,parameters,exposure,chord);
        }
        public Element withExposure(double value){return new Element(id,area,chordPosition,spanPosition,chord,sweep,parameters,Math.max(.3,Math.min(1,value)),sectionChord);}
    }
    public record Domain(List<Element> elements,WingPlanform shape,double efficiency,List<WingFit.Piece> pieces,
                         double inductionScale,double vortexScale,ControlSurfaceAerodynamics.Geometry controlGeometry){
        public Domain(List<Element> elements,WingPlanform shape,double efficiency,List<WingFit.Piece> pieces,double inductionScale,double vortexScale) {
            this(elements,shape,efficiency,pieces,inductionScale,vortexScale,null);
        }
        public Domain(List<Element> elements,WingPlanform shape,double efficiency,List<WingFit.Piece> pieces){this(elements,shape,efficiency,pieces,1,1);}
        public Domain(List<Element> elements){this(elements,null,Double.NaN,List.of());}
        public Domain{elements=List.copyOf(elements);pieces=List.copyOf(pieces);}
        public Domain withElements(List<Element> value){return new Domain(value,shape,efficiency,pieces,inductionScale,vortexScale);}
        public Domain withInduction(double value){return value==inductionScale?this:new Domain(elements,shape,efficiency,pieces,value,vortexScale,controlGeometry);}
        public Domain withVortex(double value){return value==vortexScale?this:new Domain(elements,shape,efficiency,pieces,inductionScale,value,controlGeometry);}
    }
    public static Domain uniform(WingSurface s){return new Domain(List.of(new Element(new UUID(0,0),s.area(),0,0,s.chord(),0,WingPartition.Parameters.INHERIT,1)),s.planform(),WingFit.efficiency(s.planform()),List.of());}
    public static Domain compile(WingSurface s,WingPartition partition){return compile(s,partition,0,false);}
    public static Domain compileUncut(WingSurface s,double offset,boolean reverse,boolean blade) {
        if(!blade||reverse)return compile(s,UNCUT,offset,reverse,blade);
        // A blade's placement and collective are applied in BEM; the equal planform shares its neutral strips.
        var key=new UncutBlade(s.planform(),offset);
        synchronized(UNCUT_BLADES){
            var existing=UNCUT_BLADES.get(key);
            if(existing!=null)return existing;
        }
        var fitted=compile(s,UNCUT,offset,false,true);
        synchronized(UNCUT_BLADES){
            var existing=UNCUT_BLADES.putIfAbsent(key,fitted);
            if(UNCUT_BLADES.size()>UNCUT_BLADE_CACHE_LIMIT)UNCUT_BLADES.pollFirstEntry();
            return existing==null?fitted:existing;
        }
    }
    /** Geometry is compiled outside physics ticks. A free/custom split cannot invent span. */
    public static Domain compile(WingSurface s,WingPartition partition,double offset,boolean reverse){
        return compile(s,partition,offset,reverse,false);
    }
    public static Domain compileBlade(WingSurface s,WingPartition partition,double offset,boolean reverse){return compile(s,partition,offset,reverse,true);}
    private static Domain compile(WingSurface s,WingPartition partition,double offset,boolean reverse,boolean blade){
        var common=partition.cells().getFirst().parameters();
        var first=partition.cells().getFirst();
        boolean uncut=partition.cells().size()==1&&first.regions().size()==1
            &&first.regions().getFirst().planes().isEmpty()&&common.fit().mode()==0;
        if(!uncut){
            partition.measure(s.planform()); // Enforce the existing clipped-patch work budget.
            uncut=common.fit().mode()==0&&partition.cells().size()>1&&partition.cells().stream().allMatch(c->c.parameters().equals(common));
        }
        var pieces=uncut?List.of(new WingFit.Piece(first.id(),s.planform(),s.planform(),common)):WingFit.pieces(s,partition,offset,reverse);
        var shape=uncut?s.planform():WingFit.combined(pieces);
        var bounds=shape.bounds();
        var out=new ArrayList<Element>();
        for(var piece:pieces){
            var local=piece.shape();var b=local.bounds();var patches=local.patches();
            // Twelve frozen span stations resolve differential wing velocity; shaped/rotor geometry retains 24.
            int samples=blade?24:piece.parameters().fit().mode()==0?12:24;
            int chordSamples=blade?1:3;
            double chordWidth=(b[2]-b[0])/chordSamples;
            double loAll=piece.parameters().fit().mode()==0?bounds[1]:b[1],hiAll=piece.parameters().fit().mode()==0?bounds[3]:b[3];
            double width=(hiAll-loAll)/samples;
            int capacity=0;
            for(var patch:patches)capacity=Math.max(capacity,patch.length+16);
            var scratchA=new double[capacity];
            var scratchB=new double[capacity];
            for(int band=0;band<samples;band++){
                double lo=loAll+band*width,hi=lo+width,eps=Math.max(1e-8,width*1e-5);
                double frontLo=front(local,Math.max(b[1]+eps,lo+eps)),frontHi=front(local,Math.min(b[3]-eps,hi-eps));
                double sweep=Double.isFinite(frontLo)&&Double.isFinite(frontHi)?Math.atan2(Math.abs(frontHi-frontLo),Math.max(.0001,Math.min(hi,b[3])-Math.max(lo,b[1]))):0;
                double sectionChord=0;
                for(var interval:shape.chordIntervals((lo+hi)*.5)) sectionChord+=interval[1]-interval[0];
                for(int chordBand=0;chordBand<chordSamples;chordBand++){
                    double chordLo=b[0]+chordBand*chordWidth,chordHi=chordLo+chordWidth;
                    double area=0,cx=0,cy=0;
                    for(var patch:patches){
                        int n=clip(patch,patch.length,scratchA,1,-1,-lo);
                        n=clip(scratchA,n,scratchB,1,1,hi);
                        n=clip(scratchB,n,scratchA,0,-1,-chordLo);
                        n=clip(scratchA,n,scratchB,0,1,chordHi);
                        if(n<6)continue;
                        double twice=0,x=0,y=0;
                        for(int i=0;i<n;i+=2){int j=(i+2)%n;double cross=scratchB[i]*scratchB[j+1]-scratchB[j]*scratchB[i+1];twice+=cross;x+=(scratchB[i]+scratchB[j])*cross;y+=(scratchB[i+1]+scratchB[j+1])*cross;}
                        if(Math.abs(twice)<1e-12)continue;double a=Math.abs(twice)/2;area+=a;cx+=a*x/(3*twice);cy+=a*y/(3*twice);
                    }
                    if(area>1e-9){
                        double stripChord=Math.max(.01,area/Math.max(.001,Math.min(hi,b[3])-Math.max(lo,b[1])));
                        out.add(new Element(piece.id(),area,cx/area,cy/area,stripChord,sweep,piece.parameters(),1,Math.max(stripChord,sectionChord)));
                    }
                }
            }
        }
        double total=0;
        for(var element:out)total+=element.area();
        if(Math.abs(total-shape.area())>1e-6*Math.max(1,shape.area()))throw new IllegalArgumentException("拟合分片面积积分不一致");
        var controls=blade?null:ControlSurfaceAerodynamics.Geometry.fit(s,out,shape);
        return new Domain(out,shape,WingFit.efficiencyForWing(shape,offset),pieces,1,1,controls);
    }
    /** Base velocity is already evaluated at the blade centre. Add omega cross the station offset once. */
    static WingSurface.Load solveBlade(WingSurface wing,Domain domain,AeroCore.Flow flow,double wx,double wy,double wz,
            double cgX,double cgY,double cgZ,PhysicsSettings settings,double height,List<CompressionZones.State> compressions){
        double fx=0,fy=0,fz=0,tx=0,ty=0,tz=0,lift=0,drag=0;boolean stalled=false,shockSeparated=false;
        for(var element:domain.elements()){
            double x=element.chordPosition()*wing.forwardX()+element.spanPosition()*wing.spanX();
            double y=element.chordPosition()*wing.forwardY()+element.spanPosition()*wing.spanY();
            double z=element.chordPosition()*wing.forwardZ()+element.spanPosition()*wing.spanZ();
            var local=new AeroCore.Flow(flow.vx()+wy*z-wz*y,flow.vy()+wz*x-wx*z,flow.vz()+wx*y-wy*x,flow.density(),flow.soundSpeed());
            var load=solve(wing,domain.withElements(List.of(element)),local,cgX,cgY,cgZ,settings,height,compressions);
            fx+=load.fx();fy+=load.fy();fz+=load.fz();tx+=load.tx();ty+=load.ty();tz+=load.tz();lift+=load.lift();drag+=load.drag();stalled|=load.stalled();
            shockSeparated|=load.shockSeparated();
        }
        return new WingSurface.Load(fx,fy,fz,tx,ty,tz,lift,drag,stalled,shockSeparated);
    }

    /**
     * Centre flow already contains parent omega cross (wing centre-CG), wash and pivot motion.
     * Only omega cross (station-wing centre) is added here, in the same body frame.
     * Sectional stall is local, induction uses the continuous wing AR/efficiency, never strip AR.
     */
    public static WingSurface.Load solveRotating(WingSurface wing,Domain domain,AeroCore.Flow flow,
            double wx,double wy,double wz,double cgX,double cgY,double cgZ,PhysicsSettings settings,double height,
            List<CompressionZones.State> compressions){
        if(wx*wx+wy*wy+wz*wz<1e-20)return solve(wing,domain,flow,cgX,cgY,cgZ,settings,height,compressions);
        if(flow.density()<=0)return new WingSurface.Load(0,0,0,0,0,0,0,0,false);
        var frame=wing.aerodynamicAxes();var f=frame[0];var n=frame[2];
        double induction=domain.inductionScale()*groundFactor(height,wing.span())/(Math.PI*Math.max(.3,wing.aspectRatio())*efficiency(domain,settings));
        double fx=0,fy=0,fz=0,tx=0,ty=0,tz=0,liftSum=0,dragSum=0;boolean stalled=false,shockSeparated=false;
        for(var e:domain.elements()){
            double ox=e.chordPosition()*wing.forwardX()+e.spanPosition()*wing.spanX();
            double oy=e.chordPosition()*wing.forwardY()+e.spanPosition()*wing.spanY();
            double oz=e.chordPosition()*wing.forwardZ()+e.spanPosition()*wing.spanZ();
            double ux=flow.vx()+wy*oz-wz*oy,uy=flow.vy()+wz*ox-wx*oz,uz=flow.vz()+wx*oy-wy*ox;
            double speed2=ux*ux+uy*uy+uz*uz;if(speed2<1e-12)continue;
            double speed=Math.sqrt(speed2),vx=ux/speed,vy=uy/speed,vz=uz/speed;
            double along=ux*f[0]+uy*f[1]+uz*f[2],normal=ux*n[0]+uy*n[1]+uz*n[2];
            var incidence=Incidence.of(along,normal);
            double alpha=incidence.alpha(),mach=speed/Math.max(1,flow.soundSpeed());
            double q=.5*flow.density()*(along*along+normal*normal);
            double x=wing.x()+ox,y=wing.y()+oy,z=wing.z()+oz;
            CompressionZones.Cone strongest=null;double shockMach=mach;
            for(var compression:compressions){var candidate=compression.at(x,y,z);if(candidate!=null&&(strongest==null||candidate.pressure()>strongest.pressure())){strongest=candidate;shockMach=compression.mach();}}
            double weight=strongest==null?0:AeroCore.compressionWeight(shockMach);
            double effectiveMach=(strongest==null?mach:mach+(strongest.machAfter()-mach)*weight)*Math.cos(e.sweep());
            var params=e.parameters();
            var section=WingCompressibility.section(wing,e,alpha,effectiveMach,settings,params.symmetric(wing),incidence.reversed());
            double fade=1-AeroModel.smoothstep(.8*section.limit(),1.3*section.limit(),Math.abs(section.cl()));
            double raw=(section.cl()+domain.vortexScale()*(1-incidence.reversed())*vortex(alpha,e.sweep())*fade)*params.liftScale();
            double cl=StallEnvelope.limit(raw,section.limit(),section.slope(),settings.stallRetention());
            double separation=settings.solver()==0?0:WingCompressibility.separation(effectiveMach,alpha,wing.thicknessRatio(e.sectionChord()));
            stalled|=Math.abs(raw)>section.limit();
            shockSeparated|=separation>.5;
            double qRatio=strongest==null?1:1+(Shock.dynamicPressureRatio(shockMach,strongest.machAfter(),strongest.pressure())-1)*weight;
            double area=e.area()*e.exposure(),qa=q*area*qRatio;
            double viscous=settings.simulation()?2*(AirViscosity.cf(speed,e.sectionChord(),mach,settings.airDensity(),settings.temperature())-.003):0;
            double lift=cl*qa,drag=(Math.max(.001,section.cd()+viscous+incidence.extraDrag())+.012*raw*raw)*qa*params.dragScale()+cl*cl*qa*induction;
            double sin=Math.sin(alpha);
            drag+=1.1*WingCompressibility.stallDrag(section.cl(),section.limit(),settings)*sin*sin*qa*params.dragScale();
            drag+=.005*.5*flow.density()*Math.max(0,speed2-along*along-normal*normal)*area*qRatio;
            double dot=n[0]*vx+n[1]*vy+n[2]*vz,lx=n[0]-dot*vx,ly=n[1]-dot*vy,lz=n[2]-dot*vz;
            double length=Math.sqrt(lx*lx+ly*ly+lz*lz);if(length>1e-6){lx/=length;ly/=length;lz/=length;}else{lx=ly=lz=0;}
            double dfx=lift*lx-drag*vx,dfy=lift*ly-drag*vy,dfz=lift*lz-drag*vz;
            double cp=WingCompressibility.offset(wing,e,effectiveMach,incidence.reversed(),separation,settings);
            double rx=x+cp*wing.forwardX()-cgX,ry=y+cp*wing.forwardY()-cgY,rz=z+cp*wing.forwardZ()-cgZ;
            fx+=dfx;fy+=dfy;fz+=dfz;tx+=ry*dfz-rz*dfy;ty+=rz*dfx-rx*dfz;tz+=rx*dfy-ry*dfx;
            liftSum+=lift;dragSum+=drag;
        }
        return new WingSurface.Load(fx,fy,fz,tx,ty,tz,liftSum,dragSum,stalled,shockSeparated);
    }

    private static int clip(double[] poly,int length,double[] out,int axis,int sign,double bound){
        if(length<6)return 0;
        int count=0;
        for(int i=0;i<length;i+=2){int j=(i+2)%length;double a=sign*poly[i+axis]-bound,b=sign*poly[j+axis]-bound;
            if(a<=1e-8){out[count++]=poly[i];out[count++]=poly[i+1];}
            if((a<=1e-8)!=(b<=1e-8)){double t=a/(a-b);out[count++]=poly[i]+t*(poly[j]-poly[i]);out[count++]=poly[i+1]+t*(poly[j+1]-poly[i+1]);}
        }return count;
    }
    private static double front(WingPlanform shape,double span){double front=-Double.MAX_VALUE;for(var interval:shape.chordIntervals(span))front=Math.max(front,interval[1]);return front==-Double.MAX_VALUE?Double.NaN:front;}
    /** Geometric span efficiency and configurable viscous/Oswald losses are separate factors. */
    public static double efficiency(Domain domain,PhysicsSettings settings){
        double shape=Double.isFinite(domain.efficiency())?Math.clamp(domain.efficiency(),.05,1):1;
        return Math.clamp(settings.oswald(),.2,1)*shape;
    }
    public static double groundFactor(double height,double span){if(!Double.isFinite(height))return 1;double r=16*Math.max(0,height)/Math.max(.1,span);return r*r/(1+r*r);}
    public static double vortex(double alpha,double sweep){
        double angle=Math.abs(sweep);if(angle<=Math.toRadians(15))return 0;
        double kv=2*AeroModel.smoothstep(Math.toRadians(15),Math.toRadians(65),angle);
        double sin=Math.sin(alpha),cos=Math.cos(alpha);return kv*cos*cos*sin*Math.abs(sin);
    }
    public static WingSurface.Load solve(WingSurface wing,Domain domain,AeroCore.Flow flow,double cgX,double cgY,double cgZ,PhysicsSettings settings,double height){
        return solve(wing,domain,flow,cgX,cgY,cgZ,settings,height,List.of());
    }

    static WingSurface.Load solve(WingSurface wing,Domain domain,AeroCore.Flow flow,double cgX,double cgY,double cgZ,
                                  PhysicsSettings settings,double height,List<CompressionZones.State> compressions) {
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        if(speed<1e-6||flow.density()<=0)return new WingSurface.Load(0,0,0,0,0,0,0,0,false);
        var frame=wing.aerodynamicAxes();var f=frame[0];var n=frame[2];
        double along=flow.vx()*f[0]+flow.vy()*f[1]+flow.vz()*f[2],normal=flow.vx()*n[0]+flow.vy()*n[1]+flow.vz()*n[2];
        var incidence=Incidence.of(along,normal);
            double alpha=incidence.alpha(),mach=speed/Math.max(1,flow.soundSpeed());
        double q=.5*flow.density()*(along*along+normal*normal),vx=flow.vx()/speed,vy=flow.vy()/speed,vz=flow.vz()/speed,dot=n[0]*vx+n[1]*vy+n[2]*vz;
        double lx=n[0]-dot*vx,ly=n[1]-dot*vy,lz=n[2]-dot*vz,len=Math.sqrt(lx*lx+ly*ly+lz*lz);
        if(len>1e-6){lx/=len;ly/=len;lz/=len;}else{lx=ly=lz=0;}
        double rawLift=0,denominator=0,limit=Double.POSITIVE_INFINITY,slope=0;
        boolean separated=false;
        double lmx=0,lmy=0,lmz=0,dx=0,dy=0,dz=0,dragSum=0,rxAvg=0,ryAvg=0,rzAvg=0;
        for(var element:domain.elements()){
            var params=element.parameters();
            double chord=element.chordPosition(),span=element.spanPosition();
            double x=wing.x()+chord*wing.forwardX()+span*wing.spanX();
            double y=wing.y()+chord*wing.forwardY()+span*wing.spanY();
            double z=wing.z()+chord*wing.forwardZ()+span*wing.spanZ();
            CompressionZones.Cone strongest=null;
            double shockMach=mach;
            for(var compression:compressions) {
                var candidate=compression.at(x,y,z);
                if(candidate!=null&&(strongest==null||candidate.pressure()>strongest.pressure())){
                    strongest=candidate;shockMach=compression.mach();
                }
            }
            double weight=strongest==null?0:AeroCore.compressionWeight(shockMach);
            double stationMach=strongest==null?mach:mach+(strongest.machAfter()-mach)*weight;
            double effectiveMach=stationMach*Math.cos(element.sweep());
            var section=WingCompressibility.section(wing,element,alpha,effectiveMach,settings,params.symmetric(wing),incidence.reversed());
            double separation=settings.solver()==0?0:WingCompressibility.separation(effectiveMach,alpha,wing.thicknessRatio(element.sectionChord()));
            separated|=separation>.5;
            double fade=1-AeroModel.smoothstep(.8*section.limit(),1.3*section.limit(),Math.abs(section.cl()));
            double cl=(section.cl()+domain.vortexScale()*(1-incidence.reversed())*vortex(alpha,element.sweep())*fade)*params.liftScale();
            double qRatio=strongest==null?1:1+(Shock.dynamicPressureRatio(shockMach,strongest.machAfter(),strongest.pressure())-1)*weight;
            double qa=q*element.area()*element.exposure()*qRatio,lift=cl*qa;
            // One transonic lift limit, evaluated by the same sectional law used for raw lift.
            limit=Math.min(limit,section.limit());slope+=section.slope()*qa;denominator+=qa;rawLift+=lift;
            double c=element.chordPosition()+WingCompressibility.offset(wing,element,effectiveMach,incidence.reversed(),separation,settings),s=element.spanPosition();
            double rx=wing.x()+c*wing.forwardX()+s*wing.spanX()-cgX,ry=wing.y()+c*wing.forwardY()+s*wing.spanY()-cgY,rz=wing.z()+c*wing.forwardZ()+s*wing.spanZ()-cgZ;
            lmx+=lift*(ry*lz-rz*ly);lmy+=lift*(rz*lx-rx*lz);lmz+=lift*(rx*ly-ry*lx);
            double viscous=settings.simulation()?2*(AirViscosity.cf(speed,element.sectionChord(),mach,settings.airDensity(),settings.temperature())-.003):0;
            double drag=(Math.max(.001,section.cd()+viscous+incidence.extraDrag())+.012*cl*cl)*qa*params.dragScale();
            double sin=Math.sin(alpha);
            drag+=1.1*WingCompressibility.stallDrag(section.cl(),section.limit(),settings)*sin*sin*qa*params.dragScale();
            dragSum+=drag;dx+=drag*(rz*vy-ry*vz);dy+=drag*(rx*vz-rz*vx);dz+=drag*(ry*vx-rx*vy);
            rxAvg+=rx*qa;ryAvg+=ry*qa;rzAvg+=rz*qa;
        }
        if(denominator<1e-12){
            double visibleArea=0;for(var e:domain.elements())visibleArea+=e.area()*e.exposure();
            double side=.005*.5*flow.density()*speed*speed*visibleArea;
            double rx=wing.x()-cgX,ry=wing.y()-cgY,rz=wing.z()-cgZ;
            return new WingSurface.Load(-side*vx,-side*vy,-side*vz,side*(rz*vy-ry*vz),side*(rx*vz-rz*vx),side*(ry*vx-rx*vy),0,side,false);
        }
        double raw=rawLift/denominator,cl=StallEnvelope.limit(raw,limit,slope/denominator,settings.stallRetention());
        boolean stalled=Math.abs(raw)>limit;double lift=cl*denominator,retained=Math.abs(rawLift)>1e-12?lift/rawLift:1;
        double induced=domain.inductionScale()*cl*cl*denominator/(Math.PI*Math.max(.3,wing.aspectRatio())*efficiency(domain,settings))*groundFactor(height,wing.span());
        induced+=.005*.5*flow.density()*Math.max(0,speed*speed-along*along-normal*normal)*denominator/Math.max(1e-12,q);
        double rx=rxAvg/denominator,ry=ryAvg/denominator,rz=rzAvg/denominator;
        dragSum+=induced;dx+=induced*(rz*vy-ry*vz);dy+=induced*(rx*vz-rz*vx);dz+=induced*(ry*vx-rx*vy);
        return new WingSurface.Load(lift*lx-dragSum*vx,lift*ly-dragSum*vy,lift*lz-dragSum*vz,lmx*retained+dx,lmy*retained+dy,lmz*retained+dz,lift,dragSum,stalled,separated);
    }
}
