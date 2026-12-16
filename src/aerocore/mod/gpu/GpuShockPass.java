// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import aerocore.ShockField;
import aerocore.ShockField.Definition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33C.*;

/** Produces an entire pressure field before publishing it to the ray marcher. */
final class GpuShockPass implements AutoCloseable {
    static final int WORK_LIMIT=1_572_864, DRAW_LIMIT=12;
    private static final long CACHE_LIMIT=48L*1024*1024;
    private final Programs[] programs={new Programs(),new Programs()};
    private final Map<UUID,Slot> slots=new HashMap<>();
    private final int fbo=glGenFramebuffers(),winner=glGenTextures();
    private final int surfaceFbo=glGenFramebuffers(),surfaceColour=glGenTextures();
    private int surfaceWidth,surfaceHeight;
    private boolean winnerReady;
    private int frame,cursor,warmStep,work,draws,allocations;

    Set<UUID> ids(){
        var active=new java.util.HashSet<UUID>();
        slots.forEach((id,slot)->{if(slot.alpha>0||slot.pending!=null)active.add(id);});
        return active;
    }
    boolean warmEnough(){return warmStep==8;}

    void begin(){
        frame++;work=draws=allocations=0;
    }

    void warm(int overlay,int depth,int vao){
        if(warmEnough())return;
        boolean iris=warmStep>=4;
        var p=programs[iris?1:0];
        switch(warmStep%4){
            case 0 -> p.field=new GpuProgram(iris,"field.vert",null,"field.frag");
            case 1 -> p.surface=new GpuProgram(iris,"fullscreen.vert",null,"surface.frag");
            case 2 -> {p.fan=new GpuProgram(iris,"fullscreen.vert",null,"fan.frag");p.upsample=new GpuProgram(iris,"fullscreen.vert",null,"shock_upsample.frag");}
            case 3 -> warmDraw(p,overlay,depth,vao);
        }
        warmStep++;
    }

    private void warmDraw(Programs p,int overlay,int depth,int vao){
        var origin=new Point(0,0,0);
        var axis=new Point(1,0,0);
        var definition=new Definition(origin,axis,2,2,new Point(-1,-1,-1),new Point(1,1,1),
                java.util.List.of(new ShockField.Source(new Point(-.5,0,0),axis,.7,.52,.2,3)),
                java.util.List.of(new ShockField.Fan(new Point(-.5,0,0),new Point(0,1,0),.25)));
        var data=BufferUtils.createFloatBuffer(12).put(new float[]{-.5f,0,0,.2f,1,0,0,.7f,.52f,3,.2f,0}).flip();
        var grid=new GpuGeometry.Volume(new Point(-1,-1,-1),new Point(1,1,1),4,4,4,0,1,data);
        try(var field=new Field()){
            field.prepare(new Request(definition,false),grid);
            for(int z=0;z<4;z++)tile(field,p.field,vao,4);
            glBindFramebuffer(GL_FRAMEBUFFER,overlay);
            glViewport(0,0,1,1);
            glDisable(GL_SCISSOR_TEST);glDisable(GL_DEPTH_TEST);glDepthMask(false);
            glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,depth);glActiveTexture(GL_TEXTURE0);
            draw(field,p,new Matrix4f(),0,vao);
            resizeSurface(1,1);glBindFramebuffer(GL_FRAMEBUFFER,overlay);glViewport(0,0,1,1);
            p.upsample.use();p.upsample.integer("SurfaceColour",0);p.upsample.integer("SceneDepth",1);p.upsample.vec3("LowSize",1,1,0);
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,surfaceColour);glDrawArrays(GL_TRIANGLES,0,3);
        }
    }

    void submit(UUID id,Definition definition,boolean far,int vao,int width,int height,boolean iris,float dt,
                Function<Definition,Matrix4f> transform,int target,int sceneDepth){
        boolean active=definition!=null&&definition.mach()>1&&(!definition.sources().isEmpty()||!definition.fans().isEmpty());
        var slot=active?slots.computeIfAbsent(id,key->new Slot()):slots.get(id);
        if(slot==null)return;
        slot.seen=frame;
        if(active){
            slot.activeFrame=frame;
            var request=new Request(definition,far);
            if(!request.equals(slot.pending))slot.pending=request;
        }else {
            slot.pending=null;
            slot.building=false;
        }
        slot.alpha=Math.clamp(slot.alpha+(active&&slot.front.request!=null?dt/.26f:-dt/.46f),0,1);
        if(!warmEnough()||slot.front.request==null||slot.alpha<=0)return;
        Matrix4f mvp=transform.apply(slot.front.request.definition);
        float opacity=slot.alpha*slot.alpha*(3-2*slot.alpha);
        var p=programs[iris?1:0];
        // The source field and publication cadence are unchanged. Only the expensive ray pass uses fewer pixels.
        int lowWidth=(width+1)/2,lowHeight=(height+1)/2;
        resizeSurface(lowWidth,lowHeight);
        glBindFramebuffer(GL_FRAMEBUFFER,surfaceFbo);glViewport(0,0,lowWidth,lowHeight);
        glDisable(GL_SCISSOR_TEST);glClearBufferfv(GL_COLOR,0,new float[]{0,0,0,0});
        scissor(mvp,slot.front.grid,lowWidth,lowHeight);
        draw(slot.front,p,mvp,opacity,vao);
        glBindFramebuffer(GL_FRAMEBUFFER,target);glViewport(0,0,width,height);
        scissor(mvp,slot.front.grid,width,height);
        p.upsample.use();p.upsample.integer("SurfaceColour",0);p.upsample.integer("SceneDepth",1);
        p.upsample.vec3("LowSize",lowWidth,lowHeight,0);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,sceneDepth);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,surfaceColour);
        glDrawArrays(GL_TRIANGLES,0,3);
        glDisable(GL_SCISSOR_TEST);
    }

    private void resizeSurface(int width,int height){
        if(width==surfaceWidth&&height==surfaceHeight)return;
        surfaceWidth=width;surfaceHeight=height;
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,surfaceColour);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA16F,width,height,0,GL_RGBA,GL_HALF_FLOAT,0L);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glBindFramebuffer(GL_FRAMEBUFFER,surfaceFbo);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,surfaceColour,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("shock surface buffer");
    }

    void end(int vao,boolean iris){
        if(!warmEnough())return;
        var jobs=new ArrayList<Slot>();
        for(var slot:slots.values()){
            if(slot.seen==frame&&slot.pending!=null&&(slot.building||!slot.pending.equals(slot.front.request)))jobs.add(slot);
            else if(slot.seen!=frame){
                slot.pending=null;slot.building=false;slot.alpha=0;
            }
        }
        int skipped=0;
        while(!jobs.isEmpty()&&draws<DRAW_LIMIT&&skipped<jobs.size()){
            var slot=jobs.get(Math.floorMod(cursor++,jobs.size()));
            if(!slot.building){
                if(slot.pending.equals(slot.front.request)||allocations==1){skipped++;continue;}
                slot.back.prepare(slot.pending,GpuGeometry.volume(slot.pending.definition,slot.pending.far));
                slot.building=true;
                allocations++;
            }
            var field=slot.back;
            int count=field.request.definition.sources().size();
            if(count==0){slot.publish();skipped++;continue;}
            int rowCost=field.grid.ny()*count;
            int rows=Math.min(field.grid.nz()-field.row,(WORK_LIMIT-work)/rowCost);
            if(rows<=0){skipped++;continue;}
            tile(field,programs[iris?1:0].field,vao,rows);
            work+=rowCost*rows;draws++;skipped=0;
            if(field.layer==field.grid.nx())slot.publish();
        }
        long bytes=slots.values().stream().mapToLong(Slot::bytes).sum();
        if(bytes>CACHE_LIMIT||frame%32==0){
            var stale=slots.entrySet().stream().filter(e->e.getValue().alpha<=0&&e.getValue().activeFrame!=frame)
                    .sorted(java.util.Comparator.comparingInt(e->e.getValue().activeFrame)).toList();
            for(var e:stale)if(bytes>CACHE_LIMIT||frame-e.getValue().activeFrame>180){
                var slot=e.getValue();bytes-=slot.bytes();
                slot.close();slots.remove(e.getKey());
            }
        }
    }

    private void tile(Field field,GpuProgram shader,int vao,int rows){
        var g=field.grid;
        if(!winnerReady){
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D,winner);
            glTexImage2D(GL_TEXTURE_2D,0,GL_DEPTH_COMPONENT32F,384,384,0,GL_DEPTH_COMPONENT,GL_FLOAT,0L);
            winnerReady=true;
        }
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_TEXTURE_2D,winner,0);
        glFramebufferTextureLayer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,field.texture,0,field.layer);
        glViewport(0,0,g.ny(),g.nz());
        glDisable(GL_BLEND);glEnable(GL_DEPTH_TEST);glDepthFunc(GL_GREATER);glDepthMask(true);
        glEnable(GL_SCISSOR_TEST);glScissor(0,field.row,g.ny(),rows);
        glClearBufferfv(GL_COLOR,0,new float[]{-1000000,1,0,0});
        glClearBufferfv(GL_DEPTH,0,new float[]{0});
        glBindVertexArray(vao);
        shader.use();uniforms(shader,g);
        shader.integer("Layers",g.nx());shader.integer("Slice",field.layer);shader.integer("Sources",0);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_BUFFER,field.sources);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP,0,4,field.request.definition.sources().size());
        field.row+=rows;
        if(field.row==g.nz()){field.layer++;field.row=0;}
    }

    private static void draw(Field field,Programs p,Matrix4f mvp,float opacity,int vao){
        var request=field.request;
        var definition=request.definition;
        var inverse=new Matrix4f(mvp).invert();
        glBindVertexArray(vao);
        if(!definition.sources().isEmpty()){
            var shader=p.surface;
            shader.use();uniforms(shader,field.grid);
            shader.matrix("MVP",mvp);shader.matrix("InverseMVP",inverse);
            shader.integer("Field",0);shader.integer("SceneDepth",1);
            shader.scalar("Opacity",opacity);shader.integer("StepLimit",request.far?224:448);
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_3D,field.texture);
            glDrawArrays(GL_TRIANGLES,0,3);
        }
        if(!definition.fans().isEmpty()){
            var shader=p.fan;
            shader.use();uniforms(shader,field.grid);
            shader.matrix("InverseMVP",inverse);shader.integer("SceneDepth",1);
            shader.scalar("Mu",(float)Math.asin(1/definition.mach()));shader.scalar("Opacity",opacity);
            Point d=definition.downstream(),u=ShockField.side(d),v=d.cross(u);
            for(var f:definition.fans()){
                var at=f.at();var n=f.normal();
                shader.vec3("FanOrigin",(float)at.dot(d),(float)at.dot(u),(float)at.dot(v));
                shader.vec3("FanNormal",(float)n.dot(d),(float)n.dot(u),(float)n.dot(v));
                shader.scalar("Turn",(float)f.turn());
                glDrawArrays(GL_TRIANGLES,0,3);
            }
        }
    }

    private static void uniforms(GpuProgram p,GpuGeometry.Volume g){
        p.vec3("GridMin",(float)g.min().x(),(float)g.min().y(),(float)g.min().z());
        p.vec3("GridMax",(float)g.max().x(),(float)g.max().y(),(float)g.max().z());
        p.vec3("GridSize",g.nx(),g.ny(),g.nz());
        p.scalar("TailStart",g.tailStart());p.scalar("TailEnd",g.tailEnd());
    }

    private static void scissor(Matrix4f mvp,GpuGeometry.Volume g,int width,int height){
        float xmin=1,xmax=-1,ymin=1,ymax=-1;
        var p=new Vector4f();
        for(int i=0;i<8;i++){
            p.set((float)((i&1)==0?g.min().x():g.max().x()),(float)((i&2)==0?g.min().y():g.max().y()),
                    (float)((i&4)==0?g.min().z():g.max().z()),1).mul(mvp);
            if(p.w<=1e-5){glDisable(GL_SCISSOR_TEST);return;}
            xmin=Math.min(xmin,p.x/p.w);xmax=Math.max(xmax,p.x/p.w);
            ymin=Math.min(ymin,p.y/p.w);ymax=Math.max(ymax,p.y/p.w);
        }
        int x=Math.clamp((int)Math.floor((xmin*.5+.5)*width)-2,0,width);
        int y=Math.clamp((int)Math.floor((ymin*.5+.5)*height)-2,0,height);
        int r=Math.clamp((int)Math.ceil((xmax*.5+.5)*width)+2,0,width);
        int t=Math.clamp((int)Math.ceil((ymax*.5+.5)*height)+2,0,height);
        glEnable(GL_SCISSOR_TEST);glScissor(x,y,Math.max(0,r-x),Math.max(0,t-y));
    }

    private record Request(Definition definition,boolean far){}
    private static final class Field implements AutoCloseable {
        int texture,sources,buffer,nx,ny,nz,layer,row;
        long sourceBytes;
        Request request;
        GpuGeometry.Volume grid;
        void prepare(Request next,GpuGeometry.Volume volume){
            request=next;grid=volume;layer=row=0;
            if(next.definition.sources().isEmpty())return;
            if(texture==0){texture=glGenTextures();sources=glGenTextures();buffer=glGenBuffers();}
            glActiveTexture(GL_TEXTURE0);glBindBuffer(GL_TEXTURE_BUFFER,buffer);
            glBufferData(GL_TEXTURE_BUFFER,volume.sources(),GL_STREAM_DRAW);
            glBindTexture(GL_TEXTURE_BUFFER,sources);glTexBuffer(GL_TEXTURE_BUFFER,GL_RGBA32F,buffer);
            sourceBytes=4L*volume.sources().remaining();
            if(nx==grid.nx()&&ny==grid.ny()&&nz==grid.nz())return;
            nx=grid.nx();ny=grid.ny();nz=grid.nz();
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_3D,texture);
            glTexImage3D(GL_TEXTURE_3D,0,GL_RG32F,ny,nz,nx,0,GL_RG,GL_FLOAT,0L);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            for(int wrap:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T,GL_TEXTURE_WRAP_R})
                glTexParameteri(GL_TEXTURE_3D,wrap,GL_CLAMP_TO_EDGE);
        }
        long bytes(){return 8L*nx*ny*nz+sourceBytes;}
        @Override public void close(){glDeleteTextures(texture);glDeleteTextures(sources);glDeleteBuffers(buffer);}
    }
    private static final class Slot implements AutoCloseable {
        Field front=new Field(),back=new Field();
        Request pending;
        int seen,activeFrame;
        float alpha;
        boolean building;
        void publish(){var previous=front;front=back;back=previous;building=false;}
        long bytes(){return front.bytes()+back.bytes();}
        @Override public void close(){front.close();back.close();}
    }
    private static final class Programs implements AutoCloseable {
        GpuProgram field,surface,fan,upsample;
        @Override public void close(){
            if(field!=null)field.close();if(surface!=null)surface.close();if(fan!=null)fan.close();
            if(upsample!=null)upsample.close();
        }
    }
    @Override public void close(){
        slots.values().forEach(Slot::close);slots.clear();
        for(var p:programs)p.close();
        glDeleteFramebuffers(fbo);glDeleteTextures(winner);
        glDeleteFramebuffers(surfaceFbo);glDeleteTextures(surfaceColour);
    }
}
