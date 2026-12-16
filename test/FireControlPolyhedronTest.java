// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import java.util.List;

public final class FireControlPolyhedronTest {
    public record Point(double x,double y,double z){}
    public record Vertex(int id,Point position){}
    public record Triangle(int a,int b,int c){}
    public static final class Document {
        public List<Vertex> vertices(){return List.of(new Vertex(8,new Point(0,0,0)),new Vertex(2,new Point(16,0,0)),new Vertex(9,new Point(0,16,0)),new Vertex(4,new Point(0,0,16)));}
        public List<Triangle> surfaceTriangles(){return List.of(new Triangle(8,2,9),new Triangle(8,4,2));}
    }
    public static void main(String[] args)throws Exception{
        var mesh=FireControlPolyhedron.fromDocument(new Document());
        if(mesh==null||mesh.vCount!=4||mesh.tCount!=2)throw new AssertionError("PolyShape document triangles are retained");
        var geometry=ShipFitter.toGeometry(mesh);
        if(geometry.count!=2)throw new AssertionError("each source triangle becomes one fitted pressure panel");
        for(int i=0;i<geometry.count;i++)if(!(geometry.area[i]>0))throw new AssertionError("triangle area is retained");
        System.out.println("FireControlPolyhedronTest: document IDs, triangle topology and panel areas passed");
    }
}
