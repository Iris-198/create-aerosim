// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Per-player wrench binding overlay, sent only while the player is choosing a bearing. */
public record PitchControllerBindingState(boolean active, BlockPos controller, BlockPos bound,
                                          List<Candidate> candidates) implements CustomPacketPayload {
    public record Candidate(BlockPos position, boolean available) {}
    public static final int MAX_CANDIDATES=128;
    public static final Type<PitchControllerBindingState> TYPE=new Type<>(
        ResourceLocation.fromNamespaceAndPath("aerodynamics","pitch_controller_binding"));
    public static final StreamCodec<RegistryFriendlyByteBuf,PitchControllerBindingState> CODEC=StreamCodec.of(
        (buffer,state)->{
            buffer.writeBoolean(state.active());
            buffer.writeBoolean(state.controller()!=null);if(state.controller()!=null)buffer.writeBlockPos(state.controller());
            buffer.writeBoolean(state.bound()!=null);if(state.bound()!=null)buffer.writeBlockPos(state.bound());
            buffer.writeVarInt(state.candidates().size());
            for(var candidate:state.candidates()){
                buffer.writeBlockPos(candidate.position());
                buffer.writeBoolean(candidate.available());
            }
        },buffer->{
            boolean active=buffer.readBoolean();BlockPos controller=buffer.readBoolean()?buffer.readBlockPos():null;
            BlockPos bound=buffer.readBoolean()?buffer.readBlockPos():null;int count=buffer.readVarInt();
            if(count<0||count>MAX_CANDIDATES)throw new IllegalArgumentException("pitch bearing candidate cap");
            List<Candidate> candidates=new ArrayList<>(count);
            for(int i=0;i<count;i++)candidates.add(new Candidate(buffer.readBlockPos(),buffer.readBoolean()));
            return new PitchControllerBindingState(active,controller,bound,candidates);
        });
    public PitchControllerBindingState {
        candidates=List.copyOf(candidates);
        if(candidates.size()>MAX_CANDIDATES)throw new IllegalArgumentException("pitch bearing candidate cap");
    }
    @Override public Type<PitchControllerBindingState> type(){return TYPE;}
}
