// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.negotiation.NegotiableNetworkComponent;
import net.neoforged.neoforge.network.negotiation.NetworkComponentNegotiator;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistration;

public final class ReleaseProtocolTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        var modList = ModList.of(List.of(), List.of());
        // FML normally populates this map before rejected channel diagnostics can use it.
        var setLoadedMods = ModList.class.getDeclaredMethod("setLoadedMods", List.class);
        setLoadedMods.setAccessible(true);
        setLoadedMods.invoke(modList, List.of());
        Bootstrap.bootStrap();
        AeroNetwork.register(new RegisterPayloadHandlersEvent());
        var field = NetworkRegistry.class.getDeclaredField("PAYLOAD_REGISTRATIONS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var registrations = (Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>>) field.get(null);
        var channels = registrations.get(ConnectionProtocol.PLAY).values().stream()
            .filter(payload -> payload.id().getNamespace().equals("aerodynamics")).toList();
        check(AeroNetwork.PROTOCOL_VERSION.equals("57"), "Unexpected beta protocol version");
        check(channels.size() == 40, "Audit any change in the beta channel set");
        for (var channel : channels) {
            check(channel.version().equals(AeroNetwork.PROTOCOL_VERSION) && !channel.optional()
                && channel.flow().isPresent() && channel.codec() != null, "Invalid beta channel " + channel.id());
        }
        var beta = channels.stream().map(NegotiableNetworkComponent::new).toList();
        var legacy = beta.stream().map(channel -> new NegotiableNetworkComponent(
            channel.id(), "56", channel.flow(), channel.optional())).toList();
        check(NetworkComponentNegotiator.negotiate(beta, beta).success(), "Matching beta peers must negotiate");
        check(!NetworkComponentNegotiator.negotiate(beta, legacy).success(), "A beta server must reject old clients");
        check(!NetworkComponentNegotiator.negotiate(legacy, beta).success(), "A beta client must reject old servers");
        check(!NetworkComponentNegotiator.negotiate(beta, List.of()).success(), "A missing mod must be detected");
        check(registrations.get(ConnectionProtocol.PLAY).get(PitchControllerSetPitch.TYPE.id()).matchesFlow(PacketFlow.SERVERBOUND)
            && registrations.get(ConnectionProtocol.PLAY).get(PlannerRotorPitch.TYPE.id()).matchesFlow(PacketFlow.CLIENTBOUND),
            "Menu requests and planner observations have opposite directions");
        System.out.println("ReleaseProtocolTest: required channels and beta negotiation passed");
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
