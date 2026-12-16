#include "field.glsl"
uniform samplerBuffer Sources;
uniform vec3 GridMin,GridMax,GridSize;
flat in int source,layer;
layout(location=0) out vec2 fieldValue;
void main(){
    vec3 uv=vec3(float(layer)/(GridSize.x-1.0),(gl_FragCoord.x-.5)/(GridSize.y-1.0),(gl_FragCoord.y-.5)/(GridSize.z-1.0));
    vec3 p=mix(GridMin,GridMax,uv);
    fieldValue=sourceField(p,texelFetch(Sources,source*3),texelFetch(Sources,source*3+1),texelFetch(Sources,source*3+2));
    // Depth selects ONE winning source, keeping pressure paired with max(phi).
    gl_FragDepth=.5+atan(fieldValue.x)/3.14159265359;
}
