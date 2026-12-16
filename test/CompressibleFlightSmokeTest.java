// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.AeroCore.Geometry;
import aerocore.CompressionZones.Point;
import java.util.List;
import java.util.Locale;

public final class CompressibleFlightSmokeTest {
    static final PhysicsSettings SIMPLE=PhysicsSettings.DEFAULT.withMode(AeroMode.SIMPLE,288.15,1);
    static final PhysicsSettings SIMULATION=PhysicsSettings.DEFAULT.withMode(AeroMode.SIMULATION,288.15,1);
    static final MassProperties MASS=new MassProperties(50,0,0,0,100,100,100,0,0,0);
    static final Point SHAFT=new Point(0,1,0);

    public static void main(String[] args) {
        atmosphere();
        wings();
        regions();
        areaRule();
        rotors();
        System.out.println("CompressibleFlightSmokeTest: atmosphere, sections, shocks, area rule and rotor loads passed");
    }

    private static void atmosphere() {
        var low=AirState.fromPressure(1,288.15);
        var high=AirState.fromPressure(.55,288.15);
        var warm=AirState.fromPressure(.55,320);
        check(high.pressure()<low.pressure() && high.density()<low.density() && high.soundSpeed()<low.soundSpeed()
            && high.viscosity()<low.viscosity(),"Pressure state drives all atmospheric quantities");
        var lowFlow=low.flow(300,0,0,.1);
        var highFlow=high.flow(300,0,0,.1);
        check(highFlow.density()<lowFlow.density() && 300/highFlow.soundSpeed()>300/lowFlow.soundSpeed(),"Altitude changes q and Mach together");
        var warmFlow=warm.flow(300,0,0,.1);
        check(warmFlow.density()<highFlow.density() && warmFlow.soundSpeed()>highFlow.soundSpeed(),"Temperature overrides change density and Mach");
        check(AirState.fromPressure(0,288).density()==0,"Vacuum has zero force density");
        check(Math.abs(high.pressure()/(AirState.GAS_CONSTANT*high.temperature())-high.density())<1e-10,"Equation of state");
    }

    private static void wings() {
        var thin=wing(.11);
        var thick=wing(.44);
        var strip=WingAerodynamics.uniform(thin).elements().getFirst();
        check(thin.withProfile(WingProfile.SUPERSONIC).visualThickness()==thin.visualThickness(),"Profile selection preserves thickness");
        check(WingCompressibility.criticalMach(.2)<WingCompressibility.criticalMach(.05),"Measured thickness changes Mcrit");
        var fit=new WingCamberFit();
        for(int i=-4;i<=4;i++){
            double x=i/8.0;
            fit.add(x,1+.2*x-.16*x*x,1);
        }
        check(Math.abs(fit.camber()-.04)<1e-9,"Camber fit discards height and installation slope");
        for (var mode : List.of(SIMPLE,SIMULATION)) {
            check(wingLoad(thick,.95,2,mode).drag()>wingLoad(thin,.95,2,mode).drag(),"Measured thickness changes the integrated wing drag");
            double neutral=Math.abs(wingLoad(thin,.5,0,mode).lift());
            check(Math.abs(wingLoad(thin.withInstallation(5,0),.5,0,mode).lift())>neutral+1,"Installation shifts zero lift");
            double lastCenter=-1,lastDrag=-1;
            for (int i=0;i<=80;i++) {
                double mach=.6+i*.01;
                double thickness=thick.thicknessRatio(strip.sectionChord());
                double center=WingCompressibility.focusShift(mach,thickness);
                double wave=WingCompressibility.waveDrag(mach,thickness);
                check(center>=lastCenter,"Monotonic aft focus");
                check(i>68||wave>=lastDrag-1e-8,"Wave drag rises smoothly through M1.28");
                if(i>=20&&i<=60) {
                    double low=WingCompressibility.section(thick,strip,.045,mach,mode,true,0).cl();
                    double high=WingCompressibility.section(thick,strip,.11,mach,mode,true,0).cl();
                    check(high>low,"Positive pre-stall slope");
                }
                lastCenter=center;lastDrag=wave;
            }
            var low=wingLoad(thick,.55,23,mode);
            var high=wingLoad(thick,1.17,23,mode);
            check(!low.shockSeparated()&&high.shockSeparated(),"Separated-flow diagnostic follows the transonic threshold");
            double angle=Math.toRadians(22),m=1.17;
            double delta=WingCompressibility.separation(m,angle+.00001,.2)-WingCompressibility.separation(m,angle-.00001,.2);
            check(delta>=0&&delta<.001,"Continuous shock separation");
            var separated=WingCompressibility.section(thick,strip,angle,m,mode,true,0);
            double cleanDrag=thick.profile().cd0+mode.waveDragScale()*WingCompressibility.waveDrag(m,thick.thicknessRatio(strip.sectionChord()));
            check(separated.cl()<separated.slope()*angle && separated.cd()>cleanDrag,"Separation sheds lift and adds drag");
        }
    }

    private static void regions() {
        var rider=planar(new double[]{29,-8},new double[]{10,2});
        var blunt=planar(new double[]{82,-8},new double[]{10,2});
        var high=rider.compression.evaluate(rider,new Flow(1200,0,0,.1,300));
        var middle=rider.compression.evaluate(rider,new Flow(900,0,0,.1,300));
        var low=rider.compression.evaluate(rider,new Flow(600,0,0,.1,300));
        check(!high.detached()&&!middle.detached()&&low.detached(),"Compression surface detaches as Mach drops");
        check(middle.cp(0)>0&&middle.cp(1)<0,"Compression and expansion both act at region scale");
        var cone=middle.cones()[rider.compression.zoneOf(0)];
        double pressureCp=(cone.pressure()-1)*2/(AirState.GAMMA*9);
        check(Math.abs(pressureCp-middle.cp(0))<1e-10,"Shock pressure and body Cp agree");
        double atTwo=ld(rider,2),atThree=ld(rider,3),atFour=ld(rider,4),bluntAtThree=ld(blunt,3);
        System.out.printf(Locale.ROOT,"Compression fixture L/D: M2 %.3f, M3 %.3f, M4 %.3f, blunt M3 %.3f%n",
            atTwo,atThree,atFour,bluntAtThree);
        check(atThree>1.4*bluntAtThree&&atFour>atTwo,"Attached compression plane has a lift-to-drag advantage");
        int n=24;
        var incidence=new double[n];
        var areas=new double[n];
        for(int i=0;i<n;i++){incidence[i]=15;areas[i]=i+1;}
        var crowded=planar(incidence,areas);
        var selected=crowded.compression.evaluate(crowded,new Flow(900,0,0,.1,300));
        check(selected.activeCount()==16&&Double.isNaN(selected.cp(7))&&selected.cp(8)>0&&selected.cp(23)>0,
            "Only the largest 16 loaded regions run a wave solve");
        var flow=new Flow(900,0,0,.1,300);
        var moving=CompressionZones.forMovingHull(crowded,flow,List.of(new FlightSnapshot.Body(crowded,90,0,0,0,0,0)));
        check(moving[0].activeCount()+moving[1].activeCount()==16&&moving[1].activeCount()>moving[0].activeCount(),
            "Moving geometry shares the 16 regions by loading");
        var turned=AeroCore.atCenter(rider,0,0,0);
        turned.pressureFrame=new FlowFrame(new Point(10,2,4),new Point(0,0,1),new Point(0,1,0),new Point(-1,0,0));
        var rotated=turned.compression.evaluate(turned,new Flow(0,0,900,.1,300));
        var rotatedNose=rotated.cones()[rider.compression.zoneOf(0)];
        check(Math.abs(rotated.cp(0)-middle.cp(0))<1e-12&&Math.abs(rotatedNose.z()-cone.x()-4)<1e-9,
            "Cached pressure region follows moving hull rotation and translation");
        var simple=AeroCore.solveForces(rider,flow,true,0,0,0,SIMPLE);
        rider.compression=CompressionZones.EMPTY;
        check(AeroCore.solveForces(rider,flow,true,0,0,0,SIMPLE).equals(simple),"SIMPLE hull is independent of the region solver");
    }

    private static void areaRule() {
        Point[] cube={new Point(-1,-1,-1),new Point(1,-1,-1),new Point(1,1,-1),new Point(-1,1,-1),
            new Point(-1,-1,1),new Point(1,-1,1),new Point(1,1,1),new Point(-1,1,1)};
        int[][] faces={{3,2,1,0},{4,5,6,7},{0,1,5,4},{2,3,7,6},{3,0,4,7},{1,2,6,5}};
        var area=AreaRule.fit(cube,faces,new double[][]{{1,0,0},{0,1,0},{0,0,1}});
        double axial=area.dragArea(1,0,0,1.25);
        check(axial>0&&Math.abs(axial-area.dragArea(0,1,0,1.25))<1e-9,"Closed-cube fit gives symmetric cross-section wave area");
        check(area.dragArea(1,0,0,.6)==0&&area.dragArea(1,0,0,.95)<axial,"Cached area rule has a smooth Mach gate");
    }

    private static void rotors() {
        check(RotorAerodynamics.tipMach(67,5,0,343)>RotorAerodynamics.tipMach(35,5,0,343),"RPM raises tip Mach");
        for(var mode:List.of(SIMPLE,SIMULATION)){
            var slow=rotorLoad(40,18,343,mode);
            var fast=rotorLoad(80,18,343,mode);
            var incompressible=rotorLoad(80,18,3430,mode);
            check(slow.fy()>0&&slow.ty()<0&&rotorLoad(40,-18,343,mode).fy()<0,"Pitch reaches signed BEM thrust");
            check(fast.drag()>slow.drag()&&Math.abs(fast.ty())>Math.abs(slow.ty()),"Higher RPM raises drag and aerodynamic shaft torque");
            check(fast.drag()>incompressible.drag()*1.15,"Tip compressibility has a measurable drag penalty");
            var extreme=rotorLoad(260,18,343,mode);
            check(Double.isFinite(extreme.fy())&&Double.isFinite(extreme.ty())&&extreme.drag()>=0,"Extreme RPM produces bounded coefficients and finite loads");
        }
    }

    static WingSurface wing(double thickness) {
        return new WingSurface(0,0,0,1,0,0,0,0,1,0,1,0,WingProfile.LOW_SPEED,
            WingPlanform.rectangle(2,8),thickness).withSymmetric(true);
    }

    private static WingSurface.Load wingLoad(WingSurface wing,double mach,double angle,PhysicsSettings settings) {
        double a=Math.toRadians(angle),s=mach*343;
        var flow=new Flow(s*Math.cos(a),-s*Math.sin(a),0,.1,343);
        return settings.simple()?SimpleAerodynamics.wing(wing,WingAerodynamics.uniform(wing),flow,0,0,0,MASS,settings)
            :wing.solve(flow,0,0,0,settings);
    }

    static FlightSnapshot.Wing rotor(double rate,double pitch,int count,double azimuth) {
        return rotor(rate,pitch,count,azimuth,new Point(0,0,0));
    }

    static FlightSnapshot.Wing rotor(double rate,double pitch,int count,double azimuth,Point hub) {
        var radial=new Point(Math.cos(azimuth),0,Math.sin(azimuth));
        var tangent=SHAFT.cross(radial);
        var wing=new WingSurface(hub.x()+3*radial.x(),hub.y(),hub.z()+3*radial.z(),tangent.x(),0,tangent.z(),radial.x(),0,radial.z(),
            0,1,0,WingProfile.LOW_SPEED,WingPlanform.rectangle(.6,4),.1).withSymmetric(true).withInstallation(pitch,0);
        var rotor=new FlightSnapshot.Rotor(hub,SHAFT,rate,1,count);
        var domain=WingAerodynamics.compileUncut(wing,0,false,true);
        return new FlightSnapshot.Wing(wing,3*rate*tangent.x(),0,3*rate*tangent.z(),domain,Double.POSITIVE_INFINITY,0,rate,0,true).withRotor(rotor);
    }

    private static WingSurface.Load rotorLoad(double rate,double pitch,double sound,PhysicsSettings settings) {
        var blade=rotor(rate,pitch,8,0);
        return RotorAerodynamics.solve(blade,blade.domain(),new Flow(blade.vx(),0,blade.vz(),.1,sound),MASS,settings,List.of());
    }

    private static double ld(Geometry g,double mach) {
        var r=AeroCore.solveForces(g,new Flow(300*mach,0,0,.1,300),false,0,0,0,SIMULATION);
        return Math.abs(r.fy()/r.fx());
    }

    static Geometry planar(double[] angles,double[] area) {
        var g=new Geometry(area.length);
        int[][] faces=new int[area.length][3];
        Point[] points=new Point[area.length*3];
        for(int i=0;i<area.length;i++){
            double angle=Math.toRadians(angles[i]);
            float nx=(float)Math.sin(angle),ny=(float)-Math.cos(angle);
            g.add(nx,ny,0,(float)area[i],0,0,i);
            int k=i*3;
            faces[i]=new int[]{k,k+1,k+2};
            points[k]=new Point(0,0,i);points[k+1]=new Point(-ny,nx,i);points[k+2]=new Point(0,0,i+1);
        }
        g.hullPressureModel=true;
        g.compression=CompressionZones.fitMeasured(g,faces,points);
        return g;
    }

    static void check(boolean ok,String name) {
        if(!ok)throw new AssertionError(name);
    }
}
