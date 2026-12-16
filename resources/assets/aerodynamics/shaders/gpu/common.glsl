// Display-space diagnostic colour. Both programs composite AFTER world finalization.
// Iris therefore receives the same display-space output, never a shaderpack G-buffer.
vec4 integrationOutput(vec4 c) {
#if AERO_IRIS
    return vec4(c.rgb,c.a); // Iris final framebuffer adapter (premultiplied RGBA).
#else
    return c;               // Vanilla main framebuffer adapter.
#endif
}
vec3 pressureColour(float pressure) {
    float t=clamp(log(max(1.0,pressure))/log(12.0),0.0,1.0)*4.0;
    if(t<1.0)return mix(vec3(.12,.35,1),vec3(.1,.95,1),t);
    if(t<2.0)return mix(vec3(.1,.95,1),vec3(1,.94,.2),t-1.0);
    if(t<3.0)return mix(vec3(1,.94,.2),vec3(1,.45,.08),t-2.0);
    return mix(vec3(1,.45,.08),vec3(1,.12,.08),t-3.0);
}
