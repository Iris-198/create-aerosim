// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Live collective, edit ownership and neutral geometry for the selected wing. */
public record PlannerRotorPitch(int menu, UUID token, UUID ship, UUID wing, boolean rotor, boolean controlled,
                               float angle, RotorWingPlan.View geometry) implements CustomPacketPayload {
    private static final RotorWingPlan.View EMPTY = new RotorWingPlan.View(List.of());
    public static final Type<PlannerRotorPitch> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath("aerodynamics", "planner_rotor_pitch"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlannerRotorPitch> CODEC = StreamCodec.of((buf, state) -> {
        buf.writeVarInt(state.menu());
        buf.writeUUID(state.token());
        buf.writeUUID(state.ship());
        buf.writeUUID(state.wing());
        buf.writeBoolean(state.rotor());
        if (state.rotor()) {
            buf.writeBoolean(state.controlled());
            buf.writeFloat(state.angle());
            buf.writeBoolean(state.geometry() != null);
            if (state.geometry() != null) state.geometry().write(buf);
        }
    }, buf -> {
        int menu = buf.readVarInt();
        var token = buf.readUUID();
        var ship = buf.readUUID();
        var wing = buf.readUUID();
        boolean rotor = buf.readBoolean();
        boolean controlled = rotor && buf.readBoolean();
        float angle = rotor ? buf.readFloat() : 0;
        if (!Float.isFinite(angle) || Math.abs(angle) > 45) throw new IllegalArgumentException("Rotor collective");
        var plan = rotor && buf.readBoolean() ? RotorWingPlan.View.read(buf) : null;
        return new PlannerRotorPitch(menu, token, ship, wing, rotor, controlled, angle, plan);
    });

    public record State(UUID ship, UUID wing, boolean rotor, boolean controlled, float angle, RotorWingPlan.View geometry) {
        public PlannerRotorPitch payload(int menu, UUID token, State previous) {
            boolean sendPlan = previous == null || !ship.equals(previous.ship) || !wing.equals(previous.wing)
                || previous.geometry != geometry;
            return new PlannerRotorPitch(menu, token, ship, wing, rotor, controlled, angle, sendPlan ? geometry : null);
        }
    }

    public static State capture(UUID ship, SailWing wing) {
        var bearing = eligibleBearing(wing);
        var wingId = wing == null || wing.id() == null ? PlannerPayloads.NONE : wing.id();
        if (bearing == null) return new State(ship, wingId, false, false, 0, null);
        var entity = (ControlledContraptionEntity) wing.contraption();
        var geometry = entity.getContraption() == null ? null : RotorWingPlan.of(bearing, entity).plannerView(wing.leader());
        return new State(ship, wingId, true, PitchControllerBlockEntity.activeController(bearing) != null,
            (float) BearingCollective.read(bearing), geometry == null ? EMPTY : geometry);
    }

    /** Empty delegates to the normal wing editor. A present result completes the request at the bearing. */
    public static Optional<Boolean> edit(AeroRegistry.ShipAero ship, int index, int action) {
        if (!isAngleEdit(action) || ship == null || index < 0 || index >= ship.wings.size()) return Optional.empty();
        var wing = ship.wings.get(index);
        var bearing = eligibleBearing(wing);
        if (bearing == null) return Optional.empty();
        if (PitchControllerBlockEntity.activeController(bearing) != null) return Optional.of(false);
        if (action != 26 && action != 27) return Optional.empty();
        if (ship.hullBlob == null || !wing.enabled()) return Optional.of(false);
        BearingCollective.adjust(bearing, action == 26 ? -1 : 1);
        return Optional.of(true);
    }

    static boolean isAngleEdit(int action) {
        return switch (action) {
            case 2, 3, 4, 5, 7, 11, 12, 17, 24, 25, 26, 27, 28, 29, 36 -> true;
            default -> false;
        };
    }

    private static BlockEntityPropeller eligibleBearing(SailWing wing) {
        if (wing == null || !(wing.contraption() instanceof ControlledContraptionEntity entity)
                || !entity.isAlive() || !NativePropeller.owns(wing.contraption())) return null;
        return NativePropeller.bearing(wing.contraption());
    }

    @Override public Type<PlannerRotorPitch> type() { return TYPE; }
}
