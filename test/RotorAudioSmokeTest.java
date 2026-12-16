// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import org.joml.Vector3d;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class RotorAudioSmokeTest {
    public static void main(String[] args) throws IOException {
        checkMixAndFallback();
        checkVoiceLimit();
        checkSoundTickBoundary();
        for (var band : RotorAcoustics.Band.values()) {
            try (var audio = resource("assets/aerodynamics/sounds/" + band.asset + ".ogg")) {
                require(new String(audio.readNBytes(4), StandardCharsets.US_ASCII).equals("OggS"), "Rotor loop missing " + band);
            }
        }
        checkLayers();
        System.out.println("RotorAudioSmokeTest: layered audio, blade-pass frequency, voice cap and fallback passed");
    }

    private static void checkMixAndFallback() {
        var body = new UUID(0, 1);
        var hub = new Vector3d(4, 8, 12);
        var blades = List.of(new NativePropellerAudioState.Segment(.2, 80, 4),
            new NativePropellerAudioState.Segment(.4, 100, 6));
        var mixer = NativePropellerAudio.mixed(new NativePropellerAudioState.Rotor(body, BlockPos.ZERO, 120, 45, 3, 2, blades), hub);
        require(mixer != null && mixer.volume() > 0 && mixer.rpm() == 120 && mixer.blades() == 2 && mixer.replacesStock(),
            "A running server rotor must supply a voice independently of stock sound ticks");
        require(NativePropellerAudio.mixed(new NativePropellerAudioState.Rotor(body, BlockPos.ZERO, 0, 45, 3, 2, blades), hub) == null,
            "A stopped rotor must not supply a voice");
        require(NativePropellerAudio.stockGain(false, true, 1) == 1, "No confirmed channel must immediately restore stock");
        require(NativePropellerAudio.stockGain(true, false, 1) == 1, "A passive rotor must retain its stock volume");
        require(NativePropellerAudio.stockGain(true, true, .25f) == .75f, "An active takeover voice must crossfade stock");
        UUID first = NativePropellerAudio.nativeId(body, BlockPos.ZERO);
        require(first.equals(NativePropellerAudio.nativeId(body, BlockPos.ZERO))
            && !first.equals(NativePropellerAudio.nativeId(body, BlockPos.ZERO.east()))
            && !first.equals(NativePropellerAudio.nativeId(new UUID(0, 2), BlockPos.ZERO)),
            "A rotor key must identify one specific hub across native observations and packet samples");
    }

    private static void checkVoiceLimit() {
        Map<UUID, NativePropellerAudio.Sample> candidates = new HashMap<>();
        for (int i = 1; i <= 12; i++) {
            candidates.put(new UUID(0, i), new NativePropellerAudio.Sample(new Vector3d(i, 0, 0), .5f, 80, 2, false));
        }
        candidates.put(new UUID(1, 0), new NativePropellerAudio.Sample(new Vector3d(0, 0, 0), 0, 80, 2, false));
        candidates.put(new UUID(2, 0), new NativePropellerAudio.Sample(new Vector3d(129, 0, 0), 1, 80, 2, false));
        var selected = NativePropellerAudio.nearest(candidates, new Vector3d());
        require(selected.size() == 8 && selected.getFirst().getKey().equals(new UUID(0, 1))
            && selected.getLast().getKey().equals(new UUID(0, 8)), "Use only the nearest audible eight rotors");
    }

    private static void checkLayers() {
        require(RotorAcoustics.bladePassHz(4, 240) == 16 && RotorAcoustics.bladePassHz(2, -240) == 8,
            "Blade passages must follow blade count and signed RPM");
        require(sampleBandAt(20) == RotorAcoustics.Band.IDLE && sampleBandAt(140) == RotorAcoustics.Band.CRUISE
            && sampleBandAt(260) == RotorAcoustics.Band.TAKEOFF, "Each speed band must select a distinct sample");
        require(RotorAcoustics.layers(90, 5, 1).stream().filter(layer -> layer.band().hz == 0
            && layer.band() != RotorAcoustics.Band.WASH).count() == 2,
            "Low-to-mid crossover needs both samples");
        var low = RotorAcoustics.layers(25, 8, 1);
        require(layer(low, RotorAcoustics.Band.WASH).gain() > layer(low, RotorAcoustics.Band.IDLE).gain() * 3,
            "Low-speed rotor audio must be wind-led");
        require(low.stream().filter(layer -> layer.band().hz > 0).allMatch(layer -> layer.gain() < .06),
            "Low-speed blade tones must be subdued");
        require(layer(RotorAcoustics.layers(110, 8, 1), RotorAcoustics.Band.CRUISE).rate()
            < layer(RotorAcoustics.layers(175, 8, 1), RotorAcoustics.Band.CRUISE).rate(),
            "The layer must glide in pitch across the speed transition");
        require(RotorAcoustics.playbackGain(.6, 250) > RotorAcoustics.playbackGain(.6, 25) * 1.6,
            "High RPM must be more audible at the same source level");
        for (double hz = 4; hz <= 350; hz += .5) {
            final double target = hz;
            var pulses = RotorAcoustics.layers(260, hz, 1).stream().filter(layer -> layer.band().hz > 0).toList();
            require(!pulses.isEmpty() && pulses.stream().allMatch(layer -> Math.abs(layer.band().hz * layer.rate()-target) < .001),
                "Active pulse bands must reproduce the blade-pass frequency throughout a crossover");
        }
    }

    private static RotorAcoustics.Band sampleBandAt(double rpm) {
        return RotorAcoustics.layers(rpm, 0, 1).stream().filter(layer -> layer.band().hz == 0
            && layer.band() != RotorAcoustics.Band.WASH).findFirst().orElseThrow().band();
    }

    private static RotorAcoustics.Layer layer(List<RotorAcoustics.Layer> layers, RotorAcoustics.Band band) {
        return layers.stream().filter(layer -> layer.band() == band).findFirst().orElseThrow();
    }

    private static void checkSoundTickBoundary() throws IOException {
        var mixer = readClass("aerocore/mod/NativePropellerAudio");
        var bearing = readClass("aerocore/mod/mixin/RotorBearingSoundMixin");
        require(hasCall(bearing, "aerodynamics$publishRotor", mixer.name, "capture", false),
            "The Create bearing tick must publish independent rotor observations");
        var nativeSound = readClass("aerocore/mod/mixin/NativePropellerSoundMixin");
        require(hasCall(nativeSound, "aerodynamics$crossfade", mixer.name, "stockGain", false),
            "The native sound must apply the stock crossfade");
        for (var soundTick : List.of(nativeSound, readClass(mixer.name + "$HubPropellerSound"),
                                    readClass("aerocore/mod/FlightSoundClient$Airflow"))) {
            require(!hasCall(soundTick, null, "net/minecraft/client/sounds/SoundManager", null, false),
                "Sound ticks must not interact with SoundManager: " + soundTick.name);
        }
        String manager = "net/minecraft/client/sounds/SoundManager";
        require(!hasCall(mixer, "stockGain", manager, null, false), "Native sound ticks must only observe the playback state");
        require(hasCall(mixer, "postTick", manager, "play", true) && hasCall(mixer, "stop", manager, "stop", false),
            "Manager lifecycle operations must be driven by ClientTickEvent.Post");
    }

    private static boolean hasCall(ClassNode type, String method, String owner, String name, boolean postOnly) {
        for (var candidate : type.methods) {
            if (method != null && !candidate.name.equals(method)) continue;
            if (postOnly && !candidate.desc.contains("ClientTickEvent$Post")) continue;
            for (var instruction : candidate.instructions) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(owner)
                    && (name == null || name.equals(call.name))) return true;
            }
        }
        return false;
    }

    private static ClassNode readClass(String path) throws IOException {
        try (var input = resource(path + ".class")) {
            var node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static java.io.InputStream resource(String path) {
        var input = RotorAudioSmokeTest.class.getClassLoader().getResourceAsStream(path);
        require(input != null, "Missing " + path);
        return input;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
