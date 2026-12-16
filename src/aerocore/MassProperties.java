// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 不可变的质量、质心和对称惯量快照，不在气动层再次积分刚体运动。 */
public record MassProperties(double mass,double x,double y,double z,double xx,double yy,double zz,double xy,double xz,double yz) {
    public boolean valid() {
        for(double v:new double[]{mass,x,y,z,xx,yy,zz,xy,xz,yz})if(!Double.isFinite(v))return false;
        return mass>1e-9&&xx>1e-12&&xx*yy-xy*xy>1e-12&&determinant()>1e-12;
    }
    private double determinant(){return xx*(yy*zz-yz*yz)-xy*(xy*zz-xz*yz)+xz*(xy*yz-xz*yy);}
    public double angularDelta(double ix,double iy,double iz) {
        double det=determinant();
        double x=((yy*zz-yz*yz)*ix+(xz*yz-xy*zz)*iy+(xy*yz-xz*yy)*iz)/det;
        double y=((xz*yz-xy*zz)*ix+(xx*zz-xz*xz)*iy+(xy*xz-xx*yz)*iz)/det;
        double z=((xy*yz-xz*yy)*ix+(xy*xz-xx*yz)*iy+(xx*yy-xy*xy)*iz)/det;
        return Math.sqrt(x*x+y*y+z*z);
    }
}
