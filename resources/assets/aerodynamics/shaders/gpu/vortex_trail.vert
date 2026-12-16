uniform samplerBuffer Segments;
uniform mat4 Projection;
flat out int segment;
out vec2 uv;
void main(){
    segment=gl_InstanceID;
    vec4 a=texelFetch(Segments,segment*3),b=texelFetch(Segments,segment*3+1);
    vec3 radius=vec3(max(a.w,b.w)*2.05);
    vec3 lo=min(a.xyz,b.xyz)-radius,hi=max(a.xyz,b.xyz)+radius;
    vec2 left=vec2(1),right=vec2(-1);
    int forward=0;
    for(int i=0;i<8;i++){
        vec3 p=mix(lo,hi,vec3((i&1)!=0,(i&2)!=0,(i&4)!=0));
        vec4 clip=Projection*vec4(p,1);
        if(clip.w<=.00001)continue;
        vec2 xy=clip.xy/clip.w;
        left=min(left,xy);right=max(right,xy);forward++;
    }
    if(forward==0){gl_Position=vec4(-2,-2,0,1);uv=vec2(0);return;}
    if(forward<8){left=vec2(-1);right=vec2(1);}
    vec2 corner=vec2((gl_VertexID&1)!=0,(gl_VertexID&2)!=0);
    vec2 xy=mix(max(vec2(-1),left),min(vec2(1),right),corner);
    uv=xy*.5+.5;gl_Position=vec4(xy,0,1);
}
