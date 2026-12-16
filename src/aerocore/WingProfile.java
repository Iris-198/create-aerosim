// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 玩家选择的四种翼型，定义实际截面和不同马赫数下的近似极曲线。 */
public enum WingProfile {
    LOW_SPEED("低速翼型", .16, .04, 1.65, .020, .55),
    LAMINAR("亚声速层流翼型", .10, .02, 1.25, .007, .72),
    SUPERCRITICAL("跨声速 / 超临界翼型", .12, .015, 1.35, .010, .86),
    SUPERSONIC("超声速翼型", .045, 0, .90, .012, 1.20);

    public final String label;
    public final double thickness, camber, clMax, cd0, criticalMach;
    WingProfile(String label,double thickness,double camber,double clMax,double cd0,double criticalMach) {
        this.label=label;this.thickness=thickness;this.camber=camber;this.clMax=clMax;this.cd0=cd0;this.criticalMach=criticalMach;
    }
    public static WingProfile from(int index) {return values()[Math.floorMod(index,values().length)];}

    public double halfThickness(double x) {
        x=Math.max(0,Math.min(1,x));
        if(this==SUPERSONIC)return thickness*Math.min(x,1-x);
        double value=5*thickness*(.2969*Math.sqrt(x)-.126*x-.3516*x*x+.2843*x*x*x-.1036*x*x*x*x);
        if(this==SUPERCRITICAL)value*=1+.12*Math.sin(Math.PI*x)*(x<.45?-.5:1);
        return Math.max(0,value);
    }

    public double meanLine(double x) {
        if(this==SUPERCRITICAL)return camber*16*x*x*(1-x)*(1-x)*(1+.8*(x-.5));
        return camber*4*x*(1-x);
    }

    public record Polar(double cl,double cd,boolean stalled) { }

    public Polar polar(double alpha,double mach,double aspectRatio) {
        return polar(alpha,mach,aspectRatio,PhysicsSettings.DEFAULT);
    }

    public Polar polar(double alpha,double mach,double aspectRatio,PhysicsSettings settings) {
        return polar(alpha,mach,aspectRatio,settings,false);
    }
    public Polar polar(double alpha,double mach,double aspectRatio,PhysicsSettings settings,boolean symmetric) {
        var section=section(alpha,mach,aspectRatio,settings,symmetric);
        double cl=StallEnvelope.limit(section.cl(),section.limit(),section.slope(),settings.stallRetention());
        boolean stall=Math.abs(section.cl())>section.limit();
        double cd=section.cd()+.012*cl*cl+cl*cl/(Math.PI*Math.max(.3,aspectRatio)*settings.oswald());
        if(stall)cd+=1.1*Math.pow(Math.sin(alpha),2);
        return new Polar(cl,cd,stall);
    }
    public record Section(double cl,double cd,double limit,double slope){}
    public Section section(double alpha,double mach,double aspectRatio,PhysicsSettings settings,boolean symmetric){
        return section(alpha,mach,aspectRatio,settings,symmetric,0);
    }

    Section section(double alpha,double mach,double aspectRatio,PhysicsSettings settings,boolean symmetric,double reversed){
        double ar=Math.max(.3,aspectRatio),slope=2*Math.PI*ar/(ar+2);
        double compressibility=1/Math.sqrt(Math.max(.35,1-Math.min(.85,mach)*Math.min(.85,mach)));
        double supersonic=4/Math.sqrt(Math.max(.3,mach*mach-1)),blend=AeroModel.smoothstep(.95,1.3,mach);
        slope=(1-blend)*slope*compressibility+blend*supersonic*ar/(ar+1);
        double raw=slope*(alpha+(symmetric?0:camber)*2*(1-blend)*(1-reversed));
        double wave=mach>criticalMach?.08*Math.pow(Math.min(1,(mach-criticalMach)/.3),2):0;
        if(mach>1.2){
            double theta=Math.atan(thickness);
            double superWave=Shock.shockCp(mach,theta)*thickness+4*thickness*thickness/Math.sqrt(Math.max(.3,mach*mach-1));
            wave+=(superWave-wave)*AeroModel.smoothstep(1.2,1.5,mach);
        }
        return new Section(raw,cd0+wave*settings.waveDragScale(),settings.liftLimit(clMax,mach,thickness),slope);
    }
}
