// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;

/** Neutral planform, measured section geometry and saved installation angles. */
public final class WingSurface {
    public record Load(double fx,double fy,double fz,double tx,double ty,double tz,double lift,double drag,boolean stalled,boolean shockSeparated) {
        public Load(double fx,double fy,double fz,double tx,double ty,double tz,double lift,double drag,boolean stalled) {
            this(fx,fy,fz,tx,ty,tz,lift,drag,stalled,false);
        }
    }
    private final double x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,area,chord,span,visualThickness;
    private final WingProfile profile;
    private final WingPlanform planform;
    private final boolean symmetric;
    private final double pitch,roll,yaw,measuredCamber;
    private volatile double[][] aerodynamicAxes;
    public double pitch(){return pitch;}public double roll(){return roll;}public double yaw(){return yaw;}
    public WingSurface(double x,double y,double z,double chord,double span,double fx,double fy,double fz,double nx,double ny,double nz,WingProfile profile) {
        this(x,y,z,fx,fy,fz,ny*fz-nz*fy,nz*fx-nx*fz,nx*fy-ny*fx,nx,ny,nz,profile,WingPlanform.rectangle(chord,span),profile.thickness*chord);
    }
    public WingSurface(double x,double y,double z,double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz,WingProfile profile,WingPlanform planform,double visualThickness) {
        this(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,false);
    }
    private WingSurface(double x,double y,double z,double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz,WingProfile profile,WingPlanform planform,double visualThickness,boolean symmetric) {
        this(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,0,0,0,0);
    }
    private WingSurface(double x,double y,double z,double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz,WingProfile profile,WingPlanform planform,double visualThickness,boolean symmetric,double pitch,double roll,double yaw,double measuredCamber) {
        this.x=x;this.y=y;this.z=z;this.fx=fx;this.fy=fy;this.fz=fz;this.sx=sx;this.sy=sy;this.sz=sz;this.nx=nx;this.ny=ny;this.nz=nz;
        this.profile=profile;this.planform=planform;area=planform.area();span=Math.max(.1,planform.spanMax()-planform.spanMin());chord=Math.max(.1,area/span);
        this.visualThickness=visualThickness;
        this.symmetric=symmetric;this.pitch=pitch;this.roll=roll;this.yaw=yaw;this.measuredCamber=measuredCamber;
    }
    public double x(){return x;}public double y(){return y;}public double z(){return z;}
    public double forwardX(){return fx;}public double forwardY(){return fy;}public double forwardZ(){return fz;}
    public double spanX(){return sx;}public double spanY(){return sy;}public double spanZ(){return sz;}
    public double nx(){return nx;}public double ny(){return ny;}public double nz(){return nz;}
    public double chord(){return chord;}public double span(){return span;}public double area(){return area;}
    public double aspectRatio(){return span*span/Math.max(1e-6,area);}public WingProfile profile(){return profile;}
    public double visualThickness(){return visualThickness;}
    public double measuredCamber(){return measuredCamber;}
    public double thicknessRatio(double sectionChord){return Math.clamp(visualThickness / Math.max(.01, sectionChord), 0, .5);}
    public WingSurface withMeasuredCamber(double value) {
        return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,pitch,roll,yaw,
            Double.isFinite(value) ? Math.clamp(value, -.15, .15) : 0);
    }
    public WingPlanform planform(){return planform;}
    public WingSurface withPlanform(WingPlanform shape){return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,shape,visualThickness,symmetric,pitch,roll,yaw,measuredCamber);}
    public boolean symmetric(){return symmetric;}
    public WingSurface withSymmetric(boolean value){return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,value,pitch,roll,yaw,measuredCamber);}
    public WingSurface withPlacement(double x,double y,double z,double fx,double fy,double fz,double nx,double ny,double nz,double sx,double sy,double sz) {
        return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,pitch,roll,yaw,measuredCamber);
    }
    public WingSurface withPlacement(double x,double y,double z,double fx,double fy,double fz,double nx,double ny,double nz) {
        double parity=(this.ny*this.fz-this.nz*this.fy)*sx+(this.nz*this.fx-this.nx*this.fz)*sy+(this.nx*this.fy-this.ny*this.fx)*sz;
        double sign=parity<0?-1:1;
        return withPlacement(x,y,z,fx,fy,fz,nx,ny,nz,sign*(ny*fz-nz*fy),sign*(nz*fx-nx*fz),sign*(nx*fy-ny*fx));
    }
    public WingSurface withProfile(WingProfile p){return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,p,planform,visualThickness,symmetric,pitch,roll,yaw,measuredCamber);}
    public WingSurface withVisualThickness(double value){return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,value,symmetric,pitch,roll,yaw,measuredCamber);}
    public WingSurface withFrame(double fx,double fy,double fz,double sx,double sy,double sz,double nx,double ny,double nz) {
        double camber=nx*this.nx+ny*this.ny+nz*this.nz<0?-measuredCamber:measuredCamber;
        return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform.transform(
                fx*this.fx+fy*this.fy+fz*this.fz,fx*this.sx+fy*this.sy+fz*this.sz,
                sx*this.fx+sy*this.fy+sz*this.fz,sx*this.sx+sy*this.sy+sz*this.sz,0,0),visualThickness,symmetric,pitch,roll,yaw,camber);
    }
    /** 改变弦/展方向但不移动投影中的任何方块；仅保存的新方向进入后续求解。 */
    public WingSurface rotated(double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return new WingSurface(x,y,z,c*fx+s*sx,c*fy+s*sy,c*fz+s*sz,-s*fx+c*sx,-s*fy+c*sy,-s*fz+c*sz,nx,ny,nz,profile,
                planform.transform(c,s,-s,c,0,0),visualThickness,symmetric,pitch,roll,wrap(yaw+Math.toDegrees(angle)),measuredCamber);
    }
    public Mesh mesh(){return planform.mesh(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,visualThickness);}
    public Load solve(AeroCore.Flow flow,double x,double y,double z){return solve(flow,x,y,z,PhysicsSettings.DEFAULT);}
    public Load solve(AeroCore.Flow flow,double cgX,double cgY,double cgZ,PhysicsSettings settings) {
        return WingAerodynamics.solve(this,WingAerodynamics.uniform(this),flow,cgX,cgY,cgZ,settings,Double.POSITIVE_INFINITY);
    }
    private static double wrap(double value){return Math.IEEEremainder(value,360);}
    public WingSurface withInstallation(double pitch,double roll){
        if(!Double.isFinite(pitch)||!Double.isFinite(roll))throw new IllegalArgumentException("invalid installation angle");
        return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,wrap(pitch),wrap(roll),yaw,measuredCamber);
    }
    public WingSurface withYawReadout(double value){if(!Double.isFinite(value))throw new IllegalArgumentException("invalid yaw");return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,pitch,roll,wrap(value),measuredCamber);}
    public WingSurface resetAngles(){return new WingSurface(x,y,z,fx,fy,fz,sx,sy,sz,nx,ny,nz,profile,planform,visualThickness,symmetric,0,0,0,measuredCamber);}
    /** Pitch raises the leading edge; roll raises the positive-span side. Works with flipped semantic axes. */
    public double[][] aerodynamicFrame(){
        var frame=aerodynamicAxes();
        return new double[][]{frame[0].clone(),frame[1].clone(),frame[2].clone()};
    }
    // Internal callers treat these three immutable axes as read-only.
    double[][] aerodynamicAxes(){
        var cached=aerodynamicAxes;
        if(cached!=null)return cached;
        double p=Math.toRadians(pitch),r=Math.toRadians(roll),cp=Math.cos(p),sp=Math.sin(p),cr=Math.cos(r),sr=Math.sin(r);
        double[] f={cp*fx+sp*nx,cp*fy+sp*ny,cp*fz+sp*nz};
        double[] n={cp*nx-sp*fx,cp*ny-sp*fy,cp*nz-sp*fz};
        double[] side={cr*sx+sr*n[0],cr*sy+sr*n[1],cr*sz+sr*n[2]};
        n[0]=cr*n[0]-sr*sx;n[1]=cr*n[1]-sr*sy;n[2]=cr*n[2]-sr*sz;
        cached=new double[][]{f,side,n};
        aerodynamicAxes=cached;
        return cached;
    }
    @Override public boolean equals(Object o){return o instanceof WingSurface w&&x==w.x&&y==w.y&&z==w.z&&fx==w.fx&&fy==w.fy&&fz==w.fz&&sx==w.sx&&sy==w.sy&&sz==w.sz&&nx==w.nx&&ny==w.ny&&nz==w.nz&&pitch==w.pitch&&roll==w.roll&&yaw==w.yaw&&profile==w.profile&&symmetric==w.symmetric&&visualThickness==w.visualThickness&&measuredCamber==w.measuredCamber&&planform.equals(w.planform);}
    @Override public int hashCode(){return java.util.Objects.hash(x,y,z,fx,fy,fz,profile,planform);}
}

