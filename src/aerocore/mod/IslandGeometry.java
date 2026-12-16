// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.skin.*;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.*;
import org.joml.Vector3d;

/** Fitting-only contact classification. Flying reads arrays, never queries inter-skin distance. */
public final class IslandGeometry {
    private IslandGeometry() { }
    public record Coefficients(double[] exposure,double[] drag,double[] suction,double[] leak) {
        public void apply(AeroCore.Geometry g){g.exposure=exposure;g.seamDrag=drag;g.seamSuction=suction;g.seamLeak=leak;}
    }
    public static final class Part {
        public final UUID id;public Mesh mesh;public final Pose3d pose;public Coefficients coefficients;public AeroCore.Geometry geometry;
        public Part(UUID id,Mesh mesh,Pose3d pose){this.id=id;this.mesh=mesh;this.pose=new Pose3d(pose);}
    }
    public static boolean contained(SkinSdf outer,Mesh inner,Pose3d pose,int samples) {
        if(inner.vCount==0||outer.mesh().tCount==0)return false;
        var p=new Vector3d();double[] bounds=inner.bounds(),b=outer.bounds();
        for(int bits=0;bits<8;bits++) {p.set(bounds[(bits&1)==0?0:3],bounds[(bits&2)==0?1:4],bounds[(bits&4)==0?2:5]);pose.transformPosition(p);
            if(p.x<b[0]||p.y<b[1]||p.z<b[2]||p.x>b[3]||p.y>b[4]||p.z>b[5])return false;}
        int n=Math.min(Math.min(64,samples),inner.vCount);
        for(int i=0;i<n;i++){int v=(int)((long)i*inner.vCount/n);p.set(inner.px[v],inner.py[v],inner.pz[v]);pose.transformPosition(p);if(outer.sdf(p.x,p.y,p.z)>=-.02)return false;}return true;
    }
    public static void bake(List<Part> parts) {
        int n=parts.size();
        for(var part:parts)part.mesh=SkinCodec.decode(SkinCodec.encode(part.mesh));
        if(n==1){
            var part=parts.getFirst();
            var geometry=ShipFitter.toGeometry(part.mesh);
            double[] exposure=new double[geometry.count];
            Arrays.fill(exposure,1);
            part.coefficients=new Coefficients(exposure,new double[geometry.count],new double[geometry.count],new double[geometry.count]);
            part.geometry=geometry;
            part.coefficients.apply(geometry);
            return;
        }
        var world=new Mesh[n];var fields=new SkinSdf[n];var geometries=new AeroCore.Geometry[n];
        for(int i=0;i<n;i++){
            world[i]=MovingHull.transformed(parts.get(i).mesh,parts.get(i).pose);
            fields[i]=new SkinSdf(world[i]);
            geometries[i]=ShipFitter.contactGeometry(world[i],false);
        }
        double[][] bounds=new double[n][];for(int i=0;i<n;i++)bounds[i]=world[i].bounds();
        for(int i=0;i<n;i++) {
            var part=parts.get(i);var g=geometries[i];int count=g.count;
            double[] exposure=new double[count],drag=new double[count],suction=new double[count],leak=new double[count];Arrays.fill(exposure,1);
            for(int panel=0;panel<count;panel++) {
                double x=g.originX+g.cx[panel],y=g.originY+g.cy[panel],z=g.originZ+g.cz[panel];
                for(int j=0;j<n;j++)if(j!=i&&overlap(bounds[i],bounds[j],.55)) {
                    var field=fields[j];int t=field.nearestTriangle(x,y,z,.551);
                    if(t<0){if(field.inside(x,y,z)){exposure[panel]=0;break;}continue;}
                    double d=field.distanceWithin(x,y,z,.551);
                    int a=world[j].tri[3*t],b=world[j].tri[3*t+1],c=world[j].tri[3*t+2];
                    var normal=new Vector3d(world[j].px[b]-world[j].px[a],world[j].py[b]-world[j].py[a],world[j].pz[b]-world[j].pz[a]).cross(new Vector3d(world[j].px[c]-world[j].px[a],world[j].py[c]-world[j].py[a],world[j].pz[c]-world[j].pz[a]));
                    if(normal.lengthSquared()<1e-15)continue;normal.normalize();double dot=normal.x*g.nx[panel]+normal.y*g.ny[panel]+normal.z*g.nz[panel];
                    if(field.inside(x+g.nx[panel]*.008,y+g.ny[panel]*.008,z+g.nz[panel]*.008)&&d>.008){exposure[panel]=0;break;}
                    if(d<=.05+1e-7) {if(dot<-.5||dot>.9&&j<i){exposure[panel]=0;break;}}
                    else if(d<=.5&&dot<-.7) {
                        double k=(.5-d)/.45;drag[panel]=Math.max(drag[panel],.16*k);suction[panel]=Math.max(suction[panel],.12*k);
                        // Through-flow opens continuously with gap width; resistance/entrance suction close at 0.5.
                        double gapFraction=(d-.05)/.45;leak[panel]=Math.max(leak[panel],4*gapFraction*(1-gapFraction));
                    }
                }
            }
            mirror(ShipFitter.contactGeometry(part.mesh,true),exposure,drag,suction,leak);
            // Zero-area pressure sources are removed from both the display and physical mesh at fit time.
            Mesh kept=select(part.mesh,exposure);var compiled=ShipFitter.toGeometry(kept);
            int k=0;double[] e=new double[compiled.count],d=new double[compiled.count],s=new double[compiled.count],l=new double[compiled.count];
            for(int p=0;p<count;p++)if(exposure[p]>0){e[k]=1;d[k]=drag[p];s[k]=suction[p];l[k]=leak[p];k++;}
            part.mesh=kept;part.coefficients=new Coefficients(e,d,s,l);part.geometry=compiled;part.coefficients.apply(compiled);
        }
    }
    static boolean overlap(double[] a,double[] b,double m){for(int i=0;i<3;i++)if(a[i]>b[i+3]+m||b[i]>a[i+3]+m)return false;return true;}
    private record Key(long x,long y,long z,long nx,long ny,long nz) { }
    private static Key key(AeroCore.Geometry g,int i,boolean mirror,double z0){return new Key(Math.round(g.cx[i]*1000),Math.round(g.cy[i]*1000),Math.round((mirror?2*z0-g.cz[i]:g.cz[i])*1000),Math.round(g.nx[i]*1000),Math.round(g.ny[i]*1000),Math.round((mirror?-1:1)*g.nz[i]*1000));}
    static int[] symmetry(AeroCore.Geometry g){
        if(g.count==0)return null;double min=Double.POSITIVE_INFINITY,max=-min;for(int i=0;i<g.count;i++){min=Math.min(min,g.cz[i]);max=Math.max(max,g.cz[i]);}double z0=(min+max)/2;
        var map=new HashMap<Key,Integer>();for(int i=0;i<g.count;i++)map.put(key(g,i,false,z0),i);int matches=0;int[] pairs=new int[g.count];Arrays.fill(pairs,-1);
        for(int i=0;i<g.count;i++){Integer j=map.get(key(g,i,true,z0));if(j!=null){pairs[i]=j;matches++;}}return matches<g.count*.995?null:pairs;
    }
    static boolean mirror(AeroCore.Geometry g,double[]... values){
        int[] pairs=g.mirrorPartners;if(pairs==null)return false;
        for(int i=0;i<g.count;i++){int j=pairs[i];if(j<=i)continue;for(int v=0;v<values.length;v++){double x=v==0?Math.min(values[v][i],values[v][j]):(values[v][i]+values[v][j])/2;values[v][i]=values[v][j]=x;}}return true;
    }
    public static Mesh select(Mesh source,double[] exposure){
        Mesh out=new Mesh();var vertices=new HashMap<Integer,Integer>();int panels=source.tCount-source.qCount;
        for(int f=0;f<panels;f++)if(exposure[f]>0){int size=f<source.qCount?4:3,offset=f<source.qCount?4*f:3*(source.qCount+f);int[] indices=f<source.qCount?source.quad:source.tri,q=new int[size];
            for(int k=0;k<size;k++){int v=indices[offset+k];Integer mapped=vertices.get(v);if(mapped==null){mapped=out.vCount;vertices.put(v,mapped);out.addVertex(source.px[v],source.py[v],source.pz[v]);}q[k]=mapped;}
            if(size==4)out.addQuad(q[0],q[1],q[2],q[3]);else out.addTri(q[0],q[1],q[2]);}
        return out;
    }
}
