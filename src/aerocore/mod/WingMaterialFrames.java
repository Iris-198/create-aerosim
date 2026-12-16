// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

final class WingMaterialFrames {
    static final int MAX_FRAMES = 48;
    private WingMaterialFrames() {}

    record Frame(UUID ship, double[] pose, long[] candidates, long[] selected) {}

    record State(UUID token, List<Frame> frames) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(id("wing_material_frames"));
        static final StreamCodec<FriendlyByteBuf,State> CODEC = StreamCodec.of((buf,packet) -> {
            buf.writeUUID(packet.token);
            buf.writeVarInt(packet.frames.size());
            for (var frame : packet.frames) {
                buf.writeUUID(frame.ship);
                for (double part : frame.pose) buf.writeDouble(part);
                buf.writeLongArray(frame.candidates);
                buf.writeLongArray(frame.selected);
            }
        }, buf -> {
            UUID token = buf.readUUID();
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_FRAMES) throw new IllegalArgumentException("Invalid material frame count");
            var frames = new ArrayList<Frame>(count);
            int remaining = WingMaterialFrontier.LIMIT;
            for (int i = 0; i < count; i++) {
                UUID ship = buf.readUUID();
                double[] pose = new double[13];
                for (int j = 0; j < pose.length; j++) {
                    pose[j] = buf.readDouble();
                    if (!Double.isFinite(pose[j])) throw new IllegalArgumentException("Invalid material frame pose");
                }
                long[] candidates = readPositions(buf, remaining);
                remaining -= candidates.length;
                frames.add(new Frame(ship,pose,candidates,readPositions(buf,candidates.length)));
            }
            return new State(token,List.copyOf(frames));
        });
        @Override public Type<State> type() { return TYPE; }
    }

    private static long[] readPositions(FriendlyByteBuf buf, int max) {
        int count = buf.readVarInt();
        if (count < 0 || count > max || count * 8 > buf.readableBytes()) throw new IllegalArgumentException("Invalid material positions");
        long[] positions = new long[count];
        for (int i = 0; i < count; i++) positions[i] = buf.readLong();
        return positions;
    }

    record Click(UUID token, int frame, long position, boolean remove) implements CustomPacketPayload {
        static final Type<Click> TYPE = new Type<>(id("wing_material_click"));
        static final StreamCodec<FriendlyByteBuf,Click> CODEC = StreamCodec.of((buf,p) -> {
            buf.writeUUID(p.token);
            buf.writeVarInt(p.frame);
            buf.writeLong(p.position);
            buf.writeBoolean(p.remove);
        }, buf -> new Click(buf.readUUID(),buf.readVarInt(),buf.readLong(),buf.readBoolean()));
        @Override public Type<Click> type() { return TYPE; }
    }

    record Merge(int menu, UUID token, UUID assembly, UUID master, UUID other, long revision) implements CustomPacketPayload {
        static final Type<Merge> TYPE = new Type<>(id("wing_diagonal_merge"));
        static final StreamCodec<FriendlyByteBuf,Merge> CODEC = StreamCodec.of((buf,p) -> {
            buf.writeVarInt(p.menu);
            buf.writeUUID(p.token);
            buf.writeUUID(p.assembly);
            buf.writeUUID(p.master);
            buf.writeUUID(p.other);
            buf.writeVarLong(p.revision);
        }, buf -> new Merge(buf.readVarInt(),buf.readUUID(),buf.readUUID(),buf.readUUID(),buf.readUUID(),buf.readVarLong()));
        @Override public Type<Merge> type() { return TYPE; }
    }

    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(Aerodynamics.MODID,path); }
}
