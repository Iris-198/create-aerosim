// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.PlacementGeometry;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SubLevelAssemblyHelper.class,remap=false)
abstract class SablePlacementMixin {
    @Unique private static final ThreadLocal<ArrayDeque<List<PlacementGeometry.Move>>> aerodynamics$moves =
            ThreadLocal.withInitial(ArrayDeque::new);

    @Inject(method="moveBlocks",at=@At("HEAD"))
    private static void aerodynamics$beforeMove(ServerLevel source,AssemblyTransform transform,Iterable<BlockPos> blocks,CallbackInfo ci){
        aerodynamics$moves.get().push(PlacementGeometry.prepare(source,transform,blocks));
    }

    @Inject(method="moveBlocks",at=@At("RETURN"))
    private static void aerodynamics$afterMove(ServerLevel source,AssemblyTransform transform,Iterable<BlockPos> blocks,CallbackInfo ci){
        var moves=aerodynamics$moves.get();
        PlacementGeometry.finish(source,transform.getLevel(),moves.pop());
        if(moves.isEmpty())aerodynamics$moves.remove();
    }
}
