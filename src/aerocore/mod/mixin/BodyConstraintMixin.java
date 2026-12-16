// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.BodyConstraints;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline",remap=false)
public abstract class BodyConstraintMixin {
    @Inject(method="addConstraint",at=@At("RETURN"),require=1)
    private void aerodynamics$joint(PhysicsPipelineBody a, PhysicsPipelineBody b, PhysicsConstraintConfiguration<?> c,
            CallbackInfoReturnable<PhysicsConstraintHandle> result) {
        BodyConstraints.added(a,b,c,result.getReturnValue());
    }
}
