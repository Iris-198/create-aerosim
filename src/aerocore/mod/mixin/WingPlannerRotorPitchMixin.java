// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.AeroRegistry;
import aerocore.mod.PlannerRotorPitch;
import aerocore.mod.SailWing;
import aerocore.mod.WingPlannerMenu;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = WingPlannerMenu.class, remap = false)
abstract class WingPlannerRotorPitchMixin {
    @Shadow @Final private Player owner;
    @Shadow @Final private UUID token;
    @Shadow private int wing;
    @Shadow private AeroRegistry.ShipAero ship() { throw new AssertionError(); }
    @Shadow private UUID bodyId() { throw new AssertionError(); }
    @Unique private PlannerRotorPitch.State aerosim$lastPitch;

    @Inject(method = "push", at = @At("TAIL"))
    private void aerosim$syncCollective(boolean force, CallbackInfo ci) {
        if (!(owner instanceof ServerPlayer player) || player.connection == null) return;
        var state = PlannerRotorPitch.capture(bodyId(), aerosim$wing(ship(), wing));
        if (state.equals(aerosim$lastPitch)) return;
        int menu = ((WingPlannerMenu)(Object)this).containerId;
        PacketDistributor.sendToPlayer(player, state.payload(menu, token, aerosim$lastPitch));
        aerosim$lastPitch = state;
    }

    @Inject(method = "edit", at = @At("HEAD"), cancellable = true)
    private static void aerosim$lockRotorAngles(AeroRegistry.ShipAero ship, int index, int action,
                                               CallbackInfoReturnable<Boolean> cir) {
        PlannerRotorPitch.edit(ship, index, action).ifPresent(cir::setReturnValue);
    }

    @Unique
    private static SailWing aerosim$wing(AeroRegistry.ShipAero ship, int index) {
        if (ship == null || index < 0) return null;
        var wings = ship.wings;
        return index < wings.size() ? wings.get(index) : null;
    }
}
