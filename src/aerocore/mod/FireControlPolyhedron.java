// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.Mesh;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/** Reads the optional CopyPoly mesh through Fire Control's public block entity API. */
final class FireControlPolyhedron {
    private record Key(long pos, int entity, int revision) {}
    private static final LinkedHashMap<Key, Mesh> CACHE = new LinkedHashMap<>(64, .75f, true);

    private FireControlPolyhedron() {}

    static Mesh read(BlockGetter level, BlockPos pos) {
        BlockEntity entity=level.getBlockEntity(pos);
        if(entity==null)return null;
        try {
            Object revision=call(entity,"revision");
            Object poly=call(entity,"poly");
            Object document=call(entity,"document");
            if(!(revision instanceof Number version)||poly==null||document==null)return null;
            Key key=new Key(pos.asLong(),System.identityHashCode(entity),version.intValue());
            synchronized(CACHE){Mesh cached=CACHE.get(key);if(cached!=null)return copy(cached);}

            Mesh mesh=fromDocument(document);
            if(mesh==null||mesh.tCount==0)mesh=fromPolyhedron(poly);
            if(mesh==null||mesh.tCount==0)return null;
            synchronized(CACHE){CACHE.put(key,copy(mesh));if(CACHE.size()>4096)CACHE.remove(CACHE.keySet().iterator().next());}
            return mesh;
        } catch(ReflectiveOperationException|RuntimeException malformed){
            return null;
        }
    }

    static Mesh fromDocument(Object document)throws ReflectiveOperationException{
        Object rawVertices=call(document,"vertices"),rawTriangles=call(document,"surfaceTriangles");
        if(!(rawVertices instanceof Iterable<?> vertices)||!(rawTriangles instanceof Iterable<?> triangles))return null;
        var mesh=new Mesh();var indices=new java.util.HashMap<Integer,Integer>();
        for(Object vertex:vertices){
            Object id=call(vertex,"id"),position=call(vertex,"position");double[] p=point(position);
            if(!(id instanceof Number index)||p==null)return null;
            int vertexIndex=mesh.vCount;mesh.addVertex(p[0]/16,p[1]/16,p[2]/16);indices.put(index.intValue(),vertexIndex);
        }
        for(Object triangle:triangles){
            Object a=call(triangle,"a"),b=call(triangle,"b"),c=call(triangle,"c");
            if(!(a instanceof Number ai)||!(b instanceof Number bi)||!(c instanceof Number ci))return null;
            Integer ia=indices.get(ai.intValue()),ib=indices.get(bi.intValue()),ic=indices.get(ci.intValue());
            if(ia==null||ib==null||ic==null||ia.equals(ib)||ib.equals(ic)||ic.equals(ia))return null;
            mesh.addTri(ia,ib,ic);
        }
        return mesh;
    }

    private static Mesh fromPolyhedron(Object poly)throws ReflectiveOperationException{
        Object rawPoints=call(poly,"points"),rawTriangles=call(poly,"triangles");
        if(!(rawPoints instanceof Iterable<?> points)||!(rawTriangles instanceof Iterable<?> triangles))return null;
        var mesh=new Mesh();var indices=new ArrayList<Integer>();
        for(Object point:points){double[] p=point(point);if(p==null)return null;indices.add(mesh.vCount);mesh.addVertex(p[0]/16,p[1]/16,p[2]/16);}
        for(Object triangle:triangles){
            Object a=call(triangle,"a"),b=call(triangle,"b"),c=call(triangle,"c");
            if(!(a instanceof Number ai)||!(b instanceof Number bi)||!(c instanceof Number ci))return null;
            if(ai.intValue()<0||bi.intValue()<0||ci.intValue()<0||ai.intValue()>=indices.size()||bi.intValue()>=indices.size()||ci.intValue()>=indices.size())return null;
            mesh.addTri(indices.get(ai.intValue()),indices.get(bi.intValue()),indices.get(ci.intValue()));
        }
        return mesh;
    }

    private static Object call(Object target,String name)throws ReflectiveOperationException{
        Method method=target.getClass().getMethod(name);
        return method.invoke(target);
    }

    private static double[] point(Object value)throws ReflectiveOperationException{
        if(value instanceof Vec3 p)return new double[]{p.x,p.y,p.z};
        if(value instanceof org.joml.Vector3dc p)return new double[]{p.x(),p.y(),p.z()};
        Object x=call(value,"x"),y=call(value,"y"),z=call(value,"z");
        if(!(x instanceof Number a)||!(y instanceof Number b)||!(z instanceof Number c))return null;
        double[] p={a.doubleValue(),b.doubleValue(),c.doubleValue()};
        return Double.isFinite(p[0])&&Double.isFinite(p[1])&&Double.isFinite(p[2])?p:null;
    }

    private static Mesh copy(Mesh source){var result=new Mesh();result.append(source);return result;}
}
