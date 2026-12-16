// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.CompressionZones.Point;
import aerocore.FlightSnapshot.Rotor;
import aerocore.WingSurface;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import org.joml.Vector3dc;

/** A rotor needs rotation relative to a supporting part and a blade extending away from its shaft. */
final class RotorMotion {
    private RotorMotion() {}

    static Rotor identify(ServerSubLevel sub, SailWing wing, WingSurface surface,
                          double partial, BodyConstraints.RotorJoint joint) {
        if(wing.integrated())return null;
        Vector3d relative, hub;
        if(wing.contraption()!=null){
            if(!wing.contraption().sable$isValid() || NativePropeller.owns(wing.contraption()))return null;
            var first=BladeGeometry.motionOmega(wing,0,.5);
            var last=BladeGeometry.motionOmega(wing,.5,1);
            if(first.lengthSquared()<.04 || last.lengthSquared()<.04
                    || first.dot(last)<.94*first.length()*last.length())return null;
            relative=partial<=.5?first:last;
            hub=new Vector3d(wing.pose((float)partial).position());
        }else{
            if(joint==null)return null;
            relative=sub.logicalPose().transformNormalInverse(new Vector3d(joint.relativeWorldOmega()));
            hub=joint.hub();
        }
        return geometry(surface,hub,relative);
    }

    static WingSurface phase(WingSurface surface, Rotor rotor, double seconds) {
        var a = rotor.axis();
        var hub = rotor.hub();
        return rotate(surface, new Vector3d(hub.x(), hub.y(), hub.z()),
            new Quaterniond().rotationAxis(rotor.rate()*seconds, a.x(), a.y(), a.z()));
    }

    private static WingSurface rotate(WingSurface s, Vector3dc pivot, Quaterniond rotation) {
        var centre = rotation.transform(new Vector3d(s.x(), s.y(), s.z()).sub(pivot)).add(pivot);
        var chord = rotation.transform(new Vector3d(s.forwardX(), s.forwardY(), s.forwardZ()));
        var span = rotation.transform(new Vector3d(s.spanX(), s.spanY(), s.spanZ()));
        var normal = rotation.transform(new Vector3d(s.nx(), s.ny(), s.nz()));
        return s.withPlacement(centre.x, centre.y, centre.z, chord.x, chord.y, chord.z,
            normal.x, normal.y, normal.z, span.x, span.y, span.z);
    }

    static Rotor geometry(WingSurface surface, Vector3dc hub, Vector3dc relative) {
        double rate=relative.length();
        if(!Double.isFinite(rate) || rate<.2 || !hub.isFinite())return null;
        var axis=new Vector3d(relative).div(rate);
        var span=new Vector3d(surface.spanX(),surface.spanY(),surface.spanZ());
        double shaftComponent=axis.dot(span);
        if(Math.abs(shaftComponent)>.60)return null;
        var p=new Vector3d(surface.x(),surface.y(),surface.z()).sub(hub);
        var bounds=surface.planform().bounds();
        var a=new Vector3d(span).mul(bounds[1]).add(p);
        var b=new Vector3d(span).mul(bounds[3]).add(p);
        double r0=axis.cross(a,new Vector3d()).length(), r1=axis.cross(b,new Vector3d()).length();
        if(!Double.isFinite(r0+r1) || Math.abs(r0-r1)<.15*Math.max(.1,bounds[3]-bounds[1]))return null;
        return new Rotor(new Point(hub.x(),hub.y(),hub.z()),new Point(axis.x,axis.y,axis.z),rate,r1>r0?1:-1);
    }
}
