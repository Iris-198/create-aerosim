#include "common.glsl"
uniform sampler2D CloudColour,SceneDepth;
uniform vec3 LowSize;
in vec2 uv;
out vec4 fragColour;
void main(){
    vec2 pixel=uv*LowSize.xy-.5,base=floor(pixel),f=fract(pixel);
    float depth=texture(SceneDepth,uv).r,total=0.0;vec4 colour=vec4(0);
    for(int y=0;y<2;y++)for(int x=0;x<2;x++){
        vec2 q=clamp((base+vec2(x,y)+.5)/LowSize.xy,.5/LowSize.xy,1.0-.5/LowSize.xy);
        float sampleDepth=texture(SceneDepth,q).r;
        // Foreground discontinuities must not drag a background cloud across an edge.
        float diff=abs(depth-sampleDepth),depthWeight=exp(-diff*200000.0);
        float weight=(x==0?1.0-f.x:f.x)*(y==0?1.0-f.y:f.y)*depthWeight;
        colour+=texture(CloudColour,q)*weight;total+=weight;
    }
    if(total<.001)discard;
    colour/=total;if(colour.a<.001)discard;
    fragColour=integrationOutput(colour);
}
