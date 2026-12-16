// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.NativePropellerAudio;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MechanicalBearingBlockEntity.class, remap = false)
abstract class RotorBearingSoundMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void aerodynamics$publishRotor(CallbackInfo callback) {
        var bearing = (MechanicalBearingBlockEntity) (Object) this;
        if (bearing.getLevel() != null && bearing.getLevel().isClientSide()) NativePropellerAudio.capture(bearing);
    }
}
