// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Only the sender's currently worn visor can be changed by the shortcut. */
public record ToggleWornVisor() implements CustomPacketPayload {
    public static final Type<ToggleWornVisor> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Aerodynamics.MODID, "toggle_worn_visor"));
    public static final StreamCodec<FriendlyByteBuf, ToggleWornVisor> CODEC =
            StreamCodec.unit(new ToggleWornVisor());

    @Override public Type<ToggleWornVisor> type() { return TYPE; }

    public static void handle(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.containerMenu != player.inventoryMenu) return;
        if (player.getCooldowns() != null && player.getCooldowns().isOnCooldown(Aerodynamics.AERO_GOGGLES.get())) return;
        Boolean enabled = toggleWorn(player);
        if (enabled == null) return;
        if (player.getCooldowns() != null) player.getCooldowns().addCooldown(Aerodynamics.AERO_GOGGLES.get(), 4);
        player.getInventory().setChanged();
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                enabled ? "aerodynamics.visor.enabled" : "aerodynamics.visor.disabled"), true);
    }

    /** Shared by the shortcut and tests. Null means no visor is worn. */
    public static Boolean toggleWorn(net.minecraft.world.entity.player.Player player) {
        var stack = AeroGogglesItem.worn(player);
        return stack.isEmpty() ? null : AeroGogglesItem.toggleEnabled(stack);
    }
}

