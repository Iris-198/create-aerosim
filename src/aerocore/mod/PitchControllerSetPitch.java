// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

public record PitchControllerSetPitch(int menuId,BlockPos pos,double pitch) implements CustomPacketPayload {
    public static final Type<PitchControllerSetPitch> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("aerodynamics","pitch_controller_pitch"));
    public static final StreamCodec<RegistryFriendlyByteBuf,PitchControllerSetPitch> CODEC=StreamCodec.of(
        (b,p)->{b.writeVarInt(p.menuId());b.writeBlockPos(p.pos());b.writeDouble(p.pitch());},
        b->new PitchControllerSetPitch(b.readVarInt(),b.readBlockPos(),b.readDouble()));
    @Override public Type<PitchControllerSetPitch> type(){return TYPE;}
    public static void send(int menu,BlockPos pos,double pitch){PacketDistributor.sendToServer(new PitchControllerSetPitch(menu,pos,pitch));}
}
