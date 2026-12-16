// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

record SonicBoom(ResourceLocation dimension,double x,double y,double z,float gain,float size,float distance,float range,float radialVelocity) implements CustomPacketPayload {
    static final double RANGE=96;
    SonicBoom(ResourceLocation dimension,double x,double y,double z){this(dimension,x,y,z,1);}
    SonicBoom(ResourceLocation dimension,double x,double y,double z,float gain){this(dimension,x,y,z,gain,4,32,96,0);}
    static final Type<SonicBoom> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(Aerodynamics.MODID,"sonic_boom"));
    static final StreamCodec<FriendlyByteBuf,SonicBoom> CODEC=StreamCodec.of((b,p)->{b.writeResourceLocation(p.dimension);b.writeDouble(p.x);b.writeDouble(p.y);b.writeDouble(p.z);b.writeFloat(p.gain);b.writeFloat(p.size);b.writeFloat(p.distance);b.writeFloat(p.range);b.writeFloat(p.radialVelocity);},b->new SonicBoom(b.readResourceLocation(),b.readDouble(),b.readDouble(),b.readDouble(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat()));
    SonicBoom{if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!Float.isFinite(gain)||gain<0||gain>8||!Float.isFinite(size)||size<=0||size>4096||!Float.isFinite(distance)||distance<0||distance>512||!Float.isFinite(range)||range<=0||range>512||!Float.isFinite(radialVelocity)||Math.abs(radialVelocity)>2000)throw new IllegalArgumentException("invalid boom");}
    aerocore.SonicResponse.Profile response(){var r=aerocore.SonicResponse.profile(size,distance,range,radialVelocity);return new aerocore.SonicResponse.Profile(gain,r.shakeDegrees(),r.duration(),r.pitchStart(),r.pitchEnd());}
    public Type<SonicBoom> type(){return TYPE;}
}
