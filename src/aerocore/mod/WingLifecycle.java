// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

/** 玩家意图与当前几何校验分离；确认不冻结已经不存在的施力面积。 */
public record WingLifecycle(boolean enabled,boolean confirmed,boolean review) {
    public static final WingLifecycle AUTOMATIC=new WingLifecycle(true,false,false);
    public String label(){return !enabled?"已停用 · 可恢复":review?"结构已变化 · 待重新确认":confirmed?"已确认":"自动识别 · 未确认";}
}
