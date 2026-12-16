float cloudHash(vec3 p){p=mod(p,256.0);p=fract(p*.1031);p+=dot(p,p.yzx+33.33);return fract((p.x+p.y)*p.z);}
float cloudNoise(vec3 p){
    vec3 i=floor(p),f=fract(p);f=f*f*(3.0-2.0*f);
    return mix(mix(mix(cloudHash(i),cloudHash(i+vec3(1,0,0)),f.x),mix(cloudHash(i+vec3(0,1,0)),cloudHash(i+vec3(1,1,0)),f.x),f.y),
               mix(mix(cloudHash(i+vec3(0,0,1)),cloudHash(i+vec3(1,0,1)),f.x),mix(cloudHash(i+vec3(0,1,1)),cloudHash(i+vec3(1,1,1)),f.x),f.y),f.z);
}
float cloudFbm(vec3 p){return .57*cloudNoise(p)+.28*cloudNoise(p*2.0)+.15*cloudNoise(p*4.0);}
vec2 emitterDensity(vec3 p,vec4 a,vec4 axisLength,vec4 sideRadius,vec4 params,float time){
    vec3 r=p-a.xyz,axis=axisLength.xyz,side=sideRadius.xyz,up=cross(axis,side);
    float s=dot(r,axis),t=s/axisLength.w;if(t<=0.0||t>=1.0||params.x<.0001)return vec2(0);
    float radius=sideRadius.w,rv=params.y;
    vec2 q=vec2(dot(r,side),dot(r,up));
    float alongFade=smoothstep(0.0,.07,t)*(1.0-smoothstep(.67,1.0,t));
    float frequency=1.0/max(.2,radius*1.4);
    float strength=clamp(sqrt(sqrt(params.x/.62)),0.0,1.0);
    float seed=fract(dot(a.xyz,vec3(.23,.39,.17))+time*.047)*47.0;
    if(a.w<.5){
        q.y-=params.z*smoothstep(0.0,.55,t);
        // Keep the main cone cross-section round instead of a flattened disc.
        vec2 radii=vec2(radius,rv)*(.06+.94*mix(t,sqrt(t),.045));
        vec2 qn=q/max(vec2(.05),radii);
        float radial=length(qn);
        float edge=radial-.98;
        float shell=exp(-edge*edge/(.030+.062*t));
        float mist=exp(-radial*radial*.82);
        float amount=(1.02*shell+.26*mist)*smoothstep(.0,.11,t)*(1.0-smoothstep(.60,1.0,t));
        return vec2(amount,amount);
    }
    if(a.w>2.5){
        // A curved, rounded volume: follow the measured hull instead of extruding a rectangular sheet.
        q.y+=.5*params.z*q.x*q.x;
        float axial=(t-.49)/.51;
        float cap=sqrt(max(.0,1.0-axial*axial));
        float crest=.18*rv*sin(3.14159265*t);
        vec2 local=vec2(q.x/max(.025,radius*cap),(q.y-crest)/max(.025,rv*pow(cap,.60)));
        float radial=length(local);
        float envelope=(1.0-smoothstep(.45,1.0,radial))*smoothstep(0.0,.10,t)*(1.0-smoothstep(.80,1.0,t));
        float amount=1.22*envelope;
        return vec2(amount,amount*(.90+(strength-1.0)*.82));
    }
    if(a.w>1.5){
        q.y-=params.z*rv*(.39*sin(t*7.1+seed)+.48*t);
        vec2 size=vec2(radius*(.55+.64*t),rv*(.61+1.0*t));
        vec2 crossSection=q/max(size,vec2(.03));
        float edge=smoothstep(.0,.105,t)*(1.0-smoothstep(.57,1.0,t));
        float amount=.86*exp(-dot(crossSection,crossSection)*1.14)*edge;
        return vec2(amount,amount*(1.01+(strength-1.0)*.86));
    }
    // Circulation sets winding direction; age is convection time downstream.
    float age=s/max(5.0,params.w),spin=params.z*age/max(.03,6.2831853*radius*radius);
    float co=cos(spin),si=sin(spin);q=mat2(co,-si,si,co)*q;
    float growth=1.0+.6*t;
    q-=vec2(sin(s*1.1+seed),cos(s*.9+seed))*radius*.32*t;
    float radial=length(q/(vec2(radius,rv)*growth));
    float noise=cloudFbm(vec3(q*frequency,(s+seed)*frequency));
    float core=exp(-radial*radial*1.7);
    float wisps=exp(-pow(radial-(.9+.35*noise),2.0)*7.0)*.32;
    float amount=.70*(core+wisps)*alongFade;
    return vec2(amount,amount*(.83+1.40*(noise-.5)+(strength-1.0)*.98));
}
