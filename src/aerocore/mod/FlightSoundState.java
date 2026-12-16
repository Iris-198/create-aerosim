// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record FlightSoundState(ResourceLocation dimension, List<Source> sources) implements CustomPacketPayload {
    public static final int MAX_SOURCES = 16;

    public record Source(UUID id, int kind, double x, double y, double z, float vx, float vy, float vz,
                         float volume, float pitch, float range, float rpm, int blades) {
        public Source(UUID id, int kind, double x, double y, double z, float vx, float vy, float vz,
                      float volume, float pitch, float range) {
            this(id, kind, x, y, z, vx, vy, vz, volume, pitch, range, 0, 0);
        }

        public Source {
            if (kind < 0 || kind > 1 || !Double.isFinite(x + y + z)
                || !Float.isFinite(vx + vy + vz + volume + pitch + range + rpm)
                || volume < 0 || volume > 8 || pitch < .1 || pitch > 4 || range < 1 || range > 512
                || rpm < 0 || rpm > 100_000 || blades < 0 || blades > 1024)
                throw new IllegalArgumentException("Invalid flight sound source");
        }
    }

    public FlightSoundState {
        sources = List.copyOf(sources);
        if (sources.size() > MAX_SOURCES) throw new IllegalArgumentException("Flight sound cap");
    }

    public static final Type<FlightSoundState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("aerodynamics", "flight_sounds"));
    public static final StreamCodec<FriendlyByteBuf, FlightSoundState> CODEC = StreamCodec.of((buf, state) -> {
        buf.writeResourceLocation(state.dimension());
        buf.writeVarInt(state.sources().size());
        for (var s : state.sources()) {
            buf.writeUUID(s.id());
            buf.writeVarInt(s.kind());
            buf.writeDouble(s.x());
            buf.writeDouble(s.y());
            buf.writeDouble(s.z());
            buf.writeFloat(s.vx());
            buf.writeFloat(s.vy());
            buf.writeFloat(s.vz());
            buf.writeFloat(s.volume());
            buf.writeFloat(s.pitch());
            buf.writeFloat(s.range());
            if (s.kind() == 1) {
                buf.writeFloat(s.rpm());
                buf.writeVarInt(s.blades());
            }
        }
    }, buf -> {
        var dimension = buf.readResourceLocation();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_SOURCES) throw new IllegalArgumentException("Flight sound cap");
        var sources = new ArrayList<Source>(count);
        for (int i = 0; i < count; i++) {
            var id = buf.readUUID();
            int kind = buf.readVarInt();
            double x = buf.readDouble(), y = buf.readDouble(), z = buf.readDouble();
            float vx = buf.readFloat(), vy = buf.readFloat(), vz = buf.readFloat();
            float volume = buf.readFloat(), pitch = buf.readFloat(), range = buf.readFloat();
            float rpm = kind == 1 ? buf.readFloat() : 0;
            int blades = kind == 1 ? buf.readVarInt() : 0;
            sources.add(new Source(id, kind, x, y, z, vx, vy, vz, volume, pitch, range, rpm, blades));
        }
        return new FlightSoundState(dimension, sources);
    });

    @Override public Type<FlightSoundState> type() { return TYPE; }
}
