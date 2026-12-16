// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.BodyConstraints;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="dev.ryanhcode.sable.physics.impl.rapier.constraint.RapierConstraintHandle",remap=false)
public abstract class BodyConstraintRemovalMixin {
    @Inject(method="remove",at=@At("HEAD"),require=1)
    private void aerodynamics$removed(CallbackInfo ci) { BodyConstraints.removed(this); }
}
