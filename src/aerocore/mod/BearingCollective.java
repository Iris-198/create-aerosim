// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Persisted angle shared by the bearing, the planner and any controller that drives it. */
final class BearingCollective {
    private static final String TAG = "AerosimCollectivePitch";
    private static final double RATE_PER_TICK = 2;

    private BearingCollective() {}

    static double read(BlockEntityPropeller bearing) {
        return bearing instanceof BlockEntity block ? read(block.getPersistentData()) : 0;
    }

    static double read(CompoundTag data) {
        double angle = data.getDouble(TAG);
        return Double.isFinite(angle) ? Math.clamp(angle, -45, 45) : 0;
    }

    static void drive(BlockEntityPropeller bearing, double target) {
        if (bearing instanceof BlockEntity block && write(block.getPersistentData(), step(read(bearing), target))) {
            block.setChanged();
        }
    }

    static void adjust(BlockEntityPropeller bearing, int degrees) {
        if (bearing instanceof BlockEntity block && write(block.getPersistentData(), read(bearing) + degrees)) {
            block.setChanged();
        }
    }

    static double step(double angle, double target) {
        if (!Double.isFinite(target)) return angle;
        double delta = Math.clamp(target, -45, 45) - angle;
        return angle + Math.clamp(delta, -RATE_PER_TICK, RATE_PER_TICK);
    }

    static boolean write(CompoundTag data, double angle) {
        if (!Double.isFinite(angle)) return false;
        double bounded = Math.clamp(angle, -45, 45);
        if (bounded == read(data)) return false;
        data.putDouble(TAG, bounded);
        return true;
    }
}
