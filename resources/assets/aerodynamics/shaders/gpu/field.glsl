// Same integrated tangent-angle / finite-curvature bow model as ShockField.
vec2 sourceField(vec3 point,vec4 noseR,vec4 axisBeta,vec4 params) {
    vec3 r=point-noseR.xyz;
    float s=dot(r,axisBeta.xyz), radius=max(.05,noseR.w);
    float mu=params.x,range=max(.000001,1.57079632679-mu);
    float band=axisBeta.w<=mu?0.0:clamp(floor(sqrt(max(0.0,(axisBeta.w-mu)/range))*7.0+.5),1.0,7.0);
    float beta=mu+band*band*range/49.0,tm=tan(mu),ray=beta,tangent=beta;
    if(beta>1.570794){
        if(s>0.0){
            float radial=sqrt(s*s*tm*tm+2.0*radius*s);
            ray=atan(radial/s);tangent=atan((s*tm*tm+radius)/max(1e-6,radial));
        }
    }else if(s>0.0){
        float t=s/max(.2,4.0*radius);
        float decay=exp(-t);
        float integral=t<.001?1.0-t*.5:(1.0-decay)/t;
        ray=atan(tm+(tan(beta)-tm)*integral);
        tangent=atan(tm+(tan(beta)-tm)*decay);
    }
    float phi=s-cos(ray)*length(r);
    float mach=1.0/max(.00001,sin(mu));
    float normalMach=mach*sin(tangent);
    float pressure=max(1.0,1.0+7.0/6.0*(normalMach*normalMach-1.0));
    return vec2(phi,min(params.y,pressure));
}
