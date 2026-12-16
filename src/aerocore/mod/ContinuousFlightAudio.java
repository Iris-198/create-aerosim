// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.CompressionZones.Point;
import aerocore.FlightSnapshot;
import aerocore.FlightSoundModel;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

final class ContinuousFlightAudio {
    private static final Map<UUID,Rotation> ROTATIONS = new HashMap<>();

    private ContinuousFlightAudio() {}

    private record Rotation(double angle, int tick, Point worldAxis) {}

    static void clear() { ROTATIONS.clear(); }

    static void tick(MinecraftServer server,int tick) {
        var worlds = new IdentityHashMap<ServerLevel,List<FlightSoundState.Source>>();
        for (var ship:AeroRegistry.all()) {
            if(ship.subLevel==null || ship.subLevel.getLevel().getServer()!=server)continue;
            var list=worlds.computeIfAbsent(ship.subLevel.getLevel(), ignored -> new ArrayList<>());
            if(tick%2==0) list.addAll(airflow(ship));
            for (var rotor : rotors(ship)) {
                var worldAxis=ship.subLevel.logicalPose().transformNormal(new Vector3d(rotor.motion.axis().x(),rotor.motion.axis().y(),rotor.motion.axis().z()));
                var point=new Point(worldAxis.x,worldAxis.y,worldAxis.z);
                if(sustained(rotor.id,point,rotor.motion.rate(),tick) && tick%2==0) list.add(rotor.source());
            }
        }
        ROTATIONS.values().removeIf(rotation -> rotation.tick()!=tick);
        if(tick%2!=0)return;
        for(var player:server.getPlayerList().getPlayers()){
            var nearby=worlds.getOrDefault(player.serverLevel(),List.of()).stream()
                .filter(s -> player.distanceToSqr(s.x(),s.y(),s.z())<s.range()*s.range())
                .sorted(Comparator.comparingDouble(s -> player.distanceToSqr(s.x(),s.y(),s.z())))
                .limit(FlightSoundState.MAX_SOURCES).toList();
            PacketDistributor.sendToPlayer(player,new FlightSoundState(player.level().dimension().location(),nearby));
        }
    }

    static boolean sustained(UUID id, Point axis, double rate, int tick){
        var previous=ROTATIONS.get(id);
        double angle=previous!=null && previous.tick()+1==tick && previous.worldAxis().dot(axis)>.8
            ? Math.min(Math.TAU,previous.angle()+rate*.05) : rate*.05;
        ROTATIONS.put(id,new Rotation(angle,tick,axis));
        return angle>=Math.PI;
    }

    // A read-only view of available sources for diagnostics. Playback also checks sustained rotation.
    static List<FlightSoundState.Source> sources(AeroRegistry.ShipAero ship) {
        var result=new ArrayList<>(airflow(ship));
        for(var rotor:rotors(ship))result.add(rotor.source());
        return List.copyOf(result);
    }

    private static FlightSnapshot current(AeroRegistry.ShipAero ship) {
        if(ship.subLevel==null || ship.controller==null || !ship.logic.aeroEnabled()
            || System.nanoTime()-ship.lastSolveNanos>1_000_000_000L
            || ship.subLevel.latestLinearVelocity==null || !ship.subLevel.latestLinearVelocity.isFinite())return null;
        return ship.physicsSnapshot;
    }

    private static List<FlightSoundState.Source> airflow(AeroRegistry.ShipAero ship) {
        var snap=current(ship);
        if(snap==null || ship.managedBy!=null)return List.of();
        var center=ship.subLevel.logicalPose().transformPosition(new Vector3d(snap.mass().x(),snap.mass().y(),snap.mass().z()));
        if(!center.isFinite())return List.of();
        var flow=snap.flow();
        double speed=ship.lastSpeed, size=Math.sqrt(Math.max(1,snap.geometry().sRef));
        double along=flow.vx()*ship.forwardX+flow.vz()*ship.forwardZ;
        double side=flow.vz()*ship.forwardX-flow.vx()*ship.forwardZ;
        boolean stalled=ship.lastResult!=null && ship.lastResult.stalled();
        double gain=FlightSoundModel.airflow(speed,stalled,size,snap.settings().airPressure(),
            Math.atan2(-flow.vy(),Math.abs(along)),Math.atan2(side,Math.hypot(along,flow.vy())),speed/Math.max(1,flow.soundSpeed()));
        if(gain<=.005)return List.of();
        return List.of(source(ship.subLevel.getUniqueId(),0,center,new Vector3d(ship.subLevel.latestLinearVelocity),
            gain,Math.clamp(.65+speed/320,.65,1.6),Math.clamp(40+size*4,48,160)));
    }

    private static final class RotorSource {
        final UUID id;
        final FlightSnapshot.Rotor motion;
        final Vector3d at, velocity;
        int blades;
        RotorSource(UUID id, FlightSnapshot.Rotor motion, Vector3d at, Vector3d velocity){
            this.id=id;this.motion=motion;this.at=at;this.velocity=velocity;
        }
        FlightSoundState.Source source(){
            return new FlightSoundState.Source(id, 1, at.x, at.y, at.z,
                limitedVelocity(velocity.x), limitedVelocity(velocity.y), limitedVelocity(velocity.z),
                (float) FlightSoundModel.blade(motion.rate()), 1, 128,
                (float) Math.clamp(motion.rate() * 60 / Math.TAU, 0, 100_000), Math.min(blades, 1024));
        }
    }

    private static List<RotorSource> rotors(AeroRegistry.ShipAero ship) {
        var snapshot=current(ship);
        if(snapshot==null || ship.subLevel.latestAngularVelocity==null || !ship.subLevel.latestAngularVelocity.isFinite())return List.of();
        if(snapshot.wings().stream().noneMatch(w -> w.rotor()!=null))return List.of();
        var definitions=new HashMap<Object,SailWing>();
        for(var wing:ship.wings)if(wing.enabled()&&!ship.buriedWings.contains(wing)){
            definitions.put(wing.id()==null?wing.leader():wing.id(),wing);
        }
        var pose=ship.subLevel.logicalPose();
        var center=pose.transformPosition(new Vector3d(snapshot.mass().x(),snapshot.mass().y(),snapshot.mass().z()));
        var groups=new IdentityHashMap<Object,RotorSource>();
        for(var wing:snapshot.wings()){
            var motion=wing.rotor();
            SailWing definition=definitions.get(wing.identity());
            if(motion==null || definition==null || FlightSoundModel.blade(motion.rate())<=.005)continue;
            var contraption=definition.contraption();
            if(contraption!=null&&!contraption.sable$isValid())continue;
            Object key=contraption==null?ship.subLevel:contraption;
            var rotor=groups.get(key);
            if(rotor==null){
                var p=motion.hub();
                var at=pose.transformPosition(new Vector3d(p.x(),p.y(),p.z()));
                var velocity=new Vector3d(ship.subLevel.latestAngularVelocity).cross(new Vector3d(at).sub(center)).add(ship.subLevel.latestLinearVelocity);
                if(!at.isFinite() || !velocity.isFinite())continue;
                UUID id = rotorId(ship.subLevel.getUniqueId(), contraption);
                rotor=new RotorSource(id,motion,at,velocity);
                groups.put(key,rotor);
            }
            rotor.blades++;
        }
        return groups.values().stream().sorted(Comparator.comparing(r -> r.id)).limit(8).toList();
    }

    private static UUID rotorId(UUID body, KinematicContraption moving) {
        if (moving instanceof ControlledContraptionEntity entity) return entity.getUUID();
        if (moving == null) return body;
        return UUID.nameUUIDFromBytes((body + ":rotor:" + SailWing.scope(moving)).getBytes(StandardCharsets.UTF_8));
    }

    private static FlightSoundState.Source source(UUID id,int kind,Vector3d p,Vector3d v,double gain,double pitch,double range) {
        return new FlightSoundState.Source(id,kind,p.x,p.y,p.z,limitedVelocity(v.x),
            limitedVelocity(v.y),limitedVelocity(v.z),(float)gain,(float)pitch,(float)range);
    }

    private static float limitedVelocity(double value) { return (float) Math.clamp(value, -2000, 2000); }
}
