#include "common.glsl"
#include "cloud_lighting.glsl"
uniform samplerBuffer Segments;
uniform sampler2D SceneDepth;
uniform mat4 InverseProjection;
uniform float Daylight,Ambient;
uniform vec3 SunDirection;
flat in int segment;
in vec2 uv;
out vec4 fragColour;
vec3 worldAt(float z){
    vec4 p=InverseProjection*vec4(uv*2.0-1.0,z,1);
    return p.xyz/p.w;
}
void main(){
    vec4 a=texelFetch(Segments,segment*3),b=texelFetch(Segments,segment*3+1);
    vec4 data=texelFetch(Segments,segment*3+2);
    vec3 start=worldAt(-1.0),direction=normalize(worldAt(1.0)-start);
    vec3 ab=b.xyz-a.xyz;
    float len=max(.001,length(ab));vec3 segmentAxis=ab/len;
    vec3 ap=a.xyz-start;
    float cosine=dot(segmentAxis,direction),distance=dot(ap,direction);
    float along=clamp((cosine*distance-dot(ap,segmentAxis))/max(.012,1.0-cosine*cosine),0.0,len);
    vec3 centre=a.xyz+segmentAxis*along;
    float t=dot(centre-start,direction),u=along/len;
    vec3 crossSection=start+direction*max(0.0,t)-centre;
    float radius=mix(a.w,b.w,u);
    float radial=length(crossSection)/radius;
    if(radial>=1.56)discard;
    float support=radius*sqrt(max(0.0,2.44-radial*radial));
    float scene=texture(SceneDepth,uv).r;
    float finish=scene>=.999999?max(t+support,0.0):dot(worldAt(scene*2.0-1.0)-start,direction);
    float thickness=min(finish,t+support)-max(0.0,t-support);
    if(thickness<=0.0)discard;
    float age=mix(data.x,data.y,u),phase=mix(data.z,data.w,u);
    vec3 radialPoint=crossSection/max(radius,.02);
    vec3 radialAxis=cross(segmentAxis,vec3(0,1,0));
    if(dot(radialAxis,radialAxis)<.001)radialAxis=cross(segmentAxis,vec3(1,0,0));
    radialAxis=normalize(radialAxis);
    vec3 upright=cross(segmentAxis,radialAxis);
    float theta=atan(dot(radialPoint,upright),dot(radialPoint,radialAxis)+1e-5);
    float curl=.62+.28*cos(theta-phase)+.10*cos(2.0*theta-1.5*phase);
    float knots=.77+.23*sin(phase*2.47+.63*sin(phase*.53));
    float coverage=smoothstep(1.15-age*.96,1.26-age*.96,curl*knots);
    float core=exp(-radial*radial*1.72);
    float strand=exp(-pow((radial-.65)*3.8,2.0))*(.44+.50*curl);
    float optical=2.42*(.77*core+.30*strand)*thickness*coverage;
    float alpha=1.0-exp(-optical);
    if(alpha<.002)discard;
    float facing=clamp(.54+.41*radialPoint.y,0.0,1.0);
    float sunSide=clamp(dot(radialPoint,SunDirection)*.65+.5,0.0,1.0);
    float shadow=exp(-1.8*radius*(1.0-sunSide)*(.31+.69*core));
    vec3 radiance=cloudLight(Daylight,Ambient,cloudPhase(dot(direction,SunDirection)),shadow,facing,.43*core,.31*strand);
    vec3 colour=vec3(1.0)-exp(-1.72*radiance);
    fragColour=integrationOutput(vec4(colour*alpha,alpha));
}
