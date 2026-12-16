#include "common.glsl"
#include "cloud_sample.glsl"
#include "cloud_lighting.glsl"
uniform sampler2D SceneDepth;
uniform mat4 InverseMVP,NoiseFrame;
uniform vec3 SunDirection,WorldSun,CloudScale,SkyUp;
uniform vec3 Maneuver,Apex,Dimensions,FlowDrift;
uniform float SunIntensity,Ambient,Time,Coverage,Phase,MainStrength,LayerTime;
uniform int BodyCloud,LeadingMist,PocketCloud;
uniform int Steps;
in vec2 uv;
out vec4 fragColour;
vec3 unprojectCloud(float z){vec4 p=InverseMVP*vec4(uv*2.0-1.0,z,1);return p.xyz/p.w;}
float cloudWaves(vec3 p){
    return .50+.22*sin(dot(p,vec3(.81,1.27,.56))+.95*sin(dot(p,vec3(-.45,.39,.82))))
              +.16*cos(dot(p,vec3(1.31,-1.54,.73))+.8*sin(dot(p,vec3(.39,.19,-1.19))))
              +.11*sin(dot(p,vec3(2.94,.83,-1.97)));
}
vec3 deformBody(vec3 p,vec3 drift){
    vec3 r=p-Apex;
    float t=clamp(r.x/Dimensions.x,0.0,1.0);
    float change=smoothstep(.03,.88,t);
    float pivot=Maneuver.x*change;
    vec2 scale=max(Dimensions.yz,vec2(.06));
    vec2 center=r.yz/scale;
    float ripple=1.0+.052*drift.y+.048*drift.z*change;
    center=mat2(1.0,pivot,-pivot,1.0)*center/ripple;
    r.yz=(center-Maneuver.yz*change)*scale;
    r.x-=Dimensions.x*.031*drift.x*(1.0-.55*t);
    return Apex+r;
}
void main(){
    vec3 origin=unprojectCloud(-1),ray=normalize(unprojectCloud(1)-origin);
    vec3 safeRay=vec3(abs(ray.x)<1e-8?1e-8:ray.x,abs(ray.y)<1e-8?1e-8:ray.y,abs(ray.z)<1e-8?1e-8:ray.z);
    vec3 lo=min((GridMin-origin)/safeRay,(GridMax-origin)/safeRay),hi=max((GridMin-origin)/safeRay,(GridMax-origin)/safeRay);
    float start=max(0.0,max(lo.x,max(lo.y,lo.z))),finish=min(hi.x,min(hi.y,hi.z));
    float scene=texture(SceneDepth,uv).r;
    if(scene<.999999)finish=min(finish,dot(unprojectCloud(scene*2.0-1.0)-origin,ray));
    if(finish<=start)discard;
    vec3 cell=(GridMax-GridMin)/(GridSize-1.0);
    vec3 rate=abs(ray)/max(cell,vec3(.001));
    int count=clamp(int(ceil((finish-start)*max(rate.x,max(rate.y,rate.z))*1.2)),10,Steps);
    float ds=(finish-start)/float(count),transmission=1.0;
    vec3 sight=normalize(ray*CloudScale);
    float worldStep=ds*length(ray*CloudScale);
    float phase=cloudPhase(dot(sight,WorldSun));
    float threshold=mix(1.70,.64,Coverage)+(PocketCloud==1?-.035:0.0);
    float pulsation=.039*sin(Time*1.44+Phase)+.018*sin(Time*2.67-Phase*2.4);
    float vapor=MainStrength<0.0?1.0:pow(clamp(MainStrength/.94,0.0,1.0),.47);
    vec3 wind=vec3(.32,.14,-.24)*Time;
    if(LeadingMist==1)wind=FlowDrift+vec3(.13,.30,.08)*Time;
    else if(BodyCloud==0)wind=vec3(.19,.53,-.13)*Time;
    vec3 drift=vec3(.12*sin(Time*.93+Phase),.09*sin(Time*.61-Phase*2.2),.075*cos(Time*.72+Phase))*min(1.0,GridSize.x*.06);
    vec3 light=vec3(0);
    float jitter=fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))*52.9829189);
    for(int i=0;i<76;i++){
        if(i>=count||transmission<.009)break;
        vec3 p=origin+ray*(start+(float(i)+.25+.5*jitter)*ds);
        vec3 world=(NoiseFrame*vec4(p,1)).xyz-wind;
        vec3 sampleAt=p+drift*.42;
        float coarse=cloudWaves(world*(BodyCloud==1?1.05:.89)+Phase);
        if(BodyCloud==1){
            vec3 shifting=vec3(sin(Time*1.4+Phase),coarse-.48,sin(Time*.71+Phase));
            sampleAt=deformBody(sampleAt,shifting);
        }
        vec2 field=texture(Density,cloudUV(sampleAt)).rg;
        float density=field.r*cloudBoundary(p);
        if(density<.0015)continue;
        float billows=cloudWaves(world*(LeadingMist==1?2.88:2.06)+vec3(10,6,Phase));
        float erosion=(1.0-smoothstep(.055,.58,density));
        float breakup=field.g/max(.001,field.r)+pulsation+(PocketCloud==1?.13:.30)*(coarse-.50)+(PocketCloud==1?.16:.46)*(billows-.50)
                      -(BodyCloud==1?.56:.31)*(1.0-vapor)-.10*erosion;
        float mistBias=LeadingMist==1?.062*smoothstep(.01,.54,density)*Coverage:0.0;
        // A brief rarefaction band travels from the outside toward the cone axis.
        // It erodes droplet occupancy, keeping the surviving droplets bright.
        if(BodyCloud==1){
            vec3 r=sampleAt-Apex;
            float station=clamp(r.x/max(.1,Dimensions.x),.04,1.0);
            float radial=length(r.yz/max(vec2(.06),Dimensions.yz*station));
            float cycle=mod(LayerTime,5.6);
            float inward=1.20-.92*clamp((cycle-1.40)/1.50,0.0,1.0);
            float event=smoothstep(1.0,1.40,cycle)*(1.0-smoothstep(2.60,3.10,cycle));
            float layer=1.0-smoothstep(.06,.20,abs(radial-inward));
            breakup-=.48*event*layer;
        }
        float mask=smoothstep(threshold-.17,threshold+.17,breakup+mistBias);
        if(mask<.005)continue;
        float flowVariation=smoothstep(.14,.91,billows*.57+coarse*.43);
        float droplets=density*mask*mix(.63,1.28,flowVariation);
        float opticalStep=max(.11,min(.70,max(cell.x,max(cell.y,cell.z))*.92));
        vec3 towardSun=SunDirection*opticalStep, up=SkyUp*opticalStep;
        float forward=cloudDensity(sampleAt+towardSun);
        float optical=opticalStep*(.65*density+1.02*forward+1.53*cloudDensity(sampleAt+2.4*towardSun)
                +2.52*cloudDensity(sampleAt+4.8*towardSun));
        float skyTop=cloudDensity(sampleAt+1.5*up),skyBottom=cloudDensity(sampleAt-1.5*up);
        float skyFacing=clamp(.53+(skyBottom-skyTop)*.77-dot(sight,SkyUp)*.15,0.0,1.0);
        float rim=max(0.0,density-forward);
        float sunlight=exp(-optical*(PocketCloud==1?.58:BodyCloud==1?2.30:1.82));
        float strength=PocketCloud==1?1.90:BodyCloud==1?1.24*vapor:LeadingMist==1?2.27:1.78;
        float a=1.0-exp(-droplets*strength*worldStep);
        vec3 tint=cloudLight(SunIntensity,Ambient,phase,sunlight,skyFacing,skyTop*(PocketCloud==1?.30:1.0),rim);
        if(BodyCloud==1){float bright=smoothstep(.52,.92,max(tint.r,max(tint.g,tint.b)));tint*=1.0+.24*bright;}
        light+=transmission*a*tint;
        transmission*=1.0-a;
    }
    float opacity=1.0-transmission;
    if(opacity<.001)discard;
    vec3 colour=vec3(1.0)-exp(-light/max(.001,opacity)*1.68);
    fragColour=integrationOutput(vec4(colour*opacity,opacity));
}
