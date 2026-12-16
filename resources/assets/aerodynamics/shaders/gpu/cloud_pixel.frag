#include "common.glsl"
uniform sampler2D SceneDepth;
flat in vec2 PixelStyle;
out vec4 fragColour;
void main(){
    if(gl_FragCoord.z>=texelFetch(SceneDepth,ivec2(gl_FragCoord.xy),0).r)discard;
    fragColour=integrationOutput(vec4(vec3(PixelStyle.x)*PixelStyle.y,PixelStyle.y));
}
