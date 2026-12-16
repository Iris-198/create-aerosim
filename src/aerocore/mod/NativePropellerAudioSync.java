// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = "aerodynamics", bus = Bus.GAME)
final class NativePropellerAudioSync {
    private static long ticks;
    private NativePropellerAudioSync() {}

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        if ((++ticks & 1) != 0) return;
        long gameTick = event.getServer().overworld().getGameTime();
        var rotors = NativeRotorForces.audioSnapshots();
        for (var player : event.getServer().getPlayerList().getPlayers())
            NativePropellerAudioState.sendNearby(player, gameTick, rotors);
    }
}
