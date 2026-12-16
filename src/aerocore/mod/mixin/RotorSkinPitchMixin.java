// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.AeroOverlaySync;
import aerocore.mod.RotorPitchState;
import aerocore.mod.SailWing;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AeroOverlaySync.class, remap = false)
abstract class RotorSkinPitchMixin {
    @Inject(method = "movingWings", at = @At("RETURN"), cancellable = true)
    private static void aerodynamics$usePlannedRotorSkin(CallbackInfoReturnable<List<SailWing>> result) {
        var original = result.getReturnValue();
        if (!original.isEmpty()) result.setReturnValue(original.stream()
            .filter(wing -> !RotorPitchState.usesRotorSkin(wing.contraption())).toList());
    }
}
