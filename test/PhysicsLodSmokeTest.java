// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroMode;

public final class PhysicsLodSmokeTest {
    public static void main(String[] args) {
        for(int tick=40;tick<50;tick++){
            check(PhysicsLod.Cooldown.triggered(tick,2_400_000)==null,"Repeated 2–3 ms steps keep simulation");
            check(PhysicsLod.Cooldown.triggered(tick,2_800_000)==null,"Separate steps in the same tick remain independent");
        }
        check(PhysicsLod.Cooldown.triggered(50,5_000_000)==null,"Exactly 5 ms keeps simulation");
        var cooldown=PhysicsLod.Cooldown.triggered(50,5_000_001);
        check(cooldown!=null&&cooldown.elapsedNanos()==5_000_001,"The first step above 5 ms trips immediately");
        check(cooldown.remaining(50)==20&&cooldown.remaining(55)==15,"A spike starts 20 ticks of cooldown");
        String warning=AeroHud.timeoutWarning(cooldown,55);
        check(warning.contains("简易模式")&&warning.contains("单物理步超过 5 ms")&&warning.contains("15 tick"),
              "HUD displays the trigger and countdown");
        check(!AeroHud.timeoutWarning(cooldown,70).isEmpty()&&AeroHud.timeoutWarning(cooldown,71).isEmpty(),
              "The HUD notice lasts through the final fallback tick");
        check(AeroHud.timeoutWarning(null,55).isEmpty(),"Admission limits do not report a timeout");
        check(PhysicsLod.admissionEstimate(0)==250_000&&PhysicsLod.admissionEstimate(5_000_001)==1_000_000,
              "The admission estimate keeps its previous defaults and cap");
        check(PhysicsLod.fitsAdmission(1_000_000,600_000)&&!PhysicsLod.fitsAdmission(1_000_000,600_001),
              "Admission includes exactly 1.6 ms and rejects totals above it");
        String mode=AeroHud.modeReadout(AeroMode.SIMULATION,AeroMode.SIMPLE,3);
        check(mode.contains("请求 "+AeroMode.SIMULATION.label)&&mode.contains("实际 "+AeroMode.SIMPLE.label)
              &&mode.contains("超时降级 3 次"),"HUD keeps requested mode, active mode and count distinct");
        check(AeroHud.shockLiftUnavailable(AeroMode.SIMULATION,AeroMode.SIMPLE,true)
              &&!AeroHud.shockLiftUnavailable(AeroMode.SIMULATION,AeroMode.SIMPLE,false)
              &&!AeroHud.shockLiftUnavailable(AeroMode.SIMULATION,AeroMode.SIMULATION,true),
              "Shock-lift warning follows observed attached compression during fallback");
        System.out.println("PhysicsLodSmokeTest: single 5 ms threshold, admission and HUD cooldown passed");
    }

    private static void check(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
}
