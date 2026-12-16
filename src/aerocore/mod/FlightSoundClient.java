// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.FlightSoundModel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3d;

@EventBusSubscriber(modid = "aerodynamics", value = Dist.CLIENT)
public final class FlightSoundClient {
    private static final Map<UUID, Airflow> LOOPS = new HashMap<>();
    private static List<FlightSoundState.Source> sources = List.of();
    private static ClientLevel level;
    private static long tick, received;

    private FlightSoundClient() {}

    static void receive(FlightSoundState packet) {
        if (level == null || level != Minecraft.getInstance().level || !packet.dimension().equals(level.dimension().location())) return;
        NativePropellerAudio.receiveFitted(packet);
        sources = packet.sources().stream().filter(source -> source.kind() == 0).toList();
        received = tick;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var manager = client.getSoundManager();
        if (level != client.level) {
            for (var loop : LOOPS.values()) loop.finish();
            LOOPS.clear();
            sources = List.of();
            level = client.level;
        }
        if (level == null || client.isPaused()) return;
        tick++;
        if (tick - received > 12) sources = List.of();
        for (var loop : LOOPS.values()) loop.audible = false;
        LOOPS.values().removeIf(loop -> loop.isStopped() || !manager.isActive(loop));
        for (var source : sources) {
            var loop = LOOPS.get(source.id());
            if (loop == null) {
                if (LOOPS.size() >= FlightSoundState.MAX_SOURCES) continue;
                loop = new Airflow(source);
                LOOPS.put(source.id(), loop);
                manager.play(loop);
            }
            loop.target = source;
            loop.audible = true;
        }
    }

    private static final class Airflow extends AbstractTickableSoundInstance {
        private FlightSoundState.Source target;
        private boolean audible;
        private Vector3d lastListener;

        Airflow(FlightSoundState.Source source) {
            super(AeroSounds.AIRFLOW.get(), SoundSource.PLAYERS, RandomSource.create());
            target = source;
            x = source.x();
            y = source.y();
            z = source.z();
            volume = 0;
            looping = true;
            attenuation = Attenuation.NONE;
        }

        @Override public boolean canStartSilent() { return true; }

        void finish() { stop(); }

        @Override
        public void tick() {
            var player = Minecraft.getInstance().player;
            if (player == null) {
                stop();
                return;
            }
            x += (target.x() - x) * .45;
            y += (target.y() - y) * .45;
            z += (target.z() - z) * .45;
            var listener = new Vector3d(player.getX(), player.getEyeY(), player.getZ());
            var ray = new Vector3d(listener).sub(x, y, z);
            double distance = ray.length();
            if (distance > 1e-6) ray.div(distance);
            double velocity = lastListener == null ? 0 : ray.dot(new Vector3d(listener).sub(lastListener)) * 20;
            lastListener = listener;
            double doppler = FlightSoundModel.doppler(-ray.dot(target.vx(), target.vy(), target.vz()), -velocity, 343);
            double gain = audible ? target.volume() * FlightSoundModel.distanceGain(distance, target.range()) : 0;
            volume += (float) (gain - volume) * .16f;
            pitch += ((float) (target.pitch() * doppler) - pitch) * .2f;
            if (!audible && volume < .002) stop();
        }
    }
}
