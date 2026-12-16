// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Shared daylight contract and night-only fill for GPU volumes, wake ropes and CPU fallback. */
public final class CloudLighting {
    private CloudLighting(){}
    public record Sample(float sun,float ambient,float moon,float night,boolean moonDirection){}
    public static Sample sample(double altitude,boolean sky,float rain,float moonBrightness){
        rain=Math.clamp(rain,0,1);moonBrightness=Math.clamp(moonBrightness,0,1);
        float daylight=(float)AeroModel.smoothstep(-.24,.32,altitude);
        float sun=sky?(float)(1.34*AeroModel.smoothstep(-.02,.50,altitude)*(1-.79*rain)):0;
        float ambient=sky?(.028f+.19f*daylight)*(1-.30f*rain):.026f;
        float night=sky?(float)(1-AeroModel.smoothstep(-.26,-.02,altitude)):0;
        float moon=night*.22f*moonBrightness*(1-.65f*rain);
        return new Sample(sun,ambient+night*.065f*(1-.30f*rain),moon,night,altitude<-.02&&sky);
    }
    public static double phase(double cosine){return .78*hg(cosine,.57)+.22*hg(cosine,-.30);}
    private static double hg(double c,double g){return (1-g*g)/Math.pow(Math.max(.055,1+g*g-2*g*c),1.5);}
    /** Same radiance expression as cloud_lighting.glsl, before exposure/tone mapping. */
    public static double[] radiance(Sample light,double phase,double transmission,double skyFacing,double ceiling,double rim){
        double[] lo={.57,.61,.69},hi={.84,.91,1},base={.029,.032,.037},warm={1,.970,.919},cold={.63,.76,1};
        double direct=(.21+.49*phase)*(.13+.87*transmission)+rim*.21;
        double moon=(.19+.32*phase)*(.38+.62*transmission)+rim*.13;
        double[] result=new double[3];
        for(int i=0;i<3;i++)result[i]=base[i]+light.ambient()*(lo[i]+(hi[i]-lo[i])*skyFacing)*(1.43+.94*skyFacing)*Math.exp(-.77*ceiling)*1.11
                +warm[i]*light.sun()*direct*1.06+cold[i]*(light.moon()*moon+light.night()*.055);
        return result;
    }
}
