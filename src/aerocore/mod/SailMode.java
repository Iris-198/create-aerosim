// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

/** 每艘船的原生风帆气动力处理策略。 */
public enum SailMode {
    AERODYNAMICS("空气动力学模式"), COMPATIBLE("兼容模式");
    public final String label;
    SailMode(String label){this.label=label;}
    public static SailMode from(int index){return values()[Math.floorMod(index,values().length)];}
}
