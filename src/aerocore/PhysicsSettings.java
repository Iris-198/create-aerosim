// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Immutable coefficients in game units; the core never reads mutable config or Minecraft state. */
public record PhysicsSettings(double friction,double stallRetention,double dip,double dipWidth,double oswald,double suction,double clScale,
                              double waveDragScale,double hullFormDragScale,int solver,double temperature,double airPressure) {
    public PhysicsSettings(double friction,double stallRetention,double dip,double dipWidth,double oswald,double suction,double clScale,double waveDragScale,double hullFormDragScale){
        this(friction,stallRetention,dip,dipWidth,oswald,suction,clScale,waveDragScale,hullFormDragScale,0,288.15,1);
    }
    /** solver=0 preserves explicit historical scientific fixtures; production always selects one of the two modes. */
    public PhysicsSettings withMode(AeroMode mode,double temperature){return withMode(mode,temperature,1);}
    public PhysicsSettings withMode(AeroMode mode,double temperature,double pressure){return new PhysicsSettings(friction,stallRetention,dip,dipWidth,oswald,suction,clScale,waveDragScale,hullFormDragScale,mode==AeroMode.SIMPLE?1:2,Math.clamp(temperature,170,400),Math.max(0,pressure));}
    public boolean simple(){return solver==1;}
    public boolean simulation(){return solver==2;}
    public double airDensity(){return AirState.REFERENCE_PRESSURE*airPressure/(AirState.GAS_CONSTANT*temperature);}
    /** Preserve the existing seven-argument API for integrations and standalone scientific cases. */
    public PhysicsSettings(double friction,double stallRetention,double dip,double dipWidth,double oswald,double suction,double clScale){
        this(friction,stallRetention,dip,dipWidth,oswald,suction,clScale,1,1);
    }
    public static final PhysicsSettings DEFAULT=new PhysicsSettings(.003,.7,.20,.28,.85,.35,1);
    public static final PhysicsSettings PRESSURE_ONLY=new PhysicsSettings(0,.7,.20,.28,.85,.35,1);
    public double liftLimit(double base,double mach,double thickness) {
        double center=.88-1.6*thickness;
        return clScale*base*(1-dip*Math.exp(-Math.pow((mach-center)/dipWidth,2)));
    }
}
