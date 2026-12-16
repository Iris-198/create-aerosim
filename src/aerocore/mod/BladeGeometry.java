// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.WingSurface;
import org.joml.Vector3d;
import org.joml.Quaterniond;
final class BladeGeometry {
    private BladeGeometry(){}
    static Vector3d hub(AeroRegistry.ShipAero ship,SailWing wing){
        if(NativePropeller.owns(wing.contraption()))return new Vector3d(wing.geometryCenter());
        var hub=BodyConstraints.hub(ship.subLevel);
        if(wing.contraption()!=null){var p=wing.pose(1);hub= new Vector3d(p.position());p.transformPositionInverse(hub);}
        if(hub==null)hub=new Vector3d(wing.geometryCenter());
        return hub;
    }
    static double[] radii(AeroRegistry.ShipAero ship,SailWing wing){
        var s=wing.surface();var hub=hub(ship,wing);var delta=new Vector3d(s.x(),s.y(),s.z()).sub(hub);
        double projection=delta.dot(s.spanX(),s.spanY(),s.spanZ());var b=s.planform().bounds();
        double a=projection+b[1],z=projection+b[3];
        double root=a<=0&&z>=0?0:Math.min(Math.abs(a),Math.abs(z)),tip=Math.max(Math.abs(a),Math.abs(z));
        return new double[]{root,tip,b[3]-b[1]};
    }
    static Vector3d motionOmega(SailWing wing){
        return motionOmega(wing,0,1);
    }
    static Vector3d motionOmega(SailWing wing,double from,double to){
        if(wing.contraption()==null||to<=from)return new Vector3d();
        // Sample the reported path, so a turn exceeding half a revolution does not reverse.
        int slices=Math.max(1,(int)Math.ceil((to-from)*8));
        var rotation=new Vector3d();
        var previous=wing.pose((float)from);
        for(int i=1;i<=slices;i++){
            var current=wing.pose((float)(from+(to-from)*i/slices));
            var q=new Quaterniond(current.orientation()).mul(new Quaterniond(previous.orientation()).invert()).normalize();
            if(q.w<0)q.set(-q.x,-q.y,-q.z,-q.w);
            double length=Math.sqrt(q.x*q.x+q.y*q.y+q.z*q.z);
            if(length>1e-10)rotation.add(new Vector3d(q.x,q.y,q.z).mul(2*Math.atan2(length,q.w)/length));
            previous=current;
        }
        return rotation.mul(20/(to-from));
    }
}
