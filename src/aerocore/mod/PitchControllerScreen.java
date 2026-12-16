// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import static aerocore.mod.PitchControllerLayout.*;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/** Manual controls and preview, plus a grid shared with the server-side frequency slots. */
public final class PitchControllerScreen extends AbstractContainerScreen<PitchControllerMenu> {
    private static final int TEXT = 0xffe5edf2;
    private static final int MUTED = 0xffa9b7c2;
    private static final int LINE = 0xff52616e;
    private static final int BRASS = 0xff8a613e;
    private static final int READY = 0xff63d8e4;
    private static final int WARNING = 0xffffba6b;
    private static final List<String> CHANNELS = List.of("集体桨距", "反桨", "复位");
    private final PitchControllerPreviewWidget preview = new PitchControllerPreviewWidget();
    private PitchControllerPreview lastPreview;
    private PitchSlider slider;
    private Button feather, reverse, redstoneMode;
    private int visiblePage = -1;
    private int previewDelay;
    private boolean draggingPreview;

    public PitchControllerScreen(PitchControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = WIDTH;
        imageHeight = HEIGHT;
    }

    @Override protected void init() {
        super.init();
        visiblePage = menu.page();
        draggingPreview = false;
        slider = null;
        redstoneMode = null;
        button(8, 23, 148, 20, "桨距规划", () -> send(7)).active = visiblePage != 0;
        button(162, 23, 148, 20, "红石频道", () -> send(8)).active = visiblePage != 1;
        button(253, 206, 57, 20, "完成", this::onClose);
        if (visiblePage == 0) {
            button(108, 51, 62, 19, "复位视角", preview::reset);
            slider = addRenderableWidget(new PitchSlider());
            button(232, 94, 19, 20, "−", () -> send(2));
            button(287, 94, 19, 20, "+", () -> send(3));
            feather = button(184, 118, 122, 20, "自动顺桨", () -> send(6));
            button(184, 143, 38, 20, "顺桨", () -> send(9));
            reverse = button(226, 143, 38, 20, "反桨", () -> send(4));
            button(268, 143, 38, 20, "复位", () -> send(5));
            previewDelay = 0;
        } else {
            redstoneMode = button(13, 153, 110, 20, "红石控制", () -> send(10));
        }
        refreshControls();
    }

    private Button button(int x, int y, int w, int h, String label, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), b -> action.run())
            .bounds(leftPos + x, topPos + y, w, h).build());
    }

    private void send(int id) {
        if (minecraft != null && minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (visiblePage != menu.page()) rebuildWidgets();
        if (visiblePage == 0 && previewDelay-- <= 0) {
            previewDelay = 40;
            PitchControllerPreviewRequest.send(menu.containerId, menu.controllerPos());
        }
        var packet = PitchControllerPreviewClient.get(menu.containerId);
        if (packet != lastPreview) {
            lastPreview = packet;
            preview.setScene(packet);
        }
        refreshControls();
    }

    private void refreshControls() {
        if (redstoneMode != null) redstoneMode.setMessage(Component.literal(menu.redstoneControl() ? "红石控制 · 开" : "红石控制 · 关"));
        if (slider == null) return;
        if (!slider.dragging) slider.sync();
        feather.setMessage(Component.literal(menu.automaticFeather() ? "自动顺桨 · 开" : "自动顺桨 · 关"));
        reverse.setMessage(Component.literal(menu.reverse() ? "反桨✓" : "反桨"));
    }

    private final class PitchSlider extends AbstractSliderButton {
        private boolean dragging;

        PitchSlider() {
            super(leftPos + 184, topPos + 69, 122, 20, Component.empty(), .5);
            sync();
        }

        void sync() {
            value = Math.clamp((menu.manualPitch() / Math.max(1, menu.maximumPitch()) + 1) * .5, 0, 1);
            updateMessage();
        }

        double valueForPlan() { return (value * 2 - 1) * menu.maximumPitch(); }

        @Override protected void updateMessage() {
            setMessage(Component.literal(degrees((value * 2 - 1) * menu.maximumPitch())));
        }

        @Override protected void applyValue() {
            PitchControllerSetPitch.send(menu.containerId, menu.controllerPos(), (value * 2 - 1) * menu.maximumPitch());
        }

        @Override public void onClick(double x, double y) {
            dragging = true;
            super.onClick(x, y);
        }

        @Override public void onRelease(double x, double y) {
            dragging = false;
            super.onRelease(x, y);
        }
    }

    private static String degrees(double value) { return String.format(Locale.ROOT, "%+.1f°", value); }

    @Override protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        g.fill(leftPos, topPos, leftPos + WIDTH, topPos + HEIGHT, 0xff17202b);
        g.renderOutline(leftPos, topPos, WIDTH, HEIGHT, BRASS);
        if (menu.page() == 0) drawManual(g);
        else drawChannels(g);
        g.fill(leftPos + 8, topPos + FOOTER_TOP, leftPos + 310, topPos + FOOTER_TOP + 1, BRASS);
        String status = menu.outputAvailable() ? "轴承已连接 · 当前桨距 " + degrees(menu.appliedPitch())
            : menu.waitingForOutput() ? "停止写入 · 保持 " + degrees(menu.appliedPitch()) + " · 可在规划工具调整"
            : menu.bearingConnected() ? "轴承已连接 · 由其他控制器接管"
            : menu.bearingAssigned() ? "已绑定 · 轴承当前不可用" : "尚未绑定螺旋桨轴承";
        label(g, status, 9, 212, menu.outputAvailable() ? READY : WARNING);
    }

    private void drawManual(GuiGraphics g) {
        frame(g, 8, PANEL_TOP, 166, 149);
        frame(g, 179, PANEL_TOP, 131, 149);
        boolean editing = !menu.redstoneControl() && slider != null && slider.dragging;
        label(g, menu.bearingConnected() && !editing ? "当前翼面预览" : "目标桨距预览", 13, 57, TEXT);
        frame(g, PREVIEW_X, PREVIEW_Y, PREVIEW_W, PREVIEW_H);
        int px = leftPos + PREVIEW_X;
        int py = topPos + PREVIEW_Y;
        double requested = editing ? slider.valueForPlan() : menu.manualPitch();
        double target = PitchControllerBlockEntity.effectivePitch(requested, menu.maximumPitch(), menu.redstoneControl(),
            menu.linkSignal(), menu.reverse(), menu.automaticFeather(), menu.rpm() * .3);
        double input = menu.bearingConnected() && !editing ? menu.appliedPitch() : target;
        preview.draw(g, px + 1, py + 1, PREVIEW_W - 2, PREVIEW_H - 2, (float) input);
        String caption = lastPreview == null ? "默认桨叶示意 · 读取轴承" : switch (lastPreview.status()) {
            case UNBOUND -> "默认桨叶示意 · 尚未绑定";
            case UNLOADED -> "默认桨叶示意 · 轴承未加载";
            case UNASSEMBLED -> "默认桨叶示意 · 等待装配";
            case UNRECOGNIZED -> "默认桨叶示意 · 未识别翼面";
            case READY -> "轮毂翼面规划";
        };
        label(g, caption, 16, 79, TEXT);
        label(g, "拖动旋转 · 滚轮缩放", 13, 185, MUTED);
        label(g, menu.redstoneControl() ? "手动桨距预设" : "集体桨距", 184, 55, TEXT);
        label(g, "最大桨距", 184, 100, MUTED);
        g.drawCenteredString(font, String.format(Locale.ROOT, "%.0f°", menu.maximumPitch()), leftPos + 269, topPos + 100, TEXT);
        label(g, "轴承转速  " + (menu.bearingConnected() ? menu.rpm() + " RPM" : "—"), 184, 175, MUTED);
    }

    private void drawChannels(GuiGraphics g) {
        frame(g, 8, PANEL_TOP, 302, 73);
        frame(g, 8, 123, 302, 75);
        label(g, "功能", 15, 53, MUTED);
        label(g, "类型", 91, 53, MUTED);
        label(g, "当前", 202, 53, MUTED);
        for (int column = 0; column < 2; column++) {
            g.drawCenteredString(font, column == 0 ? "A" : "B", leftPos + frequencyX(column) + SLOT_SIZE / 2, topPos + 53, MUTED);
        }
        for (int row = 0; row < ROWS; row++) {
            int y = frequencyY(row);
            g.fill(leftPos + 13, topPos + y - 1, leftPos + 305, topPos + y, LINE);
            label(g, CHANNELS.get(row), 15, y + 4, TEXT);
            label(g, row == 0 ? "模拟" : "脉冲", 91, y + 4, MUTED);
            for (int column = 0; column < 2; column++) slot(g, frequencyX(column), y);
            String state = row == 0 ? menu.linkSignal() + "/15" : row == 1 ? (menu.reverse() ? "开" : "关") : "—";
            label(g, state, 202, y + 4, menu.redstoneControl() ? READY : MUTED);
        }
        label(g, "玩家背包", 15, 134, TEXT);
        for (int column = 0; column < 9; column++) {
            for (int row = 0; row < ROWS; row++) slot(g, inventoryX(column), inventoryY(row));
            slot(g, inventoryX(column), HOTBAR_Y);
        }
    }

    private void frame(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(leftPos + x, topPos + y, leftPos + x + w, topPos + y + h, 0xff101923);
        g.renderOutline(leftPos + x, topPos + y, w, h, LINE);
    }

    private void slot(GuiGraphics g, int x, int y) { frame(g, x - 1, y - 1, SLOT_SIZE + 2, SLOT_SIZE + 2); }
    private void label(GuiGraphics g, String value, int x, int y, int color) {
        g.drawString(font, value, leftPos + x, topPos + y, color, false);
    }

    @Override protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 8, TEXT, false);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (menu.page() == 0 && button == 0 && insidePreview(x, y)) {
            draggingPreview = true;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (draggingPreview && button == 0) { preview.orbit(dx, dy); return true; }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (button == 0 && draggingPreview) { draggingPreview = false; return true; }
        return super.mouseReleased(x, y, button);
    }

    private boolean insidePreview(double x, double y) {
        return x >= leftPos + PREVIEW_X && x < leftPos + PREVIEW_X + PREVIEW_W
            && y >= topPos + PREVIEW_Y && y < topPos + PREVIEW_Y + PREVIEW_H;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (menu.page() == 0 && insidePreview(x, y)) { preview.zoom(dy); return true; }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public void removed() {
        preview.close();
        PitchControllerPreviewClient.remove(menu.containerId);
        super.removed();
    }

    @Override public boolean isPauseScreen() { return false; }
}
