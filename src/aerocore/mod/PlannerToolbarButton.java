// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

final class PlannerToolbarButton extends Button {
    private static final ResourceLocation ATLAS = ResourceLocation.fromNamespaceAndPath("aerodynamics", "textures/gui/planner_toolbar.png");
    static final int ICON_WIDTH = 20, ICON_HEIGHT = 14;
    static final int WIDTH = ICON_WIDTH + 2, HEIGHT = ICON_HEIGHT + 2;
    private static final int ATLAS_WIDTH = 14 * ICON_WIDTH;
    private final int icon;
    private String description;

    PlannerToolbarButton(int x, int y, int icon, String label, OnPress press) {
        super(x, y, WIDTH, HEIGHT, Component.literal(label), press, DEFAULT_NARRATION);
        this.icon = icon;
        describe(label);
    }

    void describe(String label) {
        if (label.equals(description)) return;
        description = label;
        setMessage(Component.literal(label));
        setTooltip(Tooltip.create(getMessage()));
    }

    @Override protected void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
        int x = getX(), y = getY();
        boolean hover = active && isHoveredOrFocused();
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, hover ? 0xff304652 : active ? 0xff233340 : 0xff1d2933);
        graphics.renderOutline(x, y, WIDTH, HEIGHT, hover ? 0xff79c4d0 : 0xff374a59);
        if (!active) graphics.setColor(.53f, .57f, .60f, 1);
        graphics.blit(ATLAS, x + 1, y + 1, icon * ICON_WIDTH, 0, ICON_WIDTH, ICON_HEIGHT, ATLAS_WIDTH, ICON_HEIGHT);
        if (!active) graphics.setColor(1, 1, 1, 1);
    }
}
