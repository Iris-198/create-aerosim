// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroMode;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePostPhysicsTickEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Picks the simulation owners once per server tick and accounts for their whole physics substep. */
@EventBusSubscriber(modid = "aerodynamics")
public final class PhysicsLod {
    private static final int SIMULATION_LIMIT=4;
    private static final double RANGE_SQUARED=128*128;
    private static final int COOLDOWN_TICKS=20;
    private static final long SPIKE_LIMIT=5_000_000;
    // Keep room in the 2 ms aggregate budget for the ships running SIMPLE.
    private static final long SIMULATION_BUDGET=1_600_000;
    private static final long INITIAL_ESTIMATE=250_000;
    private static final long MAX_ADMISSION_ESTIMATE=1_000_000;
    private static final Map<UUID,Fallback> FALLBACKS=new HashMap<>();
    private static final Map<UUID,Cost> COSTS=new HashMap<>();
    private static Map<UUID,Budget> admitted=Map.of();
    private static long tick;

    private PhysicsLod() {}

    private record Candidate(UUID id,ServerLevel level,double distance) {}
    private static final class Cost {
        long nanos,lastStepTick;

        Cost(long tick) { lastStepTick=tick; }

        void recordStep(long tick,long elapsed) {
            nanos=Math.max(elapsed,nanos*7/8);
            lastStepTick=tick;
        }
    }

    record Cooldown(long elapsedNanos,long throughTick) {
        static Cooldown triggered(long tick,long elapsed) {
            return elapsed>SPIKE_LIMIT?new Cooldown(elapsed,tick+COOLDOWN_TICKS):null;
        }

        long remaining(long tick) {
            return tick>throughTick?0:Math.max(1,throughTick-tick);
        }
    }

    private record Fallback(Cooldown latest,long count) {}

    private static final class Budget {
        final ServerLevel level;
        final Cost cost;
        long elapsed;
        boolean cooling;
        Budget(ServerLevel level,Cost cost) { this.level=level;this.cost=cost; }
    }

    static AeroMode mode(UUID owner) {
        var budget=owner==null?null:admitted.get(owner);
        return budget==null||budget.cooling?AeroMode.SIMPLE:AeroMode.SIMULATION;
    }

    static String hudWarning(UUID owner) {
        var fallback=FALLBACKS.get(owner);
        return AeroHud.timeoutWarning(fallback==null?null:fallback.latest(),tick);
    }

    static long timeoutCount(UUID owner) {
        var fallback=FALLBACKS.get(owner);
        return fallback==null?0:fallback.count();
    }

    private static boolean cooling(UUID owner) {
        var fallback=FALLBACKS.get(owner);
        return fallback!=null&&fallback.latest().remaining(tick)>0;
    }

    static long admissionEstimate(long recentNanos) {
        return recentNanos==0?INITIAL_ESTIMATE:Math.min(MAX_ADMISSION_ESTIMATE,recentNanos);
    }

    static boolean fitsAdmission(long estimated,long candidate) {
        return estimated+candidate<=SIMULATION_BUDGET;
    }

    static void record(UUID owner,long started) {
        var budget=owner==null?null:admitted.get(owner);
        if (budget!=null&&!budget.cooling) budget.elapsed+=System.nanoTime()-started;
    }

    @SubscribeEvent
    public static void select(ServerTickEvent.Pre event) {
        tick++;
        FALLBACKS.keySet().removeIf(id->AeroRegistry.peek(id)==null);
        COSTS.values().removeIf(cost->tick-cost.lastStepTick>40);
        var candidates=new ArrayList<Candidate>();
        for (var ship : AeroRegistry.all()) {
            var sub=ship.subLevel;
            if (sub==null||sub.isRemoved()||ship.managedBy!=null||ship.geometry==null
                    ||ship.controller==null||ship.controller.isRemoved()||!ship.logic.aeroEnabled()
                    ||ship.controller.aeroMode()!=AeroMode.SIMULATION||cooling(sub.getUniqueId())) continue;
            UUID owner=BodyConstraints.activeOwner(sub);
            if (owner!=null&&!owner.equals(sub.getUniqueId())) continue;
            var level=sub.getLevel();
            var position=sub.logicalPose().position();
            double nearest=Double.POSITIVE_INFINITY;
            for (var player : level.players()) {
                double dx=player.getX()-position.x(),dy=player.getY()-position.y(),dz=player.getZ()-position.z();
                nearest=Math.min(nearest,dx*dx+dy*dy+dz*dz);
            }
            if (nearest<=RANGE_SQUARED) candidates.add(new Candidate(sub.getUniqueId(),level,nearest));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::distance).thenComparing(Candidate::id));
        var next=new HashMap<UUID,Budget>();
        long estimated=0;
        for(var candidate:candidates){
            if(next.size()==SIMULATION_LIMIT)break;
            var cost=COSTS.get(candidate.id());
            long expected=admissionEstimate(cost==null?0:cost.nanos);
            if(!fitsAdmission(estimated,expected))break;
            if(cost==null){
                cost=new Cost(tick);
                COSTS.put(candidate.id(),cost);
            }
            next.put(candidate.id(),new Budget(candidate.level(),cost));
            estimated+=expected;
        }
        admitted=next;
    }

    @SubscribeEvent
    public static void finish(ForgeSablePostPhysicsTickEvent event) {
        var level=event.getPhysicsSystem().getLevel();
        for (var entry : admitted.entrySet()) {
            var budget=entry.getValue();
            if (budget.level!=level||budget.cooling) continue;
            long elapsed=budget.elapsed;
            budget.elapsed=0;
            if(elapsed==0)continue;
            budget.cost.recordStep(tick,elapsed);
            var cooldown=Cooldown.triggered(tick,elapsed);
            if(cooldown!=null){
                budget.cooling=true;
                long count=timeoutCount(entry.getKey())+1;
                FALLBACKS.put(entry.getKey(),new Fallback(cooldown,count));
                Aerodynamics.LOGGER.warn("AeroSim ship {} exceeded the single-step threshold ({} ns vs {} ns), using SIMPLE for {} ticks ({} time(s))",
                    entry.getKey(),cooldown.elapsedNanos(),SPIKE_LIMIT,COOLDOWN_TICKS,count);
            }
        }
    }

    @SubscribeEvent
    public static void clear(ServerStoppedEvent event) {
        admitted=Map.of();
        FALLBACKS.clear();
        COSTS.clear();
        tick=0;
    }
}
