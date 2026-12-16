// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.FlapCompatibility;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="ace.flight.neoforge.compat.ContraptionIntegratedSailRuntime",remap=false)
public abstract class FccContraptionFlapMixin {
    @Inject(method="capture",at=@At("HEAD"),cancellable=true,require=1)
    private static void aerodynamics$singleSource(ServerSubLevel body,RigidBodyHandle handle,double partial,double dt,CallbackInfoReturnable<Object> result){
        if(FlapCompatibility.managesIntegrated(body)){
            // FCC's append hook explicitly accepts no batch. It also avoids scheduling deferred duplicate forces.
            result.setReturnValue(null);
        }
    }
}
