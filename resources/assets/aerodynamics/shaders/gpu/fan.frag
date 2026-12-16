#include "common.glsl"
#include "tail.glsl"
uniform sampler2D SceneDepth;
uniform mat4 InverseMVP;
uniform vec3 FanOrigin,FanNormal;
uniform vec3 GridMin,GridMax;
uniform float Mu,Turn,TailStart,TailEnd,Opacity;
in vec2 uv;
out vec4 fragColour;
vec3 unproject(float z){vec4 p=InverseMVP*vec4(uv*2.0-1.0,z,1);return p.xyz/p.w;}
void main(){
    vec3 origin=unproject(-1.0),ray=normalize(unproject(1.0)-origin);
    vec3 lateral=vec3(0,FanNormal.yz);if(dot(lateral,lateral)<1e-8)discard;lateral=normalize(lateral);
    vec3 planeNormal=cross(vec3(1,0,0),lateral);
    vec3 safeRay=vec3(abs(ray.x)<1e-8?1e-8:ray.x,abs(ray.y)<1e-8?1e-8:ray.y,abs(ray.z)<1e-8?1e-8:ray.z);
    vec3 lo=min((GridMin-origin)/safeRay,(GridMax-origin)/safeRay),hi=max((GridMin-origin)/safeRay,(GridMax-origin)/safeRay);
    float start=max(0.0,max(lo.x,max(lo.y,lo.z))),finish=min(hi.x,min(hi.y,hi.z));
    float scene=texture(SceneDepth,uv).r;
    if(scene<.999999)finish=min(finish,dot(unproject(scene*2.0-1.0)-origin,ray));
    if(finish<=start)discard;
    float dt=(finish-start)/64.0,optical=0.0,width=max(.025,Turn);
    for(int i=0;i<64;i++){
        vec3 p=origin+ray*(start+(float(i)+.5)*dt),r=p-FanOrigin;
        if(r.x<=0.0||p.x>=TailEnd)continue;
        float angle=atan(dot(r,lateral),r.x);
        float across=1.0-smoothstep(width*.15,width*.65,abs(angle-(Mu+Turn*.5)));
        float thickness=min(.65,.08+.025*r.x),off=dot(r,planeNormal)/thickness;
        optical+=.045*exp(-off*off*2.0)*across*(1.0-exp(-r.x))*tailOpacity(p.x,TailStart,TailEnd)*dt;
    }
    float alpha=min(.14,1.0-exp(-optical));
    if(alpha<.001)discard;
    fragColour=integrationOutput(vec4(vec3(.52,.79,.96)*alpha,alpha)*Opacity);
}
