// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

/** Exterior-air flood fill on captured occupancy. Enclosed cavities become temporary solid for fitting only. */
public final class ExteriorVolume {
    private ExteriorVolume() { }
    public static Volume fill(Volume source) {return fill(source,null);}
    public static Volume fill(Volume source,boolean[] temporary) {
        if(temporary!=null&&temporary.length!=source.solid.length)throw new IllegalArgumentException("temporary occupancy size");
        boolean[] occupied=source.solid;if(temporary!=null){occupied=occupied.clone();for(int i=0;i<occupied.length;i++)occupied[i]|=temporary[i];}
        int n=source.solid.length;boolean[] exterior=new boolean[n];int[] queue=new int[n];int tail=0;
        int nx=source.nx,ny=source.ny,nz=source.nz,plane=nx*ny;
        for(int k=0;k<nz;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++)if(i==0||j==0||k==0||i==nx-1||j==ny-1||k==nz-1) {
            int p=(k*ny+j)*nx+i;if(!occupied[p]&&!exterior[p]){exterior[p]=true;queue[tail++]=p;}
        }
        for(int head=0;head<tail;head++) {
            int p=queue[head],i=p%nx,j=p/nx%ny,k=p/plane;
            if(i>0)tail=visit(p-1,occupied,exterior,queue,tail);if(i+1<nx)tail=visit(p+1,occupied,exterior,queue,tail);
            if(j>0)tail=visit(p-nx,occupied,exterior,queue,tail);if(j+1<ny)tail=visit(p+nx,occupied,exterior,queue,tail);
            if(k>0)tail=visit(p-plane,occupied,exterior,queue,tail);if(k+1<nz)tail=visit(p+plane,occupied,exterior,queue,tail);
        }
        boolean changed=false;boolean[] solid=source.solid.clone();for(int p=0;p<n;p++)if(!solid[p]&&!exterior[p]&&(temporary==null||!temporary[p])){solid[p]=true;changed=true;}
        return changed?Volume.fromOccupancy(nx,ny,nz,source.x0,source.y0,source.z0,source.h,solid):source;
    }
    private static int visit(int p,boolean[] solid,boolean[] exterior,int[] queue,int tail){if(!solid[p]&&!exterior[p]){exterior[p]=true;queue[tail++]=p;}return tail;}
}
