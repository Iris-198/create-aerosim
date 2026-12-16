// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.NativePropeller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.propeller.bearing.propeller_bearing.PropellerBearingBlockEntity",
    remap = false)
abstract class NativePropellerLifecycleMixin {
    @Inject(method = {"attach", "assemble", "disassemble"}, at = @At("RETURN"))
    private void aerodynamics$assemblyChanged(CallbackInfo callback) {
        NativePropeller.assemblyChanged(this);
    }
}
