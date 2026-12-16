// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.Condensation;
import aerocore.CompressionZones.Point;
import aerocore.ShockField;
import org.lwjgl.BufferUtils;
import java.nio.FloatBuffer;
import java.util.*;

/** Flow-aligned grids keep thin wing vortices resolved without a ship-sized cubic texture. */
public final class CloudGeometry {
    public record Group(int id,Point axis,Point side,Point up,Point min,Point max,int nx,int ny,int nz,int count,FloatBuffer sources){}
    private CloudGeometry(){}
    public static List<Group> groups(Condensation.Definition definition){
        return groups(definition,false);
    }
    public static List<Group> groups(Condensation.Definition definition,boolean far){
        if(definition.emitters().isEmpty())return List.of();
        var main=definition.emitters().stream().filter(e->e.kind()==Condensation.BODY&&e.group()==0).findFirst();
        Point transverse=ShockField.side(main.map(Condensation.Emitter::axis).orElse(definition.emitters().getFirst().axis()));
        var groups=new TreeMap<Integer,List<Condensation.Emitter>>();
        int pockets=0;
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        for(var e:definition.emitters())if(e.kind()==Condensation.TIP||e.kind()==Condensation.LEADING){
            double u=e.at().dot(transverse);
            low=Math.min(low,u);high=Math.max(high,u);
        }
        // Definition.origin can be a wing center or an asymmetric hull origin, so split the actual wing sources.
        double divide=(low+high)*.5;
        for(var e:definition.emitters()){
            boolean pocket=e.kind()==Condensation.POCKET;
            if(pocket&&pockets++>=Condensation.POCKET_SLOTS)continue;
            int group=(e.kind()==Condensation.BODY||pocket)?e.group():(e.at().dot(transverse)<divide?1:2);
            groups.computeIfAbsent(group,k->new ArrayList<>()).add(e);
        }
        var result=new ArrayList<Group>();
        for(var entry:groups.entrySet()){
            var emitters=entry.getValue();
            if(entry.getKey()!=0&&emitters.size()>(far?7:12)){
                emitters=Condensation.budget(emitters,far?7:12);
            }
            Point d=emitters.getFirst().axis(),u=emitters.getFirst().side(),v=d.cross(u);
            double[] b={1e30,1e30,1e30,-1e30,-1e30,-1e30};double smallest=1;
            var data=BufferUtils.createFloatBuffer(emitters.size()*16);
            for(var e:emitters){
                boolean body=e.kind()==Condensation.BODY&&e.group()==0;
                boolean pocket=e.kind()==Condensation.POCKET;
                boolean leading=e.kind()==Condensation.LEADING;
                double radius=e.radius()*(body?1.09:1.16),vertical=e.radiusV()*(body?1.12:leading?1.07:1.16);
                double length=e.length()*(body||leading||pocket?1:1.18);
                var at=project(e.at(),d,u,v);var axis=project(e.axis(),d,u,v);var side=project(e.side(),d,u,v);
                // Bounds account for elliptical orientation instead of inflating thin body clouds into spheres.
                Point up=e.axis().cross(e.side());
                Point sideP=project(e.side(),d,u,v),upP=project(up,d,u,v);
                double scale=body?1.38:pocket?1.15:2.35;
                double[] r={scale*(Math.abs(sideP.x())*radius+Math.abs(upP.x())*vertical)+.15,
                            scale*(Math.abs(sideP.y())*radius+Math.abs(upP.y())*vertical)+.15,
                            scale*(Math.abs(sideP.z())*radius+Math.abs(upP.z())*vertical)+.15};
                Point end=at.plus(axis.times(length));
                if(pocket){
                    // The curved envelope can sag below its tangent frame; keep the full volume in the texture.
                    double sag=.5*Math.abs(e.circulation())*radius*radius;
                    r[0]+=sag*Math.abs(upP.x());r[1]+=sag*Math.abs(upP.y());r[2]+=sag*Math.abs(upP.z());
                }
                if(body){
                    Point shift=upP.times(e.circulation());
                    r[0]+=Math.abs(shift.x());r[1]+=Math.abs(shift.y());r[2]+=Math.abs(shift.z());
                }
                double[] a={at.x(),at.y(),at.z()},z={end.x(),end.y(),end.z()};
                for(int i=0;i<3;i++){b[i]=Math.min(b[i],Math.min(a[i],z[i])-r[i]);b[i+3]=Math.max(b[i+3],Math.max(a[i],z[i])+r[i]);}
                data.put((float)at.x()).put((float)at.y()).put((float)at.z()).put(pocket?3:e.kind());
                data.put((float)axis.x()).put((float)axis.y()).put((float)axis.z()).put((float)length);
                data.put((float)side.x()).put((float)side.y()).put((float)side.z()).put((float)radius);
                data.put((float)e.density()).put((float)vertical).put((float)e.circulation()).put((float)e.speed());
                smallest=Math.min(smallest,Math.min(radius,vertical)*(body?.27:1));
            }
            data.flip();double step=Math.clamp(smallest*.6,.06,1)*(far?1.6:1);int nx,ny,nz;
            int budget=entry.getKey()>=Condensation.POCKET_BASE?(far?1024:2048):far?32_768:65_536;
            do{nx=Math.clamp(8*((int)Math.ceil((b[3]-b[0])/step/8)+1),8,192);ny=Math.clamp(8*((int)Math.ceil((b[4]-b[1])/step/8)+1),8,128);nz=Math.clamp(8*((int)Math.ceil((b[5]-b[2])/step/8)+1),8,96);if((long)nx*ny*nz<=budget&&(long)nx*ny*emitters.size()<=24576)break;step*=1.15;}while(true);
            result.add(new Group(entry.getKey(),d,u,v,new Point(b[0],b[1],b[2]),new Point(b[3],b[4],b[5]),nx,ny,nz,emitters.size(),data));
        }
        return List.copyOf(result);
    }
    private static Point project(Point p,Point d,Point u,Point v){return new Point(p.dot(d),p.dot(u),p.dot(v));}
}
