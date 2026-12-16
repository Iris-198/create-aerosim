// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;
import aerocore.mod.BodyConstraints;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Pseudo
@Mixin(targets="dev.ryanhcode.sable.physics.impl.rapier.constraint.generic.RapierGenericConstraintHandle",remap=false)
public abstract class GenericConstraintMixin {
    @Inject(method="lockAxes",at=@At("RETURN"),require=1)
    private void aerodynamics$axes(ConstraintJointAxis[] axes,CallbackInfo ci){BodyConstraints.locked(this,axes);}
}
