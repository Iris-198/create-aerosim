// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.NativeRotorForces;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ServerSubLevel.class, remap = false)
abstract class NativePropellerActorMixin {
    @Redirect(method = "prePhysicsTick", at = @At(value = "INVOKE", target =
        "Ldev/ryanhcode/sable/api/block/BlockEntitySubLevelActor;sable$physicsTick(Ldev/ryanhcode/sable/sublevel/ServerSubLevel;Ldev/ryanhcode/sable/api/physics/handle/RigidBodyHandle;D)V"))
    private void aerodynamics$propellerActor(BlockEntitySubLevelActor actor, ServerSubLevel sub,
                                           RigidBodyHandle handle, double dt) {
        NativeRotorForces.tick(actor, sub, handle, dt);
    }
}
