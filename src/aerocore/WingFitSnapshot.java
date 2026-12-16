// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** 一次拟合或编辑的不可变翼定义，供诊断与规划页面读取，不包含可变世界姿态。 */
public record WingFitSnapshot(long revision,List<Wing> wings) {
    public record Wing(UUID id,WingSurface surface,boolean moving,WingMeasurements measurements){}
    public WingFitSnapshot {wings=List.copyOf(wings);}
}
