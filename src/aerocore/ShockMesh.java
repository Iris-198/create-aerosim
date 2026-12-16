// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import aerocore.skin.Mesh;
import aerocore.skin.SkinSdf;
import java.util.*;

/** Sweep, marching cubes, then vertex-cluster decimation. Each stage works on one bounded grid. */
public final class ShockMesh {
    private static final int MAX_GRID=120_000;
    private static final int MAX_TRIANGLES=600;
    private static final int[][] CORNERS={{0,0,0},{1,0,0},{1,1,0},{0,1,0},{0,0,1},{1,0,1},{1,1,1},{0,1,1}};
    private static final int[][] EDGES={{0,1},{1,2},{2,3},{3,0},{4,5},{5,6},{6,7},{7,4},{0,4},{1,5},{2,6},{3,7}};
    private static final double OUTSIDE=-Float.MAX_VALUE;

    /** float array per indexed vertex: local xyz, unit normal xyz, opacity and warm fan flag. */
    public record Surface(Point origin,float[] vertices,int[] triangles) {
        public int triangleCount(){return triangles.length/3;}
    }

    public record Grid(ShockField.Definition definition,double step,Point minimum,int ns,int nu,int nv,
                       float[] phi,float[] pressure,Point u,Point v) {
        int index(int s,int u,int v){return (s*nv+v)*nu+u;}
        Point point(double s,double h,double w) {
            return definition.downstream().times(s).plus(u.times(h)).plus(v.times(w));
        }
    }

    public record Vertex(Point point,double opacity,boolean fan) {}
    public record Extracted(List<Vertex> vertices,List<int[]> faces) {}

    private ShockMesh() {}

    public static double spacing(ShockField.Definition definition,boolean far) {
        if(far || definition.length()>=24 || definition.maximum().minus(definition.minimum()).length()>36)return 2;
        return definition.length()<12 ? .5 : 1;
    }

    public static Grid sweep(ShockField.Definition definition,double desiredStep){
        Grid grid=grid(definition,desiredStep);
        if(grid==null&&desiredStep<1)grid=grid(definition,1);
        if(grid==null&&desiredStep<2)grid=grid(definition,2);
        if(grid==null)return null;
        Arrays.fill(grid.phi,(float)OUTSIDE);
        for(var source:definition.sources())sweepSource(grid,source);
        return grid;
    }

    private static Grid grid(ShockField.Definition d,double step) {
        double padding=Math.min(10,Math.max(3,d.length()*.25));
        double wake=Math.min(24,Math.max(6,d.length()*.65));
        Point lo=new Point(d.minimum().x()-2*step,d.minimum().y()-padding,d.minimum().z()-padding);
        Point hi=d.maximum().plus(new Point(wake,padding,padding));
        int s=1+(int)Math.ceil((hi.x()-lo.x())/step);
        int u=1+(int)Math.ceil((hi.y()-lo.y())/step);
        int v=1+(int)Math.ceil((hi.z()-lo.z())/step);
        if(s<2||u<2||v<2||s>512||u>512||v>512||(long)s*u*v>MAX_GRID)return null;
        Point side=ShockField.side(d.downstream());
        return new Grid(d,step,lo,s,u,v,new float[s*u*v],new float[s*u*v],side,d.downstream().cross(side));
    }

    /** Each source pushes its cone cross-section along the downstream axis. Rows are bounded to that section. */
    private static void sweepSource(Grid grid,ShockField.Source source) {
        var d=grid.definition.downstream();
        var axis=source.axis();
        var nose=source.nose();
        double p=nose.dot(d),q=nose.dot(grid.u),r=nose.dot(grid.v);
        double as=axis.dot(d),au=axis.dot(grid.u),av=axis.dot(grid.v);
        if(as<.05)return;
        // Eight adjacent angle bands only cost local row work, never eight times the full sweep.
        double nearBeta=ShockField.bandAngle(source.beta(),source.mu());
        double tilt=Math.sqrt(au*au+av*av);
        double sinMu=Math.sin(source.mu()),mu2=sinMu*sinMu;
        double sinNear=Math.sin(nearBeta),pressureDenominator=Math.max(1e-12,sinNear*sinNear-mu2);
        for(int s=0;s<grid.ns;s++){
            double x=grid.minimum.x()+grid.step*s-p;
            if(x< -2*grid.step)continue;
            double beta=ShockField.angleAt(nearBeta,source.mu(),source.radius(),as*x);
            // Keep the normal cap finite during bow-envelope formation.
            double cos=Math.max(1e-8,Math.cos(beta));
            double centerU=q+x*au/as,centerV=r+x*av/as;
            double axial0=as*x;
            double coneSq=axial0*axial0-cos*cos*x*x;
            if(coneSq<=0)continue;
            double cross=Math.sqrt(coneSq)/Math.max(1e-9,cos);
            if(tilt>1e-6){
                // A tilted cone cuts this plane in an ellipse, not the circular
                // cross-section of an aligned source. Bound it conservatively.
                double outer=nearBeta+Math.acos(Math.clamp(as,-1,1));
                cross=outer>=Math.PI/2?Double.MAX_VALUE/4:Math.abs(x)*Math.tan(outer)+2*grid.step;
            }
            int u0=lower(centerU-cross-2*grid.step,grid.minimum.y(),grid.step,grid.nu),u1=upper(centerU+cross+2*grid.step,grid.minimum.y(),grid.step,grid.nu);
            int v0=lower(centerV-cross-2*grid.step,grid.minimum.z(),grid.step,grid.nv),v1=upper(centerV+cross+2*grid.step,grid.minimum.z(),grid.step,grid.nv);
            if(u0>u1||v0>v1)continue;
            double tangent=Math.sin(ShockField.tangentAngleAt(nearBeta,source.mu(),source.radius(),as*x));
            float rowPressure=(float)(1+(source.pressure()-1)*Math.clamp((tangent*tangent-mu2)/pressureDenominator,0,1));
            double x2=x*x;
            for(int v=v0;v<=v1;v++){
                double b=grid.minimum.z()+v*grid.step-r;
                int offset=grid.index(s,u0,v);
                for(int u=u0;u<=u1;u++,offset++){
                    double a=grid.minimum.y()+u*grid.step-q;
                    double axial=as*x+au*a+av*b;
                    if(axial<=0)continue;
                    double localCos=tilt>1e-6?Math.cos(ShockField.angleAt(nearBeta,source.mu(),source.radius(),axial)):cos;
                    float value=(float)(axial-localCos*Math.sqrt(x2+a*a+b*b));
                    if(value<=grid.phi[offset])continue;
                    grid.phi[offset]=value;
                    // Pseudocolour follows weakening compression in the far field.
                    if(tilt<=1e-6)grid.pressure[offset]=rowPressure;
                    else{
                        double localTangent=Math.sin(ShockField.tangentAngleAt(nearBeta,source.mu(),source.radius(),axial));
                        grid.pressure[offset]=(float)(1+(source.pressure()-1)*Math.clamp((localTangent*localTangent-mu2)/pressureDenominator,0,1));
                    }
                }
            }
        }
    }

    private static int lower(double pos,double origin,double step,int cells) {
        return Math.clamp((int)Math.floor((pos-origin)/step),0,cells);
    }
    private static int upper(double pos,double origin,double step,int cells) {
        return Math.clamp((int)Math.ceil((pos-origin)/step),-1,cells-1);
    }

    /** Lorensen-Cline marching cubes. Intersections are shared by integer grid edge. */
    public static Extracted extract(Grid grid) {
        var vertices=new ArrayList<Vertex>();var faces=new ArrayList<int[]>();
        if(grid==null)return new Extracted(vertices,faces);
        int[] edgeVertices=new int[grid.ns*grid.nu*grid.nv*3];
        Arrays.fill(edgeVertices,-1);
        int[] at=new int[8];
        float[] values=new float[8];
        int[] edgeVertex=new int[12];
        for(int s=0;s<grid.ns-1;s++)for(int v=0;v<grid.nv-1;v++)for(int u=0;u<grid.nu-1;u++){
            int inside=0;
            for(int i=0;i<8;i++){
                var c=CORNERS[i];at[i]=grid.index(s+c[0],u+c[1],v+c[2]);
                float raw=grid.phi[at[i]];
                values[i]=raw==OUTSIDE?-1f:(raw==0?-1e-6f:raw);
                if(values[i]>0)inside|=1<<i;
            }
            if(inside==0||inside==255)continue;
            Arrays.fill(edgeVertex,-1);
            for(int i=0;i<12;i++){
                int a=EDGES[i][0],b=EDGES[i][1];
                if((values[a]>0)==(values[b]>0))continue;
                int low=Math.min(at[a],at[b]),high=Math.max(at[a],at[b]);
                int axis;
                if(high-low==grid.nu*grid.nv)axis=0;
                else if(high-low==grid.nu)axis=1;
                else axis=2;
                int key=low*3+axis;
                int vertex=edgeVertices[key];
                if(vertex<0){
                    double t=Math.clamp(values[a]/(double)(values[a]-values[b]),1e-4,1-1e-4);
                    int[] ca=CORNERS[a],cb=CORNERS[b];
                    double ds=grid.minimum.x()+grid.step*(s+ca[0]+t*(cb[0]-ca[0]));
                    double du=grid.minimum.y()+grid.step*(u+ca[1]+t*(cb[1]-ca[1]));
                    double dv=grid.minimum.z()+grid.step*(v+ca[2]+t*(cb[2]-ca[2]));
                    vertex=vertices.size();
                    vertices.add(new Vertex(grid.point(ds,du,dv),ShockAppearance.opacity(grid.pressure[at[values[a]>0?a:b]]),false));
                    edgeVertices[key]=vertex;
                }
                edgeVertex[i]=vertex;
            }
            int base=inside*16;
            for(int i=0;i<15;i+=3){
                int a=MarchingTables.TRI[base+i],b=MarchingTables.TRI[base+i+1],c=MarchingTables.TRI[base+i+2];
                if(a<0)break;
                if(edgeVertex[a]<0||edgeVertex[b]<0||edgeVertex[c]<0)continue;
                // This table's positive-inside convention winds towards the interior.
                // Reverse once so back-face culling preserves the outside envelope.
                faces.add(new int[]{edgeVertex[a],edgeVertex[c],edgeVertex[b]});
            }
        }
        return new Extracted(vertices,faces);
    }

    public static Surface finish(ShockField.Definition definition,Extracted mesh,Mesh skin){
        return finishWithSkins(definition,mesh,skin==null?List.of():List.of(new SkinSdf(skin)));
    }

    public static Surface finishWithSkins(ShockField.Definition definition,Extracted mesh,List<SkinSdf> skins) {
        var softened=taubin(mesh);
        int fanBudget=Math.min(12,definition.fans().size())*8;
        double h=definition.length()<12?1:2;
        var compact=cluster(softened,h);
        if(compact.faces.size()>MAX_TRIANGLES-fanBudget&&h<2)compact=cluster(softened,2);
        // Never enlarge the clustering cell past h=2 or discard a tail of faces.
        // Shortest-edge collapses retain the complete surface within the triangle budget.
        compact=collapse(compact,MAX_TRIANGLES-fanBudget);
        var vertices=new ArrayList<>(compact.vertices);var triangles=new ArrayList<>(compact.faces);
        fans(definition,vertices,triangles);
        var normals=new Point[vertices.size()];Arrays.fill(normals,new Point(0,0,0));
        for(var t:triangles){
            Point a=vertices.get(t[0]).point,b=vertices.get(t[1]).point,c=vertices.get(t[2]).point;
            Point n=b.minus(a).cross(c.minus(a));
            for(int i:t)normals[i]=normals[i].plus(n);
        }
        var data=new float[vertices.size()*8];
        for(int i=0;i<vertices.size();i++){
            var vertex=vertices.get(i);Point p=vertex.point,n=normals[i].unit();
            // No Mach/near-body/crop fade; opaque world depth hides buried geometry.
            double alpha=vertex.opacity;
            int a=i*8;
            data[a]=(float)p.x();data[a+1]=(float)p.y();data[a+2]=(float)p.z();
            data[a+3]=(float)n.x();data[a+4]=(float)n.y();data[a+5]=(float)n.z();
            data[a+6]=(float)alpha;data[a+7]=vertex.fan?1:0;
        }
        int count=triangles.size();
        var indices=new int[count*3];
        for(int i=0;i<count;i++)System.arraycopy(triangles.get(i),0,indices,i*3,3);
        return new Surface(definition.origin(),data,indices);
    }

    private record Edge(int a,int b,int va,int vb,double cost){}
    private static void edge(PriorityQueue<Edge> queue,List<Vertex> points,int[] versions,int a,int b){
        if(a==b)return;
        if(a>b){int t=a;a=b;b=t;}
        Point delta=points.get(a).point.minus(points.get(b).point);
        queue.add(new Edge(a,b,versions[a],versions[b],delta.dot(delta)));
    }

    private static Extracted collapse(Extracted mesh,int budget){
        if(mesh.faces.size()<=budget)return mesh;
        var points=new ArrayList<>(mesh.vertices);int n=points.size();
        int[][] faces=mesh.faces.toArray(int[][]::new);
        var incident=new ArrayList<Set<Integer>>(n);
        for(int i=0;i<n;i++)incident.add(new HashSet<>());
        int[] versions=new int[n];boolean[] removed=new boolean[n];
        var queue=new PriorityQueue<Edge>(Comparator.comparingDouble(Edge::cost));
        var unique=new HashSet<Triangle>();int remaining=0;
        for(int i=0;i<faces.length;i++){
            int[] f=faces[i];
            if(!unique.add(Triangle.sort(f[0],f[1],f[2]))){faces[i]=null;continue;}
            remaining++;
            for(int j=0;j<3;j++){incident.get(f[j]).add(i);edge(queue,points,versions,f[j],f[(j+1)%3]);}
        }
        while(remaining>budget&&!queue.isEmpty()){
            var e=queue.remove();int a=e.a,b=e.b;
            if(removed[a]||removed[b]||e.va!=versions[a]||e.vb!=versions[b])continue;
            var affected=new HashSet<Integer>(incident.get(a));affected.addAll(incident.get(b));
            var va=points.get(a);var vb=points.get(b);Point target=va.point.plus(vb.point).times(.5);
            boolean flip=false;
            for(int id:affected){
                int[] f=faces[id];boolean hasA=false,hasB=false;
                for(int v:f){hasA|=v==a;hasB|=v==b;}
                if(hasA&&hasB)continue;
                Point p=points.get(f[0]).point,q=points.get(f[1]).point,r=points.get(f[2]).point;
                Point oldNormal=q.minus(p).cross(r.minus(p));
                if(f[0]==a||f[0]==b)p=target;if(f[1]==a||f[1]==b)q=target;if(f[2]==a||f[2]==b)r=target;
                if(oldNormal.dot(q.minus(p).cross(r.minus(p)))<=1e-14){flip=true;break;}
            }
            if(flip)continue;
            points.set(a,new Vertex(target,(va.opacity+vb.opacity)*.5,false));
            removed[b]=true;versions[a]++;versions[b]++;
            for(int id:affected){
                int[] f=faces[id];unique.remove(Triangle.sort(f[0],f[1],f[2]));
                for(int v:f)incident.get(v).remove(id);
            }
            for(int id:affected){
                int[] old=faces[id];int x=old[0]==b?a:old[0],y=old[1]==b?a:old[1],z=old[2]==b?a:old[2];
                if(x==y||y==z||x==z||!unique.add(Triangle.sort(x,y,z))){faces[id]=null;remaining--;continue;}
                int[] f={x,y,z};faces[id]=f;
                for(int v:f)incident.get(v).add(id);
            }
            for(int id:incident.get(a)){
                int[] f=faces[id];for(int v:f)if(v!=a)edge(queue,points,versions,a,v);
            }
        }
        if(remaining>budget)throw new IllegalArgumentException("无法在不翻转表面的条件下满足激波600面预算");
        var kept=new ArrayList<int[]>(remaining);var compact=new ArrayList<Vertex>();
        int[] map=new int[n];Arrays.fill(map,-1);
        for(var f:faces)if(f!=null){
            int[] out=new int[3];
            for(int j=0;j<3;j++){
                int old=f[j];if(map[old]<0){map[old]=compact.size();compact.add(points.get(old));}
                out[j]=map[old];
            }
            kept.add(out);
        }
        return new Extracted(compact,kept);
    }

    private static double smooth(double x){x=Math.clamp(x,0,1);return x*x*(3-2*x);}

    private static Extracted taubin(Extracted source) {
        var neighbours=new ArrayList<Set<Integer>>(source.vertices.size());
        for(int i=0;i<source.vertices.size();i++)neighbours.add(new HashSet<>());
        for(var face:source.faces)for(int i=0;i<3;i++){
            int a=face[i],b=face[(i+1)%3];
            neighbours.get(a).add(b);neighbours.get(b).add(a);
        }
        List<Vertex> current=source.vertices;
        for(double factor:new double[]{.47,-.50}){
            var updated=new ArrayList<Vertex>(current.size());
            for(int i=0;i<current.size();i++){
                var p=current.get(i);var ring=neighbours.get(i);
                if(ring.size()<3){updated.add(p);continue;}
                Point sum=new Point(0,0,0);
                for(int j:ring)sum=sum.plus(current.get(j).point.minus(p.point));
                updated.add(new Vertex(p.point.plus(sum.times(factor/ring.size())),p.opacity,p.fan));
            }
            current=updated;
        }
        return new Extracted(current,source.faces);
    }

    private record Cell(long x,long y,long z){}
    private record Triangle(int a,int b,int c){
        static Triangle sort(int a,int b,int c){
            int min=Math.min(a,Math.min(b,c)),max=Math.max(a,Math.max(b,c));
            return new Triangle(min,a+b+c-min-max,max);
        }
    }
    private static Extracted cluster(Extracted source,double h) {
        Map<Cell,Integer> cells=new HashMap<>();
        var sums=new ArrayList<double[]>();var faces=new ArrayList<int[]>();
        int[] map=new int[source.vertices.size()];
        for(int i=0;i<map.length;i++){
            var v=source.vertices.get(i);var p=v.point;
            var key=new Cell(Math.round(p.x()/h),Math.round(p.y()/h),Math.round(p.z()/h));
            int at=cells.computeIfAbsent(key,k->{sums.add(new double[5]);return sums.size()-1;});
            map[i]=at;var a=sums.get(at);
            a[0]+=p.x();a[1]+=p.y();a[2]+=p.z();a[3]+=v.opacity;a[4]++;
        }
        var result=new ArrayList<Vertex>();
        for(var sum:sums)result.add(new Vertex(new Point(sum[0]/sum[4],sum[1]/sum[4],sum[2]/sum[4]),sum[3]/sum[4],false));
        Set<Triangle> seen=new HashSet<>();
        for(var f:source.faces){
            int a=map[f[0]],b=map[f[1]],c=map[f[2]];
            if(a==b||b==c||a==c||!seen.add(Triangle.sort(a,b,c)))continue;
            Point p=result.get(a).point;
            if(result.get(b).point.minus(p).cross(result.get(c).point.minus(p)).length()>1e-7)
                faces.add(new int[]{a,b,c});
        }
        return new Extracted(result,faces);
    }

    /** Convex expansion fans are extra warm-grey geometry; they never enter the phi field or forces. */
    private static void fans(ShockField.Definition d,List<Vertex> vertices,List<int[]> faces) {
        double length=Math.min(5,Math.max(1.5,d.length()*.19));
        for(var fan:d.fans().subList(0,Math.min(12,d.fans().size()))){
            var axis=d.downstream();var lateral=axis.cross(fan.normal()).unit();
            var outward=lateral.cross(axis).unit();
            if(outward.length()<.5)continue;
            double spread=Math.min(.65,fan.turn());
            double mu=Shock.machAngle(d.mach());
            for(int side=0;side<2;side++){
                var offset=lateral.times((side==0?-1:1)*.045);
                int base=vertices.size();
                for(int i=0;i<3;i++)for(int j=0;j<3;j++){
                    double fraction=.14+.43*i,angle=Math.min(1.35,Math.max(.08,mu+(j-1)*spread));
                    var point=fan.at().plus(offset).plus(axis.times(fraction*length*Math.cos(angle)))
                            .plus(outward.times(fraction*length*Math.sin(angle)));
                    vertices.add(new Vertex(point,i==1&&j==1?.13:0,true));
                }
                int[] corners={base,base+2,base+8,base+6};
                for(int i=0;i<4;i++){
                    int a=corners[i],b=corners[(i+1)%4],c=base+4;
                    faces.add(new int[]{a,b,c});
                }
            }
        }
    }
}

