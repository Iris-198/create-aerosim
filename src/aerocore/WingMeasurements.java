// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** 将完整有符号翼展与各侧根梢站位分开测量，不折叠跨中线翼。 */
public record WingMeasurements(double area,double span,double meanChord,double aspectRatio,
                               double signedMin,double signedMax,List<Branch> branches) {
    public record Branch(int side,double root,double tip) {
        public double length(){return Math.abs(tip-root);}
        public double station(double signed){return Math.copySign(1,tip-root)*(signed-root);}
        public Branch reversed(){return new Branch(side,tip,root);}
    }
    public WingMeasurements {branches=List.copyOf(branches);}
    /** centerOffset是翼原点相对整船几何中心在当前展向轴上的有符号投影。 */
    public static WingMeasurements measure(WingPlanform planform,double centerOffset,boolean reverseRootTip) {
        if(!Double.isFinite(centerOffset))throw new IllegalArgumentException("invalid wing center");
        double[] b=planform.bounds();double min=b[1]+centerOffset,max=b[3]+centerOffset;
        double area=planform.area(),span=max-min;
        if(!Double.isFinite(span)||span<=1e-9||!Double.isFinite(area)||area<=1e-9)
            throw new IllegalArgumentException("degenerate wing planform");
        var branches=new ArrayList<Branch>();
        if(min< -1e-9&&max>1e-9){branches.add(new Branch(-1,0,min));branches.add(new Branch(1,0,max));}
        else if(max<=1e-9)branches.add(new Branch(-1,max,min));
        else branches.add(new Branch(1,min,max));
        if(reverseRootTip)branches.replaceAll(Branch::reversed);
        return new WingMeasurements(area,span,area/span,span*span/area,min,max,branches);
    }
}
