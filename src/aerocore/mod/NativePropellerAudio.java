// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.FlightSoundModel;
import aerocore.ShockAcoustics;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3d;

/** One layered voice per rotor. Only the post-tick event changes the sound engine's collection. */
@EventBusSubscriber(modid = "aerodynamics", value = Dist.CLIENT)
public final class NativePropellerAudio {
    static final int MAX_VOICES = 8;
    private static final int SOURCE_TIMEOUT = 10;
    private static final int RETRY_TICKS = 20;
    private static final double RANGE = 128;
    private static final UUID WORLD = new UUID(0, 0);
    private static final Map<UUID, LocalRotor> LOCAL = new HashMap<>();
    private static final Map<Contraption, BladeLayout> BLADES = new WeakHashMap<>();
    private static final Map<UUID, Voice> LOOPS = new HashMap<>();
    private static List<NativePropellerAudioState.Rotor> nativeRotors = List.of();
    private static List<FlightSoundState.Source> fitted = List.of();
    private static ClientLevel level;
    private static long tick;
    private static long nativeAt, fittedAt;

    private static final ClassValue<java.util.Optional<Field>> NATIVE_BEARING = new ClassValue<>() {
        @Override protected java.util.Optional<Field> computeValue(Class<?> type) {
            try {
                return java.util.Optional.of(type.getField("be"));
            } catch (NoSuchFieldException ignored) {
                return java.util.Optional.empty();
            }
        }
    };

    private NativePropellerAudio() {}

    private record BladeLayout(double radius, int count) {}
    private record LocalRotor(Sample sample, BlockEntity bearing, long seen) {}
    record Sample(Vector3d hub, float volume, double rpm, int blades, boolean replacesStock) {}

    static void receive(NativePropellerAudioState update) {
        if (level == null || level != Minecraft.getInstance().level) return;
        nativeRotors = update.rotors();
        nativeAt = tick;
    }

    static void receiveFitted(FlightSoundState update) {
        if (level == null || level != Minecraft.getInstance().level || !level.dimension().location().equals(update.dimension())) return;
        fitted = update.sources().stream().filter(source -> source.kind() == 1).toList();
        fittedAt = tick;
    }

    /** Called by the native sound mixin. A sound tick may report state and adjust its own volume. */
    public static float stockGain(SoundInstance sound) {
        var field = NATIVE_BEARING.get(sound.getClass());
        if (field.isEmpty()) return 1;
        try {
            if (!(field.get().get(sound) instanceof BlockEntity bearing) || bearing.isRemoved() || bearing.getLevel() != level) return 1;
            UUID id = nativeId(bearing);
            var voice = LOOPS.get(id);
            return (float)(stockGain(voice != null && voice.confirmed, voice != null && voice.target.replacesStock(),
                voice == null ? 0 : voice.fade) * SonicBoomClient.rotorMix());
        } catch (IllegalAccessException ignored) {
            return 1;
        }
    }

    static float stockGain(boolean confirmed, boolean controlled, float fade) {
        return confirmed && controlled ? 1 - fade : 1;
    }

    /** Native and mechanical bearings publish even when no stock sound instance exists. */
    public static void capture(MechanicalBearingBlockEntity bearing) {
        if (level == null || bearing.getLevel() != level) return;
        var moved = bearing.getMovedContraption();
        if (moved == null || !moved.isAlive() || moved.getContraption() == null) return;
        double angular = Math.abs(bearing.getAngularSpeed());
        if (!Double.isFinite(angular) || angular < .06) return;
        boolean isNative = bearing instanceof BlockEntityPropeller propeller && NativeRotorForces.isNative(propeller);
        UUID id = isNative ? nativeId(bearing) : moved.getUUID();
        var pos = bearing.getBlockPos();
        Vector3d hub = hub(pos);
        var sub = Sable.HELPER.getContaining(bearing);
        if (sub != null) sub.logicalPose().transformPosition(hub);
        if (!hub.isFinite()) return;

        var axis = moved.getRotationAxis();
        BladeLayout blades;
        if (isNative && bearing instanceof BlockEntityPropeller propeller) {
            var plan = RotorWingPlan.of(propeller, moved);
            blades = new BladeLayout(plan.radius(), plan.blades.size());
        } else {
            blades = BLADES.computeIfAbsent(moved.getContraption(), contraption -> blades(contraption, axis));
        }
        if (blades.count() == 0 && !isNative) return;
        double radiansPerSecond = angular * Math.PI / 9;
        double size = Math.max(1, blades.radius());
        float gain = isNative ? (float) Math.min(1, ShockAcoustics.propellerVolume(angular, 1, size))
            : (float) FlightSoundModel.blade(radiansPerSecond);
        LOCAL.put(id, new LocalRotor(new Sample(hub, gain, angular / .3, blades.count(), isNative), bearing, tick));
    }

    private static BladeLayout blades(Contraption contraption, Direction.Axis axis) {
        if (axis == null) return new BladeLayout(0, 0);
        double radius = 0;
        Set<Integer> sectors = new HashSet<>();
        for (var entry : contraption.getBlocks().entrySet()) {
            if (!SailCompatibility.isSail(entry.getValue().state())) continue;
            BlockPos p = entry.getKey();
            int a = axis == Direction.Axis.X ? p.getY() : p.getX();
            int b = axis == Direction.Axis.Z ? p.getY() : p.getZ();
            double distance = Math.hypot(a, b);
            if (distance < .5) continue;
            radius = Math.max(radius, distance + .5);
            sectors.add(Math.floorMod((int) Math.round(Math.atan2(b, a) * 4 / Math.PI), 8));
        }
        return new BladeLayout(radius, sectors.size());
    }

    @SubscribeEvent
    public static void postTick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var manager = mc.getSoundManager();
        if (level != mc.level) {
            for (var voice : LOOPS.values()) stop(manager, voice);
            LOOPS.clear();
            LOCAL.clear();
            BLADES.clear();
            nativeRotors = List.of();
            fitted = List.of();
            level = mc.level;
        }
        if (level == null || mc.player == null || mc.isPaused()) return;
        tick++;
        var candidates = candidates();
        var listener = new Vector3d(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ());
        var selected = nearest(candidates, listener);
        Map<UUID, Sample> wanted = new HashMap<>();
        for (var entry : selected) wanted.put(entry.getKey(), entry.getValue());

        for (var it = LOOPS.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            if (!wanted.containsKey(entry.getKey())) {
                stop(manager, entry.getValue());
                it.remove();
            }
        }
        for (var entry : selected) {
            var voice = LOOPS.computeIfAbsent(entry.getKey(), id -> new Voice(entry.getValue()));
            voice.update(entry.getValue(), listener);
            var layers = RotorAcoustics.layers(voice.rpm, RotorAcoustics.bladePassHz(voice.target.blades(), voice.rpm), voice.doppler);
            for (var loop : voice.loops.values()) loop.setGain(0);
            for (var layer : layers) {
                var loop = voice.loops.get(layer.band());
                if (loop == null && tick >= voice.retry.getOrDefault(layer.band(), 0L)) {
                    loop = new HubPropellerSound(voice, layer);
                    voice.loops.put(layer.band(), loop);
                    manager.play(loop);
                }
                if (loop != null) {
                    loop.setGain(layer.gain());
                    loop.rate = layer.rate();
                }
            }
            voice.confirmed = false;
            for (var it = voice.loops.entrySet().iterator(); it.hasNext();) {
                var slot = it.next();
                var loop = slot.getValue();
                if (loop.isStopped() || tick - loop.started > 4 && !manager.isActive(loop)) {
                    voice.retry.put(slot.getKey(), tick + RETRY_TICKS);
                    stop(manager, loop);
                    it.remove();
                } else if (loop.silent()) {
                    stop(manager, loop);
                    it.remove();
                } else if (slot.getKey().hz == 0 && loop.advanced && manager.isActive(loop)) {
                    voice.confirmed = true;
                }
            }
            voice.fade = voice.confirmed ? Math.min(1, voice.fade + .16f) : 0;
        }
    }

    static List<Map.Entry<UUID, Sample>> nearest(Map<UUID, Sample> candidates, Vector3d listener) {
        return candidates.entrySet().stream()
            .filter(entry -> entry.getValue().volume() > .002 && entry.getValue().hub().distanceSquared(listener) < RANGE * RANGE)
            .sorted(Comparator.<Map.Entry<UUID, Sample>>comparingDouble(entry -> entry.getValue().hub().distanceSquared(listener))
                .thenComparing(Map.Entry::getKey))
            .limit(MAX_VOICES).toList();
    }

    private static Map<UUID, Sample> candidates() {
        var candidates = new HashMap<UUID, Sample>();
        if (tick - fittedAt <= SOURCE_TIMEOUT) {
            for (var source : fitted) {
                candidates.put(source.id(), new Sample(new Vector3d(source.x(), source.y(), source.z()),
                    source.volume(), source.rpm(), source.blades(), false));
            }
        }
        LOCAL.values().removeIf(local -> tick - local.seen() > 2 || local.bearing().isRemoved());
        for (var entry : LOCAL.entrySet()) {
            candidates.putIfAbsent(entry.getKey(), entry.getValue().sample());
        }
        if (tick - nativeAt <= SOURCE_TIMEOUT && !nativeRotors.isEmpty()) {
            var container = SubLevelContainer.getContainer(level);
            for (var rotor : nativeRotors) {
                var sub = container == null ? null : container.getSubLevel(rotor.ship());
                if (sub == null) continue;
                Vector3d at = sub.logicalPose().transformPosition(hub(rotor.position()));
                var sample = mixed(rotor, at);
                if (sample != null) candidates.put(nativeId(rotor.ship(), rotor.position()), sample);
            }
        }
        return candidates;
    }

    static Sample mixed(NativePropellerAudioState.Rotor rotor, Vector3d hub) {
        double rpm = Math.abs(rotor.rpm());
        double radius = rotor.radius();
        if (!hub.isFinite() || !Double.isFinite(rpm + radius + rotor.phase()) || radius <= 0 || rpm < .2) return null;
        double tipRatio = Math.clamp(rpm * Math.TAU / 60 * radius / 343, 0, 2);
        var segments = rotor.segments();
        double maxLoad = segments.stream().mapToDouble(NativePropellerAudioState.Segment::load).max().orElse(1);
        double mean = 0, power = 0, weighted = 0;
        for (int i = 0; i < segments.size(); i++) {
            var segment = segments.get(i);
            double contribution = Math.min(2, Math.abs(segment.angleOfAttack()) * 2.2
                + Math.clamp(segment.localSpeed() / 343, 0, 1.5) * .45
                + Math.clamp(segment.load() / Math.max(1e-6, maxLoad), 0, 1.5) * .55);
            mean += contribution;
            power += contribution * contribution;
            weighted += contribution * Math.cos(Math.toRadians(rotor.phase()) + Math.TAU * i / segments.size());
        }
        int samples = Math.max(1, segments.size());
        double envelope = Math.clamp((weighted / samples) / Math.max(.1, mean / samples), -1, 1);
        double gain = Math.clamp(.72 + Math.sqrt(power / samples) * .42 + tipRatio * .18 + envelope * .08, .35, 1.55);
        float volume = (float) Math.clamp(ShockAcoustics.propellerVolume(rpm * .3, 1, radius) * gain, 0, 1);
        return Float.isFinite(volume) ? new Sample(hub, volume, rpm, rotor.bladeCount(), true) : null;
    }

    private static void stop(SoundManager manager, Voice voice) {
        for (var loop : voice.loops.values()) stop(manager, loop);
    }

    private static void stop(SoundManager manager, HubPropellerSound sound) {
        sound.finish();
        manager.stop(sound);
    }

    private static UUID nativeId(BlockEntity bearing) {
        var sub = Sable.HELPER.getContaining(bearing);
        return nativeId(sub == null ? WORLD : sub.getUniqueId(), bearing.getBlockPos());
    }

    static UUID nativeId(UUID ship, BlockPos position) {
        return UUID.nameUUIDFromBytes(("native_rotor:" + ship + ":" + position.asLong()).getBytes(StandardCharsets.UTF_8));
    }

    private static Vector3d hub(BlockPos pos) {
        return new Vector3d(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
    }

    private static final class Voice {
        final EnumMap<RotorAcoustics.Band, HubPropellerSound> loops = new EnumMap<>(RotorAcoustics.Band.class);
        final EnumMap<RotorAcoustics.Band, Long> retry = new EnumMap<>(RotorAcoustics.Band.class);
        final Vector3d position;
        Sample target;
        Vector3d lastListener;
        boolean confirmed;
        float fade;
        double rpm, doppler = 1, volume;

        Voice(Sample initial) {
            target = initial;
            position = new Vector3d(initial.hub());
            rpm = initial.rpm();
        }

        void update(Sample next, Vector3d listener) {
            target = next;
            rpm += (target.rpm() - rpm) * .4;
            var delta = new Vector3d(target.hub()).sub(position).mul(.5);
            position.add(delta);
            var ray = new Vector3d(listener).sub(position);
            double distance = ray.length();
            if (distance > 1e-6) ray.div(distance);
            double receiver = lastListener == null ? 0 : ray.dot(new Vector3d(listener).sub(lastListener)) * 20;
            lastListener = listener;
            double nextDoppler = FlightSoundModel.doppler(-ray.dot(delta) * 20, -receiver, 343);
            doppler += (Math.clamp(nextDoppler, .85, 1.2) - doppler) * .35;
            volume = RotorAcoustics.playbackGain(target.volume(), rpm) * FlightSoundModel.distanceGain(distance, RANGE);
        }
    }

    private static final class HubPropellerSound extends AbstractTickableSoundInstance {
        private final Voice voice;
        private final long started = NativePropellerAudio.tick;
        private boolean advanced;
        private float gain, blend, rate;
        private long lastAudible = started;

        HubPropellerSound(Voice voice, RotorAcoustics.Layer layer) {
            super(AeroSounds.rotor(layer.band()), SoundSource.AMBIENT, RandomSource.create());
            this.voice = voice;
            x = voice.position.x;
            y = voice.position.y;
            z = voice.position.z;
            rate = pitch = layer.rate();
            volume = 0;
            looping = true;
            attenuation = Attenuation.NONE;
        }

        void setGain(float value) {
            gain = value;
            if (value > 0) lastAudible = NativePropellerAudio.tick;
        }

        boolean silent() { return gain == 0 && NativePropellerAudio.tick - lastAudible > 5; }

        @Override public boolean canStartSilent() { return true; }

        void finish() { stop(); }

        @Override public void tick() {
            x = voice.position.x;
            y = voice.position.y;
            z = voice.position.z;
            blend += (gain - blend) * .50f;
            pitch += (rate - pitch) * .45f;
            volume = (float) (voice.volume * voice.fade * blend * SonicBoomClient.rotorMix());
            advanced = true;
        }
    }
}
