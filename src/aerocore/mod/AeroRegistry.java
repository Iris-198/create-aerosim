// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.FlightSnapshot;
import aerocore.ImpulseBudget;
import aerocore.RefitSchedule;
import aerocore.UniversalDragCompensation;
import aerocore.UnsteadyFlow;
import aerocore.WingFitSnapshot;
import aerocore.AeroCore.Geometry;
import aerocore.AeroCore.Result;
import aerocore.AerodynamicCenter.Point;
import aerocore.WingFitSnapshot.Wing;
import aerocore.WingSurface.Load;
import aerocore.api.AeroShipState;
import aerocore.ctrl.ControllerLogic;
import aerocore.mod.AeroEnvironment.Sample;
import aerocore.mod.AssemblyWings.Role;
import aerocore.mod.BodyInteraction.Coupling;
import aerocore.mod.IslandGeometry.Coefficients;
import aerocore.mod.RigidIslands.Assembly;
import aerocore.mod.SailCompatibility.Ownership;
import aerocore.skin.Mesh;
import aerocore.skin.SkinSdf;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

public final class AeroRegistry {
   private static final Map<UUID, AeroRegistry.ShipAero> SHIPS = new ConcurrentHashMap<>();

   private AeroRegistry() {
   }

   public static AeroRegistry.ShipAero of(UUID subLevelId) {
      return SHIPS.computeIfAbsent(subLevelId, id -> new AeroRegistry.ShipAero());
   }

   public static AeroRegistry.ShipAero peek(UUID subLevelId) {
      return SHIPS.get(subLevelId);
   }

   public static Optional<AeroShipState> latestState(UUID id) {
      var ship = id == null ? null : SHIPS.get(id);
      return Optional.ofNullable(ship == null || ship.subLevel != null && ship.subLevel.isRemoved() ? null : ship.publicState);
   }

   public static Collection<AeroRegistry.ShipAero> all() {
      return SHIPS.values();
   }

   public static void clear() {
      AssemblyWings.clear();
      SHIPS.values().forEach(AeroRegistry.ShipAero::clearSkin);
      SHIPS.clear();
   }

   public static void remove(UUID subLevelId) {
      AssemblyWings.forget(SHIPS.remove(subLevelId));
      BodyConstraints.controllersChanged();
   }

   public static void install(UUID id, AeroRegistry.ShipAero ship) {
      SHIPS.put(id, ship);
      BodyConstraints.controllersChanged();
   }

   public static void releaseChildren(UUID root) {
      RigidIslands.release(root);
      SHIPS.entrySet().removeIf(e -> {
         boolean remove = root.equals(e.getValue().managedBy);
         if (remove) {
            AssemblyWings.forget(e.getValue());
         }

         return remove;
      });
   }

   public static final class ShipAero {
      public ControllerLogic logic = new ControllerLogic();
      public AeroControllerBlockEntity controller;
      public ServerSubLevel subLevel;
      public volatile UUID managedBy;
      public WingSettings localWingSettings;
      public SkinSdf fittedHull;
      public Mesh containmentMesh;
      public volatile boolean occluded;
      public long enabledAt;
      public volatile List<MovingHull> movingHulls = List.of();
      volatile Set<KinematicContraption> allContraptions;
      boolean topologyDirty;
      AeroRegistry.ShipAero.Source source;
      public Geometry geometry;
      public byte[] skinBlob;
      public byte[] hullBlob;
      public byte[] wingBlob;
      public volatile Map<UUID, byte[]> bodyBlobs = Map.of();
      volatile Assembly assembly;
      volatile long fitEpoch;
      volatile boolean fitRequested;
      volatile Coupling coupling = Coupling.NONE;
      volatile Coefficients baked;
      volatile Geometry unoccludedGeometry;
      volatile byte[] unoccludedHull;
      volatile byte[] unoccludedWing;
      long movingEpoch;
      public volatile Result lastResult;
      volatile AeroShipState publicState;
      public volatile Point lastAerodynamicCenter;
      public volatile long lastSolveNanos;
      public volatile FlightSnapshot physicsSnapshot;
      public volatile Sample environment;
      public volatile ImpulseBudget appliedImpulse;
      public volatile UniversalDragCompensation compensationImpulse = UniversalDragCompensation.ZERO;
      public volatile String physicsWarning;
      public volatile double lastTimeStep;
      public long lastMassWarning;
      public int debugPrints;
      public int blockCount = 50;
      public int panels;
      public int wingDisplayPanels;
      public volatile SailMode sailMode = SailMode.AERODYNAMICS;
      public final UnsteadyFlow unsteady = new UnsteadyFlow();
      public volatile int aeroLodBands = 12;
      volatile Map<SailWing, Role> assemblyWings = Map.of();
      public volatile List<SailWing> wings = List.of();
      volatile Ownership sailOwnership;
      volatile Set<Long> enclosedProviders = Set.of();
      volatile Map<KinematicContraption, Set<Long>> enclosedMovingProviders = Map.of();
      public volatile Set<SailWing> buriedWings = Set.of();
      public volatile Map<Long, BlockState> blocks = Map.of();
      public volatile long definitionEpoch;
      public String wingStatus = "";
      public BoundarySnapshot boundary;
      public MovingBoundarySnapshot movingBoundary;
      public final Map<SailWing, Load> wingLoads = new ConcurrentHashMap<>();
      public long blockFingerprint;
      public double lastSpeed;
      public boolean hudWasOn;
      public boolean hudEnabled = true;
      public boolean previewEnabled;
      public boolean rebuildPending;
      public long rebuildAt;
      public final RefitSchedule refitSchedule = new RefitSchedule();
      public final ArrayDeque<Long> rebuildHistory = new ArrayDeque<>();
      public String debugReason;
      public Vector3d lastValidPosition;
      public volatile Vector3d forceVector;
      public volatile boolean forceValid;
      public Vector3d displayedFocus;
      public long displaySampleTime;
      public double forwardX = 1.0;
      public double forwardZ = 0.0;
      public double displayAlpha;

      public WingSettings settings() {
         return this.localWingSettings != null ? this.localWingSettings : this.controller.wingSettings();
      }

      public boolean aerodynamicVisible() {
         if (!this.occluded) {
            return true;
         } else {
            for (MovingHull h : this.movingHulls) {
               if (!h.occluded() && h.contraption.sable$isValid() && h.containmentMesh.vCount > 0) {
                  return true;
               }
            }

            return false;
         }
      }

      public synchronized WingFitSnapshot wingSnapshot() {
         return new WingFitSnapshot(
            this.controller == null ? 0L : this.settings().revision(),
            this.wings.stream().map(w -> new Wing(w.id(), w.surface(), w.contraption() != null, w.measurements())).toList()
         );
      }

      public boolean hudVisible() {
         return this.logic.hudVisible();
      }

      public synchronized void clearPhysics(String warning) {
         this.publicState = null;
         this.physicsSnapshot = null;
         this.appliedImpulse = null;
         this.physicsWarning = warning;
         this.lastSolveNanos = 0L;
         this.lastTimeStep = 0.0;
         this.compensationImpulse = UniversalDragCompensation.ZERO;
         this.lastResult = null;
         this.lastAerodynamicCenter = null;
         this.forceVector = null;
         this.forceValid = false;
         this.displayedFocus = null;
         this.displaySampleTime = 0L;
      }

      public synchronized void clearSkin() {
         if (this.managedBy == null && this.subLevel != null) {
            AeroRegistry.releaseChildren(this.subLevel.getUniqueId());
         }

         this.definitionEpoch++;
         this.geometry = null;
         this.movingHulls = List.of();
         this.source = null;
         this.fittedHull = null;
         this.occluded = false;
         this.assembly = null;
         this.fitEpoch++;
         this.fitRequested = false;
         this.baked = null;
         this.bodyBlobs = Map.of();
         this.coupling = Coupling.NONE;
         this.clearPhysics(null);
         this.previewEnabled = false;
         this.logic.deactivate();
         BodyConstraints.controllersChanged();
         this.wingLoads.clear();
         this.wings = List.of();
         this.sailOwnership = null;
         this.enclosedProviders = Set.of();
         this.enclosedMovingProviders = Map.of();
         this.blocks = Map.of();
         this.wingStatus = "";
         this.movingBoundary = null;
         this.rebuildPending = false;
         this.rebuildHistory.clear();
         this.refitSchedule.clear();
         this.debugReason = null;
      }

      static record Source(HullBlockGeometry geometry, BlockPos origin) {
      }
   }
}
