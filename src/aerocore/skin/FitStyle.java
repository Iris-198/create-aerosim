// SPDX-License-Identifier: MPL-2.0

package aerocore.skin;

/** 三种蒙皮拟合档位：从保留细节到平滑流线过渡。 */
public enum FitStyle {
    CLOSE("贴合型", 0.10, 4, 0.10),
    BLENDED("过渡型", 0.35, 12, 0.35),
    STREAMLINED("流线型", 0.70, 24, 0.70);

    public final String label;
    public final double sigma, penetration;
    public final int passes;
    FitStyle(String label, double sigma, int passes, double penetration) {
        this.label=label; this.sigma=sigma; this.passes=passes; this.penetration=penetration;
    }
    public static FitStyle from(int index) { return values()[Math.floorMod(index, values().length)]; }
}
