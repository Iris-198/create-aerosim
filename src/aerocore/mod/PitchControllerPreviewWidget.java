// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** Wing-planner raster preview with the moving propeller skin in the soft context layer. */
final class PitchControllerPreviewWidget implements AutoCloseable {
    private static final AtomicInteger IDS=new AtomicInteger();
    private final WingPreviewRaster raster=new WingPreviewRaster();
    private PitchControllerPreview scene = PitchControllerPreview.example();
    private float lastAngle = Float.NaN;
    private DynamicTexture texture;
    private ResourceLocation location;
    private double yaw=1.05,pitch=.78,zoom=1;
    private boolean dirty=true;

    void setScene(PitchControllerPreview value){scene=value==null?PitchControllerPreview.example():value;dirty=true;}
    void orbit(double dx,double dy){yaw=Math.IEEEremainder(yaw+dx*.018,Math.PI*2);pitch=Math.clamp(pitch+dy*.018,-1.56,1.56);dirty=true;}
    void zoom(double amount){zoom=Math.clamp(zoom*Math.pow(1.12,amount),.55,3);dirty=true;}
    void reset(){yaw=1.05;pitch=.78;zoom=1;dirty=true;}
    void draw(GuiGraphics graphics,int x,int y,int width,int height,float angle){
        if(texture==null){
            texture=new DynamicTexture(522,212,false);texture.setFilter(true,false);
            location=Minecraft.getInstance().getTextureManager().register("aerodynamics_pitch_preview_"+IDS.incrementAndGet(),texture);
            dirty=true;
        }
        if(dirty||angle!=lastAngle){
            lastAngle=angle;int[] pixels=raster.render(scene.scene(angle),yaw,pitch,zoom,1);var image=texture.getPixels();
            for(int i=0;i<pixels.length;i++){
                int c=pixels[i],r=(c>>>16)&255,g=(c>>>8)&255,b=c&255;
                // The planner's cyan selected-surface palette becomes aviation yellow here.
                if(r<g*.50&&g<b*.92&&g>8){r=252;g=142+(g&55);b=32;c=(c&0xff000000)|(r<<16)|(g<<8)|b;}
                image.setPixelRGBA(i%522,i/522,opaqueNativePixel(c));
            }
            texture.upload();dirty=false;
        }
        graphics.blit(location,x,y,width,height,0,0,522,212,522,212);
    }

    static int opaqueNativePixel(int rgb) {
        return 0xff000000 | ((rgb & 0xff) << 16) | (rgb & 0xff00) | ((rgb >>> 16) & 0xff);
    }
    @Override public void close(){if(texture!=null){Minecraft.getInstance().getTextureManager().release(location);texture=null;location=null;}}
}
