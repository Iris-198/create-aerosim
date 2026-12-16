// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Bounded presentation response at a real shock crossing; never fed back into physics. */
public final class SonicResponse {
    private SonicResponse(){}
    public record Profile(double gain,double shakeDegrees,double duration,double pitchStart,double pitchEnd){}
    public static Profile profile(double size,double distance,double range,double radialVelocity){
        if(!Double.isFinite(size)||!Double.isFinite(distance)||!Double.isFinite(range)||!Double.isFinite(radialVelocity)||size<=0||distance<0||range<=0)return new Profile(0,0,0,1,1);
        double fade=1-AeroModel.smoothstep(range*.72,range,distance);
        if(fade<=0)return new Profile(0,0,0,1,1);
        double body=Math.clamp(Math.sqrt(size/4),.78,1.55);
        double near=1-AeroModel.smoothstep(Math.clamp(size*.6,6,14),Math.clamp(size*3,42,96),distance);
        double gain=Math.clamp(2.35*body*fade/(1+distance/144),0,1);
        double shake=Math.clamp(36*body*near*near,0,38);
        double duration=Math.clamp(.55+.55*body+1.45*near,.55,3);
        // Supersonic radial speeds have no finite classical Doppler denominator. Use a bounded
        // perceptual sweep: approaching raises pitch, receding lowers it, no singularity at c.
        double doppler=1-.32*Math.tanh(radialVelocity/260);
        double pitch=Math.clamp((.78+.18*(1-near))*doppler,.5,1.5);
        return new Profile(gain,shake,duration,Math.min(1.7,pitch+.13),Math.max(.4,pitch-.13));
    }
    public static double envelope(double seconds,double duration){
        if(seconds<=0||seconds>=duration||duration<=0)return 0;
        double attack=1-Math.exp(-seconds/.028),decay=Math.exp(-seconds/Math.max(.2,duration*.33));
        return attack*decay*(1-AeroModel.smoothstep(duration*.68,duration,seconds));
    }

    public static double rotorMix(double boomGain,double seconds){
        if (seconds<0 || seconds>=1.15 || boomGain<=0) return 1;
        double impact=AeroModel.smoothstep(.15,1,boomGain);
        return 1-.8*impact*(1-AeroModel.smoothstep(.26,1.15,seconds));
    }
}
