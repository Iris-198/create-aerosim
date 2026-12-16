// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.Arrays;

/** True 3D positions and depth testing, rendered to a small, isolated GUI image. */
final class WingPreviewRaster {
    static final int WIDTH = 522;
    static final int HEIGHT = 212;
    private static final int PIXELS = WIDTH * HEIGHT;
    private final int[] background = new int[PIXELS];
    private final int[] pixels = new int[PIXELS];
    private final int[] blur = new int[PIXELS];
    private final byte[] detail = new byte[PIXELS];
    private final float[] depth = new float[PIXELS];

    WingPreviewRaster() {
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            float u = (2f * x / WIDTH - 1), v = (2f * y / HEIGHT - 1);
            float highlight = 1 - Math.min(1, u * u * .65f + v * v * .55f);
            background[y * WIDTH + x] = rgb(11 + 8 * highlight, 20 + 10 * highlight, 28 + 13 * highlight);
        }
    }

    int[] render(WingPreviewPayload.Scene scene, double yaw, double pitch, double zoom) {
        return render(scene, yaw, pitch, zoom, 15);
    }

    int[] render(WingPreviewPayload.Scene scene, double yaw, double pitch, double zoom, int display) {
        System.arraycopy(background, 0, pixels, 0, PIXELS);
        Arrays.fill(detail, (byte)0);
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        Camera camera = new Camera(scene.wing().vertices(), yaw, pitch, zoom);
        draw(scene.context(), camera, false);
        softenContext();
        // The subject stays legible even when a neighboring panel crosses in front of it.
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        draw(scene.wing(), camera, true);
        drawGuides(scene.guides(), camera, display);
        return pixels;
    }

    private void drawGuides(float[] guides, Camera camera, int display) {
        int[] colors = {0, 0xff7460, 0x99eaa2, 0x81abff, 0xffd584, 0xf295d0, 0x5ee0e8};
        float[] ends = new float[6];
        for (int i = 0; i < guides.length; i += 7) {
            int kind = (int)guides[i + 6];
            if (kind < 1 || kind > 6 || (display & (1 << Math.max(0, kind - 3))) == 0) continue;
            System.arraycopy(guides, i, ends, 0, ends.length);
            var p = camera.project(ends);
            double dx = p[3]-p[0], dy = p[4]-p[1];
            int steps = Math.clamp((int)Math.ceil(Math.max(Math.abs(dx), Math.abs(dy))), 1, WIDTH*4);
            for (int j = 0; j <= steps; j++) {
                if (kind == 5 && j % 10 >= 6) continue;
                double t = (double)j / steps;
                int x = (int)Math.round(p[0]+dx*t), y = (int)Math.round(p[1]+dy*t);
                if (x >= 0 && x < WIDTH && y >= 0 && y < HEIGHT) pixels[y*WIDTH+x] = colors[kind];
            }
            if (kind <= 3) {
                int gx = Math.round(p[3])+3, gy = Math.round(p[4])-3;
                String glyph = switch (kind) {
                    case 1 -> "101101010101101";
                    case 2 -> "101101010010010";
                    default -> "111001010100111";
                };
                for (int j=0;j<glyph.length();j++) {
                    int x=gx+j%3, y=gy+j/3;
                    if (glyph.charAt(j)=='1' && x>=0 && x<WIDTH && y>=0 && y<HEIGHT) pixels[y*WIDTH+x]=colors[kind];
                }
            }
        }
    }

    private void draw(WingPreviewPayload.Mesh mesh, Camera camera, boolean focus) {
        float[] positions = camera.project(mesh.vertices());
        for (int i = 0; i < mesh.flags().length; i++) raster(positions, i * 9, mesh.flags()[i], focus, camera);
    }

    private void raster(float[] p, int at, byte flags, boolean focus, Camera camera) {
        float ax = p[at], ay = p[at + 1], az = p[at + 2];
        float bx = p[at + 3], by = p[at + 4], bz = p[at + 5];
        float cx = p[at + 6], cy = p[at + 7], cz = p[at + 8];
        float ux = bx - ax, uy = by - ay, uz = bz - az;
        float vx = cx - ax, vy = cy - ay, vz = cz - az;
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        if (Math.abs(nz) < .01f) return;
        int x0 = Math.max(0, (int)Math.floor(Math.min(ax, Math.min(bx, cx))));
        int y0 = Math.max(0, (int)Math.floor(Math.min(ay, Math.min(by, cy))));
        int x1 = Math.min(WIDTH - 1, (int)Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int y1 = Math.min(HEIGHT - 1, (int)Math.ceil(Math.max(ay, Math.max(by, cy))));
        if (x0 > x1 || y0 > y1) return;

        float length = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
        float light = .62f + .38f * Math.min(1, Math.abs(.25f * nx + .42f * ny + .87f * nz) / length);
        boolean soft = (flags & WingPreviewPayload.SOFT_CONTEXT) != 0;
        float distance = ((ax + bx + cx) / 3 - WIDTH * .5f) / camera.unit;
        float vertical = ((ay + by + cy) / 3 - HEIGHT * .5f) / camera.unit;
        float proximity = Math.clamp(1.5f - (float)Math.hypot(distance, vertical), .17f, 1);
        int tint = focus ? rgb(32 * light, 112 * light, 140 * light)
            : soft ? rgb(24, 45, 60) : rgb(32 + 21 * light, 49 + 29 * light, 65 + 35 * light);
        float wa = (flags & 1) != 0 ? (float)(Math.abs(nz) / Math.hypot(cx - bx, cy - by)) : Float.POSITIVE_INFINITY;
        float wb = (flags & 2) != 0 ? (float)(Math.abs(nz) / Math.hypot(vx, vy)) : Float.POSITIVE_INFINITY;
        float wc = (flags & 4) != 0 ? (float)(Math.abs(nz) / Math.hypot(ux, uy)) : Float.POSITIVE_INFINITY;

        float inv = 1 / nz;
        for (int y = y0; y <= y1; y++) {
            float py = y + .5f - ay;
            int index = y * WIDTH + x0;
            for (int x = x0; x <= x1; x++, index++) {
                float px = x + .5f - ax;
                float b = (px * vy - py * vx) * inv;
                float c = (ux * py - uy * px) * inv;
                float a = 1 - b - c;
                if (a < 0 || b < 0 || c < 0) continue;
                float z = az + b * uz + c * vz;
                if (z <= depth[index]) continue;
                depth[index] = z;
                if (focus) {
                    float edge = Math.min((flags & 1) != 0 ? a * wa : wa,
                        Math.min((flags & 2) != 0 ? b * wb : wb, (flags & 4) != 0 ? c * wc : wc));
                    pixels[index] = mix(tint, 0x87E5F0, Math.clamp(1.28f - edge, 0, .78f));
                } else {
                    pixels[index] = mix(background[index], tint, (soft ? .55f : .8f) * proximity);
                    detail[index] = (byte)(soft ? 0 : 74 * proximity);
                }
            }
        }
    }

    private void softenContext() {
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            int i = y * WIDTH + x;
            blur[i] = filter(pixels[i], pixels[y * WIDTH + Math.max(0, x - 2)], pixels[y * WIDTH + Math.min(WIDTH - 1, x + 2)],
                pixels[y * WIDTH + Math.max(0, x - 4)], pixels[y * WIDTH + Math.min(WIDTH - 1, x + 4)]);
        }
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            int i = y * WIDTH + x;
            int softened = filter(blur[i], blur[Math.max(0, y - 2) * WIDTH + x], blur[Math.min(HEIGHT - 1, y + 2) * WIDTH + x],
                blur[Math.max(0, y - 4) * WIDTH + x], blur[Math.min(HEIGHT - 1, y + 4) * WIDTH + x]);
            pixels[i] = mix(softened, pixels[i], detail[i] / 100f);
        }
    }

    private static int filter(int center, int a, int b, int c, int d) {
        int rb = ((center & 0xff00ff) * 6 + ((a & 0xff00ff) + (b & 0xff00ff)) * 4 + (c & 0xff00ff) + (d & 0xff00ff)) >> 4;
        int g = ((center & 0xff00) * 6 + ((a & 0xff00) + (b & 0xff00)) * 4 + (c & 0xff00) + (d & 0xff00)) >> 4;
        return (rb & 0xff00ff) | (g & 0xff00);
    }

    private static int rgb(float r, float g, float b) {
        return ((int)r << 16) | ((int)g << 8) | (int)b;
    }

    private static int mix(int low, int high, float opacity) {
        if (!(opacity > 0)) return low;
        return rgb((low >>> 16) + opacity * ((high >>> 16) - (low >>> 16)),
            ((low >>> 8) & 255) + opacity * (((high >>> 8) & 255) - ((low >>> 8) & 255)),
            (low & 255) + opacity * ((high & 255) - (low & 255)));
    }

    private static final class Camera {
        private final float cy, sy, cp, sp, scale, unit;
        Camera(float[] wing, double yaw, double pitch, double zoom) {
            cy = (float)Math.cos(yaw);
            sy = (float)Math.sin(yaw);
            cp = (float)Math.cos(pitch);
            sp = (float)Math.sin(pitch);
            float radius = .25f;
            for (int i = 0; i < wing.length; i += 3) {
                radius = Math.max(radius, (float)Math.sqrt(wing[i] * wing[i] + wing[i + 1] * wing[i + 1] + wing[i + 2] * wing[i + 2]));
            }
            unit = (float)(.39 * HEIGHT * zoom);
            scale = unit / radius;
        }

        float[] project(float[] vertices) {
            float[] out = new float[vertices.length];
            for (int i = 0; i < vertices.length; i += 3) {
                float x = vertices[i], y = vertices[i + 1], z = vertices[i + 2];
                float turned = z * cy - x * sy;
                out[i] = WIDTH * .5f + (x * cy + z * sy) * scale;
                out[i + 1] = HEIGHT * .5f - (y * cp - turned * sp) * scale;
                out[i + 2] = (turned * cp + y * sp) * scale;
            }
            return out;
        }
    }
}
