// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.DynamicSampling;
import aerocore.FlightSnapshot;
import aerocore.ImpulseBudget;
import aerocore.MassProperties;
import aerocore.UniversalDragCompensation;
import aerocore.api.AeroShipState;
import aerocore.api.AeroSolveEvent;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

public final class SableAeroBridge {
   private SableAeroBridge() {
   }

   public static void contribute(
      AeroControllerBlock block,
      LiftProviderContext ctx,
      ServerSubLevel sub,
      @Nullable Pose3d localPose,
      double dt,
      Vector3dc velocity,
      Vector3dc omega,
      Vector3d linearImpulse,
      Vector3d angularImpulse
   ) {
      try {
         AeroRegistry.ShipAero ship = AeroRegistry.peek(sub.getUniqueId());
         if (ship != null) {
            synchronized (ship) {
               contributeTimed(ship,ctx,sub,dt,velocity,omega,linearImpulse,angularImpulse);
            }
         }
      } catch (RuntimeException var14) {
         AeroRegistry.ShipAero shipx = AeroRegistry.peek(sub.getUniqueId());
         if (shipx != null) {
            skip(shipx, "气动求解异常，本步暂停");
         }

         Aerodynamics.LOGGER.error("aerodynamic bridge failed, skipping step", var14);
      }
   }

   /** The ordinary Sable callback is absent on children without controller blocks. */
   public static void contributeManaged(ServerSubLevel sub, dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle handle,double dt) {
      var ship=AeroRegistry.peek(sub.getUniqueId());
      if(ship==null||ship.managedBy==null||!ship.aerodynamicVisible())return;
      var parent=AeroRegistry.peek(ship.managedBy);
      if(parent==null||!parent.logic.aeroEnabled()||parent.assembly!=ship.assembly)return;
      var linear=new Vector3d();var angular=new Vector3d();
      try {
         synchronized(ship){contributeTimed(ship,null,sub,dt,handle.getLinearVelocity(),handle.getAngularVelocity(),linear,angular);}
         if(linear.isFinite()&&angular.isFinite())handle.applyLinearAndAngularImpulse(linear,angular,false);
      } catch(RuntimeException e) {
         ship.clearPhysics("子物理体求解失败");Aerodynamics.LOGGER.error("sub-body aero solve failed {}",sub.getUniqueId(),e);
      }
   }

   private static void contributeTimed(AeroRegistry.ShipAero ship,LiftProviderContext ctx,ServerSubLevel sub,double dt,
      Vector3dc velocity,Vector3dc omega,Vector3d linearImpulse,Vector3d angularImpulse){
      var owner=ship.managedBy==null?sub.getUniqueId():ship.managedBy;
      long started=System.nanoTime();
      try { contribute0(ctx,sub,dt,velocity,omega,linearImpulse,angularImpulse); }
      finally { PhysicsLod.record(owner,started); }
   }

   private static void contribute0(
      LiftProviderContext ctx, ServerSubLevel sub, double dt, Vector3dc velocity, Vector3dc omega, Vector3d linearImpulse, Vector3d angularImpulse
   ) {
      AeroRegistry.ShipAero ship = AeroRegistry.peek(sub.getUniqueId());
      if (ship == null || ship.controller == null || ship.controller.isRemoved() || !ship.aerodynamicVisible()
            || !ship.logic.aeroEnabled() || ship.geometry == null) return;
      if (ctx == null ? ship.managedBy == null : ship.managedBy != null || !ctx.pos().equals(ship.controller.getBlockPos())) return;
      UUID owner = BodyConstraints.activeOwner(sub);
      UUID expected = ship.managedBy == null ? sub.getUniqueId() : ship.managedBy;
      if (owner != null ? !owner.equals(expected) : ship.managedBy != null) return;
      long epoch = ship.definitionEpoch;
      if (!velocity.isFinite() || !omega.isFinite() || !Double.isFinite(dt) || dt <= 0) {
         skip(ship, "运动状态或步长异常，本步暂停");
         return;
      }

      Vector3d local = new Vector3d(velocity);
      sub.logicalPose().transformNormalInverse(local);
      ship.lastSpeed = local.length();
      PhysicsSnapshot.MassRead massRead = PhysicsSnapshot.readMass(sub, ship.geometry);
      if (massRead == null) {
         skip(ship, "质量/惯量无效，本步暂停气动力");
         warnInvalidMass(ship, sub, "invalid merged mass for {}, skipping force");
         return;
      }

      AeroConfig config = AeroConfig.INSTANCE;
      MassProperties mass = massRead.properties();
      UniversalDragCompensation compensation = config.compensateUniversalDrag.get()
         ? UniversalDragCompensation.calculate(mass.mass(), local.x, local.y, local.z, DimensionPhysicsData.getUniversalDrag(sub.getLevel()), dt)
         : UniversalDragCompensation.ZERO;
      Vector3d worldCenter = new Vector3d(mass.x(), mass.y(), mass.z());
      sub.logicalPose().transformPosition(worldCenter);
      var air = Atmosphere.sample(sub.getLevel(), worldCenter);
      var flow = air.flow(local.x, local.y, local.z, config.referenceDensity.get());
      var coefficients = PhysicsSnapshot.settings().withMode(PhysicsLod.mode(expected), air.temperature(), air.pressureRatio());
      FlightSnapshot snapshot = PhysicsSnapshot.capture(ship, sub, flow, omega, coefficients, mass);
      if (snapshot == null) return;

      double intensity = ship.controller.aeroIntensity();
      double loadScale = config.forceScale.get() * Math.clamp(intensity > 0 ? intensity : 1.0, .1, 10);
      var end = snapshot.withLoadScale(loadScale);
      var input = AeroSolveReadout.begin(sub.getUniqueId(), expected, sub.getLevel().dimension().location().toString(),
         sub.getLevel().getGameTime(), ship.controller.aeroMode(), end, dt);
      AeroShipState completed = null;
      AeroSolveReadout.post(NeoForge.EVENT_BUS, new AeroSolveEvent.Before(input));
      try {
         FlightSnapshot.Step step;
         if (!ship.movingHulls.isEmpty() || ship.managedBy != null || end.wings().stream().anyMatch(w -> w.rotor() != null)
               || ship.wings.stream().anyMatch(w -> w.contraption() != null)) {
            double rotorRate = end.wings().stream().filter(w -> w.rotor() != null).mapToDouble(w -> w.rotor().rate()).max().orElse(0);
            var sampled = DynamicSampling.solve(flow, dt, config.accelerationLimit.get(), config.angularAccelerationLimit.get(),
               rotorRate, coefficients.simple() ? 2 : 4, partial -> {
                  if (partial == 1) return end;
                  var part = PhysicsSnapshot.capture(ship, sub, flow, omega, coefficients, mass, partial);
                  return part == null ? null : part.withLoadScale(loadScale);
               });
            if (sampled == null) {
               skip(ship, "动态采样质量无效");
               return;
            }
            snapshot = sampled.snapshot();
            step = sampled.step();
         } else {
            snapshot = end;
            step = snapshot.solveStep(flow, dt, config.accelerationLimit.get(), config.angularAccelerationLimit.get());
         }
         AeroCore.Result total = step.requested();
         if (!finite(total)) {
            skip(ship, "气动载荷非有限值，本步暂停");
            return;
         }

         ImpulseBudget impulse = step.applied();
         synchronized (ship) {
            if (ship.definitionEpoch != epoch || ship.geometry == null || !ship.logic.aeroEnabled()) return;

            linearImpulse.add(impulse.ix(), impulse.iy(), impulse.iz());
            angularImpulse.add(impulse.ax(), impulse.ay(), impulse.az());
            linearImpulse.add(compensation.ix(), compensation.iy(), compensation.iz());
            ship.physicsSnapshot = snapshot;
            ship.wingLoads.clear();
            for (var wing : ship.wings) {
               var key = wing.id() == null ? wing.leader() : wing.id();
               var load = snapshot.memory().load(key);
               if (load != null && !ship.settings().control(wing)) ship.wingLoads.put(wing, load);
            }
            ship.lastResult = total;
            ship.appliedImpulse = impulse;
            ship.lastTimeStep = dt;
            ship.compensationImpulse = compensation;
            ship.physicsWarning = massRead.centerFallback() ? "质心异常，暂用体积质心" : null;
            ship.forceVector = new Vector3d(total.fx(), total.fy(), total.fz());
            ship.forceValid = ship.forceVector.lengthSquared() > 1.0E-18;
            ship.lastSolveNanos = System.nanoTime();
            completed = AeroSolveReadout.accepted(input, total, impulse, ship.lastSolveNanos);
            ship.publicState = completed;
            double along = local.x * ship.forwardX + local.z * ship.forwardZ;
            ship.displayAlpha = Math.toDegrees(Math.atan2(-local.y, Math.abs(along) + 1.0E-6));
         }

         if (massRead.centerFallback()) warnInvalidMass(ship, sub, "merged CG invalid for {}, using volume CG");
      } finally {
         AeroSolveReadout.post(NeoForge.EVENT_BUS, new AeroSolveEvent.After(completed == null ? input : completed));
      }
   }

   private static void warnInvalidMass(AeroRegistry.ShipAero ship, ServerSubLevel sub, String message) {
      long now = System.nanoTime();
      if (now - ship.lastMassWarning > 5_000_000_000L) {
         ship.lastMassWarning = now;
         Aerodynamics.LOGGER.warn(message, sub.getUniqueId());
      }
   }

   private static void skip(AeroRegistry.ShipAero ship, String warning) {
      ship.clearPhysics(warning);
   }

   private static boolean finite(AeroCore.Result r) {
      return Double.isFinite(r.fx())
         && Double.isFinite(r.fy())
         && Double.isFinite(r.fz())
         && Double.isFinite(r.tx())
         && Double.isFinite(r.ty())
         && Double.isFinite(r.tz());
   }

   public static Direction normal(BlockState state) {
      return Direction.UP;
   }
}
