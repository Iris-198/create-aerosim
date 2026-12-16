// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

enum RotorReactionMode {
    OFF("关闭"),
    SPIN_ONLY("自转反作用"),
    SPIN_AND_GYRO("自转与陀螺");

    final String label;

    RotorReactionMode(String label) { this.label = label; }

    static RotorReactionMode from(int ordinal) {
        var modes = values();
        return ordinal >= 0 && ordinal < modes.length ? modes[ordinal] : OFF;
    }

    RotorReactionMode next() { return from((ordinal() + 1) % values().length); }
}
