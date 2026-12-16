// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.*;

/** Geometry sources shared with the analytic pressure solver. All coordinates are in ship space. */
public final class ShockField {
    public static final int MAX_SOURCES=4096, MAX_FANS=24;
    private static final double MIN_TURN=Math.toRadians(2);

    public record Source(Point nose, Point axis, double beta, double mu, double radius, double pressure) {
        public double phi(Point point) {
            var r=point.minus(nose);
            double along=r.dot(axis);
            return along-Math.cos(angleAt(beta,mu,radius,along))*r.length();
        }
    }
    public record Fan(Point at, Point normal, double turn) {}
    public record Definition(Point origin, Point downstream, double mach, double length,
                             Point minimum, Point maximum, List<Source> sources, List<Fan> fans) {
        public Definition {
            sources=List.copyOf(sources);
            fans=List.copyOf(fans);
            if(sources.size()>MAX_SOURCES || fans.size()>MAX_FANS) throw new IllegalArgumentException("shock source budget");
        }
    }

    private ShockField() {}

    static double angleAt(double beta,double mu,double radius,double downstream) {
        if(beta>=Math.PI/2-1e-6){
            // Hyperbolic bow approximation: r²=s² tan²(mu)+2 R s.
            // A normal tangent at the advanced nose must not become an infinite
            // flat disk: finite nose curvature opens smoothly towards the Mach line.
            if(downstream<=0)return Math.PI/2;
            double tangent=Math.tan(mu);
            return Math.atan(Math.sqrt(tangent*tangent+2*Math.max(.05,radius)/downstream));
        }
        if(downstream<=0)return beta;
        // Integrate a tangent angle that approaches mu from ABOVE. Directly
        // interpolating ray angles can produce a tangent below mu (unphysical).
        double scale=Math.max(.2,4*radius),distance=downstream/scale;
        double radialPerAxial=Math.tan(mu)+(Math.tan(beta)-Math.tan(mu))*(-Math.expm1(-distance))/distance;
        return Math.atan(radialPerAxial);
    }

    /** Tangent angle controls normal Mach/pressure; ray angle controls phi geometry. */
    static double tangentAngleAt(double beta,double mu,double radius,double downstream){
        if(downstream<=0)return beta;
        double t=Math.tan(mu),r=Math.max(.05,radius);
        if(beta>=Math.PI/2-1e-6){
            double radial=Math.sqrt(downstream*downstream*t*t+2*r*downstream);
            return Math.atan((downstream*t*t+r)/radial);
        }
        return Math.atan(t+(Math.tan(beta)-t)*Math.exp(-downstream/Math.max(.2,4*radius)));
    }

    /** Shared by the analytic source query and its swept visual approximation. */
    static double bandAngle(double beta,double mu){
        double range=Math.max(1e-12,Math.PI/2-mu);
        int band=beta<=mu?0:Math.clamp((int)Math.round(Math.sqrt((beta-mu)/range)*7),1,7);
        return mu+band*band*range/49;
    }

    public static Point side(Point d) {
        return d.cross(Math.abs(d.y())<.9?new Point(0,1,0):new Point(1,0,0)).unit();
    }

    public static double mach(AeroCore.Flow flow) {
        return new Point(flow.vx(),flow.vy(),flow.vz()).length()/Math.max(1e-6,flow.soundSpeed());
    }

    public static Point downstream(AeroCore.Flow flow) {
        return new Point(-flow.vx(),-flow.vy(),-flow.vz()).unit();
    }

    public static Definition build(FlightSnapshot snapshot) {
        var flow=snapshot.flow();
        double m=mach(flow);
        if(!Double.isFinite(m)||m<.95)return null;
        var g=snapshot.geometry();
        var d=downstream(flow);
        var origin=new Point(g.originX,g.originY,g.originZ);
        if(g.count==0) {
            if(!snapshot.wings().isEmpty()) {
                var w=snapshot.wings().getFirst().surface();
                origin=new Point(w.x(),w.y(),w.z());
            } else if(!snapshot.bodies().isEmpty()) {
                var part=snapshot.bodies().getFirst().geometry();
                origin=new Point(part.originX,part.originY,part.originZ);
            } else return null;
        }
        var frame=new Frame(d,side(d));
        var bounds=new Extent();
        var columns=new TreeMap<Long,PanelHit>();
        var sourceList=new ArrayList<Source>();
        var fans=new ArrayList<Fan>();
        double bodyLength=0;
        var bodies=new ArrayList<BodyInput>();
        bodies.add(new BodyInput(g,flow));
        for(var body:snapshot.bodies()){
            var local=new AeroCore.Flow(flow.vx()+body.vx(),flow.vy()+body.vy(),flow.vz()+body.vz(),flow.density(),flow.soundSpeed());
            bodies.add(new BodyInput(body.geometry(),local));
        }
        for(var body:bodies)for(int panel=0;panel<body.geometry.count;panel++) {
            var corners=corners(body.geometry,panel);
            for(var corner:corners)bounds.add(frame.project(corner.minus(origin)));
        }
        for(var wing:snapshot.wings())for(var e:wing.surface().planform().edges()) {
            bounds.add(frame.project(wingPoint(wing.surface(),e[0],e[1]).minus(origin)));
            bounds.add(frame.project(wingPoint(wing.surface(),e[2],e[3]).minus(origin)));
        }
        if(!bounds.valid())return null;
        bodyLength=bounds.maxS-bounds.minS;
        double columnStep=Math.max(1,Math.sqrt((bounds.maxU-bounds.minU+1)*(bounds.maxV-bounds.minV+1)/2048));
        for(var body:bodies) {
            var geometry=body.geometry;
            var axis=downstream(body.flow);
            double localMach=mach(body.flow);
            if(localMach<=1)continue;
            var regional=geometry.compression.evaluate(geometry,body.flow);
            var shared=new HashMap<Integer,CompressionZones.Cone>();
            for(int i=0;i<geometry.count;i++){
                int zone=geometry.compression.zoneOf(i);
                if(zone>=0&&regional!=CompressionZones.State.EMPTY&&regional.cones()[zone]!=null)
                    shared.put(i,regional.cones()[zone]);
            }
            for(int i=0;i<geometry.count;i++) {
                // Column ownership includes non-compressing surfaces so a hidden panel cannot seed a wave.
                var candidate=panelSource(geometry,i,origin,axis,localMach,shared.get(i));
                rasterPanel(columns,frame,origin,geometry,i,columnStep,candidate);
            }
            expansionFans(fans,geometry,origin,axis,localMach);
        }
        var seen=new HashSet<Source>();
        // Column ownership gives one upstream panel per projected cell. A shared
        // compression region is emitted once; hidden panels never seed another wave.
        for(var entry:columns.entrySet()){
            var hit=entry.getValue();
            if(hit.source==null||!seen.add(hit.source))continue;
            sourceList.add(hit.source);
        }
        for(var wing:snapshot.wings()) {
            var local=new AeroCore.Flow(flow.vx()+wing.vx(),flow.vy()+wing.vy(),flow.vz()+wing.vz(),flow.density(),flow.soundSpeed());
            if(wing.domain().pieces().isEmpty())wingSources(sourceList,wing.surface(),origin,local);
            else for(var piece:wing.domain().pieces())wingSources(sourceList,
                    wing.surface().withPlanform(piece.shape()).withProfile(piece.parameters().profile(wing.surface())),origin,local);
        }
        if(sourceList.size()>MAX_SOURCES)throw new IllegalArgumentException("激波源超出4096预算，拒绝残缺的视觉包络；物理解析求解继续");
        for(var source:sourceList)bounds.add(frame.project(source.nose));
        return new Definition(origin,d,m,Math.max(1,bodyLength),bounds.min(),bounds.max(),sourceList,fans);
    }

    private record BodyInput(AeroCore.Geometry geometry,AeroCore.Flow flow) {}
    private record PanelHit(double axial, Source source) {}
    private record Frame(Point d, Point u, Point v) {
        Frame(Point d,Point u){this(d,u,d.cross(u));}
        Point project(Point point){return new Point(point.dot(d),point.dot(u),point.dot(v));}
    }
    private static final class Extent {
        double minS=Double.POSITIVE_INFINITY,minU=minS,minV=minS,maxS=-minS,maxU=-minS,maxV=-minS;
        void add(Point p){
            minS=Math.min(minS,p.x());maxS=Math.max(maxS,p.x());
            minU=Math.min(minU,p.y());maxU=Math.max(maxU,p.y());
            minV=Math.min(minV,p.z());maxV=Math.max(maxV,p.z());
        }
        Point min(){return new Point(minS,minU,minV);}
        Point max(){return new Point(maxS,maxU,maxV);}
        boolean valid(){return Double.isFinite(minS)&&Double.isFinite(maxS);}
    }

    private static Point[] corners(AeroCore.Geometry g,int i) {
        if(g.panelCorners!=null)return g.panelCorners[i];
        return new Point[]{CompressionZones.panelPoint(g,i)};
    }

    private static Source fromCone(CompressionZones.Cone cone, Point origin, Point axis, double mach) {
        return new Source(new Point(cone.x(),cone.y(),cone.z()).minus(origin),
                axis,cone.beta(),Shock.machAngle(mach),cone.radius(),cone.pressure());
    }

    private static Source panelSource(AeroCore.Geometry g,int i,Point origin,Point axis,double mach,CompressionZones.Cone regional) {
        if(regional!=null)return fromCone(regional,origin,axis,mach);
        double dot=-axis.dot(CompressionZones.panelNormal(g,i));
        if(dot<=Math.sin(MIN_TURN))return null;
        double theta=Math.asin(Math.min(1,dot));
        double beta=Shock.beta(mach,theta);
        boolean detached=!Double.isFinite(beta);
        double radius=Math.max(.2,Math.sqrt(g.area[i]/Math.PI));
        var point=CompressionZones.panelPoint(g,i).minus(origin);
        if(detached){
            point=point.minus(axis.times(Shock.standoff(mach,radius)));
            beta=Math.PI/2;
        }
        return new Source(point,axis,beta,Shock.machAngle(mach),radius,Shock.pressureRatio(mach*Math.sin(beta)));
    }

    private static void rasterPanel(Map<Long,PanelHit> columns,Frame frame,Point origin,AeroCore.Geometry g,
                                    int panel,double step,Source source) {
        var center=frame.project(CompressionZones.panelPoint(g,panel).minus(origin));
        var corners=corners(g,panel);
        if(corners.length==1){
            setColumn(columns,(int)Math.floor(center.y()/step),(int)Math.floor(center.z()/step),center.x(),source);
            return;
        }
        var points=new Point[corners.length];
        var extent=new Extent();
        for(int i=0;i<points.length;i++){
            points[i]=frame.project(corners[i].minus(origin));
            extent.add(points[i]);
        }
        int fromU=(int)Math.floor(extent.minU/step),toU=(int)Math.floor(extent.maxU/step);
        int fromV=(int)Math.floor(extent.minV/step),toV=(int)Math.floor(extent.maxV/step);
        boolean intersects=false;
        for(int u=fromU;u<=toU;u++)for(int v=fromV;v<=toV;v++){
            double y=(u+.5)*step,z=(v+.5)*step;
            for(int i=1;i+1<points.length;i++){
                double axial=triangleAt(points[0],points[i],points[i+1],y,z);
                if(!Double.isFinite(axial))continue;
                setColumn(columns,u,v,axial,source);
                intersects=true;
            }
        }
        if(!intersects) setColumn(columns,(int)Math.floor(center.y()/step),(int)Math.floor(center.z()/step),center.x(),source);
    }

    private static void setColumn(Map<Long,PanelHit> columns,int u,int v,double axial,Source source){
        long key=((long)u<<32)|Integer.toUnsignedLong(v);
        var old=columns.get(key);
        if(old==null||axial<old.axial)columns.put(key,new PanelHit(axial,source));
    }

    private static double triangleAt(Point a,Point b,Point c,double u,double v) {
        double uy=b.y()-a.y(),uz=b.z()-a.z(),vy=c.y()-a.y(),vz=c.z()-a.z(),det=uy*vz-uz*vy;
        if(Math.abs(det)<1e-9)return Double.NaN;
        double a1=((u-a.y())*vz-(v-a.z())*vy)/det;
        double a2=(uy*(v-a.z())-uz*(u-a.y()))/det;
        if(a1< -1e-7||a2< -1e-7||a1+a2>1+1e-7)return Double.NaN;
        return a.x()+a1*(b.x()-a.x())+a2*(c.x()-a.x());
    }

    private static Point wingPoint(WingSurface w,double chord,double span){
        return new Point(w.x()+chord*w.forwardX()+span*w.spanX(),
                w.y()+chord*w.forwardY()+span*w.spanY(),w.z()+chord*w.forwardZ()+span*w.spanZ());
    }

    private static void wingSources(List<Source> out,WingSurface w,Point origin,AeroCore.Flow flow){
        double mach=mach(flow);
        if(!(mach>1))return;
        var d=downstream(flow);
        var basis=w.aerodynamicFrame();
        Point n=new Point(basis[2][0],basis[2][1],basis[2][2]);
        Point f=new Point(w.forwardX(),w.forwardY(),w.forwardZ());
        boolean forward=d.dot(f)<=0;
        double[][] edges=w.planform().edges();
        var bounds=w.planform().bounds();
        int samples=Math.clamp((int)Math.ceil(w.span()*2),16,32);
        for(int i=0;i<samples+2;i++){
            double t=i<samples?(i+.5)/samples:i==samples?1e-6:1-1e-6;
            double span=bounds[1]+(bounds[3]-bounds[1])*t;
            double front=forward?Double.NEGATIVE_INFINITY:Double.POSITIVE_INFINITY;
            double slope=0;
            for(var edge:edges){
                double ds=edge[3]-edge[1];
                if(Math.abs(ds)<1e-9||span<Math.min(edge[1],edge[3])||span>Math.max(edge[1],edge[3]))continue;
                double dc=edge[2]-edge[0],c=edge[0]+(span-edge[1])*dc/ds;
                if(forward?c>front:c<front){front=c;slope=dc/ds;}
            }
            if(!Double.isFinite(front))continue;
            var edge=new Point(w.spanX(),w.spanY(),w.spanZ()).plus(f.times(slope)).unit();
            double projection=d.dot(edge);
            double cosine=Math.sqrt(Math.max(0,1-projection*projection));
            double normalMach=mach*cosine;
            if(normalMach<=1)continue;
            double theta=Math.asin(Math.min(1,Math.abs(d.dot(n))/cosine))+Math.atan(2*w.profile().thickness);
            double betaNormal=Shock.beta(normalMach,theta);
            double radius=Math.max(.15,w.chord()*w.profile().thickness);
            var nose=wingPoint(w,front,span).minus(origin);
            if(!Double.isFinite(betaNormal)){
                betaNormal=Math.PI/2;
                nose=nose.minus(d.times(Shock.standoff(normalMach,radius)));
            }
            double beta=Math.asin(Math.min(1,Math.sin(betaNormal)*cosine));
            out.add(new Source(nose,d,beta,Shock.machAngle(mach),radius,Shock.pressureRatio(normalMach*Math.sin(betaNormal))));
        }
    }

    private static void expansionFans(List<Fan> out,AeroCore.Geometry g,Point origin,Point d,double mach) {
        var candidates=new ArrayList<Fan>();
        for(var link:g.compression.junctions()) {
            int a=link.first(),b=link.second();
            var ca=CompressionZones.panelPoint(g,a);var cb=CompressionZones.panelPoint(g,b);
            var na=CompressionZones.panelNormal(g,a);var nb=CompressionZones.panelNormal(g,b);
            if(cb.minus(ca).dot(d)<0){var swap=ca;ca=cb;cb=swap;swap=na;na=nb;nb=swap;}
            double curvature=cb.minus(ca).dot(nb.minus(na));
            double turn=Math.asin(Math.clamp(-na.dot(d),-1,1))-Math.asin(Math.clamp(-nb.dot(d),-1,1));
            // An outward convex corner with relaxing incidence produces a fan, not a positive phi source.
            if(curvature>1e-5&&turn>Math.toRadians(5)&&turn<Math.toRadians(80)&&nb.dot(d)<.94)
                candidates.add(new Fan(link.midpoint().minus(origin),na.plus(nb).unit(),turn));
        }
        candidates.sort(Comparator.comparingDouble(Fan::turn).reversed());
        for(var candidate:candidates) {
            if(out.size()>=MAX_FANS)return;
            boolean distant=true;
            for(var existing:out)if(existing.at.minus(candidate.at).length()<1.5){distant=false;break;}
            if(distant)out.add(candidate);
        }
    }
}

