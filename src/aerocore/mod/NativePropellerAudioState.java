// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

/** Recent rotor speed and optional force samples for nearby listeners. */
public record NativePropellerAudioState(long serverTick, List<Rotor> rotors) implements CustomPacketPayload {
    public static final int MAX_ROTORS = 8;
    public static final int MAX_SEGMENTS = 24;
    public record Segment(double angleOfAttack, double localSpeed, double load) {}
    public record Rotor(UUID ship, BlockPos position, double rpm, double phase, double radius,
                        int bladeCount, List<Segment> segments) {
        public Rotor { segments = List.copyOf(segments); }
    }

    public static final Type<NativePropellerAudioState> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath("aerodynamics", "native_propeller_audio"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NativePropellerAudioState> CODEC = StreamCodec.of(
        (buffer, state) -> {
            buffer.writeLong(state.serverTick());
            buffer.writeVarInt(state.rotors().size());
            for (Rotor rotor : state.rotors()) {
                buffer.writeUUID(rotor.ship());
                buffer.writeBlockPos(rotor.position());
                buffer.writeDouble(rotor.rpm()); buffer.writeDouble(rotor.phase()); buffer.writeDouble(rotor.radius());
                buffer.writeVarInt(rotor.bladeCount()); buffer.writeVarInt(rotor.segments().size());
                for (Segment segment : rotor.segments()) {
                    buffer.writeFloat((float)segment.angleOfAttack()); buffer.writeFloat((float)segment.localSpeed()); buffer.writeFloat((float)segment.load());
                }
            }
        }, buffer -> {
            long tick = buffer.readLong();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_ROTORS) throw new IllegalArgumentException("rotor audio cap");
            List<Rotor> rotors = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                UUID ship = buffer.readUUID(); BlockPos pos = buffer.readBlockPos();
                double rpm = buffer.readDouble(), phase = buffer.readDouble(), radius = buffer.readDouble();
                int blades = buffer.readVarInt(), segmentsCount = buffer.readVarInt();
                if (segmentsCount < 0 || segmentsCount > MAX_SEGMENTS) throw new IllegalArgumentException("blade audio cap");
                List<Segment> segments = new ArrayList<>(segmentsCount);
                for (int segment = 0; segment < segmentsCount; segment++)
                    segments.add(new Segment(buffer.readFloat(), buffer.readFloat(), buffer.readFloat()));
                rotors.add(new Rotor(ship, pos, rpm, phase, radius, blades, segments));
            }
            return new NativePropellerAudioState(tick, rotors);
        });

    public NativePropellerAudioState {
        rotors = List.copyOf(rotors);
        if (rotors.size() > MAX_ROTORS) throw new IllegalArgumentException("rotor audio cap");
    }

    @Override public Type<NativePropellerAudioState> type() { return TYPE; }

    static void sendNearby(net.minecraft.server.level.ServerPlayer player, long tick,
                           List<NativeRotorForces.AudioSnapshot> rotors) {
        var visible = new ArrayList<NativeRotorForces.AudioSnapshot>();
        for (var snapshot : rotors) {
            if (!snapshot.dimension().equals(player.serverLevel().dimension().location())) continue;
            if (player.distanceToSqr(snapshot.hub().x, snapshot.hub().y, snapshot.hub().z) > 128 * 128) continue;
            visible.add(snapshot);
        }
        visible.sort(java.util.Comparator.comparingDouble(snapshot ->
            player.distanceToSqr(snapshot.hub().x, snapshot.hub().y, snapshot.hub().z)));
        var nearby = new ArrayList<Rotor>(Math.min(MAX_ROTORS, visible.size()));
        for (int i = 0; i < Math.min(MAX_ROTORS, visible.size()); i++) nearby.add(visible.get(i).rotor());
        PacketDistributor.sendToPlayer(player, new NativePropellerAudioState(tick, nearby));
    }
}
