// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.MassProperties;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.physics.force.ForceGroups;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** One-way reaction for a prescribed kinematic rotor. Rapier's dynamic joints keep their own reaction. */
final class KinematicRotorReaction {
    private record Motion(UUID assembly, UUID parent, long tick, RotorReactionMode mode, double rate) {}
    private static final Map<BlockEntityPropeller, Motion> PREVIOUS = new WeakHashMap<>();

    private KinematicRotorReaction() {}

    static void tick(BlockEntityPropeller bearing, ControlledContraptionEntity entity, ServerSubLevel sub,
                     RigidBodyHandle handle, RotorReactionMode mode, double dt) {
        if (mode == RotorReactionMode.OFF || entity == null || !(entity instanceof KinematicContraption moving)) {
            PREVIOUS.remove(bearing);
            return;
        }
        double rate = NativeRotorForces.assembledRate(bearing);
        if (!Double.isFinite(rate) || !Double.isFinite(dt) || dt <= 0) {
            PREVIOUS.remove(bearing);
            return;
        }

        long tick = sub.getLevel().getGameTime();
        var current = new Motion(entity.getUUID(), sub.getUniqueId(), tick, mode, rate);
        var old = PREVIOUS.put(bearing, current);
        double delta = old != null && old.assembly().equals(current.assembly()) && old.parent().equals(current.parent())
            && old.mode() == mode && tick >= old.tick() && tick - old.tick() <= 2 ? rate - old.rate() : 0;
        var localAxis = NativePropeller.rotationAxis(entity.getRotationAxis(), bearing.getBlockDirection());
        double inertia = inertia(moving, localAxis);
        if (!(inertia > 0)) return;
        var axis = moving.sable$getOrientation().transform(new Vector3d(localAxis));
        var omega = sub.logicalPose().transformNormalInverse(handle.getAngularVelocity(new Vector3d()));
        if (!axis.isFinite() || axis.lengthSquared() < .5 || !omega.isFinite()) return;
        var impulse = impulse(mode, inertia, axis.normalize(), delta, rate, omega, dt);
        if (impulse.lengthSquared() <= 1e-20) return;
        MassProperties mass = PhysicsSnapshot.mass(sub, null);
        if (mass == null) return;
        double angularDelta = mass.angularDelta(impulse.x, impulse.y, impulse.z);
        double limit = AeroConfig.INSTANCE.angularAccelerationLimit.get() * (delta == 0 ? dt : Math.max(dt, .05));
        if (!Double.isFinite(angularDelta)) return;
        if (angularDelta > limit) impulse.mul(limit / angularDelta);
        sub.getOrCreateQueuedForceGroup(ForceGroups.PROPULSION.get()).getForceTotal()
            .applyLinearAndAngularImpulse(new Vector3d(), impulse);
    }

    static Vector3d impulse(RotorReactionMode mode, double inertia, Vector3dc axis, double delta,
                            double rate, Vector3dc parentOmega, double dt) {
        if (mode == RotorReactionMode.OFF) return new Vector3d();
        var spin = new Vector3d(axis).mul(-inertia * delta);
        if (mode == RotorReactionMode.SPIN_AND_GYRO)
            spin.add(parentOmega.cross(new Vector3d(axis).mul(inertia * rate), new Vector3d()).mul(dt));
        return spin;
    }

    private static double inertia(KinematicContraption moving, Vector3dc axis) {
        var mass = moving.sable$getMassTracker();
        if (mass == null || mass.getCenterOfMass() == null || mass.getInertiaTensor() == null) return 0;
        var offset = new Vector3d(mass.getCenterOfMass()).sub(.5, .5, .5);
        double axial = offset.dot(axis);
        double estimate = axis.dot(mass.getInertiaTensor().transform(new Vector3d(axis)))
            + mass.getMass() * Math.max(0, offset.lengthSquared() - axial * axial);
        return Double.isFinite(estimate) ? estimate : 0;
    }
}
