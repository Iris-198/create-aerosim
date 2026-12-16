layout(location=0) in vec3 Position;
layout(location=1) in vec3 Style;
uniform mat4 MVP;
uniform vec3 Viewport;
flat out vec2 PixelStyle;
void main(){
    vec4 clip=MVP*vec4(Position,1.0);
    vec2 corner=vec2(gl_VertexID&1,gl_VertexID>>1);
    if(clip.w>0.0){
        vec2 center=(clip.xy/clip.w*.5+.5)*Viewport.xy;
        vec2 pixel=floor(center-.5*Style.x)+corner*Style.x;
        clip.xy=(pixel/Viewport.xy*2.0-1.0)*clip.w;
    }
    gl_Position=clip;
    PixelStyle=Style.yz;
}
