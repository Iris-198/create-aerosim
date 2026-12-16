// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import static org.lwjgl.opengl.GL33C.*;

/** GL 3.3 programs; both integrations compile the exact same shader bodies. */
final class GpuProgram implements AutoCloseable {
    final int id;
    private final Map<String,Integer> uniforms=new HashMap<>();
    GpuProgram(boolean iris,String vertex,String geometry,String fragment){
        id=glCreateProgram();
        try {
            attach(GL_VERTEX_SHADER,vertex,iris);
            if(geometry!=null)attach(GL_GEOMETRY_SHADER,geometry,iris);
            attach(GL_FRAGMENT_SHADER,fragment,iris);
            glLinkProgram(id);
            if(glGetProgrami(id,GL_LINK_STATUS)==GL_FALSE)throw new IllegalStateException(glGetProgramInfoLog(id));
        }catch(RuntimeException e){glDeleteProgram(id);throw e;}
    }
    private static String source(String name){
        try(var in=GpuProgram.class.getResourceAsStream("/assets/aerodynamics/shaders/gpu/"+name)){
            if(in==null)throw new IOException("missing "+name);
            String text=new String(in.readAllBytes(),StandardCharsets.UTF_8);
            while(text.contains("#include \"")){
                int a=text.indexOf("#include \""),b=text.indexOf('"',a+10);
                text=text.substring(0,a)+source(text.substring(a+10,b))+text.substring(b+1);
            }
            return text;
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    private void attach(int type,String name,boolean iris){
        int shader=glCreateShader(type);
        try{
            glShaderSource(shader,"#version 330 core\n#define AERO_IRIS "+(iris?1:0)+"\n"+source(name));
            glCompileShader(shader);
            if(glGetShaderi(shader,GL_COMPILE_STATUS)==GL_FALSE)throw new IllegalStateException(name+": "+glGetShaderInfoLog(shader));
            glAttachShader(id,shader);
        }finally{glDeleteShader(shader);}
    }
    void use(){glUseProgram(id);}
    int loc(String name){return uniforms.computeIfAbsent(name,n->glGetUniformLocation(id,n));}
    void integer(String name,int n){glUniform1i(loc(name),n);}
    void scalar(String name,float n){glUniform1f(loc(name),n);}
    void vec3(String name,float x,float y,float z){glUniform3f(loc(name),x,y,z);}
    void matrix(String name,Matrix4f m){try(var s=MemoryStack.stackPush()){glUniformMatrix4fv(loc(name),false,m.get(s.mallocFloat(16)));}}
    void colour(String name,int c){glUniform4f(loc(name),(c>>16&255)/255f,(c>>8&255)/255f,(c&255)/255f,(c>>>24)/255f);}
    @Override public void close(){glDeleteProgram(id);}
}
