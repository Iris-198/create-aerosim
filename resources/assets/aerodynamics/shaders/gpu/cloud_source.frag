#include "cloud_density.glsl"
uniform samplerBuffer Sources;
uniform vec3 GridMin,GridMax,GridSize;
uniform float Time;
uniform int Slice;
flat in int source;
out vec2 density;
void main(){
    vec3 uv=vec3((gl_FragCoord.xy-.5)/(GridSize.xy-1.0),float(Slice)/(GridSize.z-1.0));
    density=emitterDensity(mix(GridMin,GridMax,uv),texelFetch(Sources,source*4),texelFetch(Sources,source*4+1),texelFetch(Sources,source*4+2),texelFetch(Sources,source*4+3),Time);
}
