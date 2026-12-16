// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.AeroCore.Flow;
import aerocore.AeroCore.Geometry;
import aerocore.AeroCore.Result;
import aerocore.CompressionZones.State;
import java.util.ArrayList;
import java.util.List;

public record FlightSnapshot(
   Geometry geometry,
   Flow flow,
   double wx,
   double wy,
   double wz,
   MassProperties mass,
   PhysicsSettings settings,
   List<FlightSnapshot.Wing> wings,
   List<FlightSnapshot.Body> bodies,
   double loadScale, UnsteadyFlow memory
) {
   public FlightSnapshot(
      Geometry geometry, Flow flow, double wx, double wy, double wz, MassProperties mass, PhysicsSettings settings, List<FlightSnapshot.Wing> wings
   ) {
      this(geometry, flow, wx, wy, wz, mass, settings, wings, List.of());
   }

   public FlightSnapshot(
      Geometry geometry,
      Flow flow,
      double wx,
      double wy,
      double wz,
      MassProperties mass,
      PhysicsSettings settings,
      List<FlightSnapshot.Wing> wings,
      List<FlightSnapshot.Body> bodies
   ) {
      this(geometry, flow, wx, wy, wz, mass, settings, wings, bodies, 1.0);
   }

   public FlightSnapshot(Geometry geometry,Flow flow,double wx,double wy,double wz,MassProperties mass,PhysicsSettings settings,List<Wing> wings,List<Body> bodies,double loadScale){
      this(geometry,flow,wx,wy,wz,mass,settings,wings,bodies,loadScale,new UnsteadyFlow());
   }
   public FlightSnapshot(Geometry geometry,Flow flow,double wx,double wy,double wz,MassProperties mass,PhysicsSettings settings,List<Wing> wings,List<Body> bodies,double loadScale,UnsteadyFlow memory) {
      wings = List.copyOf(wings);
      bodies = List.copyOf(bodies);
      if (Double.isFinite(loadScale) && !(loadScale < 0.0)) {
         this.geometry = geometry;
         this.flow = flow;
         this.wx = wx;
         this.wy = wy;
         this.wz = wz;
         this.mass = mass;
         this.settings = settings;
         this.wings = wings;
         this.bodies = bodies;
         this.loadScale = loadScale;
         this.memory = memory;
      } else {
         throw new IllegalArgumentException("invalid load scale");
      }
   }

   public FlightSnapshot withLoadScale(double scale) {
      return new FlightSnapshot(this.geometry, this.flow, this.wx, this.wy, this.wz, this.mass, this.settings, this.wings, this.bodies, scale,this.memory);
   }

   public FlightSnapshot withMemory(UnsteadyFlow value){return new FlightSnapshot(geometry,flow,wx,wy,wz,mass,settings,wings,bodies,loadScale,value);}
   public Result solve(Flow sample) {return solveInternal(sample,0);}
   private Result solveInternal(Flow sample,double dt) {
      memory.begin(dt);
      double pressureStep=dt==0&&sample.equals(flow)?-1:dt;
      State[] movingShocks=settings.simulation()&&!bodies.isEmpty()?CompressionZones.forMovingHull(geometry,sample,bodies):null;
      State hullShock = movingShocks!=null?movingShocks[0]:settings.simple()?State.EMPTY:settings.simulation()?memory.compression(this.geometry,sample,pressureStep):this.geometry.compression.evaluate(this.geometry, sample);
      boolean detached=hullShock.detached();
      Result body = settings.simple()?SimpleAerodynamics.hull(geometry,sample,wx,wy,wz,settings):AeroCore.solveForces(this.geometry, sample, true, this.wx, this.wy, this.wz, this.settings, hullShock);
      ArrayList<State> compressions = new ArrayList<>(1+bodies.size());
      if (hullShock != State.EMPTY) {
         compressions.add(hullShock);
      }

      for (int i=0;i<bodies.size();i++) {
         Body part=bodies.get(i);
         Flow f = new Flow(sample.vx() + part.vx(), sample.vy() + part.vy(), sample.vz() + part.vz(), sample.density(), sample.soundSpeed());
         State shock = movingShocks!=null?movingShocks[i+1]:settings.simple()?State.EMPTY:part.geometry().compression.evaluate(part.geometry(),f);
         detached|=shock.detached();
         if (shock != State.EMPTY) {
            compressions.add(shock);
         }

         body = AeroTotals.addBody(
            body, settings.simple()?SimpleAerodynamics.hull(part.geometry(),f,wx+part.wx(),wy+part.wy(),wz+part.wz(),settings):AeroCore.solveForces(part.geometry(), f, true, this.wx + part.wx(), this.wy + part.wy(), this.wz + part.wz(), this.settings, shock)
         );
      }

      ArrayList<WingSurface.Load> loads = new ArrayList<>(wings.size());
      double area = 0.0;
      boolean shockSeparated=false;

      for (FlightSnapshot.Wing wing : this.wings) {
         WingSurface s = wing.surface();
         area += s.area();
         var local=new Flow(sample.vx()+wing.vx(),sample.vy()+wing.vy(),sample.vz()+wing.vz(),sample.density(),sample.soundSpeed());
         var domain=wing.group()>=0||wing.external()!=null?wing.domain().withInduction(0):wing.domain();
         if(wing.control())domain=domain.withVortex(0);
         var load=wingLoad(wing,domain,local,dt,compressions);
         shockSeparated|=load.shockSeparated();
         if(wing.external()!=null){var e=wing.external();double rx=s.x()-mass.x(),ry=s.y()-mass.y(),rz=s.z()-mass.z();load=new WingSurface.Load(load.fx()+e.fx,load.fy()+e.fy,load.fz()+e.fz,load.tx()+ry*e.fz-rz*e.fy,load.ty()+rz*e.fx-rx*e.fz,load.tz()+rx*e.fy-ry*e.fx,load.lift(),load.drag()+e.drag,load.stalled(),load.shockSeparated());}
         loads.add(load);
      }

      WingGroup.apply(wings,loads,sample,mass,settings);
      if(dt>0){
         memory.recordSeparation(shockSeparated,detached);
         if(settings.simulation()){
            boolean attached=false;
            for(var shock:compressions)if(shock.attachedCompression()){attached=true;break;}
            memory.recordAttachedCompression(attached);
         }
         for(int i=0;i<wings.size();i++)memory.record(wings.get(i).identity(),loads.get(i));
      }
      return AeroUnits.scaleLoad(AeroTotals.combine(this.geometry, body, loads, sample, area), this.loadScale);
   }

   /** Used for circulation estimates across mechanical bodies, without advancing control history. */
   public WingSurface.Load circulation(Wing wing,Flow local) {
      return wingLoad(wing,wing.domain().withInduction(0).withVortex(wing.control()?0:1),local,0,List.of());
   }

   private WingSurface.Load wingLoad(Wing wing,WingAerodynamics.Domain domain,Flow local,double dt,List<State> compressions) {
      var s=wing.surface();
      if(wing.rotor()!=null)return RotorAerodynamics.solve(wing,domain,local,mass,settings,compressions);
      double rx=wing.wx()+(wing.blade()?0:wx),ry=wing.wy()+(wing.blade()?0:wy),rz=wing.wz()+(wing.blade()?0:wz);
      var load=ControlSurfaceAerodynamics.solve(wing,domain,local,mass,settings,compressions,memory.controls(),dt>0);
      if(load==null){
         if(settings.simple())load=SimpleAerodynamics.wing(s,domain.withInduction(domain.inductionScale()
             *WingAerodynamics.groundFactor(wing.groundHeight(),s.span())),local,rx,ry,rz,mass,settings);
         else if(wing.blade())load=WingAerodynamics.solveBlade(s,domain,local,rx,ry,rz,mass.x(),mass.y(),mass.z(),
             settings,wing.groundHeight(),compressions);
         else load=WingAerodynamics.solveRotating(s,domain,local,rx,ry,rz,mass.x(),mass.y(),mass.z(),settings,wing.groundHeight(),compressions);
      }
      return settings.simulation()&&!wing.blade()?memory.apply(wing.identity(),s,local,load,mass,dt,rx,ry,rz):load;
   }

   public record Step(Result requested,ImpulseBudget applied){}
   public Step solveStep(Flow sample,double dt,double accelerationLimit,double angularAccelerationLimit){
      Result total=solveInternal(sample,dt);
      return new Step(total,ImpulseBudget.apply(total,mass,dt,1,accelerationLimit,angularAccelerationLimit));
   }

   public static record Body(Geometry geometry, double vx, double vy, double vz, double wx, double wy, double wz) {
   }

   /** vx/vy/vz are extra wing-centre velocities; ordinary wx/wy/wz are relative spin, blades retain total native spin. */
   public record ExternalLoad(double fx,double fy,double fz,double drag,double circulationLift){public ExternalLoad(double fx,double fy,double fz,double drag){this(fx,fy,fz,drag,Double.NaN);}}
   public record Rotor(CompressionZones.Point hub, CompressionZones.Point axis, double rate, int tip, int blades) {
      public Rotor(CompressionZones.Point hub, CompressionZones.Point axis, double rate, int tip){this(hub,axis,rate,tip,1);}
      public Rotor withBlades(int count){return new Rotor(hub,axis,rate,tip,Math.max(1,count));}
   }
   public static record Wing(WingSurface surface,double vx,double vy,double vz,WingAerodynamics.Domain domain,double groundHeight,double wx,double wy,double wz,boolean blade,
                             int group,int tipMask,boolean control,Object identity,ExternalLoad external,Rotor rotor,
                             ControlSurfaceAerodynamics.Input controlInput){
      public Wing(WingSurface s,double vx,double vy,double vz,WingAerodynamics.Domain d,double h,double wx,double wy,double wz,
                  boolean blade,int group,int tips,boolean control,Object identity,ExternalLoad external,Rotor rotor){
         this(s,vx,vy,vz,d,h,wx,wy,wz,blade,group,tips,control,identity,external,rotor,null);
      }
      public Wing(WingSurface surface,double vx,double vy,double vz,WingAerodynamics.Domain domain,double groundHeight,
                  double wx,double wy,double wz,boolean blade,int group,int tipMask,boolean control,Object identity,ExternalLoad external) {
         this(surface,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,group,tipMask,control,identity,external,null);
      }
      public Wing withRotor(Rotor rotor) {
         return new Wing(surface,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,group,tipMask,control,identity,external,rotor,controlInput);
      }
      public Wing(WingSurface s,double vx,double vy,double vz,WingAerodynamics.Domain d,double h,double wx,double wy,double wz,boolean blade){this(s,vx,vy,vz,d,h,wx,wy,wz,blade,-1,3,false,s,null);}
      public Wing(WingSurface s,double vx,double vy,double vz,WingAerodynamics.Domain d,double h){this(s,vx,vy,vz,d,h,0,0,0,false);}
      public Wing(WingSurface s,double vx,double vy,double vz){this(s,vx,vy,vz,WingAerodynamics.compileUncut(s,0,false,false),Double.POSITIVE_INFINITY);}
      public Wing withTopology(int group,int tips,boolean control,Object identity){return new Wing(surface,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,group,tips,control,identity,external,rotor,controlInput);}
      public Wing withExternal(ExternalLoad value,int tips){return new Wing(surface,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,-1,tips,control,identity,value,rotor,controlInput);}
      public Wing withControlInput(ControlSurfaceAerodynamics.Input input){
         return new Wing(surface,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,group,tipMask,control,identity,external,rotor,input);
      }
      Wing withSurface(WingSurface value){
         return new Wing(value,vx,vy,vz,domain,groundHeight,wx,wy,wz,blade,group,tipMask,control,identity,external,rotor,controlInput);
      }
   }
}
