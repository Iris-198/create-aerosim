// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.mixin;

import aerocore.mod.NativePropellerAudio;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.propeller.bearing.sound.PropellerBearingSoundInstance", remap = false)
public abstract class NativePropellerSoundMixin extends AbstractTickableSoundInstance {
    protected NativePropellerSoundMixin(SoundEvent event, SoundSource source, RandomSource random) {
        super(event, source, random);
    }

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void aerodynamics$crossfade(CallbackInfo callback) {
        if (!isStopped()) volume *= NativePropellerAudio.stockGain(this);
    }
}
