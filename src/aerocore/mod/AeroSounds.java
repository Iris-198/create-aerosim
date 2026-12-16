// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.EnumMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class AeroSounds {
    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, "aerodynamics");
    public static final DeferredHolder<SoundEvent, SoundEvent> BOOM_CLOSE = register("sonic_boom_close");
    public static final DeferredHolder<SoundEvent, SoundEvent> BOOM_DISTANT = register("sonic_boom_distant");
    public static final DeferredHolder<SoundEvent, SoundEvent> AIRFLOW = register("boundary_airflow");
    public static final DeferredHolder<SoundEvent, SoundEvent> PROPELLER = register("propeller_recording");
    private static final EnumMap<RotorAcoustics.Band, DeferredHolder<SoundEvent, SoundEvent>> ROTOR_LAYERS =
        new EnumMap<>(RotorAcoustics.Band.class);

    static {
        for (var band : RotorAcoustics.Band.values()) ROTOR_LAYERS.put(band, register(band.asset));
    }

    private AeroSounds() {}

    static SoundEvent rotor(RotorAcoustics.Band band) { return ROTOR_LAYERS.get(band).get(); }

    private static DeferredHolder<SoundEvent, SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("aerodynamics", name)));
    }
}
