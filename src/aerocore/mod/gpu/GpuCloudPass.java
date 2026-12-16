// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import aerocore.Condensation;
import aerocore.Condensation.Definition;
import aerocore.mod.gpu.CloudGeometry.Group;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33C.*;

/** Each grid stores density and a breakup mask. Lighting is evaluated directly in the ray pass. */
final class GpuCloudPass implements AutoCloseable {
    float moonIntensity,nightFill;

    private static final int BUILD_VOXELS=24_576, CACHE_FRAMES=600;
    private static final long CACHE_BYTES=64L*1024*1024;
    private final Programs[] programs={new Programs(),new Programs()};
    private final Map<UUID,Ship> ships=new HashMap<>();
    private final Set<UUID> used=new HashSet<>();
    private final int vao=glGenVertexArrays(),cloudFbo=glGenFramebuffers(),cloudColour=glGenTextures();
    private int lowWidth,lowHeight,warmStep,frame,cursor,allocations,workVoxels;

    void begin(boolean warm){
        used.clear();frame++;allocations=workVoxels=0;
        if(warm&&!warmEnough())prewarm();
    }
    boolean warmEnough(){return warmStep==8;}

    private void prewarm(){
        int stage=warmStep%4;
        boolean iris=warmStep>=4;
        var p=programs[iris?1:0];
        switch(stage){
            case 0 -> p.density=new GpuProgram(iris,"cloud_source.vert",null,"cloud_source.frag");
            case 1 -> p.volume=new GpuProgram(iris,"fullscreen.vert",null,"cloud_volume.frag");
            case 2 -> p.upsample=new GpuProgram(iris,"fullscreen.vert",null,"cloud_upsample.frag");
            case 3 -> warmDraw(p);
        }
        warmStep++;
    }

    private void warmDraw(Programs p){
        var data=BufferUtils.createFloatBuffer(16).put(new float[]{0,0,0,0,1,0,0,1,0,1,0,.4f,1,.3f,0,1}).flip();
        var group=new Group(0,new Point(1,0,0),new Point(0,1,0),new Point(0,0,1),
                new Point(-1,-1,-1),new Point(2,1,1),8,8,8,1,data);
        int warmDepth=glGenTextures();
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,warmDepth);
        glTexImage2D(GL_TEXTURE_2D,0,GL_R32F,1,1,0,GL_RED,GL_FLOAT,new float[]{1});
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        try(var grid=new Grid(0)){
            glBindVertexArray(vao);
            grid.pending=group;grid.start();
            while(grid.building!=null)buildLayer(grid,p.density);
            resize(8,8);
            glBindFramebuffer(GL_FRAMEBUFFER,cloudFbo);glViewport(0,0,1,1);
            glDisable(GL_BLEND);
            drawGrid(grid,p.volume,new Matrix4f(),new Point(0,1,0),0,1,.16f,0,warmDepth,false,new Point(0,0,0),new Matrix4f(),null);
            grid.start();
            glBindFramebuffer(GL_FRAMEBUFFER,grid.fbo);
            glFramebufferTextureLayer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,grid.backDensity,0,0);
            upsample(p.upsample,warmDepth);
        }finally{glDeleteTextures(warmDepth);}
    }

    void draw(UUID id,Definition definition,Matrix4f mvp,Point sun,float time,float intensity,float ambient,
              boolean far,boolean iris,int target,int width,int height,int depth,Point angular,Matrix4f noiseFrame){
        if(!warmEnough())return;
        boolean active=definition!=null&&!definition.emitters().isEmpty();
        var ship=active?ships.computeIfAbsent(id,Ship::new):ships.get(id);
        if(ship==null)return;
        used.add(id);
        float dt=ship.seen==0||frame-ship.seen>1?0:Math.clamp(time-ship.time,0,.10f);
        if(frame-ship.seen>1)ship.grids.values().forEach(g->g.alpha=0);
        ship.seen=frame;ship.active=active;ship.time=time;ship.iris=iris;
        if(active)ship.update(definition,far,time);
        var main=active?definition.emitters().stream().filter(e->e.kind()==Condensation.BODY&&e.group()==0).findFirst().orElse(null):null;
        for(var grid:ship.grids.values()){
            boolean visible=active&&!grid.retired&&grid.group!=null;
            // Start the inward rarefaction with the cloud, independently of world clock/ship ID.
            if(visible){if(grid.hiddenFrames>0)grid.layerTime=0;grid.layerTime+=dt;}
            else grid.layerTime=0;
            float timing=(float)Math.sin(grid.phase*7.33f)*.21f;
            grid.alpha=Math.clamp(grid.alpha+(visible?dt/((grid.group!=null&&grid.group.id()==0?1.65f:.48f)+timing):-dt/(.90f+timing)),0,1);
            if(main!=null&&grid.group!=null&&grid.group.id()==0)grid.attached=main;
            if(!visible){
                grid.hiddenFrames++;
                if(!active||grid.retired)grid.building=null;
            }else grid.hiddenFrames=0;
        }
        ship.grids.entrySet().removeIf(entry->{
            var g=entry.getValue();
            if(!g.retired||g.hiddenFrames<=(entry.getKey()>=Condensation.POCKET_BASE?96:CACHE_FRAMES))return false;
            g.close();return true;
        });
        var grids=new ArrayList<>(ship.grids.values().stream().filter(g->g.group!=null&&g.alpha>0).toList());
        if(grids.isEmpty())return;
        grids.sort(Comparator.<Grid>comparingDouble(g->{
            Point middle=g.group.min().plus(g.group.max()).times(.5);
            var clip=new Vector4f((float)middle.x(),(float)middle.y(),(float)middle.z(),1).mul(new Matrix4f(mvp).mul(frameMatrix(g.group,g.attached)));
            return clip.z/Math.max(1e-5,clip.w);
        }).reversed());
        var p=programs[iris?1:0];
        resize(width,height);
        glBindVertexArray(vao);
        glBindFramebuffer(GL_FRAMEBUFFER,cloudFbo);
        glDisable(GL_SCISSOR_TEST);glDisable(GL_DEPTH_TEST);glDepthMask(false);glDisable(GL_CULL_FACE);
        glClearBufferfv(GL_COLOR,0,new float[]{0,0,0,0});
        glViewport(0,0,lowWidth,lowHeight);
        glEnable(GL_BLEND);glBlendEquation(GL_FUNC_ADD);glBlendFuncSeparate(GL_ONE,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
        int[] rect={lowWidth,lowHeight,0,0};
        for(var grid:grids){
            Matrix4f basis=frameMatrix(grid.group,grid.attached);
            Matrix4f transform=new Matrix4f(mvp).mul(basis);
            int[] bounds=screenBounds(transform,grid.group,lowWidth,lowHeight);
            if(bounds[2]<=bounds[0]||bounds[3]<=bounds[1])continue;
            rect[0]=Math.min(rect[0],bounds[0]);rect[1]=Math.min(rect[1],bounds[1]);
            rect[2]=Math.max(rect[2],bounds[2]);rect[3]=Math.max(rect[3],bounds[3]);
            glEnable(GL_SCISSOR_TEST);glScissor(bounds[0],bounds[1],bounds[2]-bounds[0],bounds[3]-bounds[1]);
            drawGrid(grid,p.volume,transform,sun,time,intensity,ambient,grid.alpha,depth,far,angular,new Matrix4f(noiseFrame).mul(basis),grid.attached);
        }
        if(rect[2]>rect[0]&&rect[3]>rect[1]){
            glBindFramebuffer(GL_FRAMEBUFFER,target);glViewport(0,0,width,height);
            int x=Math.max(0,rect[0]*width/lowWidth-3),y=Math.max(0,rect[1]*height/lowHeight-3);
            int r=Math.min(width,(rect[2]*width+lowWidth-1)/lowWidth+3);
            int t=Math.min(height,(rect[3]*height+lowHeight-1)/lowHeight+3);
            glEnable(GL_SCISSOR_TEST);glScissor(x,y,r-x,t-y);
            upsample(p.upsample,depth);
        }
        glDisable(GL_SCISSOR_TEST);
    }

    private void drawGrid(Grid grid,GpuProgram p,Matrix4f mvp,Point sun,float time,float intensity,float ambient,float coverage,int depth,boolean far,Point angular,Matrix4f noiseFrame,Condensation.Emitter main){
        Group g=grid.group;
        p.use();uniforms(p,g);
        p.matrix("InverseMVP",new Matrix4f(mvp).invert());
        p.integer("Density",0);p.integer("SceneDepth",1);p.integer("Steps",g.id()>=Condensation.POCKET_BASE?(far?24:40):far?42:76);
        p.integer("BodyCloud",g.id()==0?1:0);p.integer("PocketCloud",g.id()>=Condensation.POCKET_BASE?1:0);
        Point axis=main==null?g.axis():main.axis();
        Point side=main==null?g.side():main.side();
        Point up=axis.cross(side);
        Point lag=axis.cross(angular);
        p.vec3("Maneuver", (float)Math.clamp(angular.dot(axis)*.092,-.22,.22),
                (float)Math.clamp(lag.dot(side)*.036,-.085,.085),
                (float)Math.clamp(lag.dot(up)*.036,-.085,.085));
        Point scale=deformationScale(g,main);
        var sunGrid=new Point(sun.dot(axis)/scale.x(),sun.dot(side)/scale.y(),sun.dot(up)/scale.z()).unit();
        p.vec3("SunDirection",(float)sunGrid.x(),(float)sunGrid.y(),(float)sunGrid.z());
        p.vec3("WorldSun",(float)sun.dot(axis),(float)sun.dot(side),(float)sun.dot(up));
        p.vec3("CloudScale",(float)scale.x(),(float)scale.y(),(float)scale.z());
        p.scalar("MoonIntensity",moonIntensity);p.scalar("NightFill",nightFill);
        p.scalar("SunIntensity",intensity);p.scalar("Ambient",ambient);
        p.scalar("Time",time);p.scalar("Coverage",coverage);p.scalar("Phase",grid.phase);
        p.scalar("LayerTime",grid.layerTime);
        boolean leading=g.id()==1||g.id()==2;
        p.integer("LeadingMist",leading?1:0);
        if(leading){
            float dt=Math.clamp(time-grid.flowAt,0,.10f);
            float speed=Math.clamp(g.sources().get(15)*.09f,1.4f,23);
            var axisWorld=noiseFrame.transformDirection(new Vector3f(1,0,0)).normalize();
            grid.flowDrift.fma(dt*speed,axisWorld);
            grid.flowAt=time;
        }
        p.vec3("FlowDrift",grid.flowDrift.x,grid.flowDrift.y,grid.flowDrift.z);
        p.scalar("MainStrength",main==null?-1:(float)main.density());
        p.vec3("Apex",g.sources().get(0),g.sources().get(1),g.sources().get(2));
        p.vec3("Dimensions",g.sources().get(7),g.sources().get(11),g.sources().get(13));
        var vertical=new Vector3f(noiseFrame.m01(),noiseFrame.m11(),noiseFrame.m21()).normalize();
        p.vec3("SkyUp",vertical.x,vertical.y,vertical.z);
        p.matrix("NoiseFrame",noiseFrame);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,depth);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_3D,grid.density);
        glDrawArrays(GL_TRIANGLES,0,3);
    }

    private void upsample(GpuProgram p,int depth){
        p.use();p.integer("CloudColour",0);p.integer("SceneDepth",1);p.vec3("LowSize",lowWidth,lowHeight,0);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,depth);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,cloudColour);
        glDrawArrays(GL_TRIANGLES,0,3);
    }

    private void resize(int width,int height){
        int w=width<=512&&height<=512?width:(width+1)/2,h=width<=512&&height<=512?height:(height+1)/2;
        if(w==lowWidth&&h==lowHeight)return;
        lowWidth=w;lowHeight=h;
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,cloudColour);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA16F,w,h,0,GL_RGBA,GL_HALF_FLOAT,0L);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glBindFramebuffer(GL_FRAMEBUFFER,cloudFbo);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,cloudColour,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("cloud framebuffer");
    }

    private static Matrix4f frameMatrix(Group g,Condensation.Emitter main){
        Point x=main==null?g.axis():main.axis(),y=main==null?g.side():main.side(),z=x.cross(y);
        var result=new Matrix4f().m00((float)x.x()).m01((float)x.y()).m02((float)x.z())
                .m10((float)y.x()).m11((float)y.y()).m12((float)y.z()).m20((float)z.x()).m21((float)z.y()).m22((float)z.z());
        if(main!=null){
            Point scale=deformationScale(g,main);
            result.scale((float)scale.x(),(float)scale.y(),(float)scale.z());
            var transformed=result.transformDirection(new Vector3f(g.sources().get(0),g.sources().get(1),g.sources().get(2)));
            result.setTranslation((float)(main.at().x()-transformed.x),(float)(main.at().y()-transformed.y),(float)(main.at().z()-transformed.z));
        }
        return result;
    }

    private static Point deformationScale(Group g,Condensation.Emitter main){
        if(main==null)return new Point(1,1,1);
        return new Point(main.length()/g.sources().get(7),main.radius()*1.09/g.sources().get(11),main.radiusV()*1.12/g.sources().get(13));
    }

    private static void uniforms(GpuProgram p,Group g){
        p.vec3("GridMin",(float)g.min().x(),(float)g.min().y(),(float)g.min().z());
        p.vec3("GridMax",(float)g.max().x(),(float)g.max().y(),(float)g.max().z());
        p.vec3("GridSize",g.nx(),g.ny(),g.nz());
    }

    private static int[] screenBounds(Matrix4f matrix,Group g,int w,int h){
        float l=1,r=-1,b=1,t=-1;
        var clip=new Vector4f();
        for(int i=0;i<8;i++){
            clip.set((float)((i&1)==0?g.min().x():g.max().x()),(float)((i&2)==0?g.min().y():g.max().y()),
                    (float)((i&4)==0?g.min().z():g.max().z()),1).mul(matrix);
            if(clip.w<=1e-5)return new int[]{0,0,w,h};
            l=Math.min(l,clip.x/clip.w);r=Math.max(r,clip.x/clip.w);
            b=Math.min(b,clip.y/clip.w);t=Math.max(t,clip.y/clip.w);
        }
        return new int[]{Math.clamp((int)((l*.5+.5)*w)-2,0,w),Math.clamp((int)((b*.5+.5)*h)-2,0,h),
                Math.clamp((int)((r*.5+.5)*w)+2,0,w),Math.clamp((int)((t*.5+.5)*h)+2,0,h)};
    }

    private static void buildLayer(Grid grid,GpuProgram p){
        Group g=grid.building;
        glDisable(GL_SCISSOR_TEST);glDisable(GL_DEPTH_TEST);glDepthMask(false);glDisable(GL_CULL_FACE);
        glBindFramebuffer(GL_FRAMEBUFFER,grid.fbo);glViewport(0,0,g.nx(),g.ny());
        glEnable(GL_BLEND);glBlendEquation(GL_FUNC_ADD);glBlendFunc(GL_ONE,GL_ONE);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_BUFFER,grid.sources);
        glFramebufferTextureLayer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,grid.backDensity,0,grid.slice);
        glClearBufferfv(GL_COLOR,0,new float[]{0,0,0,0});
        p.use();uniforms(p,g);p.integer("Sources",0);p.integer("Slice",grid.slice);p.scalar("Time",grid.phase);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP,0,4,g.count());
        if(++grid.slice==g.nz()){
            int texture=grid.density;grid.density=grid.backDensity;grid.backDensity=texture;
            int x=grid.nx,y=grid.ny,z=grid.nz;grid.nx=grid.bnx;grid.ny=grid.bny;grid.nz=grid.bnz;
            grid.bnx=x;grid.bny=y;grid.bnz=z;
            grid.group=g;grid.building=null;grid.completed++;
        }
    }

    void end(){
        if(!warmEnough())return;
        glBindVertexArray(vao);
        var jobs=new ArrayList<Grid>();
        for(var id:used){
            var ship=ships.get(id);
            if(!ship.active)continue;
            for(var grid:ship.grids.values()){
                if(!grid.retired&&grid.pending!=null&&(grid.building!=null||!grid.pending.equals(grid.group))){
                    grid.iris=ship.iris;jobs.add(grid);
                }
            }
        }
        int skipped=0,layers=0;
        while(!jobs.isEmpty()&&skipped<jobs.size()&&layers<22){
            var grid=jobs.get(Math.floorMod(cursor++,jobs.size()));
            Group g=grid.building==null?grid.pending:grid.building;
            int cost=g.nx()*g.ny()*g.count();
            if(cost+workVoxels>BUILD_VOXELS||(grid.building==null&&(allocations==1||g.equals(grid.group)))){
                skipped++;continue;
            }
            if(grid.building==null){grid.start();allocations++;}
            buildLayer(grid,programs[grid.iris?1:0].density);
            workVoxels+=cost;layers++;skipped=0;
        }
        ships.entrySet().removeIf(e->{
            if(used.contains(e.getKey())||frame-e.getValue().seen<=CACHE_FRAMES)return false;
            e.getValue().close();return true;
        });
        long bytes=ships.values().stream().flatMap(s->s.grids.values().stream()).mapToLong(Grid::bytes).sum();
        if(bytes>CACHE_BYTES){
            var stale=ships.entrySet().stream().filter(e->!used.contains(e.getKey()))
                    .sorted(Comparator.comparingInt(e->e.getValue().seen)).toList();
            for(var e:stale)if(bytes>CACHE_BYTES){
                bytes-=e.getValue().grids.values().stream().mapToLong(Grid::bytes).sum();
                e.getValue().close();ships.remove(e.getKey());
            }
        }
    }

    private static final class Grid implements AutoCloseable {
        final int fbo=glGenFramebuffers(),buffer=glGenBuffers(),sources=glGenTextures();
        final float phase;
        int density=glGenTextures(),backDensity=glGenTextures();
        Group group,building,pending;
        Condensation.Emitter attached;
        int nx,ny,nz,bnx,bny,bnz,slice,completed,hiddenFrames;
        boolean retired,iris;
        float alpha,flowAt,layerTime;
        final Vector3f flowDrift=new Vector3f();

        Grid(float phase){this.phase=phase;}

        void start(){
            building=pending;slice=0;
            glActiveTexture(GL_TEXTURE0);glBindBuffer(GL_TEXTURE_BUFFER,buffer);
            glBufferData(GL_TEXTURE_BUFFER,building.sources(),GL_STREAM_DRAW);
            glBindTexture(GL_TEXTURE_BUFFER,sources);glTexBuffer(GL_TEXTURE_BUFFER,GL_RGBA32F,buffer);
            if(bnx==building.nx()&&bny==building.ny()&&bnz==building.nz())return;
            bnx=building.nx();bny=building.ny();bnz=building.nz();
            glBindTexture(GL_TEXTURE_3D,backDensity);
            glTexImage3D(GL_TEXTURE_3D,0,GL_RG16F,bnx,bny,bnz,0,GL_RG,GL_HALF_FLOAT,0L);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            for(int wrap:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T,GL_TEXTURE_WRAP_R})
                glTexParameteri(GL_TEXTURE_3D,wrap,GL_CLAMP_TO_EDGE);
        }
        long bytes(){return 4L*((long)nx*ny*nz+(long)bnx*bny*bnz);}
        @Override public void close(){
            glDeleteFramebuffers(fbo);glDeleteBuffers(buffer);glDeleteTextures(sources);glDeleteTextures(density);glDeleteTextures(backDensity);
        }
    }

    private static final class Ship implements AutoCloseable {
        final float phase;
        final Map<Integer,Grid> grids=new TreeMap<>();
        Definition definition;
        float time,nextPlan;
        int seen;
        boolean active,far,iris;

        Ship(UUID id){phase=(id.hashCode()&0xffff)*.00047f;}
        void update(Definition next,boolean distant,float now){
            if(next.equals(definition)&&distant==far)return;
            if(definition!=null&&distant==far&&now<nextPlan&&nextPlan-now<.4)return;
            nextPlan=now+.092f+.048f*(phase%1);
            var live=new HashSet<Integer>();
            for(var group:CloudGeometry.groups(next,distant)){
                live.add(group.id());
                var grid=grids.computeIfAbsent(group.id(),id->new Grid(phase+id*3.713f));
                var front=grid.group;
                // The live flow direction and strength are applied at draw time. Refill only for a changed envelope or LOD.
                if(group.id()!=0||front==null||distant!=far||envelopeChanged(front,group))grid.pending=group;
                else if(grid.building==null)grid.pending=front;
                grid.retired=false;
            }
            for(var entry:grids.entrySet())if(!live.contains(entry.getKey()))entry.getValue().retired=true;
            definition=next;far=distant;
        }
        private static boolean envelopeChanged(Group a,Group b){
            for(int field:new int[]{7,11,13}){
                float old=a.sources().get(field),next=b.sources().get(field);
                if(Math.abs(old-next)>Math.max(.045,old*.065))return true;
            }
            return false;
        }
        @Override public void close(){grids.values().forEach(Grid::close);grids.clear();}
    }

    private static final class Programs implements AutoCloseable {
        GpuProgram density,volume,upsample;
        @Override public void close(){
            if(density!=null)density.close();if(volume!=null)volume.close();if(upsample!=null)upsample.close();
        }
    }
    @Override public void close(){
        ships.values().forEach(Ship::close);ships.clear();
        for(var p:programs)p.close();
        glDeleteVertexArrays(vao);glDeleteFramebuffers(cloudFbo);glDeleteTextures(cloudColour);
    }
}
