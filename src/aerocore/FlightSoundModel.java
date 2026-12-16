// SPDX-License-Identifier: MPL-2.0

package aerocore;
/** Listener-relative, bounded sound-only curves; same environment in simple/simulation/compatibility. */
public final class FlightSoundModel {
 private static final double BLADE_PASSAGE_REFERENCE_HZ=12;
 private FlightSoundModel(){}
 public static double doppler(double sourceRadial,double listenerRadial,double c){if(!Double.isFinite(sourceRadial+listenerRadial+c)||c<=0)return 1;return Math.clamp(Math.exp((listenerRadial-sourceRadial)/Math.max(c,100)*.55),.55,1.8);}
 public static double distanceGain(double distance,double range){if(distance<0||!Double.isFinite(distance)||range<=0)return 0;return 1-AeroModel.smoothstep(0,range,distance);}
 public static double airflow(double speed,boolean stalled,double size){if(!Double.isFinite(speed)||speed<12)return 0;return Math.clamp(AeroModel.smoothstep(12,145,speed)*(.18+(stalled?.5:0)+Math.clamp(size/40,0,.22)),0,.9);}
 public static double airflow(double speed,boolean stalled,double size,double densityFactor,double alpha,double beta,double mach){
  double density=Math.sqrt(Math.clamp(densityFactor,0,1.5));
  double incidence=.20*Math.sin(alpha)*Math.sin(alpha)+.16*Math.sin(beta)*Math.sin(beta);
  double compression=.20*AeroModel.smoothstep(.8,1.25,mach);
  return Math.clamp(density*(airflow(speed,stalled,size)+(incidence+compression)*AeroModel.smoothstep(12,145,speed)),0,.9);
 }
 /** The supplied recording is used as a loop, with a nominal 12 Hz blade-passage reference. */
 public static double rotorPitch(double radiansPerSecond,int blades){
  double frequency=Math.abs(radiansPerSecond)*Math.max(1,blades)/Math.TAU;
  return Math.clamp(frequency/BLADE_PASSAGE_REFERENCE_HZ, .55, 2);
 }
 public static double blade(double radiansPerSecond){return Math.clamp(Math.abs(radiansPerSecond)/60,0,1.8);}
 public static double closeBoom(double distance,double size){return 1-AeroModel.smoothstep(Math.max(24,size*2),Math.max(96,size*6),distance);}
}
