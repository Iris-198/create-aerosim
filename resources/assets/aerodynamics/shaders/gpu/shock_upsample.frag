#include "common.glsl"
uniform sampler2D SurfaceColour,SceneDepth;
uniform vec3 LowSize;
in vec2 uv;
out vec4 fragColour;
void main(){
    vec2 pixel=uv*LowSize.xy-.5,base=floor(pixel),fraction=fract(pixel);
    float depth=texture(SceneDepth,uv).r,total=0.0;
    if(depth<=.000001)discard;
    vec4 colour=vec4(0);
    for(int y=0;y<2;y++)for(int x=0;x<2;x++){
        vec2 q=clamp((base+vec2(x,y)+.5)/LowSize.xy,.5/LowSize.xy,1.0-.5/LowSize.xy);
        // A low-resolution ray represents its complete source footprint. A foreground
        // pixel must not inherit a ray that sampled the background half of that footprint.
        vec2 footprint=.48/LowSize.xy;
        float nearDepth=min(min(texture(SceneDepth,q+vec2(-footprint.x,-footprint.y)).r,
                                texture(SceneDepth,q+vec2(footprint.x,-footprint.y)).r),
                            min(texture(SceneDepth,q+vec2(-footprint.x,footprint.y)).r,
                                texture(SceneDepth,q+vec2(footprint.x,footprint.y)).r));
        float farDepth=max(max(texture(SceneDepth,q+vec2(-footprint.x,-footprint.y)).r,
                               texture(SceneDepth,q+vec2(footprint.x,-footprint.y)).r),
                           max(texture(SceneDepth,q+vec2(-footprint.x,footprint.y)).r,
                               texture(SceneDepth,q+vec2(footprint.x,footprint.y)).r));
        float discontinuity=farDepth-nearDepth;
        float weight=(x==0?1.0-fraction.x:fraction.x)*(y==0?1.0-fraction.y:fraction.y)
                *exp(-abs(depth-texture(SceneDepth,q).r)*200000.0);
        if(discontinuity>.00005&&depth<farDepth-.00001)weight=0.0;
        colour+=texture(SurfaceColour,q)*weight;total+=weight;
    }
    if(total<.001)discard;
    colour/=total;if(colour.a<.001)discard;
    fragColour=integrationOutput(colour);
}
