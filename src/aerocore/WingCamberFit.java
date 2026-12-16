// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Weighted quadratic fit of the measured mid-surface, removing its offset and linear slope. */
public final class WingCamberFit {
    private double weight, x, x2, x3, x4, y, xy, x2y;

    public void add(double chordPosition, double midSurfaceHeight, double projectedArea) {
        double u = chordPosition, u2 = u * u;
        double w = projectedArea;
        weight += w;
        x += w * u;
        x2 += w * u2;
        x3 += w * u2 * u;
        x4 += w * u2 * u2;
        y += w * midSurfaceHeight;
        xy += w * u * midSurfaceHeight;
        x2y += w * u2 * midSurfaceHeight;
    }

    public double camber() {
        if (weight <= 0) return 0;
        double xx = x2 - x * x / weight;
        double xx2 = x3 - x * x2 / weight;
        double x2x2 = x4 - x2 * x2 / weight;
        double xy0 = xy - x * y / weight;
        double x2y0 = x2y - x2 * y / weight;
        double determinant = xx * x2x2 - xx2 * xx2;
        if (determinant <= 1e-10 * weight * weight) return 0;
        return Math.clamp(-.25 * (xx * x2y0 - xx2 * xy0) / determinant, -.15, .15);
    }
}
