// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.AeroMode;
import aerocore.CompressionZones.Point;
import aerocore.FlightSnapshot;
import aerocore.MassProperties;
import aerocore.PhysicsSettings;
import aerocore.WingAerodynamics;
import aerocore.WingPlanform;
import aerocore.WingProfile;
import aerocore.WingSurface;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/** Loads the numerical fit code while the server starts, without reading a level or creating a ship. */
@EventBusSubscriber(modid="aerodynamics")
public final class FitStartup {
    private static final AtomicBoolean STARTED=new AtomicBoolean();
    private FitStartup(){}

    @SubscribeEvent
    public static void start(ServerAboutToStartEvent event){
        if(STARTED.compareAndSet(false,true))Thread.ofPlatform().daemon().name("aerosim-fit-startup")
            .priority(Thread.MIN_PRIORITY+1).start(()->{
                try { prime(); }
                catch(RuntimeException e){Aerodynamics.LOGGER.debug("AeroSim fit preload was skipped",e);}
            });
    }

    public static void prime(){
        var wing=new WingSurface(0,0,0,1,0,0,0,0,1,0,1,0,WingProfile.LOW_SPEED,WingPlanform.rectangle(1,3),.125);
        var part=new IslandGeometry.Part(new UUID(0,0),wing.mesh(),new Pose3d());
        IslandGeometry.bake(List.of(part));
        var sample=new FlightSnapshot.Wing(wing,0,0,0);
        var bladeDomain=WingAerodynamics.compileUncut(wing,0,false,true);
        var blade=new FlightSnapshot.Wing(wing,0,0,30,bladeDomain,Double.POSITIVE_INFINITY,0,30,0,true)
                .withRotor(new FlightSnapshot.Rotor(new Point(-1,0,0),new Point(0,1,0),30,1,4));
        var flow=new AeroCore.Flow(690,-92,30,.1,340);
        var mass=new MassProperties(1,0,0,0,1,1,1,0,0,0);
        var settings=PhysicsSettings.DEFAULT.withMode(AeroMode.SIMULATION,288.15);
        new FlightSnapshot(part.geometry,flow,0,0,0,mass,settings,List.of(sample,blade)).solve(flow);
    }
}
