// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.PlacementGeometry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class ChunkPlacementMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void aerodynamics$rememberPlacement(BlockPos pos,BlockState next,boolean moving,CallbackInfoReturnable<BlockState> result){
        LevelChunk chunk=(LevelChunk)(Object)this;
        if(result.getReturnValue()!=null&&chunk.getLevel() instanceof ServerLevel level){
            BlockState live=chunk.getBlockState(pos);
            PlacementGeometry.placed(level,pos,result.getReturnValue(),live.getBlock()==next.getBlock()?next:live);
        }
    }
}
