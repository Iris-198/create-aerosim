// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.content.equipment.wrench.WrenchItem;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = "aerodynamics", bus = Bus.GAME)
public final class PitchControllerBindings {
    private static final int RADIUS = 32;
    private static final Map<UUID, Selection> SELECTIONS = new ConcurrentHashMap<>();
    private static final Map<BearingKey, Set<PitchControllerBlockEntity>> BINDINGS = new ConcurrentHashMap<>();
    private static final Map<IdentityKey, Set<PitchControllerBlockEntity>> IDENTITIES = new ConcurrentHashMap<>();
    private static final Map<IdentityKey, java.lang.ref.WeakReference<BlockEntity>> BEARINGS = new ConcurrentHashMap<>();
    private static final String BEARING_ID = "AerosimPitchBearingId";
    private record Selection(ServerLevel level, BlockPos controller) {}
    private record BearingKey(ServerLevel level, BlockPos bearing) {}
    private record IdentityKey(ServerLevel level, UUID bearing) {}

    private PitchControllerBindings() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void wrench(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !(event.getItemStack().getItem() instanceof WrenchItem)
                || !(event.getEntity() instanceof ServerPlayer player)) return;
        var level = player.serverLevel();
        BlockPos clicked = event.getPos().immutable();
        BlockEntity target = level.getBlockEntity(clicked);
        UUID id = player.getUUID();
        if (target instanceof PitchControllerBlockEntity controller) {
            if (player.isShiftKeyDown()) {
                controller.bindBearing(null, null);
                SELECTIONS.remove(id);
                send(player, false, clicked, null, List.of());
                player.displayClientMessage(Component.literal("已解除螺旋桨轴承绑定"), true);
            } else {
                SELECTIONS.put(id, new Selection(level, clicked));
                var candidates = nearbyBearings(level, player.position(), controller);
                send(player, true, clicked, controller.boundBearing(), candidates);
                player.displayClientMessage(Component.literal(candidates.stream().noneMatch(PitchControllerBindingState.Candidate::available) ? "附近没有可绑定的螺旋桨轴承"
                    : "绑定模式 · 右键高亮轴承"), true);
            }
            consume(event);
            return;
        }

        var selection = SELECTIONS.get(id);
        if (selection == null) return;
        if (selection.level() != level || distance(level, player.position(), selection.controller()) > RADIUS * RADIUS) {
            SELECTIONS.remove(id);
            send(player, false, null, null, List.of());
            return;
        }
        if (!(level.getBlockEntity(selection.controller()) instanceof PitchControllerBlockEntity controller)
                || controller.isRemoved()) {
            SELECTIONS.remove(id);
            send(player, false, null, null, List.of());
            return;
        }
        if (bearing(target) == null) {
            player.displayClientMessage(Component.literal("无法绑定 · 目标不是可用的螺旋桨轴承"), true);
            return;
        }
        if (distance(level, player.position(), clicked) > RADIUS * RADIUS) {
            player.displayClientMessage(Component.literal("无法绑定 · 轴承超出绑定范围"), true);
            consume(event);
            return;
        }
        if (!assign(level, target, controller)) {
            send(player, true, selection.controller(), controller.boundBearing(), nearbyBearings(level, player.position(), controller));
            player.displayClientMessage(Component.literal("无法绑定 · 原控制器正在接管桨距或未加载"), true);
            consume(event);
            return;
        }
        SELECTIONS.remove(id);
        send(player, false, selection.controller(), clicked, List.of());
        player.displayClientMessage(Component.literal("已绑定螺旋桨轴承"), true);
        consume(event);
    }

    static BlockEntityPropeller bearing(BlockEntity entity) {
        return entity instanceof MechanicalBearingBlockEntity && entity instanceof BlockEntityPropeller propeller
            && !entity.isRemoved() ? propeller : null;
    }

    static PitchControllerBlockEntity explicitOwner(ServerLevel level, BlockEntity bearing) {
        var atPosition = BINDINGS.getOrDefault(new BearingKey(level, bearing.getBlockPos()), Set.of());
        UUID id = identity(bearing, false);
        UUID reserved = id == null ? null : PitchBearingClaims.get(level).owner(id);
        var owner = firstMatchingOwner(atPosition, bearing, reserved, null);
        if (id == null) return owner;
        var byIdentity = IDENTITIES.getOrDefault(new IdentityKey(level, id), Set.of());
        return firstMatchingOwner(byIdentity, bearing, reserved, owner);
    }

    static UUID reservation(ServerLevel level, BlockEntity bearing) {
        UUID id = identity(bearing, false);
        return id == null ? null : PitchBearingClaims.get(level).owner(id);
    }

    static boolean canBind(ServerLevel level, BlockEntity bearing, PitchControllerBlockEntity controller) {
        UUID reserved = reservation(level, bearing);
        if (reserved != null) return reserved.equals(controller.bindingId());
        var owner = explicitOwner(level, bearing);
        return owner == null || owner == controller;
    }

    private static PitchControllerBlockEntity inactiveOwner(ServerLevel level, BlockEntity entity) {
        var owner = explicitOwner(level, entity);
        return owner != null && !owner.canDrive(bearing(entity)) ? owner : null;
    }

    private static boolean assign(ServerLevel level, BlockEntity entity, PitchControllerBlockEntity controller) {
        if (canBind(level, entity, controller)) {
            return controller.bindBearing(entity.getBlockPos(), identity(entity, true));
        }
        var previous = inactiveOwner(level, entity);
        if (previous == null) return false;
        UUID id = identity(entity, true);
        if (!PitchBearingClaims.get(level).transfer(id, previous.bindingId(), controller.bindingId())) return false;
        previous.bindBearing(null, null);
        return controller.bindBearing(entity.getBlockPos(), id);
    }

    // Prefer a persisted reservation. For legacy claims still awaiting migration, use a stable positional tie break.
    private static PitchControllerBlockEntity firstMatchingOwner(Set<PitchControllerBlockEntity> indexed,
            BlockEntity bearing, UUID reserved, PitchControllerBlockEntity owner) {
        for (var controller : indexed) {
            if (!controller.isRemoved() && controller.matchesBinding(bearing)
                    && (reserved == null || reserved.equals(controller.bindingId()))
                    && (owner == null || controller.getBlockPos().compareTo(owner.getBlockPos()) < 0)) owner = controller;
        }
        return owner;
    }

    static void updateBinding(ServerLevel level, PitchControllerBlockEntity controller, BlockPos previous, BlockPos next,
                              UUID previousId, UUID nextId) {
        update(BINDINGS, controller, previous == null ? null : new BearingKey(level, previous),
            next == null ? null : new BearingKey(level, next));
        update(IDENTITIES, controller, previousId == null ? null : new IdentityKey(level, previousId),
            nextId == null ? null : new IdentityKey(level, nextId));
    }

    private static <K> void update(Map<K, Set<PitchControllerBlockEntity>> index, PitchControllerBlockEntity controller,
                                  K previous, K next) {
        if (previous != null) index.computeIfPresent(previous, (key, current) -> {
            var updated = new HashSet<>(current);
            updated.remove(controller);
            return updated.isEmpty() ? null : Set.copyOf(updated);
        });
        if (next != null) index.compute(next, (key, current) -> {
            var updated = new HashSet<>(current == null ? Set.<PitchControllerBlockEntity>of() : current);
            updated.add(controller);
            return Set.copyOf(updated);
        });
    }

    static UUID identity(BlockEntity entity, boolean create) {
        var tag = entity.getPersistentData();
        if (tag.hasUUID(BEARING_ID)) return tag.getUUID(BEARING_ID);
        if (!create) return null;
        UUID id = UUID.randomUUID();
        tag.putUUID(BEARING_ID, id);
        entity.setChanged();
        observe(entity);
        return id;
    }

    public static void observe(BlockEntity entity) {
        if (!(entity.getLevel() instanceof ServerLevel level) || bearing(entity) == null) return;
        UUID id = identity(entity, false);
        if (id == null) return;
        var key = new IdentityKey(level, id);
        var previous = BEARINGS.get(key);
        if (previous == null || previous.get() != entity) BEARINGS.put(key, new java.lang.ref.WeakReference<>(entity));
    }

    static BlockEntityPropeller resolve(ServerLevel level, UUID id) {
        if (id == null) return null;
        var key = new IdentityKey(level, id);
        var reference = BEARINGS.get(key);
        if (reference == null) return null;
        var entity = reference.get();
        if (entity == null || entity.isRemoved()) {
            BEARINGS.remove(key, reference);
            return null;
        }
        return bearing(entity);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        SELECTIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent public static void dimensionChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        SELECTIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            BINDINGS.keySet().removeIf(key -> key.level() == level);
            IDENTITIES.keySet().removeIf(key -> key.level() == level);
            BEARINGS.keySet().removeIf(key -> key.level() == level);
            SELECTIONS.values().removeIf(selection -> selection.level() == level);
        }
    }

    private static List<PitchControllerBindingState.Candidate> nearbyBearings(ServerLevel level, Vec3 playerPosition,
            PitchControllerBlockEntity controller) {
        Vec3 origin = Sable.HELPER.projectOutOfSubLevel(level, playerPosition);
        var bounds = new BoundingBox3d(origin.x - RADIUS, origin.y - RADIUS, origin.z - RADIUS,
            origin.x + RADIUS, origin.y + RADIUS, origin.z + RADIUS);
        Set<BlockPos> found = new HashSet<>();
        var min = BlockPos.containing(origin.x - RADIUS, origin.y, origin.z - RADIUS);
        var max = BlockPos.containing(origin.x + RADIUS, origin.y, origin.z + RADIUS);
        for (int x = SectionPos.blockToSectionCoord(min.getX()); x <= SectionPos.blockToSectionCoord(max.getX()); x++) {
            for (int z = SectionPos.blockToSectionCoord(min.getZ()); z <= SectionPos.blockToSectionCoord(max.getZ()); z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk != null) collect(chunk, found);
            }
        }
        for (var sub : Sable.HELPER.getAllIntersecting(level, bounds)) {
            for (var chunk : sub.getPlot().getLoadedChunks()) collect(chunk.getChunk(), found);
        }
        return found.stream().filter(pos -> distance(level, playerPosition, pos) <= RADIUS * RADIUS)
            .sorted(Comparator.<BlockPos>comparingDouble(pos -> distance(level, playerPosition, pos)).thenComparing(BlockPos::compareTo))
            .limit(PitchControllerBindingState.MAX_CANDIDATES)
            .map(pos -> {
                var entity = level.getBlockEntity(pos);
                return new PitchControllerBindingState.Candidate(pos, bearing(entity) != null
                    && (canBind(level, entity, controller) || inactiveOwner(level, entity) != null));
            }).toList();
    }

    private static void collect(LevelChunk chunk, Set<BlockPos> result) {
        for (BlockEntity entity : chunk.getBlockEntities().values()) {
            if (bearing(entity) != null) result.add(entity.getBlockPos().immutable());
        }
    }

    private static double distance(ServerLevel level, Vec3 origin, BlockPos pos) {
        return Sable.HELPER.distanceSquaredWithSubLevels(level, origin, Vec3.atCenterOf(pos));
    }

    private static void send(ServerPlayer player, boolean active, BlockPos controller, BlockPos bound,
            List<PitchControllerBindingState.Candidate> candidates) {
        PacketDistributor.sendToPlayer(player, new PitchControllerBindingState(active, controller, bound, candidates));
    }

    private static void consume(PlayerInteractEvent.RightClickBlock event) {
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}
