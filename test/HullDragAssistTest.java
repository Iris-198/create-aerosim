// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Checks that the adjustable recovery multiplier retains a measurable bluff/streamlined gap. */
public final class HullDragAssistTest {
    public static void main(String[] args){
        var settings=PhysicsSettings.DEFAULT.withMode(AeroMode.SIMULATION,288.15,1);
        var flow=new AeroCore.Flow(100,0,0,.1,343);
        double[] square=new double[3],streamlined=new double[3];double[] assist={0,1,2};
        for(int i=0;i<assist.length;i++){
            var box=box();box.hullShapeAssist=assist[i];
            var body=streamlined();body.hullShapeAssist=assist[i];
            square[i]=cd(box,flow,settings);streamlined[i]=cd(body,flow,settings);
            System.out.printf(java.util.Locale.ROOT,"assist %.1f: square Cd %.4f, streamlined Cd %.4f (Sref %.5f)%n",assist[i],square[i],streamlined[i],body.sRef);
            if(assist[i]>0&&Math.abs(square[i]-streamlined[i])<.3)throw new AssertionError("shape assist erased the shape drag gap");
        }
        if(!(square[0]>square[1]&&streamlined[0]>streamlined[1]))throw new AssertionError("zero assist restores the original fitted-hull pressure solution");
        if(!(square[2]>square[1]&&streamlined[2]>streamlined[1]))throw new AssertionError("assist scales form drag monotonically");
        if(Math.abs(square[1]-1.0)>.06)throw new AssertionError("single-block CD must calibrate near 1.0");
        if(Math.abs(streamlined[1]-.1)>.04)throw new AssertionError("streamlined CD must calibrate near 0.1");
        System.out.println("HullDragAssistTest: 3 assist levels preserve square/streamlined separation");
    }
    private static double cd(AeroCore.Geometry g,AeroCore.Flow f,PhysicsSettings s){
        var r=AeroCore.solveForces(g,f,false,0,0,0,s);double q=.5*f.density()*f.vx()*f.vx();return -r.fx()/(q*g.sRef);
    }
    private static AeroCore.Geometry box(){
        var g=new AeroCore.Geometry(10);g.hullPressureModel=true;g.sRef=1;g.chord=1;g.span=1;
        g.add(-1,0,0,1,0,0,0).add(1,0,0,1,1,0,0);
        g.add(0,1,0,1,.5,1,0).add(0,-1,0,1,.5,-1,0).add(0,0,1,1,.5,0,1).add(0,0,-1,1,.5,0,-1);
        return g;
    }
    private static AeroCore.Geometry streamlined(){
        int n=24;var g=new AeroCore.Geometry(2*n+2);g.hullPressureModel=true;g.sRef=0;g.chord=1;g.span=1;
        double dx=1.0/n;
        for(int i=0;i<n;i++){
            double x=(i+.5)*dx,r=radius(x),slope=(radius(x+dx*.25)-radius(x-dx*.25))/(dx*.5);
            double nx=-slope/Math.sqrt(1+slope*slope),radial=1/Math.sqrt(1+slope*slope);
            double area=2*Math.PI*Math.max(.001,r)*Math.sqrt(1+slope*slope)*dx;
            g.add(nx,0,radial,area,x,0,r);
            g.add(nx,0,-radial,area,x,0,-r);
            g.sRef+=2*area*Math.max(0,-nx);
        }
        g.add(-1,0,0,.0004,0,0,0).add(1,0,0,.0004,1,0,0);
        return g;
    }
    private static double radius(double x){return .002+.048*Math.pow(Math.sin(Math.PI*x),1.1);}
}
