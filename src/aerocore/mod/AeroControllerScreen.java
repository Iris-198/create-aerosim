// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AeroControllerScreen extends AbstractContainerScreen<AeroControllerMenu> {
    static final int BASIC = 0, ADVANCED = 1, COLORS = 2;
    static final int LEFT = 16, RIGHT = 186, COLUMN = 158;
    private static final int INSIDE = 6, CONTENT = COLUMN - 2 * INSIDE;
    private static final int PANEL_COLOR = 0xff202e3b, BORDER = 0xff526471, BRASS = 0xffdbb57b;
    private final List<List<AbstractWidget>> pages=List.of(new ArrayList<>(),new ArrayList<>(),new ArrayList<>());
    private final Button[] tabs=new Button[3],directions=new Button[4];
    private Button aero, fit, mode, flightMode, nativeProps, reaction, surfaceColor, edgeColor, unbind, axisUp, handedness;
    private Adjustment rebuild, intensity, shapeAssist;
    private final ChannelSlider[] sliders=new ChannelSlider[4];
    private int page,selectedColor,ticks,lastSend;
    private final int[] colors={AeroOverlayPayloads.DEFAULT_COLOR,0xD0F5C95A};
    private final boolean[] pending=new boolean[2],awaiting=new boolean[2];
    private boolean wheelDragging;
    private record Adjustment(Button minus, Button plus) {
        void bounds(boolean canDecrease, boolean canIncrease) {
            minus.active = canDecrease;
            plus.active = canIncrease;
        }
    }

    public AeroControllerScreen(AeroControllerMenu menu,Inventory inv,Component title) {
        super(menu,inv,title);imageWidth=360;imageHeight=238;
    }
    private Button button(int group,int x,int y,int w,int h,String label,Runnable action) {
        Button b=addRenderableWidget(Button.builder(Component.literal(label),ignored->action.run())
                .bounds(leftPos+x,topPos+y,w,h).build());
        if(group>=0)pages.get(group).add(b);return b;
    }
    private Button row(int page, int column, int y, String label, int id) {
        return button(page, column + INSIDE, y, CONTENT, 20, label, () -> send(id));
    }

    private Adjustment adjustment(int y, int decrease, int increase) {
        return new Adjustment(button(ADVANCED, LEFT + INSIDE, y, 24, 20, "−", () -> send(decrease)),
            button(ADVANCED, LEFT + COLUMN - INSIDE - 24, y, 24, 20, "+", () -> send(increase)));
    }

    @Override protected void init() {
        super.init();
        for(var widgets:pages)widgets.clear();
        String[] labels={"基础选项","高级选项","蒙皮颜色"};
        for(int i=0;i<3;i++){final int index=i;tabs[i]=button(-1,LEFT+i*110,30,108,20,labels[i],()->setPage(index));}

        aero = row(BASIC, LEFT, 84, "", 0);
        fit = row(BASIC, LEFT, 112, "", 7);
        flightMode = row(BASIC, LEFT, 140, "", 25);
        unbind = row(BASIC, LEFT, 176, "解绑眼镜", 16);
        for (int i = 0; i < directions.length; i++) {
            final int index = i;
            directions[i] = button(BASIC, RIGHT + INSIDE + i % 2 * 75, 84 + i / 2 * 28,
                71, 20, "", () -> send(2 + index));
        }
        axisUp = row(BASIC, RIGHT, 148, "", 17);
        handedness = row(BASIC, RIGHT, 176, "", 18);

        rebuild = adjustment(89, 12, 13);
        intensity = adjustment(129, 19, 20);
        shapeAssist = adjustment(169, 22, 23);
        button(ADVANCED, LEFT + INSIDE, 199, 71, 16, "重置大气", () -> send(21));
        button(ADVANCED, LEFT + INSIDE + 75, 199, 71, 16, "重置形阻", () -> send(24));
        mode = row(ADVANCED, RIGHT, 89, "", 8);
        nativeProps = row(ADVANCED, RIGHT, 129, "", 26);
        nativeProps.setTooltip(Tooltip.create(Component.literal("兼容模式保留原生力和方块外观。气动模式计算原生桨气动力，并在眼镜中显示规划蒙皮。")));
        reaction = row(ADVANCED, RIGHT, 169, "", 27);
        reaction.setTooltip(Tooltip.create(Component.literal("关闭 / 仅加减速反作用 / 加减速与陀螺反作用。仅作用于气动模式的运动学轴承。")));

        surfaceColor=button(COLORS,LEFT+INSIDE,82,71,20,"蒙皮",()->selectColor(0));
        edgeColor=button(COLORS,LEFT+INSIDE+75,82,71,20,"边界",()->selectColor(1));
        String[] names={"红","绿","蓝","不透明度"};int[] shifts={16,8,0,24};
        for(int i=0;i<4;i++) {
            sliders[i]=addRenderableWidget(new ChannelSlider(leftPos+RIGHT+INSIDE,topPos+84+i*26,names[i],shifts[i]));
            pages.get(COLORS).add(sliders[i]);
        }
        setPage(0);refreshLabels();
    }
    private void setPage(int next) {
        page=next;wheelDragging=false;
        for(int i=0;i<pages.size();i++)for(var w:pages.get(i))w.visible=i==page;
        for(int i=0;i<3;i++)tabs[i].active=i!=page;
    }
    private void selectColor(int index) { selectedColor=index;refreshSliders();refreshLabels(); }
    private void refreshSliders() {for(var slider:sliders)if(slider!=null)slider.refresh();}
    private void send(int id){if(minecraft!=null&&minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,id);}
    private void refreshLabels() {
        if(aero==null)return;
        aero.setMessage(Component.literal("气动："+switch(menu.state()){case 0->"§7关闭";case 1->"§c调试停机";default->"§a开启";}));
        axisUp.setMessage(Component.literal("Y 轴方向："+(menu.axisUp()>0?"向上":"向下")));
        handedness.setMessage(Component.literal("坐标手系："+(menu.leftHanded()?"左手系":"右手系")));
        unbind.active=menu.bindingStatus()==1;
        rebuild.bounds(menu.rebuildLimit() > 2, menu.rebuildLimit() < 30);
        intensity.bounds(menu.aeroIntensity() > .1, menu.aeroIntensity() < 10);
        shapeAssist.bounds(menu.hullShapeAssist() > .001, menu.hullShapeAssist() < 1.999);
        String[] names={"北","东","南","西"};
        for(int i=0;i<4;i++)directions[i].setMessage(Component.literal((menu.facing()==AeroControllerMenu.buttonDirection(i)?"§b● ":"§7  ")+names[i]));
        fit.setMessage(Component.literal("拟合："+menu.fitStyle().label));
        flightMode.setMessage(Component.literal("飞行模式："+menu.aeroMode().label));
        mode.setMessage(Component.literal("帆面："+menu.sailMode().label));
        nativeProps.setMessage(Component.literal(menu.passiveNativePropellers()?"原生桨：兼容模式":"原生桨：气动模式"));
        reaction.setMessage(Component.literal(menu.rotorReaction().label));
        surfaceColor.active=selectedColor!=0;edgeColor.active=selectedColor!=1;
    }
    @Override protected void containerTick() {
        super.containerTick();ticks++;
        for(int i=0;i<2;i++) {
            int remote=i==0?menu.overlayColor():menu.edgeColor();
            if(awaiting[i]&&remote==colors[i])awaiting[i]=false;
            if(!pending[i]&&!awaiting[i]&&colors[i]!=remote){colors[i]=remote;if(i==selectedColor)refreshSliders();}
        }
        if(ticks-lastSend>=3)flushColors();
        refreshLabels();
    }
    private void changedColor(int value) {colors[selectedColor]=value;pending[selectedColor]=true;awaiting[selectedColor]=true;refreshSliders();}
    private void flushColors() {
        for(int i=0;i<2;i++)if(pending[i]){PacketDistributor.sendToServer(new AeroOverlayPayloads.Color(menu.containerId,colors[i],i==1));pending[i]=false;}
        lastSend=ticks;
    }
    @Override public void onClose(){flushColors();super.onClose();}

    private static int wheelColor(double dx,double dy) {
        float hue=(float)((Math.atan2(dy,dx)/(2*Math.PI)+1)%1);
        float saturation=(float)Math.min(1,Math.hypot(dx,dy)/46.0);
        return java.awt.Color.HSBtoRGB(hue,saturation,1)&0xffffff;
    }
    private boolean wheel(double x,double y) {
        double dx=x-(leftPos+LEFT+COLUMN/2),dy=y-(topPos+154);
        if(Math.hypot(dx,dy)>46)return false;
        changedColor((colors[selectedColor]&0xff000000)|wheelColor(dx,dy));return true;
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(page==COLORS&&button==0&&wheel(x,y)){wheelDragging=true;return true;}
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(wheelDragging&&button==0){wheel(x,y);return true;}
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        if(wheelDragging&&button==0){wheelDragging=false;flushColors();return true;}
        return super.mouseReleased(x,y,button);
    }
    @Override protected void renderBg(GuiGraphics g,float partial,int mouseX,int mouseY) {
        g.fill(leftPos,topPos,leftPos+imageWidth,topPos+imageHeight,0xff141c26);
        g.renderOutline(leftPos,topPos,imageWidth,imageHeight,BORDER);
        g.fill(leftPos+LEFT,topPos+54,leftPos+imageWidth-LEFT,topPos+55,BRASS);
        panel(g, LEFT);
        panel(g, RIGHT);
        if(page==COLORS) {
            for(int y=-46;y<46;y+=2)for(int x=-46;x<46;x+=2)if(x*x+y*y<=46*46)
                g.fill(leftPos+LEFT+COLUMN/2+x,topPos+154+y,leftPos+LEFT+COLUMN/2+x+2,topPos+156+y,0xff000000|wheelColor(x,y));
            g.fill(leftPos+RIGHT+INSIDE,topPos+193,leftPos+RIGHT+INSIDE+CONTENT,topPos+210,colors[selectedColor]);
            g.renderOutline(leftPos+RIGHT+INSIDE,topPos+193,CONTENT,17,BORDER);
        }
    }
    private void panel(GuiGraphics g, int x) {
        g.fill(leftPos+x, topPos+61, leftPos+x+COLUMN, topPos+219, PANEL_COLOR);
        g.renderOutline(leftPos+x, topPos+61, COLUMN, 158, BORDER);
    }
    private void section(GuiGraphics g, int x, String label) {
        g.drawString(font, label, x+INSIDE, 66, BRASS, false);
    }
    private void caption(GuiGraphics g, int x, int y, String label) {
        g.drawString(font, label, x+INSIDE, y, 0xffaabcca, false);
    }
    private void number(GuiGraphics g, int y, String value) {
        g.drawCenteredString(font, value, LEFT+COLUMN/2, y, 0xfff3eee5);
    }
    @Override protected void renderLabels(GuiGraphics g,int mouseX,int mouseY) {
        g.drawString(font,title,LEFT,11,0xfff3eee5,false);
        var count = menu.panels()+" 面 · "+menu.blocks()+" 方块";
        g.drawString(font,count,imageWidth-LEFT-font.width(count),11,0xffaabcca,false);
        switch (page) {
            case BASIC -> {
                section(g, LEFT, "拟合与飞行");
                section(g, RIGHT, "机头与坐标");
                caption(g, LEFT, 203, switch(menu.bindingStatus()) {
                    case 1 -> "眼镜已绑定当前物理体";
                    case 2 -> "眼镜已绑定其他物理体";
                    default -> "眼镜未绑定";
                });
                caption(g, LEFT, 225, switch(menu.controlStatus()) {
                    case 0 -> "未绑定物理体";
                    case 1 -> "已绑定 · 气动未激活";
                    case 2 -> "气动已激活";
                    case 3 -> "正在拟合";
                    default -> "控制器绑定无效";
                });
            }
            case ADVANCED -> {
                section(g, LEFT, "参数调整");
                section(g, RIGHT, "气动接管与反作用");
                caption(g, LEFT, 78, "重建阈值");
                caption(g, LEFT, 118, "大气强度");
                caption(g, LEFT, 158, "气动形阻辅助");
                number(g, 95, menu.rebuildLimit()+" 秒");
                number(g, 135, String.format(Locale.ROOT,"%.1f×",menu.aeroIntensity()));
                number(g, 175, String.format(Locale.ROOT,"%.1f×",menu.hullShapeAssist()));
                caption(g, RIGHT, 155, "轴承反作用力矩");
                caption(g, RIGHT, 203, "仅气动模式的运动学轴承");
            }
            case COLORS -> {
                section(g, LEFT, "蒙皮与边界");
                section(g, RIGHT, "颜色与不透明度");
            }
        }
    }
    @Override public boolean isPauseScreen(){return false;}
    private final class ChannelSlider extends AbstractSliderButton {
        private final String name;private final int shift;
        ChannelSlider(int x,int y,String name,int shift){super(x,y,CONTENT,20,Component.empty(),0);this.name=name;this.shift=shift;refresh();}
        void refresh(){value=((colors[selectedColor]>>>shift)&255)/255.0;updateMessage();}
        protected void updateMessage(){if(name!=null)setMessage(Component.literal(name+"："+(shift==24?Math.round(value*100)+"%":Long.toString(Math.round(value*255)))));}
        protected void applyValue(){int c=(int)Math.round(value*255);changedColor((colors[selectedColor]&~(255<<shift))|(c<<shift));}
        @Override public void onRelease(double x,double y){super.onRelease(x,y);flushColors();}
    }
}
