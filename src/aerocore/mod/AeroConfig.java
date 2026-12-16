// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec.BooleanValue;
import net.neoforged.neoforge.common.ModConfigSpec.Builder;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;
import net.neoforged.neoforge.common.ModConfigSpec.EnumValue;
import net.neoforged.neoforge.common.ModConfigSpec.IntValue;
import org.apache.commons.lang3.tuple.Pair;

public final class AeroConfig {
   public static final ModConfigSpec SPEC;
   public static final AeroConfig INSTANCE;
   public final IntValue panelBudget;
   public final DoubleValue smoothIterations;
   public final DoubleValue clearance;
   public final IntValue fitThreadPriority;
   public final IntValue refitDebounceTicks;
   public final IntValue refitMaxPerSecond;
   public final IntValue environmentInterval;
   public final DoubleValue suctionFloor;
   public final DoubleValue clMaxScale;
   public final DoubleValue oswald;
   public final DoubleValue forceScale;
   public final DoubleValue soundSpeedAtSea;
   public final DoubleValue friction;
   public final DoubleValue waveDragScale;
   public final DoubleValue hullFormDragScale;
   public final DoubleValue stallRetention;
   public final DoubleValue transonicDip;
   public final DoubleValue transonicDipWidth;
   public final DoubleValue calibration;
   public final DoubleValue accelerationLimit;
   public final IntValue safetyLimitRevision;
   public final IntValue aerodynamicTuningRevision;
   public final DoubleValue angularAccelerationLimit;
   public final DoubleValue referenceDensity;
   public final BooleanValue compensateUniversalDrag;
   public final BooleanValue requireActivation;
   public final EnumValue<AeroConfig.BoundaryMode> boundaryMode;
   public final DoubleValue influenceRadius;
   public final BooleanValue showHudByDefault;

   private AeroConfig(Builder b) {
      b.comment("Skin fitting").push("skin");
      this.panelBudget = b.comment("Maximum quadrilateral hull panels. Explicit sail wings have their own section panels.")
         .defineInRange("panelBudget", 1000, 200, 8000);
      this.smoothIterations = b.comment("Legacy setting retained for existing configs. Select a fitting preset on the controller.")
         .defineInRange("smoothIterations", 20.0, 0.0, 120.0);
      this.clearance = b.comment("Legacy setting retained for existing configs. Fitting presets control surface clearance and clipping.")
         .defineInRange("clearance", 0.02, 0.0, 0.5);
      this.fitThreadPriority = b.comment("Thread priority for skin fitting (1 = lowest).").defineInRange("fitThreadPriority", 3, 1, 10);
      b.pop();
      b.comment("Wing and hull refit scheduling; anomaly thresholds remain controller settings.").push("wing_planner");
      this.environmentInterval = b.comment(
            "Main-thread hull/wing occlusion and ground-height sampling interval in game ticks. No world reads in physics substeps."
         )
         .defineInRange("environmentInterval", 5, 1, 20);
      this.refitDebounceTicks = b.defineInRange("refitDebounceTicks", 5, 0, 20);
      this.refitMaxPerSecond = b.defineInRange("refitMaxPerSecond", 2, 1, 20);
      b.pop();
      b.comment("Aerodynamics").push("aero");
      this.referenceDensity = b.comment(
            "Reference air density multiplier over Sable pressure. Game blocks are 1 kpg (wood .5, iron 4), so 0.1 keeps weight/lift in the same order; raise it for heavier-feeling air. Still editable."
         )
         .defineInRange("referenceDensity", 0.1, 0.0, 100.0);
      this.friction = b.comment("Skin-friction coefficient on exposed wetted hull area; does not change lift.").defineInRange("friction", 0.003, 0.0, 0.05);
      this.waveDragScale = b.comment("Wing transonic/thickness wave-drag multiplier; independent of the lift buffet limit transonicDip.").defineInRange("waveDragScale",0.5,0.0,2.0);
      this.hullFormDragScale = b.comment("Subsonic hull streamwise pressure-drag recovery multiplier. Does not scale lift or friction; smoothly returns to the shock solution at Mach 1.3.").defineInRange("hullFormDragScale",0.35,0.0,2.0);
      this.stallRetention = b.defineInRange("stallRetention", 0.7, 0.1, 1.0);
      this.transonicDip = b.defineInRange("transonicDip", 0.2, 0.0, 0.8);
      this.transonicDipWidth = b.defineInRange("transonicDipWidth", 0.28, 0.01, 1.0);
      this.calibration = b.comment(
            "Legacy tuning value retained for config compatibility; ignored since 0.4.11. The controller intensity now uses the unattenuated reference atmosphere."
         )
         .defineInRange("calibration", 1.0E-4, 0.0, 0.1);
      this.accelerationLimit = b.comment("Safety limit in blocks per second squared, independent of physics step.")
         .defineInRange("accelerationLimit", 80.0, 0.01, 1000.0);
      this.angularAccelerationLimit = b.comment("Safety limit in radians per second squared using merged inertia.")
         .defineInRange("angularAccelerationLimit", 15.0, 0.01, 100.0);
      this.safetyLimitRevision = b.comment("Automatic migration marker for the pre-0.5.8.5 0.4/0.8 safety limits.").defineInRange("safetyLimitRevision",0,0,1);
      this.aerodynamicTuningRevision = b.comment("One-time migration of old default reference density and wake suction. Custom values remain editable.").defineInRange("aerodynamicTuningRevision",0,0,1);
      this.compensateUniversalDrag = b.comment(
            "Cancel Sable 2.0.6 Rapier universal linear drag only for active aerodynamic controllers. Turning aerodynamics off restores native drag."
         )
         .define("compensateUniversalDrag", true);
      this.suctionFloor = b.comment("Wake pressure limit. Lower = less base drag, higher L/D. 0.2..0.6 is sane.").defineInRange("suctionFloor", 0.2, 0.0, 2.0);
      this.clMaxScale = b.comment("Multiplier on the stall limit.").defineInRange("clMaxScale", 1.0, 0.2, 3.0);
      this.oswald = b.comment("Viscous Oswald factor multiplying measured span efficiency; lower values increase induced drag.").defineInRange("oswald", 0.85, 0.2, 1.0);
      this.forceScale = b.comment("Global multiplier on the aerodynamic force. Tune for feel, not for physics.").defineInRange("forceScale", 1.0, 0.0, 10.0);
      this.soundSpeedAtSea = b.comment("Speed of sound at sea level, in blocks per second. 343 = 1:1 with metres.")
         .defineInRange("soundSpeedAtSea", 343.0, 20.0, 2000.0);
      b.pop();
      b.comment("Gameplay").push("gameplay");
      this.requireActivation = b.comment("If true, ships only use this model while a controller is activated.").define("requireActivation", true);
      this.boundaryMode = b.comment("Legacy setting retained. Boundary additions and removals invalidate the fitted skin; interior edits do not.")
         .defineEnum("boundaryMode", AeroConfig.BoundaryMode.STRICT);
      this.influenceRadius = b.comment("Legacy setting retained. Current invalidation follows the fitted skin boundary.")
         .defineInRange("influenceRadius", 4.0, 0.0, 32.0);
      this.showHudByDefault = b.comment("Show the aerodynamic HUD when a controller is active.").define("showHudByDefault", true);
      b.pop();
   }

   /** Config events only: migrate exact old defaults once, preserving custom values and subsequent edits. */
   static boolean migrateLegacyAerodynamics(){
      if(INSTANCE.aerodynamicTuningRevision.get()>=1)return false;
      if(Double.compare(INSTANCE.referenceDensity.get(),1.225)==0)INSTANCE.referenceDensity.set(0.1);
      if(Double.compare(INSTANCE.suctionFloor.get(),.35)==0)INSTANCE.suctionFloor.set(.2);
      INSTANCE.aerodynamicTuningRevision.set(1);
      return true;
   }

   static boolean migrateLegacySafetyLimits(){
      if(INSTANCE.safetyLimitRevision.get()>=1)return false;
      if(Double.compare(INSTANCE.accelerationLimit.get(),.4)==0)INSTANCE.accelerationLimit.set(80.);
      if(Double.compare(INSTANCE.angularAccelerationLimit.get(),.8)==0)INSTANCE.angularAccelerationLimit.set(15.);
      INSTANCE.safetyLimitRevision.set(1);
      return true;
   }

   static {
      Pair<AeroConfig, ModConfigSpec> pair = new Builder().configure(AeroConfig::new);
      INSTANCE = (AeroConfig)pair.getLeft();
      SPEC = (ModConfigSpec)pair.getRight();
   }

   public static enum BoundaryMode {
      STRICT,
      LENIENT;
   }
}
