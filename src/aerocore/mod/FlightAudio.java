// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import aerocore.CompressionZones.Point;
import dev.ryanhcode.sable.Sable;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/** Listener crossings are independent of shock rendering/subscriptions; one asynchronous field per assembly. */
final class FlightAudio {
    private FlightAudio(){}
    private static ExecutorService worker;
    private static ExecutorService worker(){if(worker==null)worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"aero-acoustic-field");t.setDaemon(true);return t;});return worker;}
    private static final Map<UUID,Track> TRACKS=new HashMap<>();
    private static final class Track{long revision,started;CompletableFuture<ShockAcoustics.Field> pending;ShockAcoustics.Field field;final Map<UUID,Listener> listeners=new HashMap<>();}
    private record Listener(Point local,double distance,long tick,long sounded){}
    static void clear(){for(var track:TRACKS.values())if(track.pending!=null)track.pending.cancel(true);TRACKS.clear();ContinuousFlightAudio.clear();if(worker!=null)worker.shutdownNow();worker=null;}
    static void tick(MinecraftServer server,int tick){
        int inFlight=0;for(var t:TRACKS.values())if(t.pending!=null&&!t.pending.isDone())inFlight++;
        var live=new HashSet<UUID>();for(var ship:AeroRegistry.all()){
            var snapshot=ship.physicsSnapshot;if(ship.managedBy!=null||ship.subLevel==null||!ship.logic.aeroEnabled()||snapshot==null||ShockField.mach(snapshot.flow())<.9||System.nanoTime()-ship.lastSolveNanos>1_000_000_000L)continue;
            var id=ship.subLevel.getUniqueId();var level=ship.subLevel.getLevel();if(level.getServer()!=server||level.players().isEmpty())continue;
            var center=new Vector3d(snapshot.geometry().originX,snapshot.geometry().originY,snapshot.geometry().originZ);ship.subLevel.logicalPose().transformPosition(center);
            double range=ShockAcoustics.LISTENER_RANGE;
            boolean nearby=false;
            for(var player:level.players())if(listenerPosition(player).distanceSquared(center)<=range*range){nearby=true;break;}
            if(!nearby)continue;
            live.add(id);
            var track=TRACKS.computeIfAbsent(id,k->new Track());
            if(track.revision!=ship.definitionEpoch){track.revision=ship.definitionEpoch;track.field=null;track.listeners.clear();if(track.pending!=null)track.pending.cancel(true);track.pending=null;}
            boolean supersonic=ShockField.mach(snapshot.flow())>1;
            if(!supersonic)track.field=null;
            if(track.pending!=null&&track.pending.isDone()){try{if(supersonic)track.field=track.pending.join();}catch(RuntimeException e){Aerodynamics.LOGGER.debug("acoustic field unavailable",e);}track.pending=null;}
            long now=System.nanoTime();
            if(supersonic&&track.pending==null&&inFlight<4&&now-track.started>=100_000_000L){var scene=AssemblyShock.capture(ship,snapshot);track.started=now;track.pending=CompletableFuture.supplyAsync(()->ShockAcoustics.compile(AssemblyShock.build(scene)),worker());inFlight++;}
            var field=track.field;
            var online=new HashSet<UUID>();var pose=ship.subLevel.logicalPose();
            for(var player:level.players()){
                var listener=player.getUUID();online.add(listener);var position=listenerPosition(player);double distance=position.distance(center);
                if(distance>range){track.listeners.remove(listener);continue;}
                pose.transformPositionInverse(position);var point=new Point(position.x,position.y,position.z);var old=track.listeners.get(listener);long sounded=old==null?Long.MIN_VALUE/2:old.sounded;
                if(field!=null&&distance<=field.range()&&old!=null&&tick-old.tick<=2&&tick-sounded>=30&&ShockAcoustics.crossed(field,old.local,point)){
                    double radial=Math.clamp((distance-old.distance)/Math.max(.025,(tick-old.tick)*.05),-2000,2000);var response=SonicResponse.profile(field.size(),distance,field.range(),radial);if(response.gain()>.005){PacketDistributor.sendToPlayer(player,new SonicBoom(level.dimension().location(),center.x,center.y,center.z,(float)response.gain(),(float)Math.clamp(field.size(),.01,4096),(float)distance,(float)field.range(),(float)radial));sounded=tick;}
                }
                track.listeners.put(listener,new Listener(point,distance,tick,sounded));
            }track.listeners.keySet().retainAll(online);
        }
        TRACKS.entrySet().removeIf(e->{if(live.contains(e.getKey()))return false;if(e.getValue().pending!=null)e.getValue().pending.cancel(true);return true;});
    }

    private static Vector3d listenerPosition(ServerPlayer player){
        Vec3 eye=Sable.HELPER.projectOutOfSubLevel(player.level(),player.getEyePosition());
        return new Vector3d(eye.x,eye.y,eye.z);
    }
}
