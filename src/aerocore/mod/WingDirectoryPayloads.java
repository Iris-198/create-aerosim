// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public final class WingDirectoryPayloads {
    private static final int CHUNK_SIZE = 512;
    private static final int MAX_ROWS = WingDirectory.MAX_FOLDERS + WingDirectory.MAX_WINGS;
    private static final int MAX_CHUNKS = (MAX_ROWS + CHUNK_SIZE - 1) / CHUNK_SIZE;

    private WingDirectoryPayloads() {}

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("aerodynamics", path);
    }

    public record State(int menu, UUID token, UUID assembly, long revision, List<WingDirectory.Row> rows,
                        String message, boolean undo, boolean redo) implements CustomPacketPayload {
        public State {
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("目录超限");
            rows = List.copyOf(rows);
        }

        public State(int menu, UUID token, UUID assembly, long revision, List<WingDirectory.Row> rows, String message) {
            this(menu, token, assembly, revision, rows, message, false, false);
        }

        public static final Type<State> TYPE = new Type<>(id("wing_directory"));
        public static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(State::write, State::read);

        private static void write(FriendlyByteBuf buffer, State state) {
            buffer.writeVarInt(state.menu);
            buffer.writeUUID(state.token);
            buffer.writeUUID(state.assembly);
            buffer.writeLong(state.revision);
            buffer.writeVarInt(state.rows.size());
            for (var row : state.rows) {
                buffer.writeUUID(row.id());
                buffer.writeUUID(row.parent());
                buffer.writeUtf(row.name(), 32);
                buffer.writeBoolean(row.folder());
                buffer.writeBoolean(row.locked());
                buffer.writeBoolean(row.collapsed());
                buffer.writeVarInt(row.wingIndex());
            }
            buffer.writeUtf(state.message, 160);
            buffer.writeBoolean(state.undo);
            buffer.writeBoolean(state.redo);
        }

        private static State read(FriendlyByteBuf buffer) {
            int menu = buffer.readVarInt();
            UUID token = buffer.readUUID(), assembly = buffer.readUUID();
            long revision = buffer.readLong();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_ROWS) throw new IllegalArgumentException("目录超限");
            var rows = new ArrayList<WingDirectory.Row>(count);
            for (int i = 0; i < count; i++) {
                UUID id = buffer.readUUID(), parent = buffer.readUUID();
                String name = buffer.readUtf(32);
                boolean folder = buffer.readBoolean(), locked = buffer.readBoolean(), collapsed = buffer.readBoolean();
                int index = buffer.readVarInt();
                if (index < -1 || index >= WingDirectory.MAX_WINGS) throw new IllegalArgumentException("invalid wing index");
                rows.add(new WingDirectory.Row(id, parent, name, folder, locked, collapsed, index));
            }
            return new State(menu, token, assembly, revision, rows, buffer.readUtf(160), buffer.readBoolean(), buffer.readBoolean());
        }

        private State withRows(List<WingDirectory.Row> next) {
            return new State(menu, token, assembly, revision, next, message, undo, redo);
        }

        @Override public Type<State> type() { return TYPE; }
    }

    public record Chunk(State state, long generation, int index, int total) implements CustomPacketPayload {
        public Chunk {
            if (state.rows().size() > CHUNK_SIZE || index < 0 || index >= total || total < 1 || total > MAX_CHUNKS) {
                throw new IllegalArgumentException("invalid directory chunk");
            }
        }

        public static final Type<Chunk> TYPE = new Type<>(id("wing_directory_chunk"));
        public static final StreamCodec<FriendlyByteBuf, Chunk> CODEC = StreamCodec.of((buffer, chunk) -> {
            buffer.writeLong(chunk.generation);
            buffer.writeVarInt(chunk.index);
            buffer.writeVarInt(chunk.total);
            State.CODEC.encode(buffer, chunk.state);
        }, buffer -> {
            long generation = buffer.readLong();
            int index = buffer.readVarInt(), total = buffer.readVarInt();
            return new Chunk(State.CODEC.decode(buffer), generation, index, total);
        });

        @Override public Type<Chunk> type() { return TYPE; }
    }

    public static List<Chunk> chunks(State state, long generation) {
        int count = Math.max(1, (state.rows.size() + CHUNK_SIZE - 1) / CHUNK_SIZE);
        var result = new ArrayList<Chunk>(count);
        for (int i = 0; i < count; i++) {
            int from = i * CHUNK_SIZE, to = Math.min(state.rows.size(), from + CHUNK_SIZE);
            result.add(new Chunk(state.withRows(state.rows.subList(from, to)), generation, i, count));
        }
        return result;
    }

    /** Commits the tree and history flags atomically after all chunks arrive. */
    public static final class Receiver {
        private State header;
        private long generation;
        private List<WingDirectory.Row>[] pieces;
        private int received;

        @SuppressWarnings("unchecked")
        public State accept(Chunk chunk) {
            var state = chunk.state;
            boolean sameAssembly = header != null && header.token.equals(state.token) && header.assembly.equals(state.assembly);
            if (sameAssembly && chunk.generation < generation) return null;
            if (!sameAssembly || chunk.generation != generation) {
                header = state;
                generation = chunk.generation;
                pieces = (List<WingDirectory.Row>[])new List<?>[chunk.total];
                received = 0;
            }
            if (pieces.length != chunk.total || header.revision != state.revision || pieces[chunk.index] != null) return null;
            pieces[chunk.index] = state.rows;
            if (++received != pieces.length) return null;
            var rows = new ArrayList<WingDirectory.Row>();
            for (var piece : pieces) rows.addAll(piece);
            return header.withRows(rows);
        }
    }

    public record Edit(int menu, UUID token, UUID assembly, long revision, int operation, UUID node, UUID parent,
                       String name) implements CustomPacketPayload {
        public static final Type<Edit> TYPE = new Type<>(id("wing_directory_edit"));
        public static final StreamCodec<FriendlyByteBuf, Edit> CODEC = StreamCodec.of((buffer, edit) -> {
            buffer.writeVarInt(edit.menu);
            buffer.writeUUID(edit.token);
            buffer.writeUUID(edit.assembly);
            buffer.writeLong(edit.revision);
            buffer.writeVarInt(edit.operation);
            buffer.writeUUID(edit.node);
            buffer.writeUUID(edit.parent);
            buffer.writeUtf(edit.name, 32);
        }, buffer -> new Edit(buffer.readVarInt(), buffer.readUUID(), buffer.readUUID(), buffer.readLong(), buffer.readVarInt(),
            buffer.readUUID(), buffer.readUUID(), buffer.readUtf(32)));

        @Override public Type<Edit> type() { return TYPE; }
    }
}
