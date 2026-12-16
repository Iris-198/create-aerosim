// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Discovers aerodynamic sails even when Sable has no provider entry for their position. */
public final class SailCompatibility {
    private static final TagKey<Block> WINDMILL_SAILS =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("create", "windmill_sails"));
    private static final TagKey<Block> SYMMETRIC_SAILS =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("simulated", "symmetric_sails"));

    private SailCompatibility() {}

    public static boolean isProvider(BlockState state) {
        return state != null && state.getBlock() instanceof BlockSubLevelLiftProvider
                && !(state.getBlock() instanceof AeroControllerBlock);
    }

    static boolean isSail(BlockState state) {
        if (state == null || state.isAir() || state.getBlock() instanceof AeroControllerBlock) return false;
        if(FlapCompatibility.isIntegratedSail(state))return true;
        if (isProvider(state) || state.is(WINDMILL_SAILS) || state.is(SYMMETRIC_SAILS)) return true;
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return name.equals("sail") || name.endsWith("_sail") || name.equals("sail_frame") || name.endsWith("_sail_frame");
    }

    static boolean isSymmetricSail(BlockState state) {
        if (state == null) return false;
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return state.is(SYMMETRIC_SAILS) || name.endsWith("symmetric_sail") || name.endsWith("symmetrical_sail");
    }

    static Map<Long, LiftProviderContext> discover(Map<Long, BlockState> blocks, Collection<LiftProviderContext> providers) {
        var indexed = new TreeMap<Long, LiftProviderContext>();
        for (var provider : providers) {
            long key = provider.pos().asLong();
            if (isSail(blocks.get(key))) indexed.put(key, provider);
        }
        var result = new TreeMap<Long, LiftProviderContext>();
        for (var entry : blocks.entrySet()) {
            var state = entry.getValue();
            if (!isSail(state)) continue;
            long key = entry.getKey();
            var context = indexed.get(key);
            var direction = context != null && context.state() == state && directionAxis(context.dir()) >= 0
                    ? context.dir() : Vec3.atLowerCornerOf(normal(state).getNormal());
            result.put(key, new LiftProviderContext(BlockPos.of(key), state, direction));
        }
        return result;
    }

    static Direction normal(BlockState state) {
        if (isProvider(state)) {
            var normal = ((BlockSubLevelLiftProvider) state.getBlock()).sable$getNormal(state);
            if (normal != null) return normal;
        }
        for (var property : state.getProperties()) {
            var value = state.getValue(property);
            if (property.getName().equals("axis") && value instanceof Direction.Axis axis)
                return Direction.get(Direction.AxisDirection.POSITIVE, axis);
            if (value instanceof Direction direction
                    && (property.getName().equals("facing") || property.getName().equals("horizontal_facing"))) return direction;
        }
        return Direction.UP;
    }

    static int directionAxis(Vec3 normal) {
        double length = normal.length();
        if (!Double.isFinite(length) || length < 1e-9) return -1;
        if (Math.abs(normal.x) > .999 * length) return 0;
        if (Math.abs(normal.y) > .999 * length) return 1;
        return Math.abs(normal.z) > .999 * length ? 2 : -1;
    }

    // A disabled, recognised wing deliberately uses body aerodynamics. Unclaimed providers keep native forces.
    static final class Ownership {
        final List<SailWing> wings;
        private final Map<Long, SailWing> fixed = new HashMap<>();
        private final Map<Long, Map<KinematicContraption, SailWing>> moving = new HashMap<>();

        Ownership(List<SailWing> wings) {
            this.wings = wings;
            for (var wing : wings) {
                var parent = FlapCompatibility.parent(wing.contraption());
                if (parent != null && NativePropeller.owns(parent)) continue;
                for (long pos : wing.positions()) {
                    if (parent == null) fixed.put(pos, wing);
                    else moving.computeIfAbsent(pos, ignored -> new IdentityHashMap<>()).put(parent, wing);
                }
            }
        }

        SailWing find(LiftProviderContext context, boolean dynamic) {
            long pos = context.pos().asLong();
            if (!dynamic) return fixed.get(pos);
            var candidates = moving.get(pos);
            if (candidates == null) return null;
            for (var entry : candidates.entrySet()) {
                var parent = entry.getKey();
                if (parent.sable$isValid() && parent.sable$liftProviders().get(context.pos()) == context) {
                    return entry.getValue();
                }
            }
            return null;
        }
    }

    public static boolean suppress(BlockSubLevelLiftProvider provider, ServerSubLevel sub) {
        return false; // Calls without a position cannot establish ownership.
    }

    public static boolean suppress(BlockSubLevelLiftProvider provider, ServerSubLevel sub,
                                   LiftProviderContext context, boolean dynamic) {
        if (provider instanceof AeroControllerBlock || context == null) return false;
        var ship = AeroRegistry.peek(sub.getUniqueId());
        if (ship == null || ship.geometry == null || !ship.logic.aeroEnabled()
                || ship.sailMode != SailMode.AERODYNAMICS || ship.controller == null || ship.controller.isRemoved()) return false;
        var active = BodyConstraints.activeOwner(sub);
        var controller = ship.managedBy == null ? sub.getUniqueId() : ship.managedBy;
        if (active == null ? ship.managedBy != null : !active.equals(controller)) return false;
        var wings = ship.wings;
        var ownership = ship.sailOwnership;
        if (ownership == null || ownership.wings != wings) {
            ownership = new Ownership(wings);
            ship.sailOwnership = ownership;
        }
        if (!dynamic && ship.blocks.get(context.pos().asLong()) != context.state()) return false;
        var wing = ownership.find(context, dynamic);
        if (wing != null) return true;
        long pos=context.pos().asLong();
        if(!dynamic)return ship.occluded || ship.enclosedProviders.contains(pos);
        for(var entry:ship.enclosedMovingProviders.entrySet()){
            var parent=entry.getKey();
            if(entry.getValue().contains(pos) && parent.sable$isValid() && parent.sable$liftProviders().get(context.pos())==context)return true;
        }
        return false;
    }
}
