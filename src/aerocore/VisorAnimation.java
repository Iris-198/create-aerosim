// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Reversible 0.35 second deployment; reveal is symmetric from both temples. */
public final class VisorAnimation {
    public static final double DURATION=.35;
    private double from,to,changed;
    private int generation;
    public VisorAnimation(boolean enabled,double time){from=to=enabled?1:0;changed=time;}
    public double progress(double time){double t=Math.clamp((time-changed)/DURATION,0,1);return from+(to-from)*t;}
    public double update(boolean enabled,double time){double target=enabled?1:0;if(target!=to){from=progress(time);to=target;changed=time;generation++;}return progress(time);}
    public int generation(){return generation;}
    public static double random(int x,int y,int seed){int n=x*374761393+y*668265263+seed*1442695041;n=(n^(n>>>13))*1274126177;return ((n^(n>>>16))&0x7fffffff)/(double)0x7fffffff;}
    public static double blockOpacity(double x,double y,double progress,double width,int seed){
        if(progress<=0)return 0;if(progress>=1)return 1;
        double noise=random((int)Math.floor(Math.abs(x)/.36),(int)Math.floor(y/.36),seed)-.5;
        double edge=width*(1-progress)+noise*.95*Math.sin(Math.PI*progress);
        double t=Math.clamp((Math.abs(x)-edge+.2)/.4,0,1);return t*t*(3-2*t);
    }
    /** Width is the lens's actual maximum |x|. A 0.18 pixel soft reveal edge. */
    public static double opacity(double x,double progress,double halfWidth){
        if(progress<=0)return 0;if(progress>=1)return 1;
        double edge=halfWidth*(1-progress),t=Math.clamp((Math.abs(x)-edge+.09)/.18,0,1);return t*t*(3-2*t);
    }
    public static double edge(double progress,double halfWidth){return halfWidth*(1-Math.clamp(progress,0,1));}
}
