// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

/** Shared screen coordinates for the container slots and their painted grid. */
final class PitchControllerLayout {
    static final int WIDTH = 318;
    static final int HEIGHT = 234;
    static final int PANEL_TOP = 48;
    static final int FOOTER_TOP = 200;
    static final int ROWS = 3;
    static final int SLOT_SIZE = 16;
    static final int SLOT_STEP = 18;
    static final int INVENTORY_X = 140;
    static final int INVENTORY_Y = 126;
    static final int HOTBAR_Y = 181;
    static final int PREVIEW_X = 12;
    static final int PREVIEW_Y = 74;
    static final int PREVIEW_W = 158;
    static final int PREVIEW_H = 106;

    private PitchControllerLayout() {}

    static int frequencyX(int column) { return 141 + 26 * column; }
    static int frequencyY(int row) { return 65 + SLOT_STEP * row; }
    static int inventoryX(int column) { return INVENTORY_X + SLOT_STEP * column; }
    static int inventoryY(int row) { return INVENTORY_Y + SLOT_STEP * row; }
}
