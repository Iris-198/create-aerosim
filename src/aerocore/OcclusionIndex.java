// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.HullSolid;
import java.util.*;
import java.util.function.LongPredicate;

/** Immutable AABB hierarchy for upstream rays. No voxel/world queries in the force callback. */
public final class OcclusionIndex {
    public record Box(long block,double minX,double minY,double minZ,double maxX,double maxY,double maxZ){}
    public record Shape(long block, HullSolid volume) { }
    private record Node(Box bounds,Node left,Node right,List<Box> boxes){}
    private final Node root;
    private final Map<Box,List<HullSolid>> shaped;
    public OcclusionIndex(List<Box> boxes){this(boxes,List.of());}
    public OcclusionIndex(List<Box> boxes,List<Shape> shapes){
        var indexed = new ArrayList<>(boxes);
        var volumes = new HashMap<Box,List<HullSolid>>();
        for (Shape shape : shapes) {
            var b = shape.volume.bounds();
            var bounds = new Box(shape.block,b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ());
            volumes.computeIfAbsent(bounds,k->new ArrayList<>()).add(shape.volume);
        }
        indexed.addAll(volumes.keySet());
        root=build(indexed);
        shaped=Map.copyOf(volumes);
    }
    private static Node build(ArrayList<Box> boxes){
        if(boxes.isEmpty())return null;double minX=Double.POSITIVE_INFINITY,minY=minX,minZ=minX,maxX=-minX,maxY=-minX,maxZ=-minX;
        for(var b:boxes){minX=Math.min(minX,b.minX);minY=Math.min(minY,b.minY);minZ=Math.min(minZ,b.minZ);maxX=Math.max(maxX,b.maxX);maxY=Math.max(maxY,b.maxY);maxZ=Math.max(maxZ,b.maxZ);}
        var bounds=new Box(0,minX,minY,minZ,maxX,maxY,maxZ);if(boxes.size()<=8)return new Node(bounds,null,null,List.copyOf(boxes));
        int axis=maxX-minX>=maxY-minY&&maxX-minX>=maxZ-minZ?0:maxY-minY>=maxZ-minZ?1:2;
        boxes.sort(Comparator.comparingDouble(b->axis==0?b.minX+b.maxX:axis==1?b.minY+b.maxY:b.minZ+b.maxZ));int mid=boxes.size()/2;
        return new Node(bounds,build(new ArrayList<>(boxes.subList(0,mid))),build(new ArrayList<>(boxes.subList(mid,boxes.size()))),List.of());
    }
    public boolean blocked(double x,double y,double z,double dx,double dy,double dz,double range,LongPredicate ignored){return hit(root,x,y,z,dx,dy,dz,range,ignored);}
    private boolean hit(Node node,double x,double y,double z,double dx,double dy,double dz,double range,LongPredicate ignored){
        if(node==null||!intersects(node.bounds,x,y,z,dx,dy,dz,range))return false;
        for(var box:node.boxes)if(!ignored.test(box.block)&&intersects(box,x,y,z,dx,dy,dz,range)) {
            var volumes=shaped.get(box);
            if(volumes==null)return true;
            for(HullSolid volume:volumes)if(volume.crossesRay(x,y,z,dx,dy,dz,range))return true;
        }
        return hit(node.left,x,y,z,dx,dy,dz,range,ignored)||hit(node.right,x,y,z,dx,dy,dz,range,ignored);
    }
    private static boolean intersects(Box b,double x,double y,double z,double dx,double dy,double dz,double range){
        double lo=.02,hi=range;
        if(Math.abs(dx)<1e-12){if(x<b.minX||x>b.maxX)return false;}else{double a=(b.minX-x)/dx,c=(b.maxX-x)/dx;lo=Math.max(lo,Math.min(a,c));hi=Math.min(hi,Math.max(a,c));}
        if(Math.abs(dy)<1e-12){if(y<b.minY||y>b.maxY)return false;}else{double a=(b.minY-y)/dy,c=(b.maxY-y)/dy;lo=Math.max(lo,Math.min(a,c));hi=Math.min(hi,Math.max(a,c));}
        if(Math.abs(dz)<1e-12){if(z<b.minZ||z>b.maxZ)return false;}else{double a=(b.minZ-z)/dz,c=(b.maxZ-z)/dz;lo=Math.max(lo,Math.min(a,c));hi=Math.min(hi,Math.max(a,c));}
        return hi>=lo;
    }
}
