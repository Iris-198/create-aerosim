// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.*;
import static aerocore.AeroModel.smoothstep;

/** Local thermodynamic diagnostics on the connected fitted surface. */
final class HullCondensation {
    private static final Point UP = new Point(0,1,0);
    private static final Point RIGHT = new Point(1,0,0);
    private static final Comparator<Point> POINT_ORDER=Comparator.comparingDouble(Point::x)
            .thenComparingDouble(Point::y).thenComparingDouble(Point::z);
    private record Edge(Point a, Point b) {
        Edge {
            if (POINT_ORDER.compare(a,b)>0) {
                var t=a; a=b; b=t;
            }
        }
    }
    record State(double cp, double mach, double temperature, double pressure, double vapourPressure, double saturation) {}
    private record Pocket(int anchor, Point center, Point apex, Point normal, double area, double strength) {}
    private record Extent(double fore,double aft,double left,double right,double bottom,double top) {
        double length(){return Math.max(.6,aft-fore);}
        double middle(){return (fore+aft)*.5;}
    }

    private HullCondensation() {}

    /** Isentropic p/T relation and conservation of water-vapour mixing ratio before condensation. */
    static State state(double cp, double mach, Condensation.Air air) {
        double ratio=Math.clamp(1+.7*mach*mach*cp,.19,1+.7*mach*mach*3);
        double temperatureRatio=Math.pow(ratio,2.0/7);
        double temperature=air.temperature()*temperatureRatio;
        double localMach=Math.sqrt(Math.max(0,5*((1+.2*mach*mach)/temperatureRatio-1)));
        double v=air.humidity()*Condensation.saturation(air.temperature())*ratio;
        return new State(cp,localMach,temperature,1013.25*air.pressure()*ratio,v,v/Condensation.saturation(temperature));
    }

    static List<Condensation.Emitter> sample(AeroCore.Geometry g, AeroCore.Flow flow, PhysicsSettings settings, Condensation.Air air,
            Point angular, CompressionZones.State compression, int firstPocket, boolean main) {
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz()), mach=speed/Math.max(1,flow.soundSpeed());
        if(g.count==0||speed<22||air.humidity()<=0)return List.of();
        double transonic=Condensation.transonicWindow(mach);
        Point d=ShockField.downstream(flow);
        Point side=UP.cross(d);
        if(side.length()<1e-4)side=RIGHT.cross(d);
        side=side.unit();
        Point up=d.cross(side);
        if(angular.length()>5)angular=angular.unit().times(5);
        Point center=new Point(g.cgX,g.cgY,g.cgZ);
        Point velocity=new Point(flow.vx(),flow.vy(),flow.vz());
        Point origin=new Point(g.originX,g.originY,g.originZ);
        Extent extent=extent(g,origin,d,side,up);
        var shockTable=angular.length()<1e-7&&mach>1&&g.count>64?Shock.table(mach):null;
        var strengths=new double[g.count];var pocketStrengths=new double[g.count];
        double centerStrength=0, peak=0;
        double airVisibility=smoothstep(.008,.28,air.pressure())*(.57+.43*air.humidity());
        for(int i=0;i<g.count;i++){
            Point p=panel(g,i),n=normal(g,i);
            Point rotation=angular.cross(p.minus(center));
            Point local=velocity.plus(rotation);
            double m=local.length()/Math.max(1,flow.soundSpeed()), incidence=local.unit().dot(n);
            double station=(p.dot(d)-extent.fore)/extent.length();
            double shoulder=smoothstep(.03,.23,station)*(1-smoothstep(.65,.98,station));
            // Panel pressure gives windward loading; estimate the local tangential acceleration around the shoulder.
            double slip=(1-incidence*incidence)*(.055+.24*shoulder)*(1-smoothstep(.12,.67,incidence));
            double speedup=m*(1+slip);
            double slipPressure=Math.pow((1+.2*m*m)/(1+.2*speedup*speedup),3.5);
            double cp=panelCp(incidence,m,settings,compression.layout().count()==0?Double.NaN:compression.cp(i),shockTable)+(slipPressure-1)/Math.max(.04,.7*m*m);
            cp+=AeroCore.vortexCp(g,i,local.x(),local.y(),local.z(),incidence,settings);
            if(incidence>.46)cp=Math.max(0,cp);
            State localState=state(cp,m,air);
            double exposure=g.exposure==null?1:Math.clamp(g.exposure[i],0,1);
            double strength=smoothstep(1.035,1.33,localState.saturation())*smoothstep(.55,.98,localState.mach())*airVisibility*exposure;
            strengths[i]=strength;
            // Hull droplets require a pressure-cooling shoulder, not the separated aft wake or stagnation face.
            pocketStrengths[i]=pocketActivation(localState.saturation(),m,station,cp,incidence,airVisibility,exposure);
            peak=Math.max(peak,strength);
            centerStrength=Math.max(centerStrength,strength*smoothstep(.16,.38,station)*(1-smoothstep(.72,.95,station)));
        }

        var out=new ArrayList<Condensation.Emitter>();
        double bodyStrength=Math.max(centerStrength,.47*peak)*transonic;
        if(main&&bodyStrength>.008)out.add(cone(extent,d,side,up,mach,speed,bodyStrength));
        var pockets=pockets(g,pocketStrengths,out.isEmpty()?null:out.getFirst(),d);
        for(var p:pockets){
            if(out.size()>=(main&&bodyStrength>.008?Condensation.POCKET_SLOTS+1:Condensation.POCKET_SLOTS))break;
            Point tangent=d.minus(p.normal().times(d.dot(p.normal())));
            if(tangent.length()<.2)continue;
            tangent=tangent.unit();
            Point across=p.normal().cross(tangent).unit();
            double radius=Math.clamp(Math.sqrt(p.area())*.30,.24,1.75);
            double thickness=Math.clamp(radius*.23,.10,.38);
            double length=Math.clamp(radius*3.5+.5,1.1,6.0);
            Point at=p.center().minus(tangent.times(length*.42)).plus(p.normal().times(thickness*.70+.025));
            double density=p.strength()*(1-.91*smoothstep(1.24,2.05,mach))*1.0;
            out.add(new Condensation.Emitter(Condensation.POCKET,firstPocket+p.anchor(),at,tangent,across,radius,thickness,
                    length,Math.min(2,density),curvature(g,p.center(),p.normal(),tangent,across,radius,length),speed));
        }
        return out;
    }

    /** Fit transverse normal variation to the actual hull, k = dn_side / du (inverse blocks).
     * Use only a bounded, same-facing neighbourhood, never the opposite side of a thin hull. */
    static double curvature(AeroCore.Geometry g,Point center,Point normal,Point tangent,Point across,double radius,double length){
        double numerator=0,denominator=0;
        for(int i=0;i<g.count;i++){
            var delta=panel(g,i).minus(center);var n=normal(g,i);
            double u=delta.dot(across),v=delta.dot(tangent),h=delta.dot(normal),alignment=n.dot(normal);
            if(Math.abs(u)>radius*1.6||Math.abs(v)>length*.6||Math.abs(h)>radius||alignment<.5)continue;
            double w=g.area[i]*(1-Math.pow(u/(radius*1.7),2))*alignment;
            numerator+=w*u*n.dot(across);denominator+=w*u*u*alignment;
        }
        double limit=Math.min(1.1/radius,1.3/(radius*radius));
        return denominator<1e-8?0:Math.clamp(numerator/denominator,-limit,limit);
    }

    /** Saturation is mandatory; shoulder and cooling reinforce rather than multiply each other away. */
    static double pocketActivation(double saturation,double mach,double station,double cp,double incidence,double visibility,double exposure){
        if(station<=.02||station>=.95||cp>=-.015||incidence>.38)return 0;
        double shoulder=smoothstep(.02,.12,station)*(1-smoothstep(.78,.95,station));
        double cooling=smoothstep(.025,.16,-cp)*(1-smoothstep(.14,.38,incidence));
        return smoothstep(1.08,1.42,saturation)*Math.max(cooling,.75*shoulder)
                *smoothstep(.45,.98,mach)*visibility*exposure;
    }

    private static double panelCp(double incidence,double mach,PhysicsSettings settings,double zoned,Shock.Table table){
        double linear=.5*AeroModel.liftSlope(mach)*incidence,hyper=smoothstep(6,11,mach),cp;
        if(incidence>0)cp=mach>1?(table==null?Shock.compressionCp(mach,Math.asin(Math.min(1,incidence)),linear):table.cp(incidence))
                :(1-hyper)*linear+hyper*2*incidence*incidence;
        else cp=(1-hyper)*Math.max(-settings.suction(),linear);
        return Double.isNaN(zoned)?cp:cp+(zoned-cp)*AeroCore.compressionWeight(mach);
    }

    private static Condensation.Emitter cone(Extent e, Point d, Point side, Point up, double mach, double speed, double strength){
        double nose=e.middle()-.09*e.length(), tail=e.aft-.045*e.length();
        double length=Math.min(180,Math.max(.58,tail-nose)*(1+.44*Condensation.coneStretch(mach)));
        double halfWidth=Math.max(.4,(e.right-e.left)*.5);
        double halfHeight=Math.max(.24,(e.top-e.bottom)*.5);
        double taper=1-.57*Condensation.coneStretch(mach);
        double radius=Math.clamp((halfWidth*1.59+.18)*taper,.45,80);
        double height=Math.clamp(Math.max((halfHeight*1.74+.18)*taper,radius*.78),.31,Math.min(64,radius*.98));
        Point at=d.times(nose).plus(side.times((e.left+e.right)*.5)).plus(up.times((e.top+e.bottom)*.5+halfHeight*.10));
        return new Condensation.Emitter(Condensation.BODY,0,at,d,side,radius,height,length,Math.min(1.15,strength*.92),0,speed);
    }

    private static Extent extent(AeroCore.Geometry g,Point origin,Point d,Point side,Point up){
        double[] bounds={Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,
                Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(int i=0;i<g.count;i++){
            var corners=g.panelCorners==null?null:g.panelCorners[i];
            if(corners==null||corners.length==0)expand(bounds,panel(g,i),d,side,up);
            else for(var corner:corners)expand(bounds,corner.minus(origin),d,side,up);
        }
        return new Extent(bounds[0],bounds[1],bounds[2],bounds[3],bounds[4],bounds[5]);
    }

    private static void expand(double[] bounds,Point p,Point d,Point side,Point up){
        double x=p.dot(d),y=p.dot(side),z=p.dot(up);
        bounds[0]=Math.min(bounds[0],x);bounds[1]=Math.max(bounds[1],x);
        bounds[2]=Math.min(bounds[2],y);bounds[3]=Math.max(bounds[3],y);
        bounds[4]=Math.min(bounds[4],z);bounds[5]=Math.max(bounds[5],z);
    }

    private static List<Pocket> pockets(AeroCore.Geometry g,double[] strength,Condensation.Emitter main,Point downstream){
        int[] root=new int[g.count];
        Arrays.setAll(root,i->i);
        boolean[] active=new boolean[g.count];
        for(int i=0;i<g.count;i++)active[i]=strength[i]>.18&&!covered(main,panel(g,i));
        var edges=new HashMap<Edge,Integer>();
        if(g.panelCorners!=null)for(int i=0;i<g.count;i++){
            var face=g.panelCorners[i];
            if(!active[i]||face==null)continue;
            for(int j=0;j<face.length;j++)join(g,root,edges,i,face[j],face[(j+1)%face.length]);
        }
        var sum=new double[g.count][9];var upstream=new Point[g.count];double[] first=new double[g.count];Arrays.fill(first,Double.POSITIVE_INFINITY);

        for(int i=0;i<g.count;i++){
            if(!active[i])continue;
            int region=find(root,i);var s=sum[region];double station=panel(g,i).dot(downstream);
            if(station<first[region]){first[region]=station;upstream[region]=panel(g,i);}
            double a=g.area[i],w=a*strength[i];
            s[0]+=a;s[1]+=w;s[2]+=g.cx[i]*w;s[3]+=g.cy[i]*w;s[4]+=g.cz[i]*w;
            s[5]+=g.nx[i]*w;s[6]+=g.ny[i]*w;s[7]+=g.nz[i]*w;s[8]=Math.max(s[8],strength[i]);
        }
        var result=new ArrayList<Pocket>();
        for(int i=0;i<g.count;i++){
            var s=sum[i];
            if(s[0]<.25||s[1]<=0)continue;
            var n=new Point(s[5],s[6],s[7]).unit();
            if(n.length()<.5)n=normal(g,i);
            result.add(new Pocket(i,new Point(s[2]/s[1],s[3]/s[1],s[4]/s[1]),upstream[i],n,s[0],.65*s[8]+.35*s[1]/s[0]));
        }
        result.sort(Comparator.comparingDouble((Pocket p)->p.strength()*Math.sqrt(p.area())).reversed().thenComparingInt(Pocket::anchor));
        return result;
    }

    private static boolean covered(Condensation.Emitter main,Point p){
        if(main==null)return false;
        Point r=p.minus(main.at());
        double t=r.dot(main.axis())/main.length();
        if(t<-.10||t>.95)return false;
        Point up=main.axis().cross(main.side());
        double y=r.dot(main.side())/main.radius(),z=r.dot(up)/main.radiusV();
        return y*y+z*z<1.18;
    }

    private static void join(AeroCore.Geometry g,int[] root, Map<Edge,Integer> edges, int panel, Point a, Point b){
        var previous=edges.putIfAbsent(new Edge(a,b),panel);
        if(previous!=null&&normal(g,previous).dot(normal(g,panel))>.86){
            int i=find(root,panel),j=find(root,previous);
            root[Math.max(i,j)]=Math.min(i,j);
        }
    }
    private static int find(int[] root,int i){
        while(i!=root[i]){root[i]=root[root[i]];i=root[i];}
        return i;
    }
    private static Point panel(AeroCore.Geometry g,int i){return new Point(g.cx[i],g.cy[i],g.cz[i]);}
    private static Point normal(AeroCore.Geometry g,int i){return new Point(g.nx[i],g.ny[i],g.nz[i]);}
}
