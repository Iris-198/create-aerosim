// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Smooth angular velocity in aircraft coordinates, sampled from interpolated render poses. */
public final class CloudMotion {
    private final Quaterniond previous = new Quaterniond();
    private final Quaterniond change = new Quaterniond();
    private final Vector3d angular = new Vector3d();
    private double time = Double.NaN;
    private Vector3d location;
    private final Vector3d textureOrigin=new Vector3d();

    public double lastSeen() {
        return time;
    }

    public Matrix4f textureFrame(Matrix4d model) {
        var next=model.getTranslation(new Vector3d());
        if(location!=null){
            var delta=new Vector3d(next).sub(location);
            if(delta.lengthSquared()<1600)textureOrigin.fma(.035,delta);
        }
        location=next;
        return new Matrix4f(model).setTranslation((float)textureOrigin.x,(float)textureOrigin.y,(float)textureOrigin.z);
    }

    public Point update(Quaterniondc orientation, double now) {
        double dt = now - time;
        if (!Double.isFinite(dt) || dt < 0 || dt > .25) {
            angular.zero();
        } else if (dt > 1e-5) {
            previous.conjugate(change).mul(orientation).normalize();
            double rate = Math.copySign(2 / dt, change.w);
            var target = new Vector3d(change.x * rate, change.y * rate, change.z * rate);
            if (target.lengthSquared() > 16) target.normalize(4);
            angular.lerp(target, 1 - Math.exp(-dt / .14));
        }
        if (dt != 0) {
            previous.set(orientation);
            time = now;
        }
        return new Point(angular.x, angular.y, angular.z);
    }
}
