// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

final class WingPreviewWidget implements AutoCloseable {
    private WingPreviewPayload.Scene scene;
    private WingPreviewRaster raster;
    private DynamicTexture texture;
    private ResourceLocation location;
    private double yaw = 1.05;
    private double pitch = .78;
    private double zoom = 1;
    private boolean dirty;
    private int display = -1;

    void setScene(WingPreviewPayload.Scene scene) {
        this.scene = scene;
        dirty = true;
    }

    void orbit(double dx, double dy) {
        yaw = Math.IEEEremainder(yaw + dx * .018, Math.TAU);
        pitch = Math.clamp(pitch + dy * .018, -1.56, 1.56);
        dirty = true;
    }

    void zoom(double delta) {
        zoom = Math.clamp(zoom * Math.pow(1.12, delta), .55, 3);
        dirty = true;
    }

    void reset() {
        yaw = 1.05;
        pitch = .78;
        zoom = 1;
        dirty = true;
    }

    boolean ready() { return scene != null; }

    boolean draw(GuiGraphics graphics, int x, int y, int width, int height, int display) {
        if (scene == null || scene.wing().flags().length == 0) return false;
        int tw = WingPreviewRaster.WIDTH, th = WingPreviewRaster.HEIGHT;
        if (texture == null) {
            raster = new WingPreviewRaster();
            texture = new DynamicTexture(tw, th, false);
            texture.setFilter(true, false);
            location = Minecraft.getInstance().getTextureManager().register("aerodynamics_wing_preview", texture);
            dirty = true;
        }
        if (dirty || this.display != display) {
            this.display = display;
            int[] rgb = raster.render(scene, yaw, pitch, zoom, display);
            var image = texture.getPixels();
            for (int i = 0; i < rgb.length; i++) {
                // NativeImage expects ABGR.
                int color = rgb[i];
                image.setPixelRGBA(i % tw, i / tw, 0xff000000 | (color & 0xff00) | ((color & 255) << 16) | (color >>> 16));
            }
            texture.upload();
            dirty = false;
        }
        graphics.blit(location, x, y, width, height, 0f, 0f, tw, th, tw, th);
        return true;
    }

    @Override
    public void close() {
        if (location != null) Minecraft.getInstance().getTextureManager().release(location);
        texture = null;
        location = null;
        raster = null;
    }
}
