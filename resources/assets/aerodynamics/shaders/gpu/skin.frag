#include "common.glsl"
uniform sampler2D SceneDepth;
uniform vec3 Viewport;
uniform vec4 SkinColour,EdgeColour;
in vec3 bary;
flat in vec3 mask;
out vec4 fragColour;
void main(){
    if(gl_FragCoord.z>texture(SceneDepth,gl_FragCoord.xy/Viewport.xy).r+.000002)discard;
    vec3 pixel=bary/max(fwidth(bary),vec3(.00001));
    float distance=min(mask.x>.5?pixel.x:1e6,min(mask.y>.5?pixel.y:1e6,mask.z>.5?pixel.z:1e6));
    float edge=1.0-smoothstep(.8,2.0,distance);
    vec4 c=vec4(EdgeColour.rgb*EdgeColour.a*edge,EdgeColour.a*edge);
    c+=vec4(SkinColour.rgb*SkinColour.a,SkinColour.a)*(1.0-c.a);
    if(c.a<.001)discard;
    fragColour=integrationOutput(c);
}
