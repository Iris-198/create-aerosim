uniform float MoonIntensity,NightFill;
float cloudHG(float cosine,float asymmetry){
    float gg=asymmetry*asymmetry;
    return (1.0-gg)/pow(max(.055,1.0+gg-2.0*asymmetry*cosine),1.5);
}
// Forward scattering supplies the silver lining; the broad back lobe keeps front-lit clouds readable.
float cloudPhase(float cosine){
    return .78*cloudHG(cosine,.57)+.22*cloudHG(cosine,-.30);
}
vec3 cloudLight(float sun,float sky,float phase,float sunTransmission,float skyFacing,float ceiling,float rim){
    vec3 hemisphere=mix(vec3(.57,.61,.69),vec3(.84,.91,1.0),skyFacing);
    vec3 diffuse=sky*hemisphere*(1.43+.94*skyFacing)*exp(-.77*ceiling);
    vec3 direct=vec3(1.0,.970,.919)*sun*((.21+.49*phase)*(.13+.87*sunTransmission)+rim*.21);
    vec3 moon=vec3(.63,.76,1.0)*(MoonIntensity*((.19+.32*phase)*(.38+.62*sunTransmission)+rim*.13)+NightFill*.055);
    return vec3(.029,.032,.037)+diffuse*1.11+direct*1.06+moon;
}
