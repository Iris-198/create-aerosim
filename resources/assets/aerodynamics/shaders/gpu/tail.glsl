float tailOpacity(float x,float start,float end){
    float t=clamp((x-start)/max(.001,end-start),0.0,1.0);
    float smoothT=t*t*t*(t*(t*6.0-15.0)+10.0);
    return pow(max(0.0,1.0-smoothT),1.15);
}
