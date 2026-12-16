// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.AeroControllerBlock;
import aerocore.mod.AeroControllerBlockEntity;
import aerocore.mod.AeroEvents;
import aerocore.mod.AeroRegistry;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AeroControllerBlockEntity.class)
public abstract class ControllerFacingRefitMixin {
    @Unique private Direction createAerosim$previousFacing;

    @Inject(method="setForward",at=@At("HEAD"))
    private void createAerosim$captureFacing(Direction requested,CallbackInfo callback){
        var controller=(AeroControllerBlockEntity)(Object)this;
        createAerosim$previousFacing=controller.getBlockState().getValue(AeroControllerBlock.FACING);
    }

    @Inject(method="setForward",at=@At("TAIL"))
    private void createAerosim$refitOnFacingChange(Direction requested,CallbackInfo callback){
        var controller=(AeroControllerBlockEntity)(Object)this;
        Direction current=controller.getBlockState().getValue(AeroControllerBlock.FACING);
        Direction previous=createAerosim$previousFacing;
        createAerosim$previousFacing=null;
        if(previous==null||previous==current)return;
        var sub=Sable.HELPER.getContaining(controller);
        if(sub instanceof ServerSubLevel serverSub){
            var ship=AeroRegistry.peek(serverSub.getUniqueId());
            if(ship!=null&&ship.controller==controller)AeroEvents.scheduleRebuild(ship);
        }
    }
}
