// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.ControlSurfaceAerodynamics;
import aerocore.FlightSnapshot;
import dev.ryanhcode.sable.companion.math.Pose3d;

/** Routes known bearing and physical-joint neutral frames into the game-independent load model. */
final class ControlSurfaceBinding {
    private ControlSurfaceBinding(){}

    static FlightSnapshot.Wing attach(FlightSnapshot.Wing sample,AeroRegistry.ShipAero ship,SailWing wing,
                                     AssemblyWings.Role role,boolean trailing) {
        if(sample.rotor()!=null)return sample;
        Pose3d neutralPose=wing.contraption()==null?null:FlapCompatibility.neutral(wing.contraption());
        boolean crossBody=role!=null&&role.restInParent()!=null&&role.parent().subLevel!=null;
        if(crossBody){
            var parentToBody=BodyInteraction.relative(ship,role.parent());
            var rest=BodyInteraction.compose(parentToBody,role.restInParent());
            neutralPose=neutralPose==null?rest:BodyInteraction.compose(rest,neutralPose);
        }

        var neutral=neutralPose==null?sample.surface().withInstallation(0,0):wing.transformed(neutralPose);
        return sample.withControlInput(new ControlSurfaceAerodynamics.Input(neutral,trailing));
    }
}
