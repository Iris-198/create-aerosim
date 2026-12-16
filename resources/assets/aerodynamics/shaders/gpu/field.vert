uniform samplerBuffer Sources;
uniform vec3 GridMin,GridMax;
uniform int Layers,Slice;
out vec2 corner;
flat out int layer,source;
void main(){
    source=gl_InstanceID;layer=Slice;
    // A conservative source bounding box in flow coordinates. Evaluate exact phi
    // inside it; negative guard samples around a cone prevent a false crop surface.
    vec4 p=texelFetch(Sources,source*3);
    vec4 a=texelFetch(Sources,source*3+1);
    vec4 b=texelFetch(Sources,source*3+2);
    float range=max(.000001,1.57079632679-b.x);
    float band=a.w<=b.x?0.0:clamp(floor(sqrt(max(0.0,(a.w-b.x)/range))*7.0+.5),1.0,7.0);
    a.w=b.x+band*band*range/49.0;
    float s=mix(GridMin.x,GridMax.x,float(layer)/float(Layers-1));
    float reach=length(GridMax-GridMin);
    float axial=max(0.0,s-p.x);
    float rad=a.w>1.570794?sqrt(axial*axial*pow(tan(b.x),2.0)+2.0*max(.05,p.w)*axial)
         :axial*tan(b.x)+max(.2,4.0*p.w)*(tan(a.w)-tan(b.x))*(1.0-exp(-axial/max(.2,4.0*p.w)));
    // Arbitrary moving source axes use a full transverse rectangle (no missed cones).
    float tilted=length(a.yz);
    float bound=min(reach,rad+reach*tilted/max(.05,a.x)+3.0*max(b.z,.5));
    vec2 lo=max(GridMin.yz,p.yz-vec2(bound)),hi=min(GridMax.yz,p.yz+vec2(bound));
    if(tilted>.0001||a.x<.999){lo=GridMin.yz;hi=GridMax.yz;}
    corner=vec2((gl_VertexID==1||gl_VertexID==3)?1:0,gl_VertexID>=2?1:0);
    vec2 xy=mix(lo,hi,corner);
    gl_Position=vec4((xy-GridMin.yz)/(GridMax.yz-GridMin.yz)*2.0-1.0,0,1);
}
