// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A bounded, read-only snapshot in wing-local coordinates, independent of the visor. */
final class WingPreviewPayload {
    static final int MAX_WING = 16_000;
    static final int MAX_CONTEXT = 8_000;
    static final int SOFT_CONTEXT = 8;

    private WingPreviewPayload() {}

    record Key(int menu, UUID token, UUID assembly, UUID wing, long revision, int serial) {
        private static Key read(FriendlyByteBuf buf) {
            return new Key(buf.readVarInt(), buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarInt());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(menu);
            buf.writeUUID(token);
            buf.writeUUID(assembly);
            buf.writeUUID(wing);
            buf.writeVarLong(revision);
            buf.writeVarInt(serial);
        }
    }

    record Request(Key key) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(id("wing_preview_request"));
        static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, p) -> p.key.write(buf), buf -> new Request(Key.read(buf)));
        @Override public Type<Request> type() { return TYPE; }
    }

    record Mesh(float[] vertices, byte[] flags) {
        static final Mesh EMPTY = new Mesh(new float[0], new byte[0]);

        private static Mesh read(FriendlyByteBuf buf, int max) {
            int count = buf.readVarInt();
            if (count < 0 || count > max || count * 37 > buf.readableBytes()) {
                throw new IllegalArgumentException("Invalid wing preview triangle count");
            }
            byte[] flags = new byte[count];
            buf.readBytes(flags);
            for (byte flag : flags) {
                if ((flag & ~(max == MAX_WING ? 7 : 15)) != 0) throw new IllegalArgumentException("Invalid preview face flags");
            }
            float[] points = new float[count * 9];
            for (int i = 0; i < points.length; i++) {
                points[i] = buf.readFloat();
                if (!Float.isFinite(points[i]) || Math.abs(points[i]) > 1_000_000) throw new IllegalArgumentException("Invalid preview vertex");
            }
            return new Mesh(points, flags);
        }

        private void write(FriendlyByteBuf buf, int max) {
            if (flags.length > max || vertices.length != flags.length * 9) throw new IllegalArgumentException("Invalid preview mesh");
            buf.writeVarInt(flags.length);
            buf.writeBytes(flags);
            for (float point : vertices) buf.writeFloat(point);
        }
    }

    record Scene(Key key, Mesh wing, Mesh context, float[] guides) implements CustomPacketPayload {
        static final int MAX_GUIDES = 4096;
        Scene(Key key, Mesh wing, Mesh context) { this(key, wing, context, new float[0]); }
        static final Type<Scene> TYPE = new Type<>(id("wing_preview_scene"));
        static final StreamCodec<FriendlyByteBuf, Scene> CODEC = StreamCodec.of((buf, p) -> {
            p.key.write(buf);
            p.wing.write(buf, MAX_WING);
            p.context.write(buf, MAX_CONTEXT);
            buf.writeVarInt(p.guides.length / 7);
            for (float value : p.guides) buf.writeFloat(value);
        }, buf -> {
            var key = Key.read(buf);
            var wing = Mesh.read(buf, MAX_WING);
            var context = Mesh.read(buf, MAX_CONTEXT);
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_GUIDES || count * 28 > buf.readableBytes()) throw new IllegalArgumentException("Invalid preview guides");
            float[] guides = new float[count * 7];
            for (int i = 0; i < guides.length; i++) {
                float value = buf.readFloat();
                if (!Float.isFinite(value) || Math.abs(value) > 1_000_000) throw new IllegalArgumentException("Invalid preview guide");
                guides[i] = value;
            }
            return new Scene(key, wing, context, guides);
        });
        @Override public Type<Scene> type() { return TYPE; }
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Aerodynamics.MODID, path);
    }
}
