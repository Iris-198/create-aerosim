// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.PlannerLayout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;
import sun.misc.Unsafe;

/** Exercises the real widget and label coordinates without starting a Minecraft client. */
public final class WingPlannerLayoutSmokeTest {
    private static final UUID WING = new UUID(2, 1);

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        Bootstrap.bootStrap();

        var screen = new WingPlannerScreen(1);
        var font = Screen.class.getDeclaredField("font");
        font.setAccessible(true);
        font.set(screen, new LayoutFont());
        screen.width = 320;
        screen.height = 180;
        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var graphics = (LayoutGraphics)((Unsafe)unsafeField.get(null)).allocateInstance(LayoutGraphics.class);
        graphics.labels = new LinkedHashMap<>();

        screen.init();
        screen.receive(view(1));
        var selection = WingPlannerScreen.class.getDeclaredField("selectedNode");
        selection.setAccessible(true);
        selection.set(screen, WING);
        screen.tick();
        screen.renderBg(graphics, 0, 0, 0);
        renderAndCheck(screen, graphics, "whole wing");

        var first = find(screen, "● 整体1");
        var unbind = find(screen, "解绑");
        require(first.getX() - graphics.frame.x() == 8, "First body tab should align with the directory controls");
        require(unbind.getX() - first.getX() - first.getWidth() <= 4, "Single body should have no empty tab slots");
        require(visible(screen).stream().noneMatch(b -> b.getY() == first.getY()
            && List.of("<", ">").contains(b.getMessage().getString())), "Single body needs no page arrows");
        verifyViewport(screen, graphics.frame);

        var heading = graphics.labels.get("朝向（粗调）");
        var control = find(screen, "控制面：关闭");
        var flip = find(screen, "翻弦向");
        var coarseMinus = find(screen, "−15°");
        var coarsePlus = find(screen, "+15°");
        require(control.getY() + control.getHeight() <= heading.y()
            && heading.y() + heading.h() <= flip.getY()
            && flip.getY() + flip.getHeight() <= coarseMinus.getY()
            && coarseMinus.getY() == coarsePlus.getY(), "Coarse heading, axis flips and 15-degree buttons must have separate rows");

        press(screen, 89);
        renderAndCheck(screen, graphics, "selected piece");
        press(screen, 93);
        renderAndCheck(screen, graphics, "piece fitting");
        press(screen, 89);
        press(screen, 93);
        renderAndCheck(screen, graphics, "whole wing fitting");

        screen.receive(view(8));
        renderAndCheck(screen, graphics, "first tab page");
        press(screen, 92);
        renderAndCheck(screen, graphics, "short last tab page");
        require(find(screen, "整体7").getX() == first.getX() && find(screen, "解绑").getX() < 120,
            "Last page tabs and controls should group at the left edge");
        screen.receive(view(1));
        require(find(screen, "● 整体1").visible, "Losing bindings should return to an available page");
        System.out.println("WingPlannerLayoutSmokeTest: visible labels, control rows and left-aligned body tabs passed");
    }

    private static PlannerPayloads.View view(int bodies) {
        var ids = IntStream.rangeClosed(1, bodies).mapToObj(index -> new UUID(1, index)).toList();
        return new PlannerPayloads.View(1, new UUID(1, 0), 0, ids, 0, List.of(WING), 0, true, false,
            "已同步翼面数据", new double[PlannerPayloads.VALUE_COUNT], new double[0][], 0, List.of(),
            "测试翼面", true, true, false, List.of(), List.of(),
            new PlannerPayloads.PartitionView(aerocore.WingPartition.single().cells(), List.of(), List.of(),
                false, false, ""), new double[0][]);
    }

    private static void press(WingPlannerScreen screen, int action) throws Exception {
        var method = WingPlannerScreen.class.getDeclaredMethod("action", int.class);
        method.setAccessible(true);
        method.invoke(screen, action);
    }

    private static List<Button> visible(WingPlannerScreen screen) {
        return screen.renderables.stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.visible).toList();
    }

    private static Button find(WingPlannerScreen screen, String label) {
        return visible(screen).stream().filter(b -> b.getMessage().getString().equals(label)).findFirst().orElseThrow();
    }

    private static void renderAndCheck(WingPlannerScreen screen, LayoutGraphics graphics, String page) {
        graphics.labels.clear();
        screen.renderLabels(graphics, 0, 0);
        var buttons = visible(screen);
        for (int i = 0; i < buttons.size(); i++) {
            var first = buttons.get(i);
            var area = bounds(first);
            require(graphics.frame.contains(area.x(), area.y())
                && graphics.frame.contains(area.x() + area.w() - 1, area.y() + area.h() - 1),
                page + " has a button outside the frame: " + first.getMessage().getString());
            for (int j = i + 1; j < buttons.size(); j++) {
                require(!intersects(area, bounds(buttons.get(j))),
                    page + " has overlapping buttons: " + first.getMessage().getString() + " / " + buttons.get(j).getMessage().getString());
            }
            for (var label : graphics.labels.entrySet()) {
                require(!intersects(area, label.getValue()),
                    page + " has a button overlapping a label: " + first.getMessage().getString() + " / " + label.getKey());
            }
        }
    }

    private static PlannerLayout.Rect bounds(Button b) {
        return new PlannerLayout.Rect(b.getX(), b.getY(), b.getWidth(), b.getHeight());
    }

    private static boolean intersects(PlannerLayout.Rect a, PlannerLayout.Rect b) {
        return a.x() < b.x() + b.w() && b.x() < a.x() + a.w()
            && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
    }

    private static void verifyViewport(WingPlannerScreen screen, PlannerLayout.Rect frame) throws Exception {
        var field = WingPlannerScreen.class.getDeclaredField("viewport");
        field.setAccessible(true);
        var viewport = (PlannerLayout.Viewport)field.get(screen);
        require(viewport.localX(0) < frame.x() && viewport.localX(screen.width) >= frame.x() + frame.w()
            && viewport.localY(0) < frame.y() && viewport.localY(screen.height) >= frame.y() + frame.h(),
            "Scaled planner must leave margins at minimum test resolution");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class LayoutFont extends Font {
        LayoutFont() { super(key -> null, false); }
        @Override public int width(String text) {
            return text.codePoints().map(code -> code > 255 ? 9 : 5).sum();
        }
        @Override public String plainSubstrByWidth(String text, int limit) {
            while (width(text) > limit) text = text.substring(0, text.length() - 1);
            return text;
        }
    }

    private static final class LayoutGraphics extends GuiGraphics {
        Map<String,PlannerLayout.Rect> labels;
        PlannerLayout.Rect frame;

        LayoutGraphics() { super(null, null); }
        @Override public void fill(int x1, int y1, int x2, int y2, int color) {}
        @Override public void renderOutline(int x, int y, int w, int h, int color) {
            if (frame == null) frame = new PlannerLayout.Rect(x, y, w, h);
        }
        @Override public int drawString(Font font, String text, int x, int y, int color, boolean shadow) {
            int width = font.width(text);
            if (width > 0) labels.put(text, new PlannerLayout.Rect(x, y, width, font.lineHeight));
            return x + width;
        }
    }
}
