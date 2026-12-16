// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Geometry shared by the controller and visor overlays. */
public final class AeroDisplay {
    private AeroDisplay(){ }

    /** X points to the nose, Y up, Z across the symmetry plane. */
    public static double[][] bodyAxes(double forwardX,double forwardZ) {
        double length=Math.sqrt(forwardX*forwardX+forwardZ*forwardZ);
        if(length<1e-9){forwardX=1;forwardZ=0;length=1;}
        double fx=forwardX/length,fz=forwardZ/length;
        return new double[][]{{fx,0,fz},{0,1,0},{-fz,0,fx}};
    }

    /** Keep X and the selected Y fixed; Z determines the handedness. */
    public static double[][] bodyAxes(double forwardX,double forwardZ,int up,boolean leftHanded) {
        var basis=bodyAxes(forwardX,forwardZ);
        int sign=up<0?-1:1;
        basis[1][1]=sign;
        double zSign=sign*(leftHanded?-1:1);
        basis[2][0]*=zSign;basis[2][2]*=zSign;
        return basis;
    }

    /** Body-axis length: one block beyond the longest skin extent. */
    public static double axisLength(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        double extent=Math.max(maxX-minX,Math.max(maxY-minY,maxZ-minZ));
        return Math.max(1.75,extent+1);
    }

    /** Force arrows have a visible shaft and a monotonic magnitude scale in blocks. */
    public static double forceArrowLength(double magnitude) {
        if(!Double.isFinite(magnitude)||magnitude<=1e-9)return 0;
        return Math.min(18,2+2*Math.log10(1+magnitude))/3.0;
    }
}
