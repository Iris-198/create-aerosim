// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingFit;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

final class WingFitCodec {
    private WingFitCodec(){}
    static CompoundTag save(WingFit f){var t=new CompoundTag();t.putInt("Mode",f.mode());t.putDouble("Root",f.rootChord());t.putDouble("Tip",f.tipChord());t.putDouble("Sweep",f.leadingSweep());t.putDouble("Span",f.span());t.putDouble("Blend",f.blend());return t;}
    static WingFit load(CompoundTag t){return t.isEmpty()?WingFit.CUSTOM:new WingFit(t.getInt("Mode"),t.getDouble("Root"),t.getDouble("Tip"),t.getDouble("Sweep"),t.getDouble("Span"),t.getDouble("Blend"));}
    static WingFit read(FriendlyByteBuf b){return new WingFit(b.readVarInt(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble());}
    static void write(FriendlyByteBuf b,WingFit f){b.writeVarInt(f.mode());b.writeDouble(f.rootChord());b.writeDouble(f.tipChord());b.writeDouble(f.leadingSweep());b.writeDouble(f.span());b.writeDouble(f.blend());}
}
