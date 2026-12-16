// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.Condensation;
import aerocore.CompressionZones.Point;
import java.util.*;

/** Source motion follows simulation updates; density turbulence evolves on the GPU each frame. */
final class CloudFrame {
    private Condensation.Definition previous,target;private long updated;
    CloudFrame(Condensation.Definition d){target=d;updated=System.nanoTime();}
    void update(Condensation.Definition d){if(d.equals(target))return;previous=sample();target=d;updated=System.nanoTime();}
    Condensation.Definition sample(){
        double t=Math.clamp((System.nanoTime()-updated)/50_000_000.0,0,1);
        if(previous==null||t>=1||previous.origin().minus(target.origin()).length()>.001)return target;
        var out=new ArrayList<Condensation.Emitter>();
        var taken=new boolean[previous.emitters().size()];
        for(var b:target.emitters()){
            int nearest=-1;
            double distance=b.kind()==Condensation.BODY || Condensation.rotorTip(b)?Double.POSITIVE_INFINITY:3;
            for(int i=0;i<taken.length;i++){
                if(taken[i])continue;
                var a=previous.emitters().get(i);
                if(a.kind()!=b.kind()||a.group()!=b.group()||a.axis().dot(b.axis())<.1)continue;
                double d=a.at().minus(b.at()).length();
                if(d<distance){distance=d;nearest=i;}
            }
            if(nearest<0)out.add(b);
            else{
                taken[nearest]=true;
                out.add(mix(previous.emitters().get(nearest),b,t));
            }
        }
        return new Condensation.Definition(target.origin(),out);
    }
    static Condensation.Emitter mix(Condensation.Emitter a,Condensation.Emitter b,double t){
        Point axis=a.axis().dot(b.axis())<-.8?b.axis():mix(a.axis(),b.axis(),t).unit();
        Point side=a.side().dot(b.side())<0?b.side():mix(a.side(),b.side(),t);
        side=side.minus(axis.times(side.dot(axis)));
        if(side.length()<1e-5)side=aerocore.ShockField.side(axis);
        Point at=mix(a.at(),b.at(),t);
        if(Condensation.rotorTip(b)){
            var delta=b.at().minus(a.at());
            var normals=b.side().minus(a.side());
            double span2=normals.dot(normals);
            double radius=span2>.001?delta.dot(normals)/span2:0;
            // Infer the common radial distance from the two measured tip normals.
            if(radius>0 && a.axis().dot(b.axis())>.9){
                Point radial=mix(a.side(),b.side(),t);
                radial=radial.minus(axis.times(radial.dot(axis)));
                if(radial.length()>.1){
                    side=radial.unit();
                    at=at.plus(side.minus(radial).times(radius));
                }
            }
        }
        double density=lerp(a.density(),b.density(),t);
        return new Condensation.Emitter(b.kind(),b.group(),at,axis,side.unit(),lerp(a.radius(),b.radius(),t),
                lerp(a.radiusV(),b.radiusV(),t),lerp(a.length(),b.length(),t),density,
                lerp(a.circulation(),b.circulation(),t),lerp(a.speed(),b.speed(),t));
    }
    private static double lerp(double a,double b,double t){return a+(b-a)*t;}
    private static Point mix(Point a,Point b,double t){return a.times(1-t).plus(b.times(t));}
}
