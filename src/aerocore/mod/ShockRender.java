// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.ShockField;
import aerocore.ShockMesh;
import aerocore.skin.Mesh;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** One reusable final surface per ship. Short-lived voxel grids never live in the chunk renderer. */
final class ShockRender {
    private static final long PER_SHIP=1_000_000_000L, GLOBAL=250_000_000L;
    private static final int ACTIVE_JOBS=2;
    private static final Map<UUID,Slot> SLOTS=new LinkedHashMap<>();
    private static final Map<UUID,Long> STARTS=new HashMap<>();
    private static long lastStart=Long.MIN_VALUE/2;
    private static final List<Job> jobs=new ArrayList<>();
    private static final Executor WORKER=java.util.concurrent.Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"aero-shock-mesh");t.setDaemon(true);return t;
    });

    private static final class Slot {
        ShockField.Definition definition,built,previous;
        long updatedAt;
        ShockMesh.Surface mesh;
        float mach;
        double spacing;
        boolean far;
    }

    static final class Context {
        final Mesh hull;
        final List<PlacedMesh> moving;
        final boolean far;
        Context(Mesh hull,List<PlacedMesh> moving,boolean far) {
            this.hull=hull;this.moving=moving;this.far=far;
        }
    }

    record PlacedMesh(Mesh mesh, Pose3dc pose) {}

    private static final class Job {
        final UUID id;
        final Slot slot;
        final ShockField.Definition definition;
        final double spacing;
        final Context context;
        CompletableFuture<ShockMesh.Grid> sweep;
        CompletableFuture<ShockMesh.Extracted> extract;
        CompletableFuture<ShockMesh.Surface> finish;
        Job(UUID id,Slot slot,double spacing,Context context) {
            this.id=id;this.slot=slot;this.definition=slot.definition;this.spacing=spacing;this.context=context;
            sweep=CompletableFuture.supplyAsync(()->ShockMesh.sweep(definition,spacing),WORKER);
        }

        boolean advance() {
            // One stage per rendered frame keeps both the game and the worker responsive.
            if(finish!=null){
                if(!finish.isDone())return false;
                if(SLOTS.get(id)==slot&&slot.definition==definition){
                    slot.mesh=finish.join();
                    slot.built=definition;
                    slot.spacing=spacing;
                }
                return true;
            }
            if(extract!=null){
                if(!extract.isDone())return false;
                var contour=extract.join();
                finish=CompletableFuture.supplyAsync(()->ShockMesh.finish(definition,contour,null),WORKER);
                extract=null;
            }else if(sweep.isDone()){
                var grid=sweep.join();
                if(grid==null){
                    if(SLOTS.get(id)==slot)slot.mesh=null;
                    return true;
                }
                extract=CompletableFuture.supplyAsync(()->ShockMesh.extract(grid),WORKER);
                sweep=null;
            }
            return false;
        }

        CompletableFuture<?> pending(){
            return finish!=null?finish:extract!=null?extract:sweep;
        }
    }

    private ShockRender() {}

    static void receive(ShockUpdate packet) {
        if(packet.mach()<=1){remove(packet.ship());return;}
        var slot=SLOTS.computeIfAbsent(packet.ship(),id->new Slot());
        if(packet.definition()!=null){
            // Decode allocates a new record even when source contents are identical.
            // Keep the visible surface until a changed flow's replacement is complete.
            if(!packet.definition().equals(slot.definition)){
                slot.previous=interpolated(slot,System.nanoTime());
                slot.definition=packet.definition();slot.updatedAt=System.nanoTime();
            }
            if(packet.definition().sources().isEmpty()&&packet.definition().fans().isEmpty()){
                slot.mesh=null;slot.built=slot.definition;
            }
        }
        slot.mach=packet.mach();
    }

    static boolean isFar(UUID id){var slot=SLOTS.get(id);return slot!=null&&slot.far;}
    static List<UUID> sourceIds(){return SLOTS.entrySet().stream().filter(e->e.getValue().mach>1&&e.getValue().definition!=null).map(Map.Entry::getKey).toList();}
    static ShockField.Definition definition(UUID id){var slot=SLOTS.get(id);return slot==null||slot.mach<=1?null:interpolated(slot,System.nanoTime());}
    static ShockField.Definition targetDefinition(UUID id){
        Slot slot=SLOTS.get(id);
        return slot==null||slot.mach<=1?null:slot.definition;
    }
    private static ShockField.Definition interpolated(Slot slot,long now){
        var b=slot.definition;var a=slot.previous;
        double t=Math.clamp((now-slot.updatedAt)/50_000_000.0,0,1);
        if(a==null||b==null||t>=1||a.sources().size()!=b.sources().size()||a.fans().size()!=b.fans().size()
                ||a.origin().minus(b.origin()).length()>.01||a.downstream().dot(b.downstream())<.95)return b;
        // Never blend unrelated sources after a topology/ownership change.
        for(int i=0;i<a.sources().size();i++){
            var x=a.sources().get(i);var y=b.sources().get(i);
            if(x.nose().minus(y.nose()).length()>2||x.axis().dot(y.axis())<.95
                    ||(x.beta()>1.57079)!=(y.beta()>1.57079))return b;
        }
        var sources=new ArrayList<ShockField.Source>(b.sources().size());
        for(int i=0;i<b.sources().size();i++){
            var x=a.sources().get(i);var y=b.sources().get(i);
            sources.add(new ShockField.Source(mix(x.nose(),y.nose(),t),mix(x.axis(),y.axis(),t).unit(),
                    x.beta()+(y.beta()-x.beta())*t,x.mu()+(y.mu()-x.mu())*t,
                    x.radius()+(y.radius()-x.radius())*t,x.pressure()+(y.pressure()-x.pressure())*t));
        }
        return new ShockField.Definition(b.origin(),mix(a.downstream(),b.downstream(),t).unit(),
                a.mach()+(b.mach()-a.mach())*t,b.length(),mix(a.minimum(),b.minimum(),t),mix(a.maximum(),b.maximum(),t),sources,b.fans());
    }
    private static aerocore.CompressionZones.Point mix(aerocore.CompressionZones.Point a,aerocore.CompressionZones.Point b,double t){return a.times(1-t).plus(b.times(t));}
    static List<UUID> renderableIds(){
        var ids=new ArrayList<UUID>();
        for(var entry:SLOTS.entrySet())if(entry.getValue().mesh!=null&&entry.getValue().mach>1)ids.add(entry.getKey());
        return ids;
    }

    static void clear(){SLOTS.clear();STARTS.clear();lastStart=Long.MIN_VALUE/2;jobs.clear();}
    static void remove(UUID id){SLOTS.remove(id);}

    static void step(java.util.function.Function<UUID,Context> contexts) {
        long now=System.nanoTime();
        for(var iterator=jobs.iterator();iterator.hasNext();){
            Job job=iterator.next();
            try{
                if(SLOTS.get(job.id)!=job.slot){
                    if(job.pending().isDone())iterator.remove();
                    continue;
                }
                if(job.advance())iterator.remove();
            }catch(RuntimeException error){
                Aerodynamics.LOGGER.warn("Failed to mesh shock envelope",error);
                iterator.remove();
            }
        }
        final long current=now;
        STARTS.entrySet().removeIf(e->current-e.getValue()>=PER_SHIP);
        while(jobs.size()<ACTIVE_JOBS&&now-lastStart>=GLOBAL) {
            UUID chosen=null;
            Slot selected=null;
            Context selectedContext=null;
            double selectedSpacing=0;
            long oldest=Long.MAX_VALUE;
            for(var entry:SLOTS.entrySet()){
                Slot slot=entry.getValue();
                if(slot.definition==null||slot.definition.mach()<=1)continue;
                boolean already=false;
                for(var job:jobs)if(job.slot==slot){already=true;break;}
                if(already)continue;
                long previous=STARTS.getOrDefault(entry.getKey(),Long.MIN_VALUE/2);
                if(now-previous<PER_SHIP)continue;
                Context context=contexts.apply(entry.getKey());
                if(context==null)continue;
                slot.far=context.far;
                double spacing=ShockMesh.spacing(slot.definition,context.far);
                if(slot.built==slot.definition&&slot.spacing==spacing)continue;
                if(previous<oldest){
                    oldest=previous;
                    chosen=entry.getKey();
                    selected=slot;
                    selectedContext=context;
                    selectedSpacing=spacing;
                }
            }
            if(selected==null)return;
            lastStart=now;
            STARTS.put(chosen,now);
            jobs.add(new Job(chosen,selected,selectedSpacing,selectedContext));
            now=System.nanoTime();
        }
    }

    record Face(float[] vertices,int[] colours,int a,int b,int c,double depth) {}

    static void append(List<Face> output,UUID id,Pose3dc pose,Vec3 camera,Matrix4f view){
        Slot slot=SLOTS.get(id);
        if(slot==null||slot.mesh==null)return;
        if(slot.mach<=1)return;
        var mesh=slot.mesh;
        var origin=mesh.origin();
        var vertices=mesh.vertices();var indices=mesh.triangles();
        float[] points=new float[vertices.length/8*3];
        int[] colours=new int[vertices.length/8];
        var p=new Vector3d();var n=new Vector3d();
        for(int v=0;v<colours.length;v++){
            int a=v*8,b=v*3;
            pose.transformPosition(p.set(origin.x()+vertices[a],origin.y()+vertices[a+1],origin.z()+vertices[a+2]));
            p.sub(camera.x,camera.y,camera.z);
            points[b]=(float)p.x;points[b+1]=(float)p.y;points[b+2]=(float)p.z;
            pose.transformNormal(n.set(vertices[a+3],vertices[a+4],vertices[a+5]));
            double cosine=Math.abs(n.dot(p))/Math.max(1e-10,n.length()*p.length());
            boolean fan=vertices[a+7]>0;
            colours[v]=aerocore.ShockAppearance.colour(vertices[a+6],fan,cosine);
        }
        for(int i=0;i<indices.length;i+=3){
            int a=indices[i],b=indices[i+1],c=indices[i+2];
            if(((colours[a]|colours[b]|colours[c])>>>24)==0)continue;
            int aa=a*3,bb=b*3,cc=c*3;
            double depth=view.m02()*(points[aa]+points[bb]+points[cc])
                    +view.m12()*(points[aa+1]+points[bb+1]+points[cc+1])
                    +view.m22()*(points[aa+2]+points[bb+2]+points[cc+2]);
            output.add(new Face(points,colours,a,b,c,depth));
        }
    }

    static List<Face> faces(){return new ArrayList<>();}
    static void draw(List<Face> faces,VertexConsumer consumer,Matrix4f view){
        faces.sort(Comparator.comparingDouble(Face::depth));
        for(var f:faces){
            vertex(consumer,view,f,f.a);vertex(consumer,view,f,f.b);vertex(consumer,view,f,f.c);
        }
    }
    private static void vertex(VertexConsumer consumer,Matrix4f view,Face face,int i){
        int p=i*3;
        consumer.addVertex(view,face.vertices[p],face.vertices[p+1],face.vertices[p+2]).setColor(face.colours[i]);
    }
}

