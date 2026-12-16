// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.CompressionZones.Point;

/** Pose of a fitted pressure cache inside the current body's coordinate system. */
public record FlowFrame(Point origin,Point x,Point y,Point z) {
    public static final FlowFrame IDENTITY=new FlowFrame(new Point(0,0,0),new Point(1,0,0),new Point(0,1,0),new Point(0,0,1));

    public Point localDirection(Point p) {
        return this==IDENTITY?p:new Point(p.dot(x),p.dot(y),p.dot(z));
    }

    public Point worldDirection(Point p) {
        if(this==IDENTITY)return p;
        return new Point(x.x()*p.x()+y.x()*p.y()+z.x()*p.z(),
            x.y()*p.x()+y.y()*p.y()+z.y()*p.z(),x.z()*p.x()+y.z()*p.y()+z.z()*p.z());
    }

    public Point worldPoint(Point p) {
        return this==IDENTITY?p:worldDirection(p).plus(origin);
    }

    public FlowFrame compose(FlowFrame inside) {
        return inside==IDENTITY?this:new FlowFrame(worldPoint(inside.origin),worldDirection(inside.x),
            worldDirection(inside.y),worldDirection(inside.z));
    }
}
