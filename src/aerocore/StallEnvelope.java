// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 机身与翼面共用的无迟滞失速包络，保留升力符号，不修改独立阻力和力矩。 */
public final class StallEnvelope {
    private StallEnvelope(){}
    public static double limit(double raw,double maximum,double slope,double retained) {
        double abs=Math.abs(raw),limit=Math.max(1e-9,maximum);
        if(abs<=limit)return raw;
        double depth=(abs-limit)/Math.max(.1,Math.abs(slope));
        double t=AeroModel.smoothstep(0,Math.toRadians(2.5),depth);
        return Math.copySign(limit*(1-(1-retained)*t),raw);
    }
}
