// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AeroCore;
import aerocore.CompressionZones.Point;
import aerocore.DynamicSampling;
import aerocore.FlightSnapshot;
import aerocore.ImpulseBudget;
import aerocore.RotorAerodynamics;
import aerocore.WingAerodynamics;
import aerocore.WingPlanform;
import aerocore.WingProfile;
import aerocore.WingSurface;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import dev.ryanhcode.sable.api.block.propeller.BlockEntitySubLevelPropellerActor;
import dev.ryanhcode.sable.api.physics.force.ForceGroups;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.Sable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Replaces the Sable impulse while leaving the propeller actor's steering and animation intact. */
public final class NativeRotorForces {
    private static final String PACKAGE = "dev.eriksonn.aeronautics.content.blocks.propeller.";
    private static final ThreadLocal<Step> ACTIVE = new ThreadLocal<>();
    private static final Map<RotorWingPlan, List<Blade>> SOLVER_BLADES = new WeakHashMap<>();
    private static final Map<BlockEntityPropeller, Reference> REFERENCES = new WeakHashMap<>();
    private static final Map<String, List<Blade>> SMALL = Map.of(
        "wooden_propeller", small(2, 7, 21, 5),
        "andesite_propeller", small(4, 6, 15, 6),
        "smart_propeller", small(2, 6, 15, 6));

    private NativeRotorForces() {}

    private static final class Step {
        final BlockEntityPropeller propeller;
        final ServerSubLevel sub;
        final RigidBodyHandle handle;
        final AeroControllerBlockEntity controller;
        final double dt;
        boolean applied;

        Step(BlockEntityPropeller propeller, ServerSubLevel sub, RigidBodyHandle handle,
             AeroControllerBlockEntity controller, double dt) {
            this.propeller = propeller;
            this.sub = sub;
            this.handle = handle;
            this.controller = controller;
            this.dt = dt;
        }
    }

    private record Blade(WingSurface surface, WingAerodynamics.Domain domain, int count, double pitch) {}
    public record BladeAudio(double angleOfAttack, double speed, double load) {}
    public record Reference(int bladeCount, double radius, double rpm, double phase, long sampledAt,
                            List<BladeAudio> audioLoads) {
        public Reference { audioLoads = List.copyOf(audioLoads); }
    }
    public record AudioSnapshot(net.minecraft.resources.ResourceLocation dimension, Vector3d hub,
                                NativePropellerAudioState.Rotor rotor) {}

    public static void tick(BlockEntitySubLevelActor actor, ServerSubLevel sub, RigidBodyHandle handle, double dt) {
        var previous = ACTIVE.get();
        var propeller = actor instanceof BlockEntitySubLevelPropellerActor p ? p.getPropeller() : null;
        ACTIVE.remove();
        if (isNative(propeller)) {
            captureReference(propeller);
            var controller = aerodynamicController(sub);
            var moved = NativePropeller.assembly(propeller);
            KinematicRotorReaction.tick(propeller, moved, sub, handle,
                controller == null ? RotorReactionMode.OFF : controller.rotorReaction(), dt);
            if (controller != null && Double.isFinite(dt) && dt > 0 && hasRecognizableGeometry(propeller)) {
                ACTIVE.set(new Step(propeller, sub, handle, controller, dt));
            }
        }
        try {
            actor.sable$physicsTick(sub, handle, dt);
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
    }

    private static synchronized void captureReference(BlockEntityPropeller propeller) {
        try {
            Object moved = NativePropeller.assembly(propeller);
            if (!(moved instanceof ControlledContraptionEntity entity) || !entity.isAlive()) {
                if (!(propeller instanceof BlockEntity block)) return;
                var id = BuiltInRegistries.BLOCK.getKey(block.getBlockState().getBlock());
                List<Blade> blades = id.getNamespace().equals("aeronautics") ? SMALL.getOrDefault(id.getPath(), List.of()) : List.of();
                if (blades.isEmpty()) return;
                double radius = blades.stream().mapToDouble(blade -> Math.hypot(blade.surface().x(), blade.surface().z())
                    + blade.surface().span()*.5).max().orElse(0);
                double rpm = number(FlapCompatibility.field(propeller, "rotationSpeed")) / .3;
                double phase = number(FlapCompatibility.call(propeller, "getAngle"));
                REFERENCES.put(propeller, new Reference(blades.size(), radius, rpm,
                    Double.isFinite(phase)?phase:0, System.nanoTime(), List.of()));
                return;
            }
            var blades = bearing(propeller, entity);
            if (blades.isEmpty()) return;
            double radius = RotorWingPlan.of(propeller, entity).radius();
            double rpm = number(FlapCompatibility.call(propeller, "getAngularSpeed"));
            if (!Double.isFinite(rpm)) rpm = number(FlapCompatibility.field(propeller, "rotationSpeed"));
            rpm /= .3;
            double phase = number(FlapCompatibility.call(propeller, "getAngle"));
            if (!Double.isFinite(phase)) phase = 0;
            if (!Double.isFinite(rpm) || !Double.isFinite(radius)) return;
            REFERENCES.put(propeller, new Reference(blades.size(), radius, rpm, phase, System.nanoTime(), List.of()));
            if (REFERENCES.size() > 512) REFERENCES.entrySet().removeIf(entry -> System.nanoTime()-entry.getValue().sampledAt()>5_000_000_000L);
        } catch (RuntimeException ignored) {
            REFERENCES.remove(propeller);
        }
    }

    public static synchronized Reference reference(BlockEntityPropeller propeller) {
        return REFERENCES.get(propeller);
    }

    public static synchronized List<AudioSnapshot> audioSnapshots() {
        long now = System.nanoTime();
        var snapshots = new ArrayList<AudioSnapshot>();
        var iterator = REFERENCES.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var propeller = entry.getKey();
            var reference = entry.getValue();
            if (propeller == null || !(propeller instanceof BlockEntity block) || block.isRemoved()
                    || block.getLevel() == null || block.getLevel().isClientSide) {
                iterator.remove();
                continue;
            }
            if (now - reference.sampledAt() > 500_000_000L) continue;
            var sub = Sable.HELPER.getContaining(block);
            if (sub == null) continue;
            var hub = new Vector3d(block.getBlockPos().getX()+.5, block.getBlockPos().getY()+.5, block.getBlockPos().getZ()+.5);
            sub.logicalPose().transformPosition(hub);
            var segments = new ArrayList<NativePropellerAudioState.Segment>();
            int segmentSamples = Math.min(NativePropellerAudioState.MAX_SEGMENTS, reference.audioLoads().size());
            for (int index = 0; index < segmentSamples; index++) {
                int sampleIndex = (int)((long)index * reference.audioLoads().size() / segmentSamples);
                var sample = reference.audioLoads().get(sampleIndex);
                segments.add(new NativePropellerAudioState.Segment(sample.angleOfAttack(), sample.speed(), sample.load()));
            }
            var rotor = new NativePropellerAudioState.Rotor(sub.getUniqueId(), block.getBlockPos().immutable(), reference.rpm(),
                reference.phase(), reference.radius(), reference.bladeCount(), segments);
            snapshots.add(new AudioSnapshot(block.getLevel().dimension().location(), hub, rotor));
        }
        return List.copyOf(snapshots);
    }

    static boolean isNative(BlockEntityPropeller propeller) {
        if (propeller == null) return false;
        for (Class<?> type = propeller.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().startsWith(PACKAGE)) return true;
        }
        return false;
    }

    static AeroControllerBlockEntity aerodynamicController(ServerSubLevel sub) {
        var ownerId = BodyConstraints.activeOwner(sub);
        var owner = ownerId == null ? null : AeroRegistry.peek(ownerId);
        if (owner == null || !owner.logic.aeroEnabled() || owner.controller == null
                || owner.controller.isRemoved() || owner.controller.passiveNativePropellers()) return null;
        return owner.controller;
    }

    private static boolean hasRecognizableGeometry(BlockEntityPropeller propeller) {
        Object moved = NativePropeller.assembly(propeller);
        if (moved != null) {
            if (!(moved instanceof ControlledContraptionEntity entity) || !entity.isAlive() || entity.getContraption() == null)
                return false;
            return !bearing(propeller, entity).isEmpty();
        }
        if (!(propeller instanceof BlockEntity block)) return false;
        var id = BuiltInRegistries.BLOCK.getKey(block.getBlockState().getBlock());
        return id.getNamespace().equals("aeronautics") && SMALL.containsKey(id.getPath());
    }

    public static boolean replace(QueuedForceGroup group, Vector3dc point, Vector3dc oldImpulse) {
        var step = ACTIVE.get();
        if (step == null || group != step.sub.getQueuedForceGroups().get(ForceGroups.PROPULSION.get())
            || point.distanceSquared(vector(step.propeller.getBlockPos().getCenter())) > 1e-8) return false;
        if (step.applied) return true;
        var owner=BodyConstraints.activeOwner(step.sub);
        long started=System.nanoTime();
        ImpulseBudget budget;
        try {
            budget = solve(step.propeller, step.controller, step.sub, step.dt,
                step.handle.getLinearVelocity(new Vector3d()), step.handle.getAngularVelocity(new Vector3d()), oldImpulse,PhysicsLod.mode(owner));
        } catch (RuntimeException e) {
            Aerodynamics.LOGGER.debug("Native rotor solve failed at {}", step.propeller.getBlockPos(), e);
            return false;
        } finally {
            PhysicsLod.record(owner,started);
        }
        if (budget == null) return false;
        var linear = new Vector3d(budget.ix(), budget.iy(), budget.iz());
        var angular = new Vector3d(budget.ax(), budget.ay(), budget.az());
        if (!linear.isFinite() || !angular.isFinite()) return false;
        group.getForceTotal().applyLinearAndAngularImpulse(linear, angular);
        group.recordPointForce(point, linear);
        step.applied = true;
        return true;
    }

    static double assembledRate(BlockEntityPropeller propeller) {
        var speed = number(FlapCompatibility.call(propeller, "getClampedRotationRate"));
        return Math.toRadians(speed) * 20;
    }

    private static ImpulseBudget solve(BlockEntityPropeller propeller, AeroControllerBlockEntity controller, ServerSubLevel sub, double dt,
                                       Vector3dc nativeVelocity, Vector3dc nativeOmega, Vector3dc oldImpulse,aerocore.AeroMode mode) {
        var direction = propeller.getBlockDirection();
        var normal = direction.getNormal();
        var facing = new Vector3d(normal.getX(), normal.getY(), normal.getZ());
        var hub = vector(propeller.getBlockPos().getCenter());
        Object assembly = NativePropeller.assembly(propeller);
        var shaft = new Vector3d(facing);
        double speed;
        List<Blade> blades;
        Vector3d localAxis;
        ControlledContraptionEntity moving = null;
        if (assembly instanceof ControlledContraptionEntity c && c.getContraption() != null && c.isAlive()) {
            moving = c;
            speed = assembledRate(propeller);
            blades = bearing(propeller, c);
            var movedHub = c.toGlobalVector(new Vec3(.5, .5, .5), 1);
            hub = vector(movedHub);
            if (FlapCompatibility.field(propeller, "physicsTimer") instanceof Number
                    && FlapCompatibility.field(propeller, "thrustDirection") instanceof Vector3dc tilted) shaft.set(tilted);
            localAxis = NativePropeller.rotationAxis(c.getRotationAxis(), direction);
        } else if (propeller instanceof BlockEntity block) {
            var id = BuiltInRegistries.BLOCK.getKey(block.getBlockState().getBlock());
            if (!id.getNamespace().equals("aeronautics")) return null;
            blades = SMALL.getOrDefault(id.getPath(), List.of());
            speed = Math.toRadians(number(FlapCompatibility.field(propeller, "rotationSpeed"))) * 20;
            if (FlapCompatibility.field(propeller, "thrustDir") instanceof Vector3dc tilted) shaft.set(tilted);
            localAxis = new Vector3d(0, 1, 0);
        } else return null;
        if (blades.isEmpty() || !Double.isFinite(speed) || !shaft.isFinite() || shaft.lengthSquared() < .5) return null;
        var mass = PhysicsSnapshot.mass(sub, null);
        if (mass == null || !hub.isFinite()) return null;
        var worldHub = sub.logicalPose().transformPosition(new Vector3d(hub));
        var config = AeroConfig.INSTANCE;
        var air = Atmosphere.sample(sub.getLevel(), worldHub);
        double density = air.densityInGame(config.referenceDensity.get());
        var rates = rotation(moving, localAxis, shaft.normalize(), speed);
        var frame = rates.frame();
        if (moving == null) {
            double angle = number(FlapCompatibility.call(propeller, "getAngle"));
            if (!Double.isFinite(angle)) return null;
            frame.rotateY(Math.toRadians(angle));
        }
        var axis = rates.axis();
        shaft.set(axis).mul(Math.copySign(1, speed));
        double rate = Math.abs(speed);
        var velocity = sub.logicalPose().transformNormalInverse(new Vector3d(nativeVelocity));
        var bodySpin = sub.logicalPose().transformNormalInverse(new Vector3d(nativeOmega));
        if (!velocity.isFinite() || !bodySpin.isFinite() || !Double.isFinite(density)) return null;
        var cg = new Vector3d(mass.x(), mass.y(), mass.z());
        var rotorSpin = new Vector3d(axis).mul(rate);
        var spin = new Vector3d(bodySpin).add(rotorSpin);
        double thrustSign = Math.signum(oldImpulse.dot(shaft));
        if (thrustSign == 0) thrustSign = -Math.signum(propeller.getThrust());
        double collective = BearingCollective.read(propeller);
        double sound = air.soundSpeed();
        var settings = PhysicsSnapshot.settings().withMode(mode, air.temperature(), air.pressureRatio());
        var ambient = new AeroCore.Flow(velocity.x, velocity.y, velocity.z, density, sound);
        var load = new WingSurface.Load(0, 0, 0, 0, 0, 0, 0, 0, false);
        var segmentCount = Math.min(64, blades.size());
        int segmentBudget=64/segmentCount;
        var aoaSum = new double[segmentCount];
        var speedSum = new double[segmentCount];
        var loadSum = new double[segmentCount];
        int samples = settings.simple()?1:Math.min(2,DynamicSampling.azimuthSamples(rate,dt));
        for (int sample = 0; sample < samples; sample++) {
            double time = ((sample + .5) / samples - 1) * dt;
            var phase = new Quaterniond().rotationAxis(time * rate, axis.x, axis.y, axis.z).mul(frame);
            for (int segment = 0; segment < segmentCount; segment++) {
                int first=segment*blades.size()/segmentCount,end=(segment+1)*blades.size()/segmentCount;
                int bladeIndex=(first+end-1)/2;
                var blade = blades.get(bladeIndex);
                var template = blade.surface();
                var radial = phase.transform(new Vector3d(template.x(), template.y(), template.z()));
                var span = phase.transform(new Vector3d(template.spanX(), template.spanY(), template.spanZ()));
                var chord = phase.transform(new Vector3d(template.forwardX(), template.forwardY(), template.forwardZ()));
                var centre = new Vector3d(hub).add(radial);
                var bladeNormal = moving == null ? shaft
                    : phase.transform(new Vector3d(template.nx(), template.ny(), template.nz()));
                double pitch = moving == null ? bladeInstallation(blade.pitch(), thrustSign, collective,
                    chord.dot(new Vector3d(axis).cross(radial))) : 0;
                var placement = template.withPlacement(centre.x, centre.y, centre.z, chord.x, chord.y, chord.z,
                    bladeNormal.x, bladeNormal.y, bladeNormal.z, span.x, span.y, span.z);
                var surface = moving == null ? placement.withInstallation(pitch, 0) : RotorWingPlan.installed(placement, collective);
                var extra = new Vector3d(bodySpin).cross(new Vector3d(centre).sub(cg))
                    .add(new Vector3d(rotorSpin).cross(radial));
                var rotor = new FlightSnapshot.Rotor(point(hub), point(axis), rate, 1, blade.count());
                var wing = new FlightSnapshot.Wing(surface, extra.x, extra.y, extra.z, blade.domain(),
                    Double.POSITIVE_INFINITY, spin.x, spin.y, spin.z, true).withRotor(rotor);
                var flow = new AeroCore.Flow(ambient.vx() + extra.x, ambient.vy() + extra.y,
                    ambient.vz() + extra.z, density, sound);
                var localLoad = RotorAerodynamics.solve(wing,blade.domain(),flow,mass,settings,List.of(),segmentBudget);
                load = RotorAerodynamics.add(load, localLoad, (end-first)/(double)samples);
                if (sample == samples - 1) {
                    double chordSpeed = flow.vx()*surface.forwardX() + flow.vy()*surface.forwardY() + flow.vz()*surface.forwardZ();
                    double normalSpeed = flow.vx()*surface.nx() + flow.vy()*surface.ny() + flow.vz()*surface.nz();
                    double localSpeed = Math.sqrt(flow.vx()*flow.vx()+flow.vy()*flow.vy()+flow.vz()*flow.vz());
                    aoaSum[segment] = Math.atan2(normalSpeed, Math.max(1e-6, Math.abs(chordSpeed))) + Math.toRadians(pitch);
                    speedSum[segment] = localSpeed;
                    loadSum[segment] = Math.sqrt(localLoad.fx()*localLoad.fx()+localLoad.fy()*localLoad.fy()+localLoad.fz()*localLoad.fz());
                }
            }
        }
        if (propeller instanceof BlockEntity) synchronized (NativeRotorForces.class) {
            var reference = REFERENCES.get(propeller);
            if (reference != null) {
                var audioLoads = new ArrayList<BladeAudio>(segmentCount);
                for (int index = 0; index < segmentCount; index++)
                    audioLoads.add(new BladeAudio(aoaSum[index], speedSum[index], loadSum[index]));
                REFERENCES.put(propeller, new Reference(reference.bladeCount(), reference.radius(), reference.rpm(),
                    reference.phase(), System.nanoTime(), audioLoads));
            }
        }
        var force = new Vector3d(load.fx(), load.fy(), load.fz());
        // The aerodynamic thrust still acts at the hub. Shaft reaction is handled by the kinematic model.
        var moment = new Vector3d(hub).sub(cg).cross(force);
        var result = new AeroCore.Result(force.x, force.y, force.z, moment.x, moment.y, moment.z,
            0, 0, 0, 0, 0, 0, false, 0, 0, 0, 0, 0);
        return ImpulseBudget.apply(result, mass, dt, config.forceScale.get() * Math.clamp(controller.aeroIntensity(), .1, 10),
            config.accelerationLimit.get(), config.angularAccelerationLimit.get());
    }

    private record Rotation(Vector3d axis, Quaterniond frame) {}

    static double bladeInstallation(double stockPitch, double thrustSign, double collective, double tangentialAlignment) {
        return (Math.copySign(stockPitch, thrustSign == 0 ? 1 : thrustSign) + collective) * Math.signum(tangentialAlignment);
    }

    private static Rotation rotation(ControlledContraptionEntity moving, Vector3dc localAxis, Vector3d shaft,
                                     double speed) {
        if (moving == null) {
            var frame = new Quaterniond().rotationTo(0, 1, 0, shaft.x, shaft.y, shaft.z);
            return new Rotation(new Vector3d(shaft).mul(Math.copySign(1, speed)), frame);
        }
        var x = vector(moving.applyRotation(new Vec3(1, 0, 0), 1));
        var y = vector(moving.applyRotation(new Vec3(0, 1, 0), 1));
        var z = vector(moving.applyRotation(new Vec3(0, 0, 1), 1));
        var frame = new Quaterniond().setFromNormalized(new org.joml.Matrix3d(x, y, z));
        var measured = frame.transform(new Vector3d(localAxis)).normalize();

        return new Rotation(measured.mul(Math.copySign(1, speed)), frame);
    }

    private static synchronized List<Blade> bearing(BlockEntityPropeller propeller, ControlledContraptionEntity entity) {
        var plan = RotorWingPlan.of(propeller, entity);
        return SOLVER_BLADES.computeIfAbsent(plan, key -> key.blades.stream().map(blade -> {
            var surface = blade.surface();
            return new Blade(surface, WingAerodynamics.compileUncut(surface, blade.hubOffset(), false, true), blade.bladeCount(), 0);
        }).toList());
    }
    private static List<Blade> small(int count, int rootPixels, int tipPixels, int chordPixels) {
        var blades = new ArrayList<Blade>();
        double spanWidth = (tipPixels - rootPixels) / 16.0;
        double radius = (tipPixels + rootPixels) / 32.0;
        var axis = new Vector3d(0, 1, 0);
        for (int i = 0; i < count; i++) {
            double azimuth = 2 * Math.PI * i / count;
            var span = new Vector3d(Math.cos(azimuth), 0, Math.sin(azimuth));
            blades.add(blade(new Vector3d(span).mul(radius), axis.cross(span, new Vector3d()), span, axis,
                WingPlanform.rectangle(chordPixels / 16.0, spanWidth), count, 22.5));
        }
        return List.copyOf(blades);
    }

    private static Blade blade(Vector3dc centre, Vector3dc chord, Vector3dc span, Vector3dc normal,
                               WingPlanform shape, int count, double pitch) {
        var surface = new WingSurface(centre.x(), centre.y(), centre.z(), chord.x(), chord.y(), chord.z(),
            span.x(), span.y(), span.z(), normal.x(), normal.y(), normal.z(), WingProfile.LOW_SPEED, shape, .1)
            .withSymmetric(true);
        return new Blade(surface, WingAerodynamics.compileUncut(surface,0,false,true), count, pitch);
    }

    private static double number(Object value) { return value instanceof Number n ? n.doubleValue() : Double.NaN; }
    private static Vector3d vector(Vec3 v) { return new Vector3d(v.x, v.y, v.z); }
    private static Point point(Vector3dc v) { return new Point(v.x(), v.y(), v.z()); }
}
