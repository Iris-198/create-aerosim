// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** 原生帆回调只负责被接管；整翼载荷统一由控制器快照计算，禁止再次施力。 */
public final class SailForces {
    private SailForces(){}
    public static void contribute(BlockSubLevelLiftProvider.LiftProviderContext context,ServerSubLevel sub,
            Pose3d pose,double dt,Vector3dc velocity,Vector3dc omega,Vector3d impulse,Vector3d angularImpulse) {
        // All explicit wings, including bearing wings, are evaluated once by SableAeroBridge.
    }
}
