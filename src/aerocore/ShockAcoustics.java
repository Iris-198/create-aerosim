// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;
import java.util.*;

/** Sound detection uses a continuous analytic shock surface, never the visual mesh or goggles toggle. */
public final class ShockAcoustics {
    public static final double LISTENER_RANGE = 512;
    private ShockAcoustics(){}
    public record Field(ShockField.Definition definition,List<ShockField.Source> sources,double length,double size,double range){}
    public static Field compile(ShockField.Definition definition){
        if(definition==null||definition.mach()<=1||definition.sources().isEmpty())return null;
        // Deterministic bounded proxy set, favoring broad/strong shock sources.
        var sources=new ArrayList<>(definition.sources());sources.sort(Comparator.comparingDouble((ShockField.Source s)->-s.radius()*s.radius()*Math.max(.01,s.pressure()-1)).thenComparingDouble(s->s.nose().x()).thenComparingDouble(s->s.nose().y()).thenComparingDouble(s->s.nose().z()));
        if(sources.size()>128)sources.subList(128,sources.size()).clear();
        double size=Math.max(1,Math.sqrt(Math.abs((definition.maximum().y()-definition.minimum().y())*(definition.maximum().z()-definition.minimum().z()))));
        // The audible Mach cone continues beyond the visual mesh. Cover the full
        // listener sphere even when its origins are offset from the fitted body center.
        double sourceOffset=sources.stream().mapToDouble(s->s.nose().length()).max().orElse(0);
        return new Field(definition,List.copyOf(sources),LISTENER_RANGE+sourceOffset,size,LISTENER_RANGE);
    }
    public static double signed(Field field,Point position){
        var p=position.minus(field.definition.origin());double value=-1e9;
        for(var source:field.sources){double along=p.minus(source.nose()).dot(source.axis());if(along<0||along>field.length)continue;value=Math.max(value,source.phi(p));}
        return value;
    }
    public static boolean crossed(Field field,Point previous,Point current){
        if(previous.minus(current).length()<1e-5)return false;
        double old=signed(field,previous);boolean inside=old>0;Point before=previous;
        // Resolve outside-to-outside fast passages as well as a single boundary crossing.
        for(int i=1;i<=16;i++){
            var p=previous.plus(current.minus(previous).times(i/16.));double value=signed(field,p);boolean next=value>0;
            if(next!=inside&&Math.abs(value-old)>.0001){
                Point lo=before,hi=p;boolean sign=inside;
                for(int k=0;k<18;k++){var mid=lo.plus(hi.minus(lo).times(.5));if((signed(field,mid)>0)==sign)lo=mid;else hi=mid;}
                // A length/range cutoff is not a physical shock surface and must remain silent.
                if(Math.min(Math.abs(signed(field,lo)),Math.abs(signed(field,hi)))<.005)return true;
            }inside=next;old=value;before=p;
        }return false;
    }
    public static double gain(double size,double distance,double range){
        if(!Double.isFinite(distance)||distance>=range||size<=0)return 0;
        return Math.clamp(Math.sqrt(size/4),.2,2.5)*(1-AeroModel.smoothstep(0,range,distance));
    }
    public static double propellerVolume(double angularDegreesPerTick,double layer,double radius){return Math.clamp(Math.abs(angularDegreesPerTick)/64,0,1)*Math.max(0,layer)*Math.clamp(radius,0,32);}
}
