// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.SailCompatibility;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 在原生气动力调用点选择性停用风帆，关闭控制器后立即恢复原模型。 */
@Mixin(value=ServerSubLevel.class,remap=false)
public abstract class SableLiftMixin {
    @Redirect(method="prePhysicsTick",at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider;sable$contributeLiftAndDrag(Ldev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider$LiftProviderContext;Ldev/ryanhcode/sable/sublevel/ServerSubLevel;Ldev/ryanhcode/sable/companion/math/Pose3d;DLorg/joml/Vector3dc;Lorg/joml/Vector3dc;Lorg/joml/Vector3d;Lorg/joml/Vector3d;Ldev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider$LiftProviderGroup;)V"),require=2,allow=2)
    private void aerodynamics$selectNativeForce(BlockSubLevelLiftProvider provider,
            BlockSubLevelLiftProvider.LiftProviderContext context,ServerSubLevel sub,Pose3d pose,
            double dt,Vector3dc velocity,Vector3dc angularVelocity,Vector3d impulse,Vector3d angularImpulse,
            BlockSubLevelLiftProvider.LiftProviderGroup group) {
        if (!SailCompatibility.suppress(provider, sub, context, pose != null)) {
            provider.sable$contributeLiftAndDrag(context,sub,pose,dt,velocity,angularVelocity,impulse,angularImpulse,group);
        }
    }
}
