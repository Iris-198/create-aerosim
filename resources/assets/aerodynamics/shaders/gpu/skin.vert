layout(location=0) in vec3 Position;
layout(location=1) in vec3 Barycentric;
layout(location=2) in vec3 EdgeMask;
uniform mat4 MVP;
out vec3 bary;
flat out vec3 mask;
void main(){gl_Position=MVP*vec4(Position,1);bary=Barycentric;mask=EdgeMask;}
