// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

/** Asks the server to fit the preview after the client screen has opened. */
public record PitchControllerPreviewRequest(int menuId, BlockPos pos) implements CustomPacketPayload {
    public static final Type<PitchControllerPreviewRequest> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath("aerodynamics", "pitch_controller_preview_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PitchControllerPreviewRequest> CODEC = StreamCodec.of(
        (buffer, payload) -> {
            buffer.writeVarInt(payload.menuId());
            buffer.writeBlockPos(payload.pos());
        },
        buffer -> new PitchControllerPreviewRequest(buffer.readVarInt(), buffer.readBlockPos()));

    @Override public Type<PitchControllerPreviewRequest> type() { return TYPE; }

    public static void send(int menuId, BlockPos pos) {
        PacketDistributor.sendToServer(new PitchControllerPreviewRequest(menuId, pos));
    }
}
