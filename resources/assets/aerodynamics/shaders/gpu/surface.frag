#include "common.glsl"
#include "tail.glsl"
uniform sampler3D Field;
uniform sampler2D SceneDepth;
uniform mat4 MVP,InverseMVP;
uniform vec3 GridMin,GridMax,GridSize;
uniform float TailStart,TailEnd,Opacity;
uniform int StepLimit;
in vec2 uv;
out vec4 fragColour;
vec2 sampleField(vec3 p){
    vec3 q=(p-GridMin)/(GridMax-GridMin);
    // Texture axes: transverse u,v, downstream slice.
    q=q*(GridSize-1.0)/GridSize+.5/GridSize;
    return texture(Field,q.yzx).rg;
}
vec3 unproject(float z){vec4 p=InverseMVP*vec4(uv*2.0-1.0,z,1);return p.xyz/p.w;}
vec3 normalAt(vec3 p){
    vec3 e=(GridMax-GridMin)/(GridSize-1.0)*.6;
    vec3 gradient=vec3((sampleField(p+vec3(e.x,0,0)).x-sampleField(p-vec3(e.x,0,0)).x)/e.x,
       (sampleField(p+vec3(0,e.y,0)).x-sampleField(p-vec3(0,e.y,0)).x)/e.y,
       (sampleField(p+vec3(0,0,e.z)).x-sampleField(p-vec3(0,0,e.z)).x)/e.z);
    return dot(gradient,gradient)>1e-12?normalize(gradient):vec3(1,0,0);
}
void main(){
    vec3 origin=unproject(-1.0),farPoint=unproject(1.0),ray=normalize(farPoint-origin);
    vec3 safeRay=vec3(abs(ray.x)<1e-8?1e-8:ray.x,abs(ray.y)<1e-8?1e-8:ray.y,abs(ray.z)<1e-8?1e-8:ray.z);
    vec3 t0=(GridMin-origin)/safeRay,t1=(GridMax-origin)/safeRay;
    vec3 lo=min(t0,t1),hi=max(t0,t1);
    float begin=max(0.0,max(lo.x,max(lo.y,lo.z))),end=min(hi.x,min(hi.y,hi.z));
    float scene=texture(SceneDepth,uv).r;
    if(scene<.999999)end=min(end,dot(unproject(scene*2.0-1.0)-origin,ray)+.002);
    if(end<=begin)discard;
    // Samples track the grid spacing, with a lower cap on distant render targets.
    float rate=max(abs(ray.x)*(GridSize.x-1.0)/(GridMax.x-GridMin.x),max(abs(ray.y)*(GridSize.y-1.0)/(GridMax.y-GridMin.y),abs(ray.z)*(GridSize.z-1.0)/(GridMax.z-GridMin.z)));
    int steps=clamp(int(ceil((end-begin)*rate*1.42)),2,StepLimit);
    float dt=(end-begin)/float(steps),lastT=begin,last=sampleField(origin+ray*begin).x;
    vec4 result=vec4(0);int hits=0;
    for(int i=1;i<=448;i++){
        if(i>steps||hits>=4||result.a>.94)break;
        float t=begin+dt*float(i),value=sampleField(origin+ray*t).x;
        if((last<0.0)!=(value<0.0)){
            float a=lastT,b=t;bool signA=last<0.0;
            for(int j=0;j<7;j++){float mid=(a+b)*.5;if((sampleField(origin+ray*mid).x<0.0)==signA)a=mid;else b=mid;}
            vec3 p=origin+ray*((a+b)*.5);
            vec4 clip=MVP*vec4(p,1);float depth=clip.z/clip.w*.5+.5;
            if(depth>=0.0&&depth<=scene+.000002){
                vec3 normal=normalAt(p);float grazing=1.0-abs(dot(normal,ray));
                float pressure=sampleField(p).y,strength=clamp(log(max(1.0,pressure))/log(12.0),0.0,1.0);
                vec2 radius=max(vec2(.001),.5*(GridMax.yz-GridMin.yz));
                vec2 centre=.5*(GridMin.yz+GridMax.yz);
                float radial=length((p.yz-centre)/radius);
                float window=1.0-smoothstep(.83,.985,radial);
                float alpha=(.30+.24*strength)*(.72+.28*grazing*grazing)*tailOpacity(p.x,TailStart,TailEnd)*window;
                vec4 c=vec4(pressureColour(pressure)*alpha,alpha);
                result+=c*(1.0-result.a);
            }
            hits++;
        }
        last=value;lastT=t;
    }
    if(result.a<.001)discard;
    fragColour=integrationOutput(result*Opacity);
}
