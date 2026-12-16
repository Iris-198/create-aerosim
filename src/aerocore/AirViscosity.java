// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Mechanical rho is calibrated to game mass; Reynolds uses the separate thermodynamic density. */
public final class AirViscosity {
    private AirViscosity(){}
    public static double dynamic(double temperature){double t=Math.clamp(temperature,170,400);return 1.716e-5*Math.pow(t/273.15,1.5)*(273.15+110.4)/(t+110.4);}
    public static double reynolds(double speed,double length,double density,double temperature){
        return Math.max(0,density)*Math.abs(speed)*Math.max(.01,length)/dynamic(temperature);
    }
    public static double cf(double speed,double length,double mach,double density,double temperature){
        double re=Math.max(100,reynolds(speed,length,density,temperature));
        double lam=1.328/Math.sqrt(re),turb=.455/(Math.pow(Math.log10(re),2.58)*Math.pow(1+.144*mach*mach,.65));
        double blend=AeroModel.smoothstep(2e5,1e6,re);return Math.clamp(lam+(turb-lam)*blend,.0003,.025);
    }
    /** Per solve, at most 65 exact correlations instead of a log/pow chain per rotating panel sample. */
    public static final class Table {
        private final double[] values=new double[65];private final double step;
        public Table(double maxSpeed,double length,double sound,double density,double temperature){
            step=Math.max(1,maxSpeed)/64;for(int i=0;i<=64;i++)values[i]=cf(i*step,length,i*step/Math.max(1,sound),density,temperature);
        }
        public double at(double speed){double x=Math.clamp(speed/step,0,64);int lo=Math.min(63,(int)x);return values[lo]+(values[lo+1]-values[lo])*(x-lo);}
    }
}
