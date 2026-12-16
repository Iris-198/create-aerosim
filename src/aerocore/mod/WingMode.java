// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

public enum WingMode {
    GENERAL("一般机翼"),SYMMETRIC("对称翼"),BLADE("螺旋桨叶片");
    public final String label;WingMode(String label){this.label=label;}
    public static WingMode from(int index){return values()[Math.floorMod(index,values().length)];}
}
