#include "common.glsl"
uniform sampler2D Overlay;
in vec2 uv;
out vec4 fragColour;
void main(){fragColour=integrationOutput(texture(Overlay,uv));}
