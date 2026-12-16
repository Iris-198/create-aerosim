// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 用户参考图的固定分区；显示统一缩放，输入采用同一逆变换。 */
public final class PlannerLayout {
    public static final int WIDTH=576, HEIGHT=372, PANEL_BOTTOM=350;
    public record Rect(int x,int y,int w,int h){public boolean contains(double px,double py){return px>=x&&py>=y&&px<x+w&&py<y+h;}}
    public static final Rect LIST=new Rect(6,26,126,PANEL_BOTTOM-26), PREVIEW=new Rect(137,26,279,138),
        CURVE=new Rect(137,169,279,38), MEASURE=new Rect(137,212,279,PANEL_BOTTOM-212),
        OPTIONS=new Rect(421,26,149,PANEL_BOTTOM-26), TOOLBAR=new Rect(6,PANEL_BOTTOM+2,564,18);
    public record Viewport(double scale,double x,double y){public double localX(double screen){return (screen-x)/scale;}public double localY(double screen){return (screen-y)/scale;}}
    public static Viewport viewport(int width,int height){double scale=Math.max(.1,Math.min((width-6.)/WIDTH,(height-6.)/HEIGHT));return new Viewport(scale,(width-WIDTH*scale)/2,(height-HEIGHT*scale)/2);}
    private PlannerLayout(){}
}
