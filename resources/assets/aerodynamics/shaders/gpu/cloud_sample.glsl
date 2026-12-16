uniform sampler3D Density;
uniform vec3 GridMin,GridMax,GridSize;
vec3 cloudUV(vec3 p){return ((p-GridMin)/(GridMax-GridMin))*(GridSize-1.0)/GridSize+.5/GridSize;}
float cloudDensity(vec3 p){if(any(lessThan(p,GridMin))||any(greaterThan(p,GridMax)))return 0.0;return max(0.0,texture(Density,cloudUV(p)).r);}
float cloudBoundary(vec3 p){vec3 t=min(p-GridMin,GridMax-p)/(GridMax-GridMin);return smoothstep(0.0,.04,min(t.x,min(t.y,t.z)));}
