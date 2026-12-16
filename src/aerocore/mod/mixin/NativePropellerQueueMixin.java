// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.NativeRotorForces;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = QueuedForceGroup.class, remap = false)
abstract class NativePropellerQueueMixin {
    @Inject(method = "applyAndRecordPointForce", at = @At("HEAD"), cancellable = true)
    private void aerodynamics$replacePropulsion(Vector3dc point, Vector3dc impulse, CallbackInfo ci) {
        if (NativeRotorForces.replace((QueuedForceGroup)(Object)this, point, impulse)) ci.cancel();
    }
}
