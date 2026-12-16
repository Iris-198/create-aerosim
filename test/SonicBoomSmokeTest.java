// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.CompressionZones.Point;
import aerocore.ShockAcoustics;
import aerocore.ShockField;
import aerocore.SonicResponse;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

public final class SonicBoomSmokeTest {
    public static void main(String[] args) {
        double mach = 2;
        var origin = new Point(0,0,0);
        var axis = new Point(1,0,0);
        var source = new ShockField.Source(origin, axis, Math.toRadians(37), Math.asin(1/mach), 2, 2);
        var definition = new ShockField.Definition(origin, axis, mach, 8,
            new Point(-4,-2,-2), new Point(4,2,2), List.of(source), List.of());
        var field = ShockAcoustics.compile(definition);
        check(field.range()==512 && field.length()>=512, "Acoustic propagation has its own extended range");
        var outside = new Point(365,270,0);
        var inside = new Point(365,185,0);
        check(ShockAcoustics.crossed(field,outside,inside), "The Mach cone remains audible over 400 blocks from a small aircraft");
        check(!ShockAcoustics.crossed(field,new Point(475,0,0),new Point(521,0,0)),
            "The end of the acoustic cone must never trigger a phantom boom");

        var near = SonicResponse.profile(field.size(),4,field.range(),0);
        var far = SonicResponse.profile(field.size(),inside.length(),field.range(),0);
        var edge = SonicResponse.profile(field.size(),field.range(),field.range(),0);
        check(near.gain()==1 && far.gain()>.35 && far.gain()<near.gain() && edge.gain()==0,
            "Nearby audio reaches full gain and fades continuously across the far field");
        check(near.shakeDegrees()*SonicResponse.envelope(.095,near.duration())>25 && far.shakeDegrees()==0,
            "The pressure pulse shakes the camera strongly nearby and remains steady in the far field");
        check(SonicResponse.envelope(near.duration(),near.duration())==0,
            "Camera motion ends after its decay");
        check(SonicResponse.rotorMix(near.gain(),.1)<.25 && SonicResponse.rotorMix(near.gain(),.75)>.6
            && SonicResponse.rotorMix(near.gain(),1.15)==1,"The propeller layer steps back briefly and recovers");

        var packet = new SonicBoom(ResourceLocation.withDefaultNamespace("overworld"),0,0,0,
            (float)far.gain(),(float)field.size(),(float)inside.length(),(float)field.range(),-100);
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SonicBoom.CODEC.encode(bytes,packet);
            var decoded = SonicBoom.CODEC.decode(bytes);
            check(decoded.equals(packet) && !bytes.isReadable() && decoded.response().gain()>.35,
                "Far-listener gain and range survive the existing packet codec");
        } finally {
            bytes.release();
        }
        System.out.println("SonicBoomSmokeTest: analytic distance, audible mix and near camera response passed");
    }

    private static void check(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }
}
