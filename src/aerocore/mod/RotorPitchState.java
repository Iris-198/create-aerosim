// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = "aerodynamics")
public record RotorPitchState(ResourceLocation dimension, List<Rotor> rotors) implements CustomPacketPayload {
    private static final int MAX = 8;
    private static final Map<UUID, Map<UUID, RotorWingPlan.View>> SENT = new HashMap<>();
    private record Observation(ServerSubLevel sub, Vec3 hub, Rotor rotor) {}
    public record Rotor(UUID id, int entityId, float angle, RotorWingPlan.View plan) {}

    public static final Type<RotorPitchState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("aerodynamics", "rotor_pitch_pose"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RotorPitchState> CODEC = StreamCodec.of((buffer, packet) -> {
        buffer.writeResourceLocation(packet.dimension());
        buffer.writeVarInt(packet.rotors().size());
        for (var rotor : packet.rotors()) {
            buffer.writeUUID(rotor.id());
            buffer.writeVarInt(rotor.entityId());
            buffer.writeFloat(rotor.angle());
            buffer.writeBoolean(rotor.plan() != null);
            if (rotor.plan() != null) rotor.plan().write(buffer);
        }
    }, buffer -> {
        var dimension = buffer.readResourceLocation();
        int size = buffer.readVarInt();
        if (size < 0 || size > MAX) throw new IllegalArgumentException("Rotor pose count");
        List<Rotor> rotors = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            var id = buffer.readUUID();
            int entityId = buffer.readVarInt();
            float angle = buffer.readFloat();
            if (!Float.isFinite(angle) || Math.abs(angle) > 45) throw new IllegalArgumentException("Rotor pitch angle");
            var plan = buffer.readBoolean() ? RotorWingPlan.View.read(buffer) : null;
            rotors.add(new Rotor(id, entityId, angle, plan));
        }
        return new RotorPitchState(dimension, List.copyOf(rotors));
    });

    @Override public Type<RotorPitchState> type() { return TYPE; }

    private static Observation observe(BlockEntityPropeller bearing, ControlledContraptionEntity entity, ServerSubLevel sub) {
        var plan = RotorWingPlan.of(bearing, entity);
        if (plan.view.empty()) return null;
        var level = sub.getLevel();
        var center = Sable.HELPER.projectOutOfSubLevel(level, bearing.getBlockPos().getCenter());
        float angle = (float) BearingCollective.read(bearing);
        return new Observation(sub, center, new Rotor(entity.getUUID(), entity.getId(), angle, plan.view));
    }

    public static boolean usesRotorSkin(KinematicContraption moving) {
        return NativePropeller.owns(moving);
    }

    static boolean visibleTo(boolean goggles, boolean skin) {
        return goggles && skin;
    }

    @SubscribeEvent
    public static void send(ServerTickEvent.Post event) {
        var server = event.getServer();
        if ((server.getTickCount() & 1) != 0) return;
        var observations = new ArrayList<Observation>();
        for (var ship : AeroRegistry.all()) {
            var sub = ship.subLevel;
            if (sub == null || sub.isRemoved() || sub.getLevel().getServer() != server
                    || NativeRotorForces.aerodynamicController(sub) == null) continue;
            for (var entry : NativePropeller.activeRotors(sub).entrySet()) {
                var rotor = observe(entry.getValue(), entry.getKey(), sub);
                if (rotor != null) observations.add(rotor);
            }
        }
        SENT.keySet().retainAll(server.getPlayerList().getPlayers().stream().map(p -> p.getUUID()).toList());
        boolean refresh = server.getTickCount() % 40 == 0;
        for (var player : server.getPlayerList().getPlayers()) {
            var level = player.serverLevel();
            var listener = Sable.HELPER.projectOutOfSubLevel(level, player.position());
            var worn = AeroGogglesItem.worn(player);
            var nearby = !visibleTo(AeroGogglesItem.isEnabled(player), AeroGogglesItem.flag(worn, "SkinVisible", true))
                ? List.<Rotor>of() : observations.stream().filter(value -> value.sub().getLevel() == level
                && value.hub().distanceToSqr(listener) < 128 * 128)
                .sorted(Comparator.comparingDouble(value -> value.hub().distanceToSqr(listener)))
                .map(Observation::rotor).limit(MAX).toList();
            var previous = SENT.getOrDefault(player.getUUID(), Map.of());
            if (nearby.isEmpty() && previous.isEmpty()) continue;
            var latest = new HashMap<UUID, RotorWingPlan.View>();
            var payload = new ArrayList<Rotor>(nearby.size());
            for (var rotor : nearby) {
                latest.put(rotor.id(), rotor.plan());
                var plan = refresh || previous.get(rotor.id()) != rotor.plan() ? rotor.plan() : null;
                payload.add(new Rotor(rotor.id(), rotor.entityId(), rotor.angle(), plan));
            }
            if (latest.isEmpty()) SENT.remove(player.getUUID());
            else SENT.put(player.getUUID(), latest);
            PacketDistributor.sendToPlayer(player, new RotorPitchState(level.dimension().location(), payload));
        }
    }
}
