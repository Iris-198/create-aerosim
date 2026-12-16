// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** Bounded first-order separation with pitch-rate hysteresis. Only the force step advances history. */
public final class UnsteadyFlow {
    private final Map<Object,State> history=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Object,WingSurface.Load> loads=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Object,double[]> downwash=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<float[],CompressionEntry> compression=Collections.synchronizedMap(new IdentityHashMap<>());
    private final ControlSurfaceAerodynamics.Cache controls=new ControlSurfaceAerodynamics.Cache();
    private volatile boolean shockSeparated,shockDetached,attachedCompression;
    private record CompressionEntry(double mach,double x,double y,double z,CompressionZones.State state){}
    private static final class State{volatile double alpha,separation;volatile boolean initialized;}
    public void clear(){history.clear();loads.clear();downwash.clear();compression.clear();controls.clear();shockSeparated=false;shockDetached=false;attachedCompression=false;}
    public void begin(double dt){if(dt>0)controls.begin();}
    ControlSurfaceAerodynamics.Cache controls(){return controls;}
    public void record(Object key,WingSurface.Load load){loads.put(key,load);}
    public WingSurface.Load load(Object key){return loads.get(key);}
    public boolean shockSeparated(){return shockSeparated;}
    public boolean shockDetached(){return shockDetached;}
    public boolean attachedCompression(){return attachedCompression;}
    void recordSeparation(boolean separated,boolean detached){shockSeparated=separated;shockDetached=detached;}
    void recordAttachedCompression(boolean attached){attachedCompression=attached;}
    /** First-order convective lag for the velocity induced by an upstream wing. */
    public double[] lagDownwash(Object key,double x,double y,double z,double dt,double chord,double speed){
        var old=downwash.get(key);double step=Math.clamp(dt,0,.2),tau=Math.clamp(chord/Math.max(1,speed),.025,.25);
        if(old==null){var first=new double[]{x,y,z};if(step>0)downwash.put(key,first);return first.clone();}
        double blend=step<=0?0:1-Math.exp(-step/tau);var next=new double[]{old[0]+blend*(x-old[0]),old[1]+blend*(y-old[1]),old[2]+blend*(z-old[2])};
        if(step>0)downwash.put(key,next);return next;
    }
    public CompressionZones.State compression(AeroCore.Geometry g,AeroCore.Flow flow,double dt){
        if(dt==0)return g.compression.evaluateSimulation(g,flow);
        double speed=Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
        double mach=speed/Math.max(1e-6,flow.soundSpeed());
        if(!(mach>=1.3))return CompressionZones.State.EMPTY;
        double x=flow.vx()/speed,y=flow.vy()/speed,z=flow.vz()/speed;
        var old=compression.get(g.nx);
        // The nondimensional solution depends on Mach and direction; q is applied fresh to the panels.
        if(old!=null&&Math.abs(mach-old.mach)<.015&&x*old.x+y*old.y+z*old.z>.9999)return old.state;
        var state=g.compression.evaluateSimulation(g,flow);
        if(dt<0)return state;
        if(compression.size()>=128)compression.clear();
        compression.put(g.nx,new CompressionEntry(mach,x,y,z,state));
        return state;
    }
    public WingSurface.Load apply(Object key,WingSurface w,AeroCore.Flow f,WingSurface.Load load,MassProperties mass,double dt){
        if(f.density()<=0)return load;
        var frame=w.aerodynamicAxes();var n=frame[2];var forward=frame[0];
        double speed=Math.sqrt(f.vx()*f.vx()+f.vy()*f.vy()+f.vz()*f.vz());if(speed<1e-6)return load;
        var incidence=WingAerodynamics.Incidence.of(f.vx()*forward[0]+f.vy()*forward[1]+f.vz()*forward[2],f.vx()*n[0]+f.vy()*n[1]+f.vz()*n[2]);
        double alpha=incidence.alpha();
        var state=history.get(key);if(state==null){if(dt<=0)return load;state=new State();history.put(key,state);}double step=Math.clamp(dt,.0001,.2);
        double rate=state.initialized?Math.IEEEremainder(alpha-state.alpha,2*Math.PI)/step:0;
        double delay=Math.clamp(rate*w.chord()/Math.max(1,speed),-.08,.12);
        double onset=Math.toRadians(13-4*incidence.reversed())+delay;
        double target=AeroModel.smoothstep(onset,onset+Math.toRadians(16),Math.abs(alpha));
        double tau=Math.clamp(w.chord()/Math.max(1,speed)*(target>state.separation?5:10),.06,.8);
        if(dt>0){state.separation+=(target-state.separation)*(1-Math.exp(-step/tau));state.alpha=alpha;state.initialized=true;}
        double q=.5*f.density()*speed*speed,extra=.28*state.separation*Math.pow(Math.sin(alpha),2)*q*w.area();
        double liftLoss=.2*state.separation*load.lift(),vx=f.vx()/speed,vy=f.vy()/speed,vz=f.vz()/speed;
        double dot=n[0]*vx+n[1]*vy+n[2]*vz,lx=n[0]-dot*vx,ly=n[1]-dot*vy,lz=n[2]-dot*vz,len=Math.sqrt(lx*lx+ly*ly+lz*lz);
        if(len>1e-8){lx/=len;ly/=len;lz/=len;}else{lx=ly=lz=0;}
        double fx=-extra*vx-liftLoss*lx,fy=-extra*vy-liftLoss*ly,fz=-extra*vz-liftLoss*lz;
        double rx=w.x()-mass.x(),ry=w.y()-mass.y(),rz=w.z()-mass.z();
        return new WingSurface.Load(load.fx()+fx,load.fy()+fy,load.fz()+fz,load.tx()+ry*fz-rz*fy,load.ty()+rz*fx-rx*fz,load.tz()+rx*fy-ry*fx,load.lift()-liftLoss,load.drag()+extra,state.separation>.35||load.stalled(),load.shockSeparated());
    }
    /** Pitch-rate damping with the conventional nondimensional Cmq scaling. */
    public WingSurface.Load apply(Object key,WingSurface w,AeroCore.Flow f,WingSurface.Load load,MassProperties mass,double dt,double wx,double wy,double wz){
        var damped=apply(key,w,f,load,mass,dt);
        double speed=Math.sqrt(f.vx()*f.vx()+f.vy()*f.vy()+f.vz()*f.vz());
        if(speed<1e-6||f.density()<=0)return damped;
        double[] span=w.aerodynamicAxes()[1];
        double pitchRate=wx*span[0]+wy*span[1]+wz*span[2];
        double moment=-8.0*(.5*f.density()*speed*speed)*w.area()*w.chord()*w.chord()*pitchRate/(2*speed);
        return new WingSurface.Load(damped.fx(),damped.fy(),damped.fz(),damped.tx()+moment*span[0],
                damped.ty()+moment*span[1],damped.tz()+moment*span[2],damped.lift(),damped.drag(),damped.stalled(),damped.shockSeparated());
    }
    public void retain(Collection<?> keys){history.keySet().retainAll(keys);loads.keySet().retainAll(keys);downwash.keySet().retainAll(keys);controls.retain(keys);}
    public int size(){return history.size();}
}
