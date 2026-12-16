// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.PacketDistributor;

public record PitchControllerPreview(int menuId, Status status, RotorWingPlan.View plan, WingPreviewPayload.Mesh context)
        implements CustomPacketPayload {
    public enum Status { UNBOUND, UNLOADED, UNASSEMBLED, UNRECOGNIZED, READY }
    public static final Type<PitchControllerPreview> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath("aerodynamics", "pitch_controller_preview"));
    private static final UUID EXAMPLE_ID = new UUID(0, 0);
    private static final PitchControllerPreview EXAMPLE = schematic(0, Status.UNBOUND, Direction.UP);

    public static final StreamCodec<RegistryFriendlyByteBuf, PitchControllerPreview> CODEC = StreamCodec.of(
        (buffer, packet) -> {
            buffer.writeVarInt(packet.menuId());
            buffer.writeEnum(packet.status());
            packet.plan().write(buffer);
            var vertices = packet.context().vertices();
            buffer.writeVarInt(vertices.length / 9);
            for (float vertex : vertices) buffer.writeFloat(vertex);
        }, buffer -> new PitchControllerPreview(buffer.readVarInt(), buffer.readEnum(Status.class),
            RotorWingPlan.View.read(buffer), readContext(buffer)));

    @Override public Type<PitchControllerPreview> type() { return TYPE; }

    private static WingPreviewPayload.Mesh readContext(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > WingPreviewPayload.MAX_CONTEXT) throw new IllegalArgumentException("Rotor context size");
        float[] vertices = new float[count * 9];
        for (int i = 0; i < vertices.length; i++) {
            float value = buffer.readFloat();
            if (!Float.isFinite(value) || Math.abs(value) > 4096) throw new IllegalArgumentException("Rotor context vertex");
            vertices[i] = value;
        }
        return new WingPreviewPayload.Mesh(vertices, new byte[count]);
    }

    static PitchControllerPreview example() { return EXAMPLE; }

    static PitchControllerPreview schematic(int menu, Status status, Direction direction) {
        List<Float> hub = new ArrayList<>();
        emitBox(hub, new AABB(.15, .15, .15, .85, .85, .85));
        return new PitchControllerPreview(menu, status, RotorWingPlan.example(direction).view, mesh(hub));
    }

    static void update(ServerPlayer player, PitchControllerMenu menu, boolean requested) {
        if (!menu.pollPreview(player, requested)) return;
        var controller = menu.controller();
        var bearing = PitchControllerBlockEntity.findBearing(controller.getLevel(), controller);
        var direction = bearing == null ? Direction.UP : bearing.getBlockDirection();
        if (bearing == null) {
            send(player, menu, direction, schematic(menu.containerId,
                controller.boundBearing() == null ? Status.UNBOUND : Status.UNLOADED, direction), requested);
            return;
        }
        var entity = NativePropeller.assembly(bearing);
        if (entity == null) {
            for (var candidate : player.serverLevel().getAllEntities()) {
                if (candidate instanceof com.simibubi.create.content.contraptions.ControlledContraptionEntity moved
                        && NativePropeller.hasBearing(moved, bearing)) {
                    NativePropeller.rememberAssembly(bearing, moved);
                    entity = moved;
                    break;
                }
            }
        }
        if (entity == null) {
            send(player, menu, direction, schematic(menu.containerId, Status.UNASSEMBLED, direction), requested);
            return;
        }
        var plan = RotorWingPlan.of(bearing, entity);
        if (plan.view.empty()) {
            send(player, menu, direction, schematic(menu.containerId, Status.UNRECOGNIZED, direction), requested);
            return;
        }
        var key = new Assembly(entity.getUUID(), plan, entity.getContraption().getBlocks().hashCode());
        if (menu.hasPreview(key, Status.READY)) {
            if (requested) PacketDistributor.sendToPlayer(player, menu.previewPacket());
            return;
        }
        var blocks = NativePropeller.blocks(entity);
        var sails = new java.util.HashSet<Long>();
        for (var blade : plan.blades) sails.addAll(blade.positions());
        send(player, menu, key, new PitchControllerPreview(menu.containerId, Status.READY, plan.view, context(blocks, sails)), requested);
    }

    private record Assembly(UUID id, RotorWingPlan plan, int blocks) {}

    private static void send(ServerPlayer player, PitchControllerMenu menu, Object key, PitchControllerPreview packet,
                             boolean requested) {
        if (!menu.hasPreview(key, packet.status())) {
            menu.recordPreview(key, packet);
            PacketDistributor.sendToPlayer(player, packet);
        } else if (requested) PacketDistributor.sendToPlayer(player, menu.previewPacket());
    }

    WingPreviewPayload.Scene scene(float angle) {
        var vertices = plan.vertices(angle);
        // The camera takes its bounds from the highlighted layer. Include context extents without drawing new faces.
        if (context.vertices().length > 0) {
            int cursor = vertices.length;
            vertices = java.util.Arrays.copyOf(vertices, cursor + 18);
            for (boolean max : new boolean[]{false, true}) {
                float[] point = max ? new float[]{-4096, -4096, -4096} : new float[]{4096, 4096, 4096};
                for (int i = 0; i < context.vertices().length; i++) {
                    int axis = i % 3;
                    float value = context.vertices()[i];
                    point[axis] = max ? Math.max(point[axis], value) : Math.min(point[axis], value);
                }
                for (int i = 0; i < 9; i++) vertices[cursor++] = point[i % 3];
            }
        }
        var key = new WingPreviewPayload.Key(menuId, EXAMPLE_ID, EXAMPLE_ID, EXAMPLE_ID, 0, 0);
        return new WingPreviewPayload.Scene(key, new WingPreviewPayload.Mesh(vertices, new byte[vertices.length / 9]),
            context, new float[0]);
    }

    static WingPreviewPayload.Mesh context(Map<Long, BlockState> blocks, Set<Long> sails) {
        var body = new ArrayList<Float>();
        BlockGetter local = new BlockGetter() {
            @Override public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos.asLong(), Blocks.AIR.defaultBlockState()); }
            @Override public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
            @Override public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos pos) { return null; }
            @Override public int getHeight() { return 2048; }
            @Override public int getMinBuildHeight() { return -1024; }
        };
        for (var entry : blocks.entrySet()) {
            if (sails.contains(entry.getKey())) continue;
            var pos = BlockPos.of(entry.getKey());
            List<AABB> boxes;
            try {
                boxes = entry.getValue().getShape(local, pos).toAabbs();
            } catch (RuntimeException ignored) {
                boxes = List.of();
            }
            if (boxes.isEmpty()) boxes = List.of(new AABB(0, 0, 0, 1, 1, 1));
            for (var box : boxes) {
                if (body.size() + 108 > WingPreviewPayload.MAX_CONTEXT * 9) return mesh(body);
                emitBox(body, box.move(pos));
            }
        }
        return mesh(body);
    }

    private static void emitBox(List<Float> out, AABB box) {
        var lo = new double[]{box.minX, box.minY, box.minZ};
        var hi = new double[]{box.maxX, box.maxY, box.maxZ};
        for (var side : Direction.values()) {
            int axis = side.getAxis().ordinal();
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            boolean positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            for (int vertex : positive ? new int[]{0, 1, 3, 0, 3, 2} : new int[]{0, 3, 1, 0, 2, 3}) {
                var p = lo.clone();
                p[axis] = positive ? hi[axis] : lo[axis];
                if ((vertex & 1) != 0) p[u] = hi[u];
                if ((vertex & 2) != 0) p[v] = hi[v];
                for (double component : p) out.add((float) component);
            }
        }
    }

    private static WingPreviewPayload.Mesh mesh(List<Float> source) {
        float[] vertices = new float[source.size()];
        for (int i = 0; i < vertices.length; i++) vertices[i] = source.get(i);
        return new WingPreviewPayload.Mesh(vertices, new byte[vertices.length / 9]);
    }
}
