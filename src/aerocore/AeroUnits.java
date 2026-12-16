// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Game engineering units: one native mass unit = 1.000 kpg, one native force unit = 1 pN.
 * pN here is the game's label, not the SI piconewton. Positions are blocks and time is seconds. */
public final class AeroUnits {
    private AeroUnits(){}
    public static final String MASS="kpg",FORCE="pN",TORQUE="pN·m",IMPULSE="pN·s";
    public static AeroCore.Result scaleLoad(AeroCore.Result r,double scale){
        if(!Double.isFinite(scale)||scale<0)throw new IllegalArgumentException("invalid load conversion");
        return new AeroCore.Result(r.fx()*scale,r.fy()*scale,r.fz()*scale,r.tx()*scale,r.ty()*scale,r.tz()*scale,r.cl(),r.cd(),r.acX(),r.staticMargin(),r.mach(),r.alphaDeg(),r.stalled(),r.liftArea(),r.frontalArea(),r.wettedArea(),r.dragArea(),r.bluntness());
    }
    public static double weight(double nativeMass,double gravity){return Math.max(0,nativeMass)*Math.max(0,gravity);}
    public static String force(double value){
        if(!Double.isFinite(value))return "— pN";
        double a=Math.abs(value);return String.format(java.util.Locale.ROOT,a>0&&a<.001?"%.2e pN":"%.3f pN",value);
    }
}
