// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.Condensation;
import aerocore.CompressionZones.Point;
import net.minecraft.network.FriendlyByteBuf;
import java.util.*;

final class CloudCodec {
    private CloudCodec(){}
    static Condensation.Definition read(FriendlyByteBuf b){
        if(!b.readBoolean())return null;Point origin=point(b,true);int count=b.readVarInt();if(count<0||count>Condensation.MAX_EMITTERS)throw new IllegalArgumentException("too many cloud emitters");
        var out=new ArrayList<Condensation.Emitter>();
        for(int i=0;i<count;i++)out.add(new Condensation.Emitter(b.readVarInt(),b.readVarInt(),point(b,false),point(b,false),point(b,false),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat()));
        return new Condensation.Definition(origin,out);
    }
    static void write(FriendlyByteBuf b,Condensation.Definition definition){
        b.writeBoolean(definition!=null);if(definition==null)return;point(b,definition.origin(),true);b.writeVarInt(definition.emitters().size());
        for(var e:definition.emitters()){b.writeVarInt(e.kind());b.writeVarInt(e.group());point(b,e.at(),false);point(b,e.axis(),false);point(b,e.side(),false);for(double v:new double[]{e.radius(),e.radiusV(),e.length(),e.density(),e.circulation(),e.speed()})b.writeFloat((float)v);}
    }
    private static Point point(FriendlyByteBuf b,boolean wide){return new Point(wide?b.readDouble():b.readFloat(),wide?b.readDouble():b.readFloat(),wide?b.readDouble():b.readFloat());}
    private static void point(FriendlyByteBuf b,Point p,boolean wide){if(wide){b.writeDouble(p.x());b.writeDouble(p.y());b.writeDouble(p.z());}else{b.writeFloat((float)p.x());b.writeFloat((float)p.y());b.writeFloat((float)p.z());}}
}
