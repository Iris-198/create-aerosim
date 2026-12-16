uniform samplerBuffer Sources;
uniform vec3 GridMin,GridMax,GridSize;
uniform int Slice,Layers;
flat out int source;
void main(){
    source=gl_InstanceID;
    vec4 at=texelFetch(Sources,source*4),axis=texelFetch(Sources,source*4+1),side=texelFetch(Sources,source*4+2),params=texelFetch(Sources,source*4+3);
    vec3 up=cross(axis.xyz,side.xyz);float scale=at.w<.5?1.38:2.35;
    vec3 extent=scale*(abs(side.xyz)*side.w+abs(up)*params.y)+vec3(.15);
    if(at.w<.5)extent+=abs(up*params.z);
    vec3 end=at.xyz+axis.xyz*axis.w;
    float z=mix(GridMin.z,GridMax.z,float(Slice)/(GridSize.z-1.0));
    if(z<min(at.z,end.z)-extent.z||z>max(at.z,end.z)+extent.z){gl_Position=vec4(-2,-2,0,1);return;}
    vec2 lo=max(GridMin.xy,min(at.xy,end.xy)-extent.xy),hi=min(GridMax.xy,max(at.xy,end.xy)+extent.xy);
    vec2 corner=vec2((gl_VertexID==1||gl_VertexID==3)?1:0,gl_VertexID>=2?1:0);
    gl_Position=vec4((mix(lo,hi,corner)-GridMin.xy)/(GridMax.xy-GridMin.xy)*2.0-1.0,0,1);
}
