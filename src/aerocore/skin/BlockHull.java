// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

import aerocore.skin.BlockVolume.Box;
import aerocore.skin.HullSolid.Point;
import java.util.ArrayList;
import java.util.List;

/** Low-complexity solid fitted in block coordinates. The fitted ends may both be inclined. */
public final class BlockHull {
    private BlockHull() { }

    /** Greedily joins exposed cell faces in each of the six directions. */
    public static int boxPatches(List<Box> input,int limit) {
        if(input.size()<=1)return input.size()*6;
        if(input.size()>80)return limit+1;
        double[][] coords=new double[3][];
        int[] n=new int[3];
        for(int axis=0;axis<3;axis++){
            var values=new java.util.TreeSet<Double>();
            for(Box b:input){values.add(bound(b,axis,false));values.add(bound(b,axis,true));}
            coords[axis]=values.stream().mapToDouble(Double::doubleValue).toArray();
            n[axis]=coords[axis].length-1;
        }
        if((long)n[0]*n[1]*n[2]>30000)return limit+1;
        var filled=new boolean[n[0]*n[1]*n[2]];
        for(Box box:input){
            int[] lo=new int[3],hi=new int[3];
            for(int a=0;a<3;a++){
                lo[a]=java.util.Arrays.binarySearch(coords[a],bound(box,a,false));
                hi[a]=java.util.Arrays.binarySearch(coords[a],bound(box,a,true));
            }
            for(int z=lo[2];z<hi[2];z++)for(int y=lo[1];y<hi[1];y++)
                java.util.Arrays.fill(filled,(z*n[1]+y)*n[0]+lo[0],(z*n[1]+y)*n[0]+hi[0],true);
        }
        int result=0;
        for (int a=0;a<3;a++) {
            int u=(a+1)%3,v=(a+2)%3;
            var plane=new boolean[n[u]*n[v]];
            int[] p=new int[3],steps={1,n[0],n[0]*n[1]};
            for(int sign:new int[]{-1,1})for(int layer=0;layer<n[a];layer++){
                p[a]=layer;
                for(int j=0;j<n[v];j++)for(int i=0;i<n[u];i++){
                    p[u]=i;p[v]=j;
                    int id=(p[2]*n[1]+p[1])*n[0]+p[0];
                    int next=layer+sign;
                    plane[j*n[u]+i]=filled[id]&&(next<0||next>=n[a]||!filled[id+sign*steps[a]]);
                }
                for(int j=0;j<n[v];j++)for(int i=0;i<n[u];i++){
                    if(!plane[j*n[u]+i])continue;
                    int end=i+1,row=j+1;
                    while(end<n[u]&&plane[j*n[u]+end])end++;
                    outer:while(row<n[v]){
                        for(int x=i;x<end;x++)if(!plane[row*n[u]+x])break outer;
                        row++;
                    }
                    for(int y=j;y<row;y++)java.util.Arrays.fill(plane,y*n[u]+i,y*n[u]+end,false);
                    if(++result>limit)return result;
                }
            }
        }
        return result;
    }

    static double bound(Box b,int axis,boolean high){
        return high ? switch(axis){case 0 -> b.maxX();case 1 -> b.maxY();default -> b.maxZ();}
                : switch(axis){case 0 -> b.minX();case 1 -> b.minY();default -> b.minZ();};
    }

    public static HullSolid sixPlanes(List<Box> boxes,List<HullSolid> solids) {
        var pieces = new ArrayList<>(solids);
        for (Box box : boxes) pieces.add(HullSolid.box(box));
        if (pieces.isEmpty()) throw new IllegalArgumentException("empty block envelope");
        var points = pieces.stream().flatMap(s -> s.vertices.stream()).toList();
        double[] b = HullSolid.bounds(points);
        HullSolid best = HullSolid.box(new Box(b[0],b[1],b[2],b[3],b[4],b[5]));
        double merit = mismatch(best,pieces,b);
        for (int axis=0;axis<3;axis++) {
            int u=(axis+1)%3,v=(axis+2)%3;
            var rows=new ArrayList<double[]>();
            for(int j=0;j<=8;j++)for(int i=0;i<=8;i++){
                Point p=point(axis,0,u,mix(b[u],b[u+3],i/8.0),v,mix(b[v],b[v+3],j/8.0));
                double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
                for(HullSolid solid : pieces){
                    var span=solid.span(axis,p);
                    if(span!=null){lo=Math.min(lo,span[0]);hi=Math.max(hi,span[1]);}
                }
                if(lo<=hi)rows.add(new double[]{i/8.0-.5,j/8.0-.5,lo,hi});
            }
            if(rows.size()<12)continue;
            double[] lo=regress(rows,2),hi=regress(rows,3);
            if(lo==null||hi==null)continue;
            for(int mask=1;mask<=3;mask++){
                HullSolid fit=build(b,axis,u,v,(mask&1)!=0?lo:new double[]{b[axis],0,0},
                        (mask&2)!=0?hi:new double[]{b[axis+3],0,0});
                double cost=mismatch(fit,pieces,b);
                if(cost<merit-1e-9){best=fit;merit=cost;}
            }
        }
        return best;
    }

    private static HullSolid build(double[] b,int a,int u,int v,double[] lo,double[] hi){
        double minimum=Math.min(1.0/256,(b[a+3]-b[a])*.1);
        // Keep both opposing faces planar. Move a whole plane to avoid crossing its partner.
        double gap=hi[0]-lo[0]-.5*(Math.abs(hi[1]-lo[1])+Math.abs(hi[2]-lo[2]));
        double advance=Math.max(0,minimum-gap)*.5;
        Point[] lower=new Point[4],upper=new Point[4];
        for(int i=0;i<4;i++){
            double x=i==0||i==3?0:1,y=i<2?0:1;
            double pu=mix(b[u],b[u+3],x),pv=mix(b[v],b[v+3],y);
            lower[i]=point(a,eval(lo,x,y)-advance,u,pu,v,pv);
            upper[i]=point(a,eval(hi,x,y)+advance,u,pu,v,pv);
        }
        var faces=new ArrayList<List<Point>>(6);
        faces.add(List.of(lower));faces.add(List.of(upper));
        for(int i=0;i<4;i++){int j=(i+1)%4;faces.add(List.of(lower[i],lower[j],upper[j],upper[i]));}
        return HullSolid.fromPolygons(faces);
    }

    private static double eval(double[] a,double x,double y){return a[0]+a[1]*(x-.5)+a[2]*(y-.5);}

    private static double[] regress(List<double[]> rows,int end){
        double[][] m=new double[3][4];
        for(double[] row:rows){
            double[] q={1,row[0],row[1]};
            for(int i=0;i<3;i++){
                for(int j=0;j<3;j++)m[i][j]+=q[i]*q[j];
                m[i][3]+=q[i]*row[end];
            }
        }
        for(int i=0;i<3;i++){
            int p=i;
            for(int j=i+1;j<3;j++)if(Math.abs(m[j][i])>Math.abs(m[p][i]))p=j;
            if(Math.abs(m[p][i])<1e-10)return null;
            double[] swap=m[i];m[i]=m[p];m[p]=swap;
            double d=m[i][i];for(int j=i;j<4;j++)m[i][j]/=d;
            for(int j=0;j<3;j++)if(j!=i){double v=m[j][i];for(int k=i;k<4;k++)m[j][k]-=v*m[i][k];}
        }
        return new double[]{m[0][3],m[1][3],m[2][3]};
    }

    private static double mismatch(HullSolid candidate,List<HullSolid> source,double[] b){
        int cost=0;
        for(int k=-1;k<=8;k++)for(int j=-1;j<=8;j++)for(int i=-1;i<=8;i++){
            Point p=new Point(mix(b[0],b[3],(i+.5)/8),mix(b[1],b[4],(j+.5)/8),mix(b[2],b[5],(k+.5)/8));
            boolean original=false;
            for(HullSolid solid:source)if(solid.contains(p)){original=true;break;}
            if(original!=candidate.contains(p))cost+=original?2:1;
        }
        double[] bounds=HullSolid.bounds(candidate.vertices);
        for(int axis=0;axis<3;axis++){
            double extent=b[axis+3]-b[axis];
            cost += (int)Math.ceil(100*Math.max(0,Math.abs(bounds[axis]-b[axis])-extent*.08));
            cost += (int)Math.ceil(100*Math.max(0,Math.abs(bounds[axis+3]-b[axis+3])-extent*.08));
        }
        return cost;
    }

    private static double mix(double lo,double hi,double t){return lo+(hi-lo)*t;}
    private static Point point(int a,double x,int u,double y,int v,double z){
        double[] p=new double[3];p[a]=x;p[u]=y;p[v]=z;return new Point(p[0],p[1],p[2]);
    }
}
