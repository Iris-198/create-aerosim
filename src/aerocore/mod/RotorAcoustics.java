// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayList;
import java.util.List;

/** Recorded textures crossfade by RPM; the separate blade-pass component follows the measured frequency. */
final class RotorAcoustics {
    enum Band {
        WASH("rotor_wash", 0), IDLE("rotor_idle", 0), CRUISE("rotor_cruise", 0), TAKEOFF("rotor_takeoff", 0),
        PASS_4("rotor_pass_4", 4), PASS_8("rotor_pass_8", 8), PASS_16("rotor_pass_16", 16),
        PASS_32("rotor_pass_32", 32), PASS_64("rotor_pass_64", 64), PASS_128("rotor_pass_128", 128),
        PASS_256("rotor_pass_256", 256), PASS_512("rotor_pass_512", 512);

        final String asset;
        final int hz;

        Band(String asset, int hz) {
            this.asset = asset;
            this.hz = hz;
        }
    }

    private static final Band[] PASSES = {Band.PASS_4, Band.PASS_8, Band.PASS_16, Band.PASS_32,
        Band.PASS_64, Band.PASS_128, Band.PASS_256, Band.PASS_512};

    record Layer(Band band, float gain, float rate) {}

    private RotorAcoustics() {}

    static double bladePassHz(int bladeCount, double rpm) {
        return Math.max(0, bladeCount) * Math.abs(rpm) / 60;
    }

    static List<Layer> layers(double rpm, double passHz, double doppler) {
        var layers = new ArrayList<Layer>(5);
        double u = smooth(38, 125, rpm);
        double v = smooth(145, 235, rpm);
        add(layers, Band.WASH, .81 - u * .14 + v * .05, rate(rpm, 12, 235, .83, 1.17) * doppler);
        add(layers, Band.IDLE, Math.sqrt(1 - u) * (.21 + .22 * u), rate(rpm, 12, 125, .85, 1.07) * doppler);
        add(layers, Band.CRUISE, Math.sqrt(u * (1 - v)) * .88, rate(rpm, 38, 235, .87, 1.16) * doppler);
        add(layers, Band.TAKEOFF, Math.sqrt(v), rate(rpm, 145, 300, .92, 1.14) * doppler);

        double heardHz = passHz * doppler;
        double gain = (.055 + .25 * smooth(42, 155, rpm)) * smooth(2, 8, heardHz) * (1 - smooth(120, 500, heardHz));
        if (gain <= 0) return layers;
        for (int i = 0; i < PASSES.length - 1; i++) {
            var lo = PASSES[i];
            var hi = PASSES[i + 1];
            if (heardHz > hi.hz) continue;
            double mix = smooth(lo.hz, hi.hz, heardHz);
            add(layers, lo, gain * Math.sqrt(1 - mix), heardHz / lo.hz);
            add(layers, hi, gain * Math.sqrt(mix), heardHz / hi.hz);
            return layers;
        }
        var last = PASSES[PASSES.length - 1];
        add(layers, last, gain, heardHz / last.hz);
        return layers;
    }

    static double playbackGain(double source, double rpm) {
        return Math.sqrt(Math.clamp(source, 0, 1.8)) * (.85 + .69 * smooth(45, 238, rpm));
    }

    private static double rate(double rpm, double start, double end, double minimum, double maximum) {
        return minimum + (maximum - minimum) * smooth(start, end, rpm);
    }

    private static void add(List<Layer> layers, Band band, double gain, double rate) {
        if (gain > .001) layers.add(new Layer(band, (float) gain, (float) Math.clamp(rate, .5, 2)));
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.clamp((value - low) / (high - low), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
