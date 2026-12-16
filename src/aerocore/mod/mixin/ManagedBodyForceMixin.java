// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.SableAeroBridge;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ServerSubLevel.class,remap=false)
public abstract class ManagedBodyForceMixin {
    @Inject(method="prePhysicsTick",at=@At("RETURN"),require=1)
    private void aerodynamics$child(SubLevelPhysicsSystem system,RigidBodyHandle handle,double dt,CallbackInfo ci) {
        SableAeroBridge.contributeManaged((ServerSubLevel)(Object)this,handle,dt);
    }
}
