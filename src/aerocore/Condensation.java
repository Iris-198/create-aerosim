// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.*;

/** Diagnostic droplets derived from the frozen aerodynamic geometry, never an extra force. */
public final class Condensation {
    public static final int MAX_EMITTERS=64;
    public static final int BODY=0,TIP=1,LEADING=2,POCKET=3;
    // TIP groups above this bit describe rotating emitters with a stable per-blade ID.
    public static final int ROTOR_TIP_GROUP=1<<27;
    public static final double TRAIL_LIFETIME=2.35;
    public static boolean rotorTip(Emitter e){return e.kind()==TIP && (e.group()&ROTOR_TIP_GROUP)!=0;}
    public static final int POCKET_BASE=4096, POCKET_SLOTS=12;
    public record Air(double humidity,double temperature,double pressure){
        public Air{if(!Double.isFinite(humidity)||!Double.isFinite(temperature)||!Double.isFinite(pressure)||humidity<0||humidity>1||temperature<170||temperature>340||pressure<0)throw new IllegalArgumentException("invalid condensation atmosphere");}
    }
    /** Coordinates relative to Definition.origin. The circulation field is vertical drift for BODY, transverse curvature (1/block) for POCKET, and block²/s for vortices. */
    public record Emitter(int kind,int group,Point at,Point axis,Point side,double radius,double radiusV,double length,double density,double circulation,double speed){
        public Emitter{
            for(double v:new double[]{at.x(),at.y(),at.z(),axis.x(),axis.y(),axis.z(),side.x(),side.y(),side.z(),radius,radiusV,length,density,circulation,speed})if(!Double.isFinite(v))throw new IllegalArgumentException("nonfinite cloud emitter");
            if(kind<0||kind>POCKET||group<0||Math.abs(axis.length()-1)>1e-5||Math.abs(side.length()-1)>1e-5||Math.abs(axis.dot(side))>1e-5||radius<=0||radiusV<=0||length<=0||radius>256||radiusV>256||length>512||density<0||density>4||speed<0)throw new IllegalArgumentException("invalid cloud emitter");
        }
    }
    public record Definition(Point origin,List<Emitter> emitters){
        public Definition{emitters=List.copyOf(emitters);if(emitters.size()>MAX_EMITTERS)throw new IllegalArgumentException("cloud emitter budget");for(double v:new double[]{origin.x(),origin.y(),origin.z()})if(!Double.isFinite(v))throw new IllegalArgumentException("nonfinite cloud origin");}
    }
    private Condensation(){}
    /** Magnus saturation curve, hPa. Pressure decrease cools isentropically. */
    public static double transonicWindow(double mach){
        return AeroModel.smoothstep(.80,.966,mach)*(1-AeroModel.smoothstep(1.075,2.03,mach));
    }
    public static double coneStretch(double mach){
        return AeroModel.smoothstep(.985,1.93,mach);
    }
    public static double saturation(double temperature){double c=temperature-273.15;return 6.112*Math.exp(17.67*c/(c+243.5));}
    public static double activation(Air air,double pressureRatio){
        return supersaturation(air,pressureRatio)*AeroModel.smoothstep(.01,.3,air.pressure());
    }
    private static double supersaturation(Air air,double pressureRatio){
        if(air.pressure()<.01||air.humidity()<=0)return 0;
        double ratio=Math.clamp(pressureRatio,.15,1),cooled=air.temperature()*Math.pow(ratio,2.0/7);
        double rh=air.humidity()*ratio*saturation(air.temperature())/saturation(cooled);
        return AeroModel.smoothstep(1,1.20,rh);
    }
    public static Definition build(AeroCore.Geometry geometry,List<FlightSnapshot.Wing> wings,AeroCore.Flow flow,
                                   PhysicsSettings settings,Air air,double loadScale){
        var pressure=geometry.compression.evaluate(geometry,flow);
        var hull=HullCondensation.sample(geometry,flow,settings,air,new Point(0,0,0),pressure,POCKET_BASE,true);
        return build(geometry,wings,flow,settings,air,loadScale,Collections.nCopies(wings.size(),0.0),List.of(),hull,null,1);
    }

    public static Definition build(FlightSnapshot snapshot,Air air,List<Double> offsets){
        return build(snapshot,snapshot.flow(),air,offsets);
    }

    public static Definition build(FlightSnapshot snapshot,AeroCore.Flow flow,Air air,List<Double> offsets){
        var zones=new ArrayList<CompressionZones.State>();
        var geometry=snapshot.geometry();
        var hullPressure=geometry.compression.evaluate(geometry,flow);
        zones.add(hullPressure);
        Point angular=new Point(snapshot.wx(),snapshot.wy(),snapshot.wz());
        var hull=new ArrayList<>(HullCondensation.sample(geometry,flow,snapshot.settings(),air,angular,hullPressure,POCKET_BASE,true));
        Point origin=definitionOrigin(geometry,snapshot.wings());
        var movingPockets=new ArrayList<Emitter>();
        int i=1;
        for(var body:snapshot.bodies()){
            var g=body.geometry();
            var f=new AeroCore.Flow(flow.vx()+body.vx(),flow.vy()+body.vy(),flow.vz()+body.vz(),flow.density(),flow.soundSpeed());
            var pressure=g.compression.evaluate(g,f);
            zones.add(pressure);
            var offset=new Point(g.originX,g.originY,g.originZ).minus(origin);
            for(var e:HullCondensation.sample(g,f,snapshot.settings(),air,angular.plus(new Point(body.wx(),body.wy(),body.wz())),
                    pressure,POCKET_BASE+16384*i,false)){
                movingPockets.add(new Emitter(e.kind(),e.group(),e.at().plus(offset),e.axis(),e.side(),e.radius(),e.radiusV(),
                        e.length(),e.density(),e.circulation(),e.speed()));
            }
            i++;
        }
        movingPockets.sort(Comparator.comparingDouble(Emitter::density).reversed());
        for(var e:movingPockets){
            if(hull.size()>=POCKET_SLOTS+1)break;
            hull.add(e);
        }
        return build(geometry,snapshot.wings(),flow,snapshot.settings(),air,snapshot.loadScale(),offsets,zones,hull,snapshot.memory(),snapshot.flow().density()>1e-9?flow.density()/snapshot.flow().density():0);
    }

    private static Point definitionOrigin(AeroCore.Geometry geometry,List<FlightSnapshot.Wing> wings){
        if(geometry.count==0&&!wings.isEmpty()){
            var w=wings.getFirst().surface();
            return new Point(w.x(),w.y(),w.z());
        }
        return new Point(geometry.originX,geometry.originY,geometry.originZ);
    }

    private static Definition build(AeroCore.Geometry geometry,List<FlightSnapshot.Wing> wings,AeroCore.Flow flow,
                                   PhysicsSettings settings,Air air,double loadScale,List<Double> offsets,List<CompressionZones.State> zones,
                                   List<Emitter> hull,UnsteadyFlow memory,double recordedDensityScale){
        double speed=new Point(flow.vx(),flow.vy(),flow.vz()).length();
        var origin=definitionOrigin(geometry,wings);
        if(air.pressure()<.01)return new Definition(origin,List.of());
        var result=new ArrayList<Emitter>();
        if(speed>=5)result.addAll(hull);
        int wingIndex=0;
        for(var input:wings){
            double offset=wingIndex<offsets.size()?offsets.get(wingIndex):0;
            int group=++wingIndex;
            if(input.rotor()!=null){
                rotorTip(input,flow,settings,air,loadScale,origin).ifPresent(result::add);
                continue;
            }
            if(speed<5 || input.blade())continue;
            var wing=input.surface();var local=new AeroCore.Flow(flow.vx()+input.vx(),flow.vy()+input.vy(),flow.vz()+input.vz(),Math.max(.0001,flow.density()),flow.soundSpeed());
            double v=new Point(local.vx(),local.vy(),local.vz()).length();if(v<5)continue;
            var d=ShockField.downstream(local);var side=ShockField.side(d);
            var load=WingAerodynamics.solve(wing,input.domain(),local,0,0,0,settings,input.groundHeight(),zones);
            double circulationLift=load.lift();
            var recorded=memory==null?null:memory.load(input.identity());if(recorded!=null)circulationLift=recorded.lift()*recordedDensityScale;
            if(input.external()!=null&&Double.isFinite(input.external().circulationLift()))circulationLift=input.external().circulationLift()*recordedDensityScale;
            else if(input.group()==wingIndex-1){circulationLift=0;for(var member:wings)if(member.group()==input.group()){var value=memory==null?null:memory.load(member.identity());if(value!=null)circulationLift+=value.lift()*recordedDensityScale;else{var mf=new AeroCore.Flow(flow.vx()+member.vx(),flow.vy()+member.vy(),flow.vz()+member.vz(),flow.density(),flow.soundSpeed());circulationLift+=WingAerodynamics.solve(member.surface(),member.domain().withVortex(member.control()?0:1),mf,0,0,0,settings,member.groundHeight()).lift();}}}
            double gamma=circulationLift*Math.max(0,loadScale)/(Math.max(.01,local.density())*v*Math.max(.1,wing.span()));
            var frame=wing.aerodynamicFrame();var normal=new Point(frame[2][0],frame[2][1],frame[2][2]);
            double boundGamma=gamma*Math.signum(d.cross(new Point(wing.spanX(),wing.spanY(),wing.spanZ())).dot(normal));
            double alpha=Math.atan2(-(local.vx()*normal.x()+local.vy()*normal.y()+local.vz()*normal.z()),Math.max(1e-8,Math.abs(local.vx()*frame[0][0]+local.vy()*frame[0][1]+local.vz()*frame[0][2])));
            double upper=load.lift()>=0?1:-1;
            var shape=wing.planform();var bounds=shape.bounds();
            // Only true span extrema emit tip vortices; artificial edit cuts never do.
            for(int tip=0;tip<2;tip++){
                if(input.control())break;
                if((input.tipMask()&(1<<tip))==0)continue;
                if(Math.abs(gamma)<.012||air.humidity()<=0)break;
                if(tip==0&&bounds[1]+offset>=-1e-5||tip==1&&bounds[3]+offset<=1e-5)continue;
                double span=tip==0?bounds[1]+1e-4:bounds[3]-1e-4;var intervals=shape.chordIntervals(span);if(intervals.length==0)continue;
                double front=intervals[intervals.length-1][1],back=intervals[0][0];
                double radius=Math.clamp(wing.chord()*.058,.15,.74),tangential=Math.abs(gamma)/(2*Math.PI*radius);
                double drop=Math.min(.7,Math.pow(tangential/Math.max(1,flow.soundSpeed()),2)*.7);
                double rollup=.64*AeroModel.smoothstep(.09,1.9,tangential/Math.max(1,v)*6)
                        *AeroModel.smoothstep(16,67,v)*AeroModel.smoothstep(.10,.56,air.humidity())
                        *AeroModel.smoothstep(.014,.25,air.pressure());
                double strength=Math.max(activation(air,1-drop),rollup);if(strength<.006)continue;
                var at=point(wing,back+.12*(front-back),span).plus(normal.times(upper*wing.visualThickness()*.52)).minus(origin);
                result.add(new Emitter(TIP,group,at,d,side,radius,radius,Math.clamp(wing.chord()*4+v*.14,5,100),Math.min(2,strength*1.7),boundGamma*(tip==0?-1:1),v));
            }
            if(input.control())continue;
            double incidence=AeroModel.smoothstep(Math.toRadians(5.5),Math.toRadians(18),Math.abs(alpha));
            if(incidence<=0||loadScale<=0)continue;
            var pieces=input.domain().pieces();
            var sources=pieces.isEmpty()?List.of(new WingFit.Piece(new UUID(0,0),shape,shape,WingPartition.Parameters.INHERIT)):pieces;
            Point forward=new Point(wing.forwardX(),wing.forwardY(),wing.forwardZ());
            Point spanAxis=new Point(wing.spanX(),wing.spanY(),wing.spanZ());
            Point surfaceNormal=new Point(wing.nx(),wing.ny(),wing.nz());
            boolean front=d.dot(forward)<0;
            double liftSide=Math.signum(alpha);
            Point axis=forward.times(front?-1:1).plus(spanAxis.times(Math.clamp(d.dot(spanAxis),-.42,.42)))
                    .plus(surfaceNormal.times(liftSide*(.045+.064*incidence))).unit();
            Point transverse=surfaceNormal.cross(axis).unit();
            double localMach=v/Math.max(1,flow.soundSpeed());
            double separated=.65*AeroModel.smoothstep(25,88,v)*AeroModel.smoothstep(.035,.27,air.pressure())
                    *AeroModel.smoothstep(.24,.68,air.humidity());
            for(var piece:sources){
                var plan=piece.shape();var params=piece.parameters();
                if(params.liftScale()==0||params.symmetric(wing))continue;
                var bb=plan.bounds();
                int stations=Math.clamp((int)Math.ceil((bb[3]-bb[1])/1.85),2,8);
                for(var station:leadingStations(plan,stations)){
                    double span=station.span(),spacing=station.width(),eps=Math.max(.0001,spacing*.06);
                    var intervals=plan.chordIntervals(span);if(intervals.length==0)continue;
                    var chordInterval=front?intervals[intervals.length-1]:intervals[0];
                    double edge=chordInterval[front?1:0],chord=chordInterval[1]-chordInterval[0];
                    if(chord<.08)continue;
                    double slope=(edge(plan,span+eps,front)-edge(plan,span-eps,front))/(2*eps);
                    double sweep=Double.isFinite(slope)?Math.atan(Math.abs(slope)):0;
                    double cp=(.53+.78*incidence+.48*Math.sin(sweep))*Math.min(1.3,Math.sqrt(params.liftScale()));
                    double saturation=activation(air,Math.max(.2,1-.7*localMach*localMach*cp));
                    double strength=incidence*(.93*saturation+separated)*1.12;
                    if(strength<.012)continue;
                    var at=point(wing,edge,span).plus(surfaceNormal.times(liftSide*Math.max(.105,wing.visualThickness()*.52+.055))).minus(origin);
                    double position=Math.clamp((span-bounds[1])/Math.max(.01,bounds[3]-bounds[1]),0,1);
                    double feather=AeroModel.smoothstep(0,.32,Math.min(position,1-position));
                    double width=Math.clamp(spacing*(.57+.15*feather),.25,2.04);
                    double height=Math.clamp(chord*.084,.20,.67);
                    double trail=Math.clamp(chord*(.76+.27*feather+.40*incidence),.9,19);
                    result.add(new Emitter(LEADING,group,at,axis,transverse,width,height,trail,Math.min(1.24,strength),
                            liftSide,v));
                }
            }
        }
        result=new ArrayList<>(budget(result,MAX_EMITTERS));
        return new Definition(origin,result);
    }

    public static List<Emitter> rotorTips(FlightSnapshot snapshot, AeroCore.Flow flow, Air air, Point origin) {
        var result=new ArrayList<Emitter>();
        for(var wing:snapshot.wings()){
            if(wing.rotor()!=null)rotorTip(wing,flow,snapshot.settings(),air,snapshot.loadScale(),origin).ifPresent(result::add);
        }
        return result;
    }

    private static Optional<Emitter> rotorTip(FlightSnapshot.Wing input,AeroCore.Flow flow,
                                               PhysicsSettings settings,Air air,double scale,Point origin){
        if(air.pressure()<.01 || air.humidity()<=0 || input.control() || scale<=0)return Optional.empty();
        var rotor=input.rotor();
        var wing=input.surface();
        var domain=input.domain();
        var shape=domain.shape()==null?wing.planform():domain.shape();
        var bounds=shape.bounds();
        double epsilon=Math.min(.001,(bounds[3]-bounds[1])*.01);
        double span=rotor.tip()<0?bounds[1]+epsilon:bounds[3]-epsilon;
        var chords=shape.chordIntervals(span);
        if(chords.length==0)return Optional.empty();
        var band=domain.elements().stream().min(Comparator.comparingDouble(e -> Math.abs(span-e.spanPosition()))).orElse(null);
        if(band==null)return Optional.empty();

        var omega=new Point(input.wx(),input.wy(),input.wz());
        var center=new Point(wing.x(),wing.y(),wing.z());
        var at=point(wing,chords[0][0]+.12*(chords[chords.length-1][1]-chords[0][0]),span);
        var tipFlow=new Point(flow.vx()+input.vx(),flow.vy()+input.vy(),flow.vz()+input.vz()).plus(omega.cross(at.minus(center)));
        double speed=tipFlow.length();
        if(speed<8)return Optional.empty();
        var local=new AeroCore.Flow(tipFlow.x(),tipFlow.y(),tipFlow.z(),Math.max(.0001,flow.density()),flow.soundSpeed());
        var load=WingAerodynamics.solve(wing,domain.withElements(List.of(band)),local,center.x(),center.y(),center.z(),settings,input.groundHeight());
        double width=Math.max(.05,band.area()/band.chord());
        double gamma=load.lift()*scale/(Math.max(.01,local.density())*speed*width);
        double radius=Math.clamp(band.chord()*.058,.15,.74);
        double tangential=Math.abs(gamma)/(Math.TAU*radius);
        double drop=Math.min(.7,.7*Math.pow(tangential/Math.max(1,flow.soundSpeed()),2));
        double rollup=.64*AeroModel.smoothstep(.09,1.9,6*tangential/speed)*AeroModel.smoothstep(16,67,speed)
            *AeroModel.smoothstep(.10,.56,air.humidity())*AeroModel.smoothstep(.014,.25,air.pressure());
        double strength=Math.max(activation(air,1-drop),rollup);
        if(Math.abs(gamma)<.012 || strength<.006)return Optional.empty();

        var shaft=rotor.axis();
        var radial=at.minus(rotor.hub());
        var side=radial.minus(shaft.times(radial.dot(shaft))).unit();
        if(side.length()<.99)return Optional.empty();
        double axialForce=new Point(load.fx(),load.fy(),load.fz()).dot(shaft);
        // Wake advection is visual only. Parcels move along the shaft after being shed at the rotating tip.
        double convection=-tipFlow.dot(shaft)-Math.copySign(Math.min(.12*speed,.18*tangential),axialForce);
        Point wake=shaft.times(convection>=0?1:-1);
        int group=ROTOR_TIP_GROUP|(input.identity().hashCode()&(ROTOR_TIP_GROUP-1));
        double length=Math.clamp(Math.abs(convection)*TRAIL_LIFETIME, .5, 100);
        return Optional.of(new Emitter(TIP,group,at.minus(origin),wake,side,radius,radius,length,Math.min(2,strength*1.7),gamma*rotor.tip(),speed));
    }

    /** Take one strong source from each wing before taking additional stations. */
    public static List<Emitter> budget(List<Emitter> sources,int limit){
        var order=Comparator.comparingDouble(Emitter::density).reversed().thenComparingInt(Emitter::group);
        if(limit<=0)return List.of();
        var main=new ArrayList<Emitter>();
        var pockets=new ArrayList<Emitter>();
        var wings=new TreeMap<Integer,List<Emitter>>();
        for(var e:sources){
            if(e.kind()==POCKET)pockets.add(e);
            else if(e.kind()==BODY)main.add(e);
            else wings.computeIfAbsent(e.group()*4+e.kind(),ignored->new ArrayList<>()).add(e);
        }
        main.sort(order);pockets.sort(order);wings.values().forEach(g->g.sort(order));
        var result=new ArrayList<Emitter>(Math.min(limit,sources.size()));
        // Only the main transonic body cone uses BODY; surface sheets have guaranteed slots.
        if(!main.isEmpty())result.add(main.getFirst());
        int reserved=Math.min(Math.min(POCKET_SLOTS,pockets.size()),Math.max(0,limit-result.size()-Math.min(wings.size(),limit/2)));
        result.addAll(pockets.subList(0,reserved));
        for(int station=0;result.size()<limit;station++){
            var layer=new ArrayList<Emitter>();
            for(var group:wings.values())if(station<group.size())layer.add(group.get(station));
            if(layer.isEmpty())break;
            layer.sort(order);
            result.addAll(layer.subList(0,Math.min(layer.size(),limit-result.size())));
        }
        for(int i=reserved;i<Math.min(POCKET_SLOTS,pockets.size())&&result.size()<limit;i++)result.add(pockets.get(i));
        return result;
    }

    private record LeadingStation(double span,double width){}

    /** Sample occupied span, including short bands between station centers. */
    private static List<LeadingStation> leadingStations(WingPlanform plan,int count){
        var occupied=new ArrayList<double[]>();
        for(var patch:plan.patches()){
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(int i=1;i<patch.length;i+=2){min=Math.min(min,patch[i]);max=Math.max(max,patch[i]);}
            if(max-min>1e-6)occupied.add(new double[]{min,max});
        }
        occupied.sort(Comparator.comparingDouble(r->r[0]));
        var bands=new ArrayList<double[]>();
        for(var range:occupied){
            if(bands.isEmpty()||range[0]>bands.getLast()[1]+1e-7)bands.add(range);
            else bands.getLast()[1]=Math.max(bands.getLast()[1],range[1]);
        }
        bands.sort(Comparator.<double[]>comparingDouble(b->b[1]-b[0]).reversed().thenComparingDouble(b->b[0]));
        var selected=bands.subList(0,Math.min(8,bands.size()));
        int[] counts=new int[selected.size()];
        Arrays.fill(counts,1);
        for(int k=selected.size();k<count&&!selected.isEmpty();k++){
            int widest=0;
            double spacing=0;
            for(int i=0;i<selected.size();i++){
                var band=selected.get(i);
                double width=(band[1]-band[0])/counts[i];
                if(width>spacing){spacing=width;widest=i;}
            }
            counts[widest]++;
        }
        var result=new ArrayList<LeadingStation>();
        for(int i=0;i<selected.size();i++){
            var band=selected.get(i);
            double width=(band[1]-band[0])/counts[i];
            for(int k=0;k<counts[i];k++)result.add(new LeadingStation(band[0]+width*(k+.5),width));
        }
        result.sort(Comparator.comparingDouble(LeadingStation::span));
        return result;
    }

    private static double edge(WingPlanform p,double s,boolean front){
        var intervals=p.chordIntervals(s);
        return intervals.length==0?Double.NaN:front?intervals[intervals.length-1][1]:intervals[0][0];
    }
    private static Point point(WingSurface w,double c,double s){return new Point(w.x()+c*w.forwardX()+s*w.spanX(),w.y()+c*w.forwardY()+s*w.spanY(),w.z()+c*w.forwardZ()+s*w.spanZ());}
}
