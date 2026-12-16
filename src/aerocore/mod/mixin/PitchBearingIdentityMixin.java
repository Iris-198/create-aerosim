// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.PitchControllerBindings;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MechanicalBearingBlockEntity.class, remap = false)
abstract class PitchBearingIdentityMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void aerodynamics$rememberBearing(CallbackInfo callback) {
        PitchControllerBindings.observe((MechanicalBearingBlockEntity) (Object) this);
    }
}
