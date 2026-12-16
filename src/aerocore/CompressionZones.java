// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Connected pressure regions compiled from the fitted hull's shared edges. */
public final class CompressionZones {
    private static final double FRONT_NORMAL = Math.sin(Math.toRadians(2));
    private static final double NORMAL_JOIN = Math.cos(Math.toRadians(25));
    public static final int MAX_ACTIVE = 16;
    public static final CompressionZones EMPTY = new CompressionZones(new Region[0], new int[0], List.of(), false);

    public record Point(double x, double y, double z) {
        public Point {
            // Record equality must not distinguish signed zero for shared vectors.
            if (x == 0) x = 0;
            if (y == 0) y = 0;
            if (z == 0) z = 0;
        }
        public Point plus(Point b) { return new Point(x+b.x,y+b.y,z+b.z); }
        public Point minus(Point b) { return new Point(x-b.x,y-b.y,z-b.z); }
        public Point times(double k) { return new Point(x*k,y*k,z*k); }
        public double dot(Point b) { return x*b.x+y*b.y+z*b.z; }
        public Point cross(Point b) { return new Point(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x); }
        public double length() { return Math.sqrt(dot(this)); }
        public Point unit() { double n=length(); return n>1e-12 ? times(1/n) : this; }
    }

    private record Region(int nose, Point nosePoint, Point center, double nx, double ny, double nz,
                          double radius, double thetaX, double area, Point[] supports) {}
    public record Junction(int first, int second, Point midpoint) {}
    private final Region[] regions;
    private final int[] panelZone;
    private final List<Junction> junctions;
    private final boolean measured;

    private CompressionZones(Region[] regions, int[] panelZone, List<Junction> junctions, boolean measured) {
        this.regions=regions;
        this.panelZone=panelZone;
        this.junctions=List.copyOf(junctions);
        this.measured=measured;
    }

    public List<Junction> junctions() { return junctions; }
    public int count() { return regions.length; }
    public int zoneOf(int panel) { return panelZone.length == 0 ? -1 : panelZone[panel]; }

    /** Corners are indexed into the original fitted mesh, before any centring or normal transforms. */
    public static CompressionZones fit(AeroCore.Geometry g, int[][] faces, Point[] worldVertices) {
        return fit(g,faces,worldVertices,false,false);
    }
    public static CompressionZones fitTriangles(AeroCore.Geometry g,int[][] faces,Point[] worldVertices){return fit(g,faces,worldVertices,true,false);}
    public static CompressionZones fitMeasured(AeroCore.Geometry g,int[][] faces,Point[] worldVertices){return fit(g,faces,worldVertices,false,true);}
    private static CompressionZones fit(AeroCore.Geometry g,int[][] faces,Point[] worldVertices,boolean triangles,boolean measured){
        if (g.count==0) return EMPTY;
        double front=-Double.MAX_VALUE, tail=Double.MAX_VALUE, hullArea=0;
        if(!measured){
            for (Point p:worldVertices) {
                front=Math.max(front,p.x);
                tail=Math.min(tail,p.x);
            }
            for (int i=0;i<g.count;i++) hullArea+=g.area[i];
        }
        double cut=front-.55*(front-tail);
        int[] parent=new int[g.count];
        int[] assignment=new int[g.count];
        Arrays.fill(assignment,-1);
        for (int i=0;i<g.count;i++) parent[i]=measured || g.originX+g.cx[i]>=cut && g.nx[i]>FRONT_NORMAL ? i : -1;
        int edgeCount=0;
        for(int i=0;i<g.count;i++)edgeCount+=faces[i].length;
        var edges=new EdgeTable(edgeCount);
        var joints=new ArrayList<Junction>();
        for (int i=0;i<g.count;i++) {
            int[] corners=faces[i];
            for (int j=0;j<corners.length;j++) {
                int a=corners[j], b=corners[triangles?(j/3*3+(j+1)%3):(j+1)%corners.length];
                long key=((long)Math.min(a,b)<<32)|Integer.toUnsignedLong(Math.max(a,b));
                int other=edges.firstPanel(key,i);
                if (other<0||other==i)continue;
                var p=worldVertices[a];var q=worldVertices[b];
                joints.add(new Junction(other,i,new Point((p.x+q.x)*.5,(p.y+q.y)*.5,(p.z+q.z)*.5)));
                double dot=g.nx[i]*g.nx[other]+g.ny[i]*g.ny[other]+g.nz[i]*g.nz[other];
                if (parent[i]>=0 && parent[other]>=0 && dot>NORMAL_JOIN) parent[root(parent,i)]=root(parent,other);
            }
        }
        // Store each region's weighted normal. Its dot product with the current freestream
        // supplies one equal-area equivalent wedge incidence for that entire region.
        double[] area=new double[g.count],nx=new double[g.count],ny=new double[g.count],nz=new double[g.count],theta=new double[g.count];
        double[] noseX=new double[g.count],noseY=new double[g.count],noseZ=new double[g.count],noseCount=new double[g.count];
        double[] centers=measured?new double[3*g.count]:null;
        Point[][] supports=measured?new Point[g.count][]:null;
        Arrays.fill(noseX,Double.NEGATIVE_INFINITY);
        int[] nose=new int[g.count], ids=new int[g.count];
        Arrays.fill(nose,-1);
        Arrays.fill(ids,-1);
        for (int i=0;i<g.count;i++) {
            if (parent[i]<0) continue;
            int r=root(parent,i);
            double a=g.area[i];
            area[r]+=a;
            if(!measured)theta[r]+=a*Math.asin(Math.clamp(g.nx[i],0,1));
            nx[r]+=a*g.nx[i]; ny[r]+=a*g.ny[i]; nz[r]+=a*g.nz[i];
            if(centers!=null){
                centers[3*r]+=a*g.cx[i];
                centers[3*r+1]+=a*g.cy[i];
                centers[3*r+2]+=a*g.cz[i];
            }
            if (nose[r]<0 || g.cx[i]>g.cx[nose[r]]) nose[r]=i;
            if (supports!=null&&supports[r]==null) supports[r]=new Point[6];
            for(int corner:faces[i]) {
                Point point=worldVertices[corner];
                if (supports!=null) {
                    var side=supports[r];
                    if (side[0]==null || point.x>side[0].x) side[0]=point;
                    if (side[1]==null || point.x<side[1].x) side[1]=point;
                    if (side[2]==null || point.y>side[2].y) side[2]=point;
                    if (side[3]==null || point.y<side[3].y) side[3]=point;
                    if (side[4]==null || point.z>side[4].z) side[4]=point;
                    if (side[5]==null || point.z<side[5].z) side[5]=point;
                }
                if(point.x>noseX[r]+1e-6) {
                    noseX[r]=point.x;noseY[r]=0;noseZ[r]=0;noseCount[r]=0;
                }
                if(Math.abs(point.x-noseX[r])<=1e-6) {
                    noseY[r]+=point.y;noseZ[r]+=point.z;noseCount[r]++;
                }
            }
        }
        var regions=new ArrayList<Region>();
        double minimum=measured?0:.05*hullArea;
        for(int i=0;i<area.length;i++){
            if(area[i]<=minimum)continue;
            ids[i]=regions.size();
            Point point=new Point(noseX[i],noseY[i]/noseCount[i],noseZ[i]/noseCount[i]);
            Point center=centers==null?point:new Point(g.originX+centers[3*i]/area[i],
                    g.originY+centers[3*i+1]/area[i],g.originZ+centers[3*i+2]/area[i]);
            regions.add(new Region(nose[i],point,center,nx[i]/area[i],ny[i]/area[i],nz[i]/area[i],
                    Math.sqrt(area[i]/Math.PI),theta[i]/area[i],area[i],supports==null?null:supports[i]));
        }
        for (int i=0;i<g.count;i++) if(parent[i]>=0) assignment[i]=ids[root(parent,i)];
        return new CompressionZones(regions.toArray(new Region[0]),assignment,joints,measured);
    }

    /** Packed vertex pair lookup for one fitted mesh, avoiding boxed edge keys and entries. */
    private static final class EdgeTable {
        private final long[] edges;
        private final int[] panels;
        private final int mask;
        EdgeTable(int expected){
            int size=Math.max(2,Integer.highestOneBit(expected)*4);
            edges=new long[size];panels=new int[size];mask=size-1;
        }

        int firstPanel(long edge,int panel){
            long mixed=edge;
            mixed=(mixed^(mixed>>>33))*0xff51afd7ed558ccdL;
            mixed=(mixed^(mixed>>>33))*0xc4ceb9fe1a85ec53L;
            int slot=(int)(mixed^(mixed>>>33))&mask;
            while(panels[slot]!=0){
                if(edges[slot]==edge)return panels[slot]-1;
                slot=(slot+1)&mask;
            }
            edges[slot]=edge;panels[slot]=panel+1;
            return -1;
        }
    }

    private static int root(int[] parent,int i) {
        while(parent[i]!=i) {
            parent[i]=parent[parent[i]];
            i=parent[i];
        }
        return i;
    }

    public record Cone(int nose, double x, double y, double z, double radius, double beta,
                       double pressure, double machAfter, double cp, boolean detached) {}
    private static final class Selection {
        final int[] active;
        final double[] coefficients, crossflow, attachment;
        volatile Cone[] indexed;
        Selection(int[] active,double[] coefficients,double[] crossflow,double[] attachment) {
            this.active=active;this.coefficients=coefficients;this.crossflow=crossflow;this.attachment=attachment;
        }
    }

    public record State(CompressionZones layout, Point downstream, double mach, Cone[] cones, Selection selection) {
        public static final State EMPTY=new State(CompressionZones.EMPTY,new Point(0,0,0),0,new Cone[0]);
        public State(CompressionZones layout, Point downstream, double mach, Cone[] cones) {
            this(layout,downstream,mach,cones,null);
        }

        /** Preserve region-indexed access for the shock-field renderer. */
        @Override public Cone[] cones() {
            if (selection==null) return cones;
            Cone[] indexed=selection.indexed;
            if (indexed==null) {
                indexed=new Cone[layout.count()];
                for (int i=0;i<selection.active.length;i++) indexed[selection.active[i]]=cones[i];
                selection.indexed=indexed;
            }
            return indexed;
        }

        public int activeCount() { return cones.length; }

        public double cp(int panel) {
            return coefficientAt(pressureIndex(panel));
        }

        int pressureIndex(int panel) {
            int zone=layout.zoneOf(panel);
            return selection==null?zone:Arrays.binarySearch(selection.active,zone);
        }

        double coefficientAt(int index) {
            if(index<0)return Double.NaN;
            if(selection!=null)return selection.coefficients[index];
            return cones[index]==null?Double.NaN:cones[index].cp;
        }

        double crossflowAt(int index) {
            return selection==null?1:selection.crossflow[index];
        }

        double attachmentAt(int index) {
            return selection==null||selection.attachment==null?1:selection.attachment[index];
        }

        public boolean detached() {
            for (Cone cone : cones) if (cone!=null && cone.detached) return true;
            return false;
        }

        boolean attachedCompression() {
            for (Cone cone : cones) if (cone!=null && !cone.detached && cone.cp>0) return true;
            return false;
        }

        /** The strongest first-order compression wins. Do not multiply overlapping cone ratios. */
        public Cone at(double x,double y,double z) {
            Cone strongest=null;
            for (Cone c:cones) {
                if (c==null || strongest!=null && strongest.pressure>=c.pressure) continue;
                double rx=x-c.x,ry=y-c.y,rz=z-c.z;
                double axial=rx*downstream.x+ry*downstream.y+rz*downstream.z;
                if (axial<0) continue;
                boolean inside;
                if(c.detached){
                    double radial2=Math.max(0,rx*rx+ry*ry+rz*rz-axial*axial);
                    double mu=Shock.machAngle(mach);
                    double edge2=axial*axial*Math.tan(mu)*Math.tan(mu)+2*c.radius*axial;
                    inside=radial2<=edge2;
                }else{
                    double cos=Math.cos(c.beta);
                    inside=axial*axial >= (rx*rx+ry*ry+rz*rz)*cos*cos;
                }
                if(inside)strongest=c;
            }
            return strongest;
        }
    }

    public State evaluate(AeroCore.Geometry g,AeroCore.Flow flow) {
        return evaluate(g,flow,false);
    }

    State evaluateSimulation(AeroCore.Geometry g,AeroCore.Flow flow) {
        return evaluate(g,flow,true);
    }

    private State evaluate(AeroCore.Geometry g,AeroCore.Flow flow,boolean refined) {
        double length=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        double mach=length/Math.max(1e-6,flow.soundSpeed());
        if (!(mach>=1.3) || regions.length==0 || !Double.isFinite(mach)) return State.EMPTY;
        Point d=new Point(-flow.vx()/length,-flow.vy()/length,-flow.vz()/length);
        if (measured) return evaluateMeasured(d,mach,g.pressureFrame,refined);
        var cones=new Cone[regions.length];
        double limit=Shock.thetaMax(mach);
        for (int i=0;i<regions.length;i++) {
            var r=regions[i];
            double sin=-(d.x*r.nx+d.y*r.ny+d.z*r.nz);
            if(sin<=0)continue;
            double theta=Math.clamp(r.thetaX+Math.asin(Math.min(1,sin))-Math.asin(r.nx),0,Math.PI/2);
            if(theta<=0)continue;
            double beta=Shock.beta(mach,theta);
            boolean detached=theta>limit || !Double.isFinite(beta);
            double cp;
            if(detached) {
                // Cap the Newtonian fallback at the attached branch limit to avoid a lift jump.
                double peak=Shock.betaAtMaximum(mach);
                cp=Math.min(Shock.newtonianCp(theta),Shock.pressureCoefficient(mach,peak));
                beta=Math.PI/2;
            } else cp=Shock.pressureCoefficient(mach,beta);
            var p=r.nosePoint.minus(d.times(detached?Shock.standoff(mach,r.radius):0));
            double pressure=Shock.pressureRatio(mach*Math.sin(beta));
            cones[i]=new Cone(r.nose,p.x,p.y,p.z,r.radius,beta,pressure,
                    Shock.downstreamMach(mach,beta,detached?0:theta),cp,detached);
        }
        return new State(this,d,mach,cones);
    }

    private State evaluateMeasured(Point downstream,double mach,FlowFrame frame,boolean refined) {
        var strongest=new Strongest();
        var local=frame.localDirection(downstream);
        rank(strongest,0,local,1);
        return solveSelected(strongest.forBody(0),local,mach,frame,refined);
    }

    private record Upstream(CompressionZones layout,Point downstream,FlowFrame frame,double mach,double dynamicPressure) {
        static Upstream of(AeroCore.Geometry g,AeroCore.Flow flow) {
            double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
            double mach=speed/Math.max(1,flow.soundSpeed());
            if(!(mach>=1.3)||!Double.isFinite(mach)||g.compression.count()==0) return null;
            var downstream=g.pressureFrame.localDirection(new Point(-flow.vx()/speed,-flow.vy()/speed,-flow.vz()/speed));
            return new Upstream(g.compression,downstream,g.pressureFrame,mach,.5*flow.density()*speed*speed);
        }
    }

    /** A main hull and its moving covers draw from the same pressure-region budget. */
    static State[] forMovingHull(AeroCore.Geometry main,AeroCore.Flow flow,List<FlightSnapshot.Body> moving) {
        var upstream=new Upstream[moving.size()+1];
        upstream[0]=Upstream.of(main,flow);
        for(int i=0;i<moving.size();i++){
            var body=moving.get(i);
            upstream[i+1]=Upstream.of(body.geometry(),new AeroCore.Flow(flow.vx()+body.vx(),flow.vy()+body.vy(),
                flow.vz()+body.vz(),flow.density(),flow.soundSpeed()));
        }
        var strongest=new Strongest();
        for(int i=0;i<upstream.length;i++){
            var air=upstream[i];
            if(air!=null)air.layout.rank(strongest,i,air.downstream,air.dynamicPressure);
        }
        var result=new State[upstream.length];
        for(int i=0;i<result.length;i++){
            var air=upstream[i];
            result[i]=air==null?State.EMPTY:air.layout.solveSelected(strongest.forBody(i),air.downstream,air.mach,air.frame,true);
        }
        return result;
    }

    private static final class Strongest {
        private final int[] bodies=new int[MAX_ACTIVE], regions=new int[MAX_ACTIVE];
        private final double[] loads=new double[MAX_ACTIVE];
        private int used;

        void insert(int body,int region,double load) {
            int index=Math.min(used,MAX_ACTIVE-1);
            if(used==MAX_ACTIVE&&load<=loads[index])return;
            while(index>0&&load>loads[index-1]){
                bodies[index]=bodies[index-1];
                regions[index]=regions[index-1];
                loads[index]=loads[index-1];
                index--;
            }
            bodies[index]=body;
            regions[index]=region;
            loads[index]=load;
            used=Math.min(used+1,MAX_ACTIVE);
        }

        int[] forBody(int body) {
            int count=0;
            for(int i=0;i<used;i++)if(bodies[i]==body)count++;
            if(count==0)return NO_REGIONS;
            int[] active=new int[count];
            int at=0;
            for(int i=0;i<used;i++)if(bodies[i]==body)active[at++]=regions[i];
            Arrays.sort(active);
            return active;
        }
    }

    private static final int[] NO_REGIONS=new int[0];

    private void rank(Strongest strongest,int body,Point downstream,double dynamicPressure) {
        // Projected loading lets the same fitted hull use different regions in sideslip.
        for (int i=0;i<regions.length;i++) {
            Region region=regions[i];
            double incidence=incidence(downstream,region);
            if (Math.abs(incidence)<FRONT_NORMAL || incidence<-.85) continue;
            strongest.insert(body,i,dynamicPressure*region.area*incidence*incidence);
        }
    }

    private State solveSelected(int[] active,Point downstream,double mach,FlowFrame frame,boolean refined) {
        int used=active.length;
        if(used==0)return State.EMPTY;
        var cones=new Cone[used];
        var coefficients=new double[used];
        var crossflow=new double[used];
        var attachment=refined?new double[used]:null;
        Arrays.fill(crossflow,1);
        if(refined)Arrays.fill(attachment,1);
        double limit=Shock.thetaMax(mach);
        double peakCp=Shock.pressureCoefficient(mach,Shock.betaAtMaximum(mach));
        double vacuumCp=-2/(AirState.GAMMA*mach*mach);
        double expansionScale=2/Math.sqrt(mach*mach-1);
        boolean hasDetached=false,hasExpansion=false;
        for (int i=0;i<used;i++) {
            Region region=regions[active[i]];
            double incidence=incidence(downstream,region);
            double turn=Math.asin(Math.clamp(incidence,-1,1));
            if (turn<0) {
                if(refined){
                    attachment[i]=PrandtlMeyer.attachedFraction(-turn);
                    coefficients[i]=attachment[i]>0?PrandtlMeyer.pressureCoefficient(mach,-turn):Double.NaN;
                    hasExpansion|=attachment[i]>0;
                } else {
                    coefficients[i]=Math.max(vacuumCp,expansionScale*turn)
                        *(1-AeroModel.smoothstep(.55,.85,-incidence));
                }
                continue;
            }
            double beta=turn<=limit?Shock.beta(mach,turn):Double.NaN;
            boolean detached=!Double.isFinite(beta);
            if (detached) {
                hasDetached=true;
                double fallback=Math.min(Shock.newtonianCp(turn),peakCp);
                double blend=AeroModel.smoothstep(0,Math.toRadians(6),turn-limit);
                coefficients[i]=peakCp+(fallback-peakCp)*blend;
                // A detached bow shock retains the local pressure drag but loses coherent compression lift.
                crossflow[i]=1-.55*blend;
                beta=Math.PI/2;
            } else coefficients[i]=Shock.pressureCoefficient(mach,beta);
            Point nose=region.nosePoint;
            if(region.supports!=null)
                for (Point point : region.supports) if (point.dot(downstream)<nose.dot(downstream)-1e-6) nose=point;
            if (detached) nose=nose.minus(downstream.times(Shock.standoff(mach,region.radius)));
            nose=frame.worldPoint(nose);
            cones[i]=new Cone(region.nose,nose.x,nose.y,nose.z,region.radius,beta,
                Shock.pressureRatio(mach*Math.sin(beta)),
                Shock.downstreamMach(mach,beta,detached?0:turn),coefficients[i],detached);
        }
        Point worldDownstream=frame.worldDirection(downstream);
        if(refined&&hasDetached&&hasExpansion){
            double machSlopeSquared=1/(mach*mach-1);
            for(int i=0;i<used;i++){
                if(cones[i]!=null||attachment[i]<=0)continue;
                Point center=frame.worldPoint(regions[active[i]].center);
                attachment[i]*=expansionOutsideBowShocks(center,worldDownstream,machSlopeSquared,cones,crossflow);
                if(attachment[i]==0)coefficients[i]=Double.NaN;
            }
        }
        return new State(this,worldDownstream,mach,cones,new Selection(active,coefficients,crossflow,attachment));
    }

    private static double expansionOutsideBowShocks(Point center,Point downstream,double machSlopeSquared,
                                                    Cone[] cones,double[] crossflow) {
        double retained=1;
        for(int i=0;i<cones.length;i++){
            Cone cone=cones[i];
            if(cone==null||!cone.detached)continue;
            double x=center.x-cone.x,y=center.y-cone.y,z=center.z-cone.z;
            double axial=x*downstream.x+y*downstream.y+z*downstream.z;
            if(axial<=0)continue;
            double radialSquared=Math.max(0,x*x+y*y+z*z-axial*axial);
            double edgeSquared=axial*axial*machSlopeSquared+2*cone.radius*axial;
            double shadow=(1-AeroModel.smoothstep(.65,1,radialSquared/edgeSquared))
                    *Math.clamp((1-crossflow[i])/.55,0,1);
            retained=Math.min(retained,1-shadow);
        }
        return retained;
    }

    private static double incidence(Point downstream,Region region) {
        return -(downstream.x*region.nx+downstream.y*region.ny+downstream.z*region.nz);
    }

    static Point panelPoint(AeroCore.Geometry g,int i) {
        return new Point(g.cx[i]+g.originX,g.cy[i]+g.originY,g.cz[i]+g.originZ);
    }
    static Point panelNormal(AeroCore.Geometry g,int i) {
        return new Point(g.nx[i],g.ny[i],g.nz[i]);
    }
}

