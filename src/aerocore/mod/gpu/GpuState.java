// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import org.lwjgl.BufferUtils;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.ARBDrawBuffersBlend;
import static org.lwjgl.opengl.GL33C.*;

/** Raw GL changes are restored exactly, so RenderSystem's cached state stays valid. */
public final class GpuState implements AutoCloseable {
    private static final int[] CAPS={GL_BLEND,GL_DEPTH_TEST,GL_CULL_FACE,GL_SCISSOR_TEST,
            GL_FRAMEBUFFER_SRGB,GL_STENCIL_TEST,GL_RASTERIZER_DISCARD,GL_POLYGON_OFFSET_FILL,
            GL_SAMPLE_ALPHA_TO_COVERAGE,GL_COLOR_LOGIC_OP};
    private final boolean[] enabled=new boolean[CAPS.length];
    private final int program=glGetInteger(GL_CURRENT_PROGRAM),vao=glGetInteger(GL_VERTEX_ARRAY_BINDING),
        array=glGetInteger(GL_ARRAY_BUFFER_BINDING),buffer=glGetInteger(GL_TEXTURE_BUFFER),
        draw=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING),read=glGetInteger(GL_READ_FRAMEBUFFER_BINDING),
        active=glGetInteger(GL_ACTIVE_TEXTURE),renderbuffer=glGetInteger(GL_RENDERBUFFER_BINDING),
        srcRGB=glGetInteger(GL_BLEND_SRC_RGB),dstRGB=glGetInteger(GL_BLEND_DST_RGB),
        srcA=glGetInteger(GL_BLEND_SRC_ALPHA),dstA=glGetInteger(GL_BLEND_DST_ALPHA),
        eqRGB=glGetInteger(GL_BLEND_EQUATION_RGB),eqA=glGetInteger(GL_BLEND_EQUATION_ALPHA),
        depthFunc=glGetInteger(GL_DEPTH_FUNC),cull=glGetInteger(GL_CULL_FACE_MODE),front=glGetInteger(GL_FRONT_FACE);
    private final boolean depthMask=glGetBoolean(GL_DEPTH_WRITEMASK);
    private final int[] viewport=new int[4],scissor=new int[4],polygon=new int[2];
    private final byte[] colourMask=new byte[4];
    private final int[][] textures=new int[4][5];
    private final boolean indexedBlend=GL.getCapabilities().OpenGL40||GL.getCapabilities().GL_ARB_draw_buffers_blend;
    private final int[][] blendStates=new int[glGetInteger(GL_MAX_DRAW_BUFFERS)][7];
    private final boolean[][] masks=new boolean[blendStates.length][4];
    public GpuState(){
        glGetIntegerv(GL_VIEWPORT,viewport);glGetIntegerv(GL_SCISSOR_BOX,scissor);glGetIntegerv(GL_POLYGON_MODE,polygon);
        var mask=BufferUtils.createByteBuffer(4);glGetBooleanv(GL_COLOR_WRITEMASK,mask);mask.get(colourMask);
        for(int i=0;i<CAPS.length;i++)enabled[i]=glIsEnabled(CAPS[i]);
        for(int i=0;i<blendStates.length;i++){
            var b=blendStates[i];b[0]=glIsEnabledi(GL_BLEND,i)?1:0;
            if(indexedBlend){
                b[1]=glGetIntegeri(GL_BLEND_SRC_RGB,i);b[2]=glGetIntegeri(GL_BLEND_DST_RGB,i);
                b[3]=glGetIntegeri(GL_BLEND_SRC_ALPHA,i);b[4]=glGetIntegeri(GL_BLEND_DST_ALPHA,i);
                b[5]=glGetIntegeri(GL_BLEND_EQUATION_RGB,i);b[6]=glGetIntegeri(GL_BLEND_EQUATION_ALPHA,i);
            }
            var cm=BufferUtils.createByteBuffer(4);glGetBooleani_v(GL_COLOR_WRITEMASK,i,cm);
            for(int j=0;j<4;j++)masks[i][j]=cm.get(j)!=0;
        }
        for(int i=0;i<textures.length;i++){
            glActiveTexture(GL_TEXTURE0+i);
            textures[i][0]=glGetInteger(GL_TEXTURE_BINDING_2D);
            textures[i][1]=glGetInteger(GL_TEXTURE_BINDING_3D);
            textures[i][2]=glGetInteger(GL_TEXTURE_BINDING_BUFFER);
            textures[i][3]=glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
            textures[i][4]=glGetInteger(GL_SAMPLER_BINDING);
        }
        glActiveTexture(active);
    }
    public static void prepare(){
        for(int cap:CAPS)glDisable(cap);
        glColorMask(true,true,true,true);glDepthMask(false);glPolygonMode(GL_FRONT_AND_BACK,GL_FILL);
        for(int i=0;i<4;i++)glBindSampler(i,0);
    }
    @Override public void close(){
        glUseProgram(program);glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,array);glBindBuffer(GL_TEXTURE_BUFFER,buffer);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);glBindFramebuffer(GL_READ_FRAMEBUFFER,read);glBindRenderbuffer(GL_RENDERBUFFER,renderbuffer);
        glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);glScissor(scissor[0],scissor[1],scissor[2],scissor[3]);
        glBlendFuncSeparate(srcRGB,dstRGB,srcA,dstA);glBlendEquationSeparate(eqRGB,eqA);
        glDepthFunc(depthFunc);glDepthMask(depthMask);glCullFace(cull);glFrontFace(front);glPolygonMode(GL_FRONT_AND_BACK,polygon[0]);
        glColorMask(colourMask[0]!=0,colourMask[1]!=0,colourMask[2]!=0,colourMask[3]!=0);
        for(int i=0;i<CAPS.length;i++){if(enabled[i])glEnable(CAPS[i]);else glDisable(CAPS[i]);}
        for(int i=0;i<blendStates.length;i++){
            var b=blendStates[i];if(b[0]!=0)glEnablei(GL_BLEND,i);else glDisablei(GL_BLEND,i);
            if(indexedBlend){
                if(GL.getCapabilities().OpenGL40){GL40C.glBlendFuncSeparatei(i,b[1],b[2],b[3],b[4]);GL40C.glBlendEquationSeparatei(i,b[5],b[6]);}
                else{ARBDrawBuffersBlend.glBlendFuncSeparateiARB(i,b[1],b[2],b[3],b[4]);ARBDrawBuffersBlend.glBlendEquationSeparateiARB(i,b[5],b[6]);}
            }
            glColorMaski(i,masks[i][0],masks[i][1],masks[i][2],masks[i][3]);
        }
        for(int i=0;i<textures.length;i++){
            glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,textures[i][0]);glBindTexture(GL_TEXTURE_3D,textures[i][1]);
            glBindTexture(GL_TEXTURE_BUFFER,textures[i][2]);glBindTexture(GL_TEXTURE_2D_ARRAY,textures[i][3]);glBindSampler(i,textures[i][4]);
        }
        glActiveTexture(active);
    }
}
