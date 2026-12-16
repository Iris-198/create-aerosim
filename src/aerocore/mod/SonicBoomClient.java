// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.FlightSoundModel;
import aerocore.ShockAcoustics;
import aerocore.SonicResponse;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid=Aerodynamics.MODID,bus=EventBusSubscriber.Bus.GAME,value=Dist.CLIENT)
public final class SonicBoomClient {
    private static final int MAX_IMPULSES=8;
    private static final ArrayList<Pulse> PULSES=new ArrayList<>();
    private static ClientLevel activeLevel;
    private record Pulse(SonicResponse.Profile response,long started,double phase){}

    private SonicBoomClient(){}

    static void receive(SonicBoom boom){
        var level=Minecraft.getInstance().level;
        if(level==null||!level.dimension().location().equals(boom.dimension()))return;
        checkLevel(level);
        var mc=Minecraft.getInstance();
        if(mc.player==null)return;
        var response=boom.response();
        double close=FlightSoundModel.closeBoom(boom.distance(),boom.size());
        if(close>.005)mc.getSoundManager().play(new BoomSound(response,(float)Math.sqrt(close),AeroSounds.BOOM_CLOSE.get()));
        if(close<.995)mc.getSoundManager().play(new BoomSound(response,(float)Math.sqrt(1-close),AeroSounds.BOOM_DISTANT.get()));
        if(PULSES.size()>=MAX_IMPULSES)PULSES.removeFirst();
        PULSES.add(new Pulse(response,System.nanoTime(),Math.IEEEremainder(boom.x()*.73+boom.z()*.58,Math.TAU)));
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles event){
        var mc=Minecraft.getInstance();
        checkLevel(mc.level);
        if(PULSES.isEmpty()||mc.isPaused())return;
        long now=System.nanoTime();
        double roll=0,pitch=0,yaw=0;
        for(int i=PULSES.size()-1;i>=0;i--){
            var pulse=PULSES.get(i);
            double elapsed=(now-pulse.started)*1e-9;
            var response=pulse.response();
            if(elapsed>=response.duration()){PULSES.remove(i);continue;}
            double scale=response.shakeDegrees()*SonicResponse.envelope(elapsed,response.duration());
            roll+=scale*Math.sin(elapsed*43+pulse.phase);
            pitch+=scale*.66*Math.sin(elapsed*61+pulse.phase+.7);
            yaw+=scale*.39*Math.sin(elapsed*37-pulse.phase+.4);
        }
        double preference=mc.options.damageTiltStrength().get();
        event.setRoll(event.getRoll()+(float)(Math.clamp(roll,-30,30)*preference));
        event.setPitch(event.getPitch()+(float)(Math.clamp(pitch,-21,21)*preference));
        event.setYaw(event.getYaw()+(float)(Math.clamp(yaw,-14,14)*preference));
    }

    static double shake(SonicBoom boom,double seconds){var response=boom.response();return response.shakeDegrees()*SonicResponse.envelope(seconds,response.duration());}

    static double rotorMix(){
        var mc=Minecraft.getInstance();
        checkLevel(mc.level);
        if(PULSES.isEmpty() || mc.options.getSoundSourceVolume(SoundSource.PLAYERS)<=0)return 1;
        double gain=1;
        long now=System.nanoTime();
        for(var pulse:PULSES)gain=Math.min(gain,SonicResponse.rotorMix(pulse.response().gain(),(now-pulse.started())*1e-9));
        return gain;
    }

    /** One passage, with the supplied close and distant variants mixed at the listener. */
    private static final class BoomSound extends net.minecraft.client.resources.sounds.AbstractTickableSoundInstance {
        private final aerocore.SonicResponse.Profile response;private int age;
        BoomSound(aerocore.SonicResponse.Profile response,float layer){this(response,layer,AeroSounds.BOOM_CLOSE.get());}
        BoomSound(aerocore.SonicResponse.Profile response,float layer,net.minecraft.sounds.SoundEvent event){
            super(event,net.minecraft.sounds.SoundSource.PLAYERS,net.minecraft.util.RandomSource.create());
            this.response=response;volume=(float)(response.gain()*layer);pitch=(float)response.pitchStart();relative=true;attenuation=net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE;looping=false;
        }
        @Override public void tick(){age++;double t=aerocore.AeroModel.smoothstep(0,12,age);pitch=(float)(response.pitchStart()+(response.pitchEnd()-response.pitchStart())*t);if(age>100)stop();}
    }

    static double amplitude(double distance,double seconds){
        var response=SonicResponse.profile(4,distance,ShockAcoustics.LISTENER_RANGE,0);
        return response.shakeDegrees()*SonicResponse.envelope(seconds,response.duration());
    }

    private static void checkLevel(ClientLevel level){
        if(level!=activeLevel){activeLevel=level;PULSES.clear();}
    }
}
