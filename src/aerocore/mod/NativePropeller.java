// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

public final class NativePropeller {
    private static final Map<BlockEntityPropeller, java.lang.ref.WeakReference<ControlledContraptionEntity>> ASSEMBLIES =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    // Native attach can complete before the Sable plot exposes the entity.
    private static final Map<ServerSubLevel, Map<BlockEntityPropeller, java.lang.ref.WeakReference<ControlledContraptionEntity>>>
        ATTACHED = new java.util.WeakHashMap<>();
    private NativePropeller() {}

    static boolean owns(KinematicContraption contraption) {
        if (contraption == null) return false;
        if (type(contraption.getClass())) return true;
        var owner = FlapCompatibility.controller(contraption);
        return owner != null && type(owner.getClass());
    }

    static Vector3d rotationAxis(Direction.Axis axis, Direction fallback) {
        return RotorWingPlan.shaft(Direction.fromAxisAndDirection(axis == null ? fallback.getAxis() : axis,
            Direction.AxisDirection.POSITIVE));
    }

    static ControlledContraptionEntity assembly(BlockEntityPropeller bearing) {
        if (bearing instanceof com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity mechanical) {
            var entity = mechanical.getMovedContraption();
            if (entity != null && entity.isAlive() && entity.getContraption() != null) return entity;
            return null;
        }
        var previous = ASSEMBLIES.get(bearing);
        var moved = previous == null ? null : previous.get();
        return moved != null && hasBearing(moved, bearing) ? moved : null;
    }

    static void rememberAssembly(BlockEntityPropeller bearing, ControlledContraptionEntity moved) {
        ASSEMBLIES.put(bearing, new java.lang.ref.WeakReference<>(moved));
    }

    public static void assemblyChanged(Object owner) {
        if (!(owner instanceof BlockEntity block) || !(owner instanceof BlockEntityPropeller bearing)
                || block.getLevel() == null || block.getLevel().isClientSide()
                || !(Sable.HELPER.getContaining(block.getLevel(), block.getBlockPos()) instanceof ServerSubLevel sub)) return;
        var entries = ATTACHED.computeIfAbsent(sub, ignored -> new java.util.WeakHashMap<>());
        var old = entries.remove(bearing);
        var moved = assembly(bearing);
        if (moved != null) entries.put(bearing, new java.lang.ref.WeakReference<>(moved));
        var ship = AeroRegistry.peek(sub.getUniqueId());
        if ((old == null ? null : old.get()) == moved || ship == null
                || !ship.logic.aeroEnabled() && !ship.fitRequested) return;
        RigidIslands.topologyChanged(ship);
    }

    static Map<ControlledContraptionEntity, BlockEntityPropeller> activeRotors(ServerSubLevel sub) {
        var result = new java.util.IdentityHashMap<ControlledContraptionEntity, BlockEntityPropeller>();
        for (var moving : sub.getPlot().getContraptions()) {
            if (moving instanceof ControlledContraptionEntity entity && owns(moving)) {
                var bearing = bearing(moving);
                if (bearing != null && entity == assembly(bearing)) result.put(entity, bearing);
            }
        }
        var entries = ATTACHED.get(sub);
        if (entries != null) entries.entrySet().removeIf(entry -> {
            var entity = entry.getValue().get();
            if (entity == null || entity != assembly(entry.getKey())) return true;
            result.put(entity, entry.getKey());
            return false;
        });
        return result;
    }

    static boolean hasBearing(ControlledContraptionEntity moved, BlockEntityPropeller bearing) {
        if (!moved.isAlive() || moved.getContraption() == null) return false;
        return FlapCompatibility.call(moved, "getBearingEntity") == bearing
            || (Object) moved instanceof KinematicContraption motion && FlapCompatibility.controller(motion) == bearing;
    }

    private static boolean type(Class<?> type) {
        for (var current = type; current != null; current = current.getSuperclass()) {
            if (current.getName().startsWith("dev.eriksonn.aeronautics.content.blocks.propeller.")) return true;
        }
        return false;
    }

    static Map<Long, BlockState> blocks(ControlledContraptionEntity entity) {
        var result = new TreeMap<Long, BlockState>();
        if (entity.getContraption() != null) {
            entity.getContraption().getBlocks().forEach((pos, info) -> {
                if (!info.state().isAir()) result.put(pos.asLong(), info.state());
            });
        }
        return result;
    }

    static Map<Long, LiftProviderContext> sails(KinematicContraption contraption, Map<Long, BlockState> blocks) {
        return sails(bearing(contraption), blocks, contraption.sable$liftProviders().values());
    }

    static BlockEntityPropeller bearing(KinematicContraption contraption) {
        var bearing = FlapCompatibility.call(contraption, "getBearingEntity");
        if (!(bearing instanceof BlockEntityPropeller)) bearing = FlapCompatibility.controller(contraption);
        return bearing instanceof BlockEntityPropeller propeller ? propeller : null;
    }

    static Map<Long, LiftProviderContext> sails(Object bearing, Map<Long, BlockState> blocks,
                                               Collection<LiftProviderContext> providers) {
        var discovered = SailCompatibility.discover(blocks, providers);
        var reported = FlapCompatibility.field(bearing, "sailPositions");
        if (!(bearing instanceof BlockEntityPropeller propeller) || !(reported instanceof Collection<?> positions)
                || positions.isEmpty()) return discovered;
        var result = new TreeMap<Long, LiftProviderContext>(discovered);
        for (Object value : positions) {
            if (!(value instanceof BlockPos pos)) continue;
            long key = pos.asLong();
            BlockState state = blocks.get(key);
            if (state == null) continue;
            var context = discovered.get(key);
            // Copycat sail material may be counted by Aeronautics without a Sable lift provider.
            result.put(key, context != null ? context : new LiftProviderContext(pos.immutable(), state,
                Vec3.atLowerCornerOf(propeller.getBlockDirection().getNormal())));
        }
        return result;
    }
}
