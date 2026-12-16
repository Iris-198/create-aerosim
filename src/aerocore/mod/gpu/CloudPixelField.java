// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.Random;
import org.lwjgl.BufferUtils;

/** Client render history. Positions age in world space after leaving their source. */
public final class CloudPixelField {
    private record Pixel(Point origin, Point velocity, double born, double life, float size, float shade, float opacity) {}

    private final ArrayDeque<Pixel> pixels = new ArrayDeque<>();
    private final FloatBuffer packed = BufferUtils.createFloatBuffer(GpuCloudPixels.MAX_PIXELS * 6);

    public void emit(Point origin, Point velocity, double time, double density, Random random) {
        if (pixels.size() == GpuCloudPixels.MAX_PIXELS) pixels.removeFirst();
        float size = random.nextFloat();
        pixels.addLast(new Pixel(origin, velocity, time, .38 + .67 * random.nextDouble(),
                size < .54 ? 1 : size < .88 ? 2 : 3,
                .60f + .39f * random.nextFloat(), (float)(.22 + .54 * Math.clamp(density / .55, 0, 1))));
    }

    public FloatBuffer frame(double time, Point camera) {
        pixels.removeIf(pixel -> time < pixel.born || time >= pixel.born + pixel.life);
        packed.clear();
        for (var pixel : pixels) {
            double elapsed = time - pixel.born;
            double age = elapsed / pixel.life;
            Point p = pixel.origin.plus(pixel.velocity.times(elapsed * (1 - .3 * age))).minus(camera);
            if (p.dot(p) > 84 * 84) continue;
            float alpha = (float)(Math.min(1, age * 12) * Math.pow(1 - age, 1.35) * pixel.opacity);
            packed.put((float)p.x()).put((float)p.y()).put((float)p.z()).put(pixel.size).put(pixel.shade).put(alpha);
        }
        return packed.flip();
    }

    public void clear() {
        pixels.clear();
    }
}
