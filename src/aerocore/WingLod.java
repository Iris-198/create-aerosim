// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** Area/first-moment conserving span binning; cannot mix different polar settings or editing cells. */
public final class WingLod {
    private WingLod(){}
    public static WingAerodynamics.Domain reduce(WingAerodynamics.Domain d,int bands){
        if(bands>=12||d.elements().size()<=bands||d.shape()==null)return d;
        var b=d.shape().bounds();double width=Math.max(.001,b[3]-b[1]);
        record Key(UUID id,WingPartition.Parameters p,int bin){}
        var groups=new LinkedHashMap<Key,double[]>();
        for(var e:d.elements()){
            int bin=Math.clamp((int)((e.spanPosition()-b[1])/width*bands),0,bands-1);
            var a=groups.computeIfAbsent(new Key(e.id(),e.parameters(),bin),k->new double[7]);double area=e.area();
            a[0]+=area;a[1]+=area*e.chordPosition();a[2]+=area*e.spanPosition();a[3]+=area*e.chord();a[4]+=area*e.sweep();a[5]+=area*e.exposure();
        }
        var elements=new ArrayList<WingAerodynamics.Element>();for(var entry:groups.entrySet()){var k=entry.getKey();var a=entry.getValue();elements.add(new WingAerodynamics.Element(k.id,a[0],a[1]/a[0],a[2]/a[0],a[3]/a[0],a[4]/a[0],k.p,a[5]/a[0]));}
        return d.withElements(elements);
    }
}
