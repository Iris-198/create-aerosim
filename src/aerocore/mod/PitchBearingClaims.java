// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** Dimension-local one-to-one bindings keyed by persistent block-entity identities. */
final class PitchBearingClaims extends SavedData {
    private static final Factory<PitchBearingClaims> FACTORY = new Factory<>(PitchBearingClaims::new, PitchBearingClaims::load);
    private final Map<UUID, UUID> controllersByBearing = new HashMap<>();
    private final Map<UUID, UUID> bearingsByController = new HashMap<>();

    static PitchBearingClaims get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "aerosim_pitch_bearing_claims");
    }

    UUID owner(UUID bearing) {
        return bearing == null ? null : controllersByBearing.get(bearing);
    }

    boolean claim(UUID bearing, UUID controller) {
        UUID owner = controllersByBearing.get(bearing);
        if (owner != null) return owner.equals(controller);
        UUID previous = bearingsByController.put(controller, bearing);
        if (previous != null) controllersByBearing.remove(previous, controller);
        controllersByBearing.put(bearing, controller);
        setDirty();
        return true;
    }

    boolean transfer(UUID bearing, UUID previous, UUID replacement) {
        UUID owner = owner(bearing);
        if (owner != null && !owner.equals(previous)) return false;
        if (owner != null) release(previous);
        return claim(bearing, replacement);
    }

    void release(UUID controller) {
        UUID bearing = bearingsByController.remove(controller);
        if (bearing != null) {
            controllersByBearing.remove(bearing, controller);
            setDirty();
        }
    }

    static PitchBearingClaims load(CompoundTag tag, HolderLookup.Provider registries) {
        var result = new PitchBearingClaims();
        for (Tag entry : tag.getList("Claims", Tag.TAG_COMPOUND)) {
            var pair = (CompoundTag)entry;
            if (pair.hasUUID("Bearing") && pair.hasUUID("Controller"))
                result.claim(pair.getUUID("Bearing"), pair.getUUID("Controller"));
        }
        result.setDirty(false);
        return result;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var pairs = new ListTag();
        controllersByBearing.forEach((bearing, controller) -> {
            var pair = new CompoundTag();
            pair.putUUID("Bearing", bearing);
            pair.putUUID("Controller", controller);
            pairs.add(pair);
        });
        tag.put("Claims", pairs);
        return tag;
    }
}
