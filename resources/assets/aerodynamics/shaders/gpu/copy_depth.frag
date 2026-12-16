uniform sampler2D SceneDepth;
in vec2 uv;
out float depthValue;
void main(){depthValue=texture(SceneDepth,uv).r;}
