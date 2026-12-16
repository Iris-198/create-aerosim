// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.skin.*;
import java.util.*;
/** Independent-body mesh policy. Resolution is controller-controlled and budgets are advisory with bounded overshoot. */
final class SmallBodyBudget {
 private SmallBodyBudget(){}
 static boolean small(HullBlockGeometry source){double[] b=RigidIslands.sourceBounds(source);double volume=0;for(var box:source.boxes)volume+=box.volume();for(var solid:source.solids)volume+=solid.bounds().volume();return Double.isFinite(volume)&&volume>0&&volume<=4&&b[3]-b[0]<=2.25&&b[4]-b[1]<=2.25&&b[5]-b[2]<=2.25;}
 static int ceiling(int requested){return Math.min(RigidIslands.MAX_CHILD,requested+Math.max(6,requested/4));}
 static int limit(HullBlockGeometry source,int requested){return ceiling(requested);}
 static Mesh fit(HullBlockGeometry source,int requested,FitStyle style){return fit(source,requested,style,RigidIslands.DEFAULT_CHILD_SPACING);}
 static Mesh fit(HullBlockGeometry source,int requested,FitStyle style,double spacing){return fit(source,requested,ceiling(requested),style,spacing,new double[1]);}
 static Mesh fit(HullBlockGeometry source,int requested,int allowed,FitStyle style,double spacing,double[] used){
  if(source.boxes.isEmpty()&&source.solids.isEmpty())return new Mesh();
  int cap=Math.min(ceiling(Math.max(6,requested)),allowed);
  if(cap<6)throw new IllegalArgumentException("子皮可用面数不足6");
  try{
   var mesh=source.fit(cap,style,used,spacing);
   if(small(source)){var b=RigidIslands.sourceBounds(source);var fitted=mesh.bounds();for(int a=0;a<3;a++)if(b[a+3]-b[a]<=.25&&fitted[a+3]-fitted[a]>b[a+3]-b[a]+Math.min(.015,(b[a+3]-b[a])*.2)){if(cap<24)throw new IllegalArgumentException("薄片厚度保护需要24面");used[0]=spacing;return envelope(source);}}
   return mesh;
  }catch(IllegalArgumentException failure){
   if(!small(source)||cap<24)throw failure;
   used[0]=spacing;return envelope(source);
  }
 }
 private record Key(long x,long y,long z){}
 private static Mesh envelope(HullBlockGeometry source){double[] b=RigidIslands.sourceBounds(source);double[] c={(b[0]+b[3])*.5,(b[1]+b[4])*.5,(b[2]+b[5])*.5},r={Math.max(.015,(b[3]-b[0])*.505),Math.max(.015,(b[4]-b[1])*.505),Math.max(.015,(b[5]-b[2])*.505)};var planes=new ArrayList<double[]>();var points=new ArrayList<double[]>();for(var box:source.boxes)for(int k=0;k<8;k++)points.add(new double[]{(k&1)==0?box.minX():box.maxX(),(k&2)==0?box.minY():box.maxY(),(k&4)==0?box.minZ():box.maxZ()});for(var solid:source.solids)for(var point:solid.corners())points.add(new double[]{point.x(),point.y(),point.z()});
  double allowance=Math.min(.005,Math.min(r[0],Math.min(r[1],r[2]))*.02);
  for(int iz=-1;iz<=1;iz++)for(int iy=-1;iy<=1;iy++)for(int ix=-1;ix<=1;ix++){if(ix==0&&iy==0&&iz==0)continue;double length=Math.sqrt(ix*ix+iy*iy+iz*iz),nx=ix/length,ny=iy/length,nz=iz/length,h=0;for(var point:points)h=Math.max(h,nx*(point[0]-c[0])+ny*(point[1]-c[1])+nz*(point[2]-c[2]));planes.add(new double[]{nx,ny,nz,h+allowance});}
  var mesh=new Mesh();var indices=new HashMap<Key,Integer>();
  int[][] faces={{1,3,7,5},{0,4,6,2},{2,6,7,3},{0,1,5,4},{4,5,7,6},{0,2,3,1}};
  for(int[] f:faces){int[][] grid=new int[3][3];for(int j=0;j<=2;j++)for(int i=0;i<=2;i++){double u=i*.5,v=j*.5;double[] a=lerp(corner(f[0]),corner(f[1]),u),z=lerp(corner(f[3]),corner(f[2]),u),q=lerp(a,z,v);double length=Math.sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]);double dx=r[0]*q[0]/length,dy=r[1]*q[1]/length,dz=r[2]*q[2]/length,scale=Double.POSITIVE_INFINITY;for(var plane:planes){double denominator=plane[0]*dx+plane[1]*dy+plane[2]*dz;if(denominator>1e-12)scale=Math.min(scale,plane[3]/denominator);}double x=c[0]+scale*dx,y=c[1]+scale*dy,w=c[2]+scale*dz;var key=new Key(Math.round(x*1e8),Math.round(y*1e8),Math.round(w*1e8));Integer id=indices.get(key);if(id==null){id=mesh.vCount;indices.put(key,id);mesh.addVertex(x,y,w);}grid[j][i]=id;}
   for(int j=0;j<2;j++)for(int i=0;i<2;i++)mesh.addQuad(grid[j][i],grid[j][i+1],grid[j+1][i+1],grid[j+1][i]);
  }
  return mesh;
 }
 private static double[] corner(int id){return new double[]{(id&1)==0?-1:1,(id&2)==0?-1:1,(id&4)==0?-1:1};}
 private static double[] lerp(double[] a,double[] b,double t){return new double[]{a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t,a[2]+(b[2]-a[2])*t};}
}
