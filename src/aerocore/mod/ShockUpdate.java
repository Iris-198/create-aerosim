// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.CompressionZones.Point;
import aerocore.ShockField;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.UUID;

/** Full bounded definition on a rebuild, Mach alone between rebuilds, or explicit clear. */
public record ShockUpdate(ResourceLocation dimension, UUID ship, float mach, ShockField.Definition definition)
        implements CustomPacketPayload {
    public static final Type<ShockUpdate> TYPE=new Type<>(
            ResourceLocation.fromNamespaceAndPath(Aerodynamics.MODID,"shock_field"));
    public static final StreamCodec<FriendlyByteBuf,ShockUpdate> CODEC=new StreamCodec<>() {
        @Override public ShockUpdate decode(FriendlyByteBuf b) {
            var dimension=b.readResourceLocation();
            var ship=b.readUUID();
            float mach=b.readFloat();
            if(!Float.isFinite(mach)||mach<0)throw new IllegalArgumentException("invalid Mach");
            if(!b.readBoolean())return new ShockUpdate(dimension,ship,mach,null);
            Point origin=new Point(finite(b.readDouble()),finite(b.readDouble()),finite(b.readDouble()));
            Point downstream=axis(b);
            double buildMach=finite(b.readFloat()),length=finite(b.readFloat());
            Point min=point(b),max=point(b);
            int count=bounded(b,ShockField.MAX_SOURCES);
            var sources=new ArrayList<ShockField.Source>(count);
            for(int i=0;i<count;i++){
                Point nose=point(b),direction=axis(b);
                double beta=finite(b.readFloat()),mu=finite(b.readFloat()),radius=finite(b.readFloat()),pressure=finite(b.readFloat());
                if(beta<=0 || beta>1.571 || mu<=0 || mu>1.571 || radius<=0 || pressure<.999)
                    throw new IllegalArgumentException("invalid shock source");
                sources.add(new ShockField.Source(nose,direction,beta,mu,radius,pressure));
            }
            int fans=bounded(b,ShockField.MAX_FANS);
            var expansion=new ArrayList<ShockField.Fan>(fans);
            for(int i=0;i<fans;i++)expansion.add(new ShockField.Fan(point(b),axis(b),finite(b.readFloat())));
            return new ShockUpdate(dimension,ship,mach,
                    new ShockField.Definition(origin,downstream,buildMach,length,min,max,sources,expansion));
        }

        @Override public void encode(FriendlyByteBuf b,ShockUpdate p) {
            b.writeResourceLocation(p.dimension);
            b.writeUUID(p.ship);
            b.writeFloat(p.mach);
            var d=p.definition;
            b.writeBoolean(d!=null);
            if(d==null)return;
            b.writeDouble(d.origin().x());b.writeDouble(d.origin().y());b.writeDouble(d.origin().z());
            point(b,d.downstream());b.writeFloat((float)d.mach());b.writeFloat((float)d.length());
            point(b,d.minimum());point(b,d.maximum());
            b.writeVarInt(d.sources().size());
            for(var source:d.sources()){
                point(b,source.nose());point(b,source.axis());b.writeFloat((float)source.beta());
                b.writeFloat((float)source.mu());b.writeFloat((float)source.radius());b.writeFloat((float)source.pressure());
            }
            b.writeVarInt(d.fans().size());
            for(var fan:d.fans()){point(b,fan.at());point(b,fan.normal());b.writeFloat((float)fan.turn());}
        }
    };

    private static int bounded(FriendlyByteBuf b,int max){
        int n=b.readVarInt();
        if(n<0||n>max)throw new IllegalArgumentException("shock field budget exceeded");
        return n;
    }
    private static double finite(double x){
        if(!Double.isFinite(x))throw new IllegalArgumentException("nonfinite shock coordinate");
        return x;
    }
    private static Point point(FriendlyByteBuf b){return new Point(finite(b.readFloat()),finite(b.readFloat()),finite(b.readFloat()));}
    private static Point axis(FriendlyByteBuf b){
        var p=point(b);double length=p.length();
        if(Math.abs(length-1)>1e-4)throw new IllegalArgumentException("invalid shock axis");
        return p.unit();
    }
    private static void point(FriendlyByteBuf b,Point p){
        b.writeFloat((float)p.x());b.writeFloat((float)p.y());b.writeFloat((float)p.z());
    }

    @Override public Type<ShockUpdate> type(){return TYPE;}
}

