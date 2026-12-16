// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.FlapCompatibility;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Config replacement affects only the native force supplier, never the actuator state or saved settings. */
@Pseudo
@Mixin(targets="com.verr1.synaxis.content.blocks.flap.CompactFlapBlockEntity",remap=false)
public abstract class SynaxisFlapMixin {
    @Inject(method="lambda$new$0()Lcom/verr1/synaxis/foundation/physics/control/flap/FlapConfig;",at=@At("RETURN"),cancellable=true,require=1)
    private void aerodynamics$native(CallbackInfoReturnable<Object> result){
        result.setReturnValue(FlapCompatibility.nativeConfig(this,result.getReturnValue()));
    }
}
