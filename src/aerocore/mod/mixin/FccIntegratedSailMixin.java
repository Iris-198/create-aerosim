// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.FlapCompatibility;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="ace.flight.block.IntegratedSailBlockEntity",remap=false)
public abstract class FccIntegratedSailMixin {
    @Inject(method="apply",at=@At("HEAD"),cancellable=true,require=1)
    private void aerodynamics$singleSource(ServerSubLevel body,RigidBodyHandle handle,double dt,CallbackInfo result){
        if(FlapCompatibility.managesIntegrated(body))result.cancel();
    }
}
