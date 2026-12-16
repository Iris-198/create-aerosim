// SPDX-License-Identifier: MPL-2.0

package aerocore;

/**
 * Oblique-shock / Newtonian aerodynamics core.
 * Pure Java, no Minecraft dependency.
 */
public final class Shock {

    public static final double GAMMA = 1.4;

    private Shock() {
    }

    /** Post-shock static pressure ratio across a shock whose normal Mach is m1n. */
    public static double pressureRatio(double m1n) {
        return 1.0 + (2.0 * GAMMA / (GAMMA + 1.0)) * (m1n * m1n - 1.0);
    }

    /** Flow deflection theta (rad) produced by a shock at angle beta for freestream Mach m. */
    public static double thetaOf(double m, double beta) {
        double s = Math.sin(beta);
        double m2 = m * m;
        double num = m2 * s * s - 1.0;
        double den = m2 * (GAMMA + Math.cos(2.0 * beta)) + 2.0;
        if (Math.abs(den) < 1e-12) {
            return Double.NaN;
        }
        return Math.atan(2.0 / Math.tan(beta) * num / den);
    }

    /** Mach angle: below this there is no shock at all. */
    public static double machAngle(double m) {
        return Math.asin(1.0 / Math.max(m, 1.0));
    }

    /** Maximum deflection the flow can take with an attached shock. NaN if m <= 1. */
    private static double peakBeta(double m){
        double m2=m*m,g=GAMMA;
        double sin2=((g+1)*m2/4-1+Math.sqrt((g+1)*((g+1)*m2*m2/16+(g-1)*m2/2+1)))/(g*m2);
        return Math.asin(Math.sqrt(Math.max(0,Math.min(1,sin2))));
    }
    public static double thetaMax(double m){return m<=1?Double.NaN:thetaOf(m,peakBeta(m));}
    static double betaAtMaximum(double mach) { return peakBeta(mach); }
    static double pressureCoefficient(double mach,double beta) {
        return 2*(pressureRatio(mach*Math.sin(beta))-1)/(GAMMA*mach*mach);
    }
    static double standoff(double mach,double radius) {
        return radius*.143*Math.exp(3.24/(mach*mach));
    }
    static double downstreamMach(double mach,double beta,double theta) {
        double normal=mach*Math.sin(beta);
        double square=normal*normal;
        double normalAfter=Math.sqrt((1+.5*(GAMMA-1)*square)/(GAMMA*square-.5*(GAMMA-1)));
        return normalAfter/Math.sin(beta-theta);
    }
    /** q=gamma/2 * p * M²; a static pressure ratio alone is not q2/q1. */
    public static double dynamicPressureRatio(double machBefore,double machAfter,double pressureRatio){
        if(!(machBefore>0)||!Double.isFinite(machBefore)||!Double.isFinite(machAfter)||!Double.isFinite(pressureRatio))return 1;
        double ratio=machAfter/machBefore;
        return Math.max(0,pressureRatio*ratio*ratio);
    }
    public static double beta(double m,double theta){
        if(!Double.isFinite(m)||m<=1||!Double.isFinite(theta)||theta<0)return Double.NaN;
        if(theta==0)return machAngle(m);if(theta>=Math.PI/2)return Double.NaN;
        // theta-beta-M becomes a cubic in cot(beta). The largest positive root is the weak branch.
        double m2=m*m,a=m2-1,t=Math.tan(theta),c=t*(1+.5*(GAMMA+1)*m2),d=t*(1+.5*(GAMMA-1)*m2);
        double p=-a-c*c/3,q=2*c*c*c/27+a*c/3+d;
        double argument=3*q/(2*p)*Math.sqrt(-3/p);
        if(argument< -1-1e-12||argument>1+1e-12)return Double.NaN;
        double cot=2*Math.sqrt(-p/3)*Math.cos(Math.acos(Math.max(-1,Math.min(1,argument)))/3)-c/3;
        return cot>0?Math.atan2(1,cot):Double.NaN;
    }
    /** Smooth onset avoids a force jump at M=1; Newtonian blend is only used at hypersonic speed. */
    public static double compressionCp(double m,double incidence,double linear){
        if(m<=1||incidence<=0)return linear;
        double beta=beta(m,incidence),shock;
        if(Double.isNaN(beta)){
            double peak=peakBeta(m),maximum=thetaOf(m,peak);
            double attached=(2/(GAMMA*m*m))*(pressureRatio(m*Math.sin(peak))-1);
            double normal=(2/(GAMMA*m*m))*(pressureRatio(m)-1);
            shock=attached+(normal-attached)*AeroModel.smoothstep(maximum,Math.PI/2,incidence);
        }else shock=(2/(GAMMA*m*m))*(pressureRatio(m*Math.sin(beta))-1);
        double h=AeroModel.smoothstep(6,11,m);
        double high=(1-h)*shock+h*newtonianCp(incidence),blend=AeroModel.smoothstep(1,1.8,m);
        return linear+(high-linear)*blend;
    }
    /** Bounded exact-Mach cache; interpolation is only across incidence, never across a changing Mach state. */
    private static final java.util.Map<Double,Table> TABLES=new java.util.LinkedHashMap<>(32,.75f,true){protected boolean removeEldestEntry(java.util.Map.Entry<Double,Table> e){return size()>32;}};
    public static synchronized Table table(double mach){return TABLES.computeIfAbsent(mach,Table::new);}
    public static final class Table{
        private final double[] cp=new double[257];
        private Table(double mach){double slope=.5*AeroModel.liftSlope(mach);for(int i=0;i<cp.length;i++){double sn=i/256.;cp[i]=compressionCp(mach,Math.asin(sn),slope*sn);}}
        public double cp(double sn){double p=Math.max(0,Math.min(1,sn))*256;int i=Math.min(255,(int)p);return cp[i]+(cp[i+1]-cp[i])*(p-i);}
    }
    /** Newtonian impact Cp for a surface whose normal makes angle theta with the freestream. */
    public static double newtonianCp(double incidence) {
        double s = Math.sin(incidence);
        return 2.0 * s * s;
    }

    /** Cp from an attached oblique shock at deflection theta, or normal shock if detached. */
    public static double shockCp(double m, double theta) {
        if (m <= 1.0) {
            return 0.0;
        }
        double b = beta(m, theta);
        if (Double.isNaN(b)) {
            // detached: normal shock
            return (2.0 / (GAMMA * m * m)) * (pressureRatio(m) - 1.0);
        }
        double mn = m * Math.sin(b);
        return (2.0 / (GAMMA * m * m)) * (pressureRatio(mn) - 1.0);
    }
}
