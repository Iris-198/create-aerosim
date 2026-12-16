// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.LinkedHashMap;

/** Cross-sectional area distributions sampled once from the closed fitted mesh. */
public final class AreaRule {
    private static final int SLICES = 24;
    private static final int MODES = 10;
    private static final int CACHE_LIMIT = 64;
    private static final double[] MACH = {.82,.95,1.04,1.16,1.3,1.6,2,3,5,8,12};
    private static final double[][] SINE = sineBasis();
    private static final LinkedHashMap<Shape,AreaRule> FITTED = new LinkedHashMap<>(16,.75f,true);
    public static final AreaRule EMPTY = new AreaRule(new Axis[0]);
    private record Axis(Point direction,double waveArea,double[] machAreas) {}
    private final Axis[] axes;

    private AreaRule(Axis[] axes) { this.axes = axes; }

    /** Reuse fitted tables across setting changes. Physics only reads an already fitted instance. */
    public static AreaRule fitCached(Point[] vertices,int[][] faces,double[][] directions) {
        if(vertices.length==0||faces.length==0)return EMPTY;
        Shape shape=Shape.of(vertices,faces,directions);
        synchronized(FITTED){
            AreaRule cached=FITTED.get(shape);
            if(cached!=null)return cached;
        }
        AreaRule fitted=fit(vertices,faces,directions);
        synchronized(FITTED){
            AreaRule prior=FITTED.putIfAbsent(shape,fitted);
            if(FITTED.size()>CACHE_LIMIT)FITTED.pollFirstEntry();
            return prior==null?fitted:prior;
        }
    }

    private record Shape(long first,long second,int vertices,int faces,int axes) {
        @Override public int hashCode() { return 31*Long.hashCode(first)+Long.hashCode(second); }
        @Override public boolean equals(Object other) {
            return other instanceof Shape shape&&first==shape.first&&second==shape.second
                    &&vertices==shape.vertices&&faces==shape.faces&&axes==shape.axes;
        }

        static Shape of(Point[] vertices,int[][] faces,double[][] directions) {
            var hash=new Fingerprint();
            Point origin=vertices[0];
            for(Point p:vertices){
                hash.add(p.x()-origin.x());hash.add(p.y()-origin.y());hash.add(p.z()-origin.z());
            }
            for(int[] face:faces){
                hash.add(face.length);
                for(int point:face)hash.add(point);
            }
            for(double[] axis:directions)for(double component:axis)hash.add(component);
            return new Shape(hash.first,hash.second,vertices.length,faces.length,directions.length);
        }
    }

    private static final class Fingerprint {
        long first=0xcbf29ce484222325L,second=0x9e3779b97f4a7c15L;

        void add(double value) { add(Double.doubleToLongBits(value==0?0:value)); }

        void add(long bits) {
            first=(first^bits)*0x100000001b3L;
            second=Long.rotateLeft(second+bits*0xd6e8feb86659fd93L,27)*0x94d049bb133111ebL;
        }
    }

    public static AreaRule fit(Point[] vertices, int[][] faces, double[][] directions) {
        if(vertices.length==0||faces.length==0)return EMPTY;
        var origin=vertices[0];
        var local=new Point[vertices.length];
        for(int i=0;i<vertices.length;i++)local[i]=vertices[i].minus(origin);
        var result = new Axis[directions.length];
        for (int i=0;i<directions.length;i++) {
            var d=directions[i];
            var axis=new Point(d[0],d[1],d[2]);
            double[] stations=new double[vertices.length];
            double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            for(int j=0;j<vertices.length;j++){
                double t=local[j].dot(axis);
                stations[j]=t;low=Math.min(low,t);high=Math.max(high,t);
            }
            double length=high-low;
            if(!(length>.01)){result[i]=new Axis(axis,0,new double[MACH.length]);continue;}
            double step=length/(SLICES+1);
            var areas=new double[SLICES+2];
            for(var face:faces)for(int j=1;j+1<face.length;j++)
                accumulate(areas,local,stations,axis,low,step,face[0],face[j],face[j+1]);
            double maximum=0, integral=0, previous=0;
            for(int station=1;station<areas.length;station++){
                double area=Math.abs(areas[station]);
                areas[station]=area;
                maximum=Math.max(maximum,area);
                double change=area-previous;
                integral+=change*change/step;
                previous=area;
            }
            result[i]=new Axis(axis,Math.min(.9*maximum,.44*integral/length),machTable(areas,length,maximum));
        }
        return new AreaRule(result);
    }

    private static double[][] sineBasis() {
        double[][] basis=new double[MODES][SLICES+2];
        for(int mode=0;mode<MODES;mode++)for(int i=1;i<=SLICES;i++)
            basis[mode][i]=2.0/(SLICES+1)*Math.sin(Math.PI*(mode+1)*i/(SLICES+1));
        return basis;
    }

    private static double[] machTable(double[] areas,double length,double maximum) {
        // Suppress stair-step noise from voxel surfaces. The fitted A(x) has closed ends.
        var section=new double[SLICES+2];
        for(int i=1;i<=SLICES;i++){
            double outer=(i>1?areas[i-2]:0)+(i<SLICES?areas[i+2]:0);
            section[i]=(outer+4*(areas[i-1]+areas[i+1])+6*areas[i])/16;
        }
        var energy=new double[MODES];
        // The slender-body area-rule kernel weights squared axial harmonics by |k|³.
        for(int mode=0;mode<MODES;mode++){
            double coefficient=0;
            for(int i=1;i<=SLICES;i++)coefficient+=section[i]*SINE[mode][i];
            double k=mode+1;
            energy[mode]=5*k*k*k*coefficient*coefficient/(length*length);
        }
        var result=new double[MACH.length];
        for(int bin=1;bin<MACH.length;bin++){
            double mach=MACH[bin],shape=0;
            double supersonic=Math.max(0,mach-1);
            for(int mode=0;mode<MODES;mode++)shape+=energy[mode]/(1+.04*mode*supersonic);
            double onset=AeroModel.smoothstep(MACH[0],1.25,mach);
            double attenuation=.32+.68/Math.sqrt(1+.85*supersonic*supersonic);
            result[bin]=Math.min(.9*maximum,shape)*onset*attenuation;
        }
        return result;
    }

    private static void accumulate(double[] areas, Point[] points, double[] station, Point axis,
            double low,double step,int a,int b,int c) {
        int from=Math.max(1,(int)Math.ceil((Math.min(station[a],Math.min(station[b],station[c]))-low)/step));
        int to=Math.min(SLICES,(int)Math.floor((Math.max(station[a],Math.max(station[b],station[c]))-low)/step));
        for(int i=from;i<=to;i++){
            double plane=low+i*step;
            boolean aLow=station[a]<plane,bLow=station[b]<plane,cLow=station[c]<plane;
            if(aLow==bLow&&bLow==cLow)continue;
            int first=a,middle=b,last=c;
            boolean middleLow=bLow;
            if(aLow==bLow){first=b;middle=c;last=a;middleLow=cLow;}
            else if(bLow==cLow){first=c;middle=a;last=b;middleLow=aLow;}
            var aPoint=points[first];var middlePoint=points[middle];var cPoint=points[last];
            double in=(plane-station[first])/(station[middle]-station[first]);
            double out=(plane-station[middle])/(station[last]-station[middle]);
            double x=aPoint.x()+in*(middlePoint.x()-aPoint.x()),u=middlePoint.x()+out*(cPoint.x()-middlePoint.x());
            double y=aPoint.y()+in*(middlePoint.y()-aPoint.y()),v=middlePoint.y()+out*(cPoint.y()-middlePoint.y());
            double z=aPoint.z()+in*(middlePoint.z()-aPoint.z()),w=middlePoint.z()+out*(cPoint.z()-middlePoint.z());
            double oriented=(y*w-z*v)*axis.x()+(z*u-x*w)*axis.y()+(x*v-y*u)*axis.z();
            areas[i]+=(middleLow?-.5:.5)*oriented;
        }
    }

    public double dragArea(double x,double y,double z,double mach) {
        if (mach <= .82 || axes.length == 0) return 0;
        double shape=0;
        for(var axis:axes) {
            double parallel=x*axis.direction().x()+y*axis.direction().y()+z*axis.direction().z();
            shape+=parallel*parallel*axis.waveArea();
        }
        return shape*AeroModel.smoothstep(.82,1.28,mach)*(.34+.66/Math.sqrt(Math.max(1,mach*mach-.35)));
    }

    double simulationDragArea(double x,double y,double z,double mach) {
        if(!(mach>MACH[0])||axes.length==0)return 0;
        int upper=1;
        int last=MACH.length-1;
        while(upper<last&&mach>MACH[upper])upper++;
        int lower=upper-1;
        double blend=AeroModel.smoothstep(MACH[lower],MACH[upper],mach);
        double shape=0;
        for(Axis axis:axes){
            double parallel=x*axis.direction.x()+y*axis.direction.y()+z*axis.direction.z();
            double lo=axis.machAreas[lower],hi=axis.machAreas[upper];
            shape+=parallel*parallel*(lo+(hi-lo)*blend);
        }
        return shape;
    }
}
