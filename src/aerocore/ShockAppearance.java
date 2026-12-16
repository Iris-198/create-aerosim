// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Diagnostic false colour of compression strength, not a CFD temperature solution. */
public final class ShockAppearance {
    private ShockAppearance(){}
    public static double strength(double pressureRatio){
        return Math.clamp(Math.log(Math.max(1,pressureRatio))/Math.log(12),0,1);
    }
    public static double opacity(double pressureRatio){return .28+.24*strength(pressureRatio);}
    public static int colour(double baseOpacity,boolean expansion,double cosine){
        double grazing=1-Math.clamp(Math.abs(cosine),0,1);
        double alpha=expansion?Math.min(.06,baseOpacity):baseOpacity*(.72+.28*grazing*grazing);
        int rgb=expansion?0x85c9f5:palette(Math.clamp((baseOpacity-.28)/.24,0,1));
        return (Math.clamp((int)Math.round(alpha*255),0,255)<<24)|rgb;
    }
    private static int palette(double t){
        int[] stops={0x328cff,0x20d9e8,0xffda57,0xff673e,0xe93945};
        double at=t*(stops.length-1);int i=Math.min(stops.length-2,(int)at);double f=at-i;
        int a=stops[i],b=stops[i+1],rgb=0;
        for(int shift:new int[]{16,8,0})rgb|=((int)Math.round(((a>>shift)&255)*(1-f)+((b>>shift)&255)*f))<<shift;
        return rgb;
    }
}
