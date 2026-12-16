// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** Solver selection never changes geometry, reference density or native mass properties. */
public enum AeroMode {
    SIMPLE("简易模式"), SIMULATION("仿真模式");
    public final String label;
    AeroMode(String label){this.label=label;}
    public static AeroMode from(int value){return value==0?SIMPLE:SIMULATION;}
}
