// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;

final class PitchControllerBlockEntity extends KineticBlockEntity implements net.minecraft.world.MenuProvider {
    private static final Map<BlockEntityPropeller, WeakReference<PitchControllerBlockEntity>> AUTOMATIC =
        Collections.synchronizedMap(new WeakHashMap<>());
    private float angle;
    private double manualPitch;
    private double maximumPitch = 30;
    private boolean redstoneControl;
    private boolean reverse;
    private boolean automaticFeather;
    private volatile int linkSignal;
    private com.simibubi.create.content.redstone.link.LinkBehaviour link;
    private com.simibubi.create.content.redstone.link.LinkBehaviour reverseLink;
    private com.simibubi.create.content.redstone.link.LinkBehaviour resetLink;
    private BlockPos boundBearing;
    private UUID boundBearingId;
    private UUID bindingId;
    private WeakReference<BlockEntityPropeller> automaticBearing;
    private int reverseSignal;
    private int resetSignal;
    private boolean syncingFrequencies;
    private boolean frequencySyncPending = true;
    private boolean controllerInitialized;
    private final net.minecraft.world.SimpleContainer frequencies=new net.minecraft.world.SimpleContainer(6){
        @Override public void setChanged(){super.setChanged();PitchControllerBlockEntity.this.frequencyChanged();}
    };

    PitchControllerBlockEntity(BlockPos position, BlockState state) {
        super(Aerodynamics.PITCH_CONTROLLER_BE.get(), position, state);
    }

    @Override
    public void addBehaviours(java.util.List<com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour> behaviours) {
        link = com.simibubi.create.content.redstone.link.LinkBehaviour.receiver(this,
            frequencyPair(0), this::setLinkSignal);
        reverseLink = com.simibubi.create.content.redstone.link.LinkBehaviour.receiver(this,
            frequencyPair(1), this::setReverseSignal);
        resetLink = com.simibubi.create.content.redstone.link.LinkBehaviour.receiver(this,
            frequencyPair(2), this::setResetSignal);
        behaviours.add(link);
        behaviours.add(reverseLink);
        behaviours.add(resetLink);
    }

    @Override
    public void initialize() {
        super.initialize();
        controllerInitialized=true;
        if (level instanceof ServerLevel) bindingId();
        updateBinding(null, boundBearing, null, boundBearingId);
        frequencyChanged();
    }

    private org.apache.commons.lang3.tuple.Pair<com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform,
            com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform> frequencyPair(int row){
        return org.apache.commons.lang3.tuple.Pair.of(frequencySlot(true,row),frequencySlot(false,row));
    }

    private com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform.Dual frequencySlot(boolean first,int row) {
        return new com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform.Dual(first) {
            @Override public net.minecraft.world.phys.Vec3 getLocalOffset(net.minecraft.world.level.LevelAccessor level,
                    BlockPos pos, BlockState state) {
                return new net.minecraft.world.phys.Vec3(first ? .25 : .75, .82-row*.18, .5);
            }
            @Override public void rotate(net.minecraft.world.level.LevelAccessor level, BlockPos pos, BlockState state,
                    com.mojang.blaze3d.vertex.PoseStack pose) {}
        };
    }

    private void setLinkSignal(int signal) {
        linkSignal = Math.clamp(signal, 0, 15);
        if (controllerInitialized) setChanged();
    }

    private void setReverseSignal(int signal) {
        int next = Math.clamp(signal, 0, 15);
        if (next > 0 && reverseSignal == 0 && redstoneControl) toggleReverse();
        reverseSignal = next;
    }

    private void setResetSignal(int signal) {
        int next = Math.clamp(signal, 0, 15);
        if (next > 0 && resetSignal == 0 && redstoneControl) resetPitch();
        resetSignal = next;
    }

    net.minecraft.world.item.ItemStack frequencyStack(boolean first) {
        return frequencies.getItem(first?0:1).copy();
    }

    void bindFrequency(boolean first, net.minecraft.world.item.ItemStack stack) {
        frequencies.setItem(first?0:1,stack.copy());
    }

    net.minecraft.world.Container frequencyInventory(){return frequencies;}
    private void frequencyChanged(){
        if(!controllerInitialized||frequencies==null||link==null||reverseLink==null||resetLink==null){
            frequencySyncPending=true;
            return;
        }
        if(syncingFrequencies)return;
        syncingFrequencies=true;
        try{
            link.setFrequency(true,frequencies.getItem(0));link.setFrequency(false,frequencies.getItem(1));
            reverseLink.setFrequency(true,frequencies.getItem(2));reverseLink.setFrequency(false,frequencies.getItem(3));
            resetLink.setFrequency(true,frequencies.getItem(4));resetLink.setFrequency(false,frequencies.getItem(5));
            frequencySyncPending=false;
            setChanged();
        }finally{syncingFrequencies=false;}
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null) return;
        if(frequencySyncPending)frequencyChanged();
        if (level.isClientSide) angle = (angle + degreesPerTick(getSpeed())) % 360;
        else if (level instanceof ServerLevel server) {
            var propeller = findBearing(server, this);
            if (boundBearing != null && propeller instanceof BlockEntity bearing) {
                if (!PitchControllerBindings.canBind(server, bearing, this)) {
                    setBoundBearing(null, null);
                    setChanged();
                    return;
                }
                if (boundBearingId == null || !boundBearing.equals(bearing.getBlockPos())
                        || !bindingId().equals(PitchControllerBindings.reservation(server, bearing)))
                    bindBearing(bearing.getBlockPos(), PitchControllerBindings.identity(bearing, true));
            }
            if (activeController(propeller) == this) {
                BearingCollective.drive(propeller, effectivePitch(bearingSpeed(propeller)));
            }
        }
    }

    static float degreesPerTick(float rpm) { return rpm * .3f; }

    static double pitchForSignal(int signal) {
        return Math.clamp(signal,0,15)/15.0;
    }

    static boolean hasBearingConnection(Level level, PitchControllerBlockEntity controller) {
        return findBearing(level, controller) != null;
    }

    static BlockEntityPropeller findBearing(Level level, PitchControllerBlockEntity controller) {
        if (level == null || controller == null || controller.isRemoved()) return null;
        if (controller.boundBearing != null) {
            var id = controller.boundBearingId;
            if (level instanceof ServerLevel server && id != null) {
                var resolved = PitchControllerBindings.resolve(server, id);
                if (resolved != null) return resolved;
            }
            var entity = level.hasChunkAt(controller.boundBearing) ? level.getBlockEntity(controller.boundBearing) : null;
            return entity != null && controller.matchesBinding(entity) ? PitchControllerBindings.bearing(entity) : null;
        }
        if (!controller.hasNetwork()) {
            var previous = controller.automaticBearing == null ? null : controller.automaticBearing.get();
            return findController(level, previous) == controller ? previous : null;
        }
        BlockEntityPropeller match = null;
        for (var member : controller.getOrCreateNetwork().members.keySet()) {
            if (member instanceof BlockEntityPropeller bearing && !member.isRemoved() && bearing.getLevel() == level) {
                if (match != null) return null;
                match = bearing;
            }
        }
        return match;
    }

    private static double bearingSpeed(BlockEntityPropeller bearing) {
        return bearing instanceof MechanicalBearingBlockEntity mechanical ? mechanical.getAngularSpeed() : 0;
    }

    private double effectivePitch(double bearingSpeed) {
        return effectivePitch(manualPitch, maximumPitch, redstoneControl, linkSignal, reverse, automaticFeather, bearingSpeed);
    }

    static double effectivePitch(double manual, double maximum, boolean redstone, int signal, boolean reverse,
                                 boolean autoFeather, double bearingSpeed) {
        double pitch = redstone ? pitchForSignal(signal) * maximum : manual;
        if (reverse) pitch = -pitch;
        if (autoFeather && Math.abs(bearingSpeed) > 6 && pitch < 0) pitch = 0;
        return Math.clamp(pitch, -maximum, maximum);
    }

    static PitchControllerBlockEntity findController(Level level, BlockEntityPropeller propeller) {
        if (level == null || !(propeller instanceof BlockEntity bearing)
                || bearing.getLevel() != level || bearing.isRemoved()) return null;
        if (level instanceof ServerLevel server) {
            var assigned = PitchControllerBindings.explicitOwner(server, bearing);
            if (assigned != null || PitchControllerBindings.reservation(server, bearing) != null) return assigned;
        }
        if (!(bearing instanceof KineticBlockEntity kinetic)) return null;
        if (!kinetic.hasNetwork()) return previousAutomatic(level, propeller);
        PitchControllerBlockEntity match = null;
        int bearings = 0;
        for (var member : kinetic.getOrCreateNetwork().members.keySet()) {
            if (member.getLevel() != level || member.isRemoved()) continue;
            if (member instanceof BlockEntityPropeller) bearings++;
            if (member instanceof PitchControllerBlockEntity pitch
                    && (pitch.boundBearing == null || level.isClientSide && pitch.boundBearing.equals(bearing.getBlockPos()))) {
                if (match != null) {
                    AUTOMATIC.remove(propeller);
                    return null;
                }
                match = pitch;
            }
        }
        if (bearings != 1) {
            AUTOMATIC.remove(propeller);
            return null;
        }
        if (match == null) return previousAutomatic(level, propeller);
        if (!level.isClientSide) {
            var previous = match.automaticBearing == null ? null : match.automaticBearing.get();
            if (previous != propeller) {
                match.forgetAutomaticBearing();
                match.automaticBearing = new WeakReference<>(propeller);
            }
            var remembered = AUTOMATIC.get(propeller);
            if (remembered == null || remembered.get() != match)
                AUTOMATIC.put(propeller, new WeakReference<>(match));
        }
        return match;
    }

    private static PitchControllerBlockEntity previousAutomatic(Level level, BlockEntityPropeller bearing) {
        var reference = AUTOMATIC.get(bearing);
        var previous = reference == null ? null : reference.get();
        if (previous == null || previous.isRemoved() || previous.level != level || previous.boundBearing != null
                || previous.hasNetwork()) return null;
        return previous;
    }

    private void forgetAutomaticBearing() {
        var old = automaticBearing == null ? null : automaticBearing.get();
        automaticBearing = null;
        if (old != null) AUTOMATIC.computeIfPresent(old, (bearing, ref) -> ref.get() == this ? null : ref);
    }

    BlockPos boundBearing() { return boundBearing; }

    boolean matchesBinding(BlockEntity entity) {
        return boundBearingId != null ? boundBearingId.equals(PitchControllerBindings.identity(entity, false))
            : entity.getBlockPos().equals(boundBearing);
    }

    UUID bindingId() {
        if (bindingId == null) {
            bindingId = UUID.randomUUID();
            setChanged();
        }
        return bindingId;
    }

    boolean bindBearing(BlockPos pos, UUID id) {
        if (level instanceof ServerLevel server) {
            var claims = PitchBearingClaims.get(server);
            if (id != null && !claims.claim(id, bindingId())) return false;
            if (pos == null) releaseReservation();
        }
        setBoundBearing(pos, id);
        setChanged();
        return true;
    }

    void releaseReservation() {
        if (bindingId != null && level instanceof ServerLevel server) PitchBearingClaims.get(server).release(bindingId);
    }

    private void setBoundBearing(BlockPos pos, java.util.UUID id) {
        BlockPos previous = boundBearing;
        var previousId = boundBearingId;
        boundBearing = pos == null ? null : pos.immutable();
        boundBearingId = pos == null ? null : id;
        if (pos != null) forgetAutomaticBearing();
        if (controllerInitialized) updateBinding(previous, boundBearing, previousId, boundBearingId);
    }

    private void updateBinding(BlockPos previous, BlockPos next, java.util.UUID previousId, java.util.UUID nextId) {
        if (level instanceof ServerLevel server) PitchControllerBindings.updateBinding(server, this, previous, next, previousId, nextId);
    }

    boolean canDrive(BlockEntityPropeller propeller) {
        if (!controllerInitialized || isRemoved() || !(propeller instanceof MechanicalBearingBlockEntity bearing)
                || !bearing.isRunning()) return false;
        var moving = NativePropeller.assembly(propeller);
        if (moving != null && moving.isStalled()) return false;
        int limit = com.simibubi.create.infrastructure.config.AllConfigs.server().kinetics.maxRotationSpeed.get();
        double angularSpeed = bearingSpeed(propeller);
        if (!withinSpeedLimit(getSpeed(), limit) || !withinSpeedLimit(bearing.getSpeed(), limit)
                || !Double.isFinite(angularSpeed) || Math.abs(angularSpeed) < .001) return false;
        return moving != null && !RotorWingPlan.of(propeller, moving).blades.isEmpty();
    }

    static boolean withinSpeedLimit(double rpm, double limit) {
        return Double.isFinite(rpm) && Math.abs(rpm) >= .001 && Math.abs(rpm) <= limit;
    }

    boolean outputAvailable() {
        return activeController(findBearing(level, this)) == this;
    }

    static PitchControllerBlockEntity activeController(BlockEntityPropeller bearing) {
        if (bearing == null) return null;
        var controller = findController(bearing.getLevel(), bearing);
        return controller != null && controller.canDrive(bearing) ? controller : null;
    }

    boolean selectedForBearing() { return findController(level, findBearing(level, this)) == this; }
    double appliedPitch() { return BearingCollective.read(findBearing(level, this)); }

    int bearingRpm() {
        return (int)Math.round(Math.abs(bearingSpeed(findBearing(level, this))) / .3);
    }

    /** This block is a terminal load on one shaft branch; it consumes exactly 1x stress. */
    @Override public float calculateStressApplied() {
        float impact = 1.0f;
        lastStressApplied = impact;
        return impact;
    }

    double manualPitch() { return manualPitch; }
    double maximumPitch() { return maximumPitch; }
    boolean redstoneControl() { return redstoneControl; }
    boolean reverse() { return reverse; }
    boolean automaticFeather(){return automaticFeather;}
    void adjustPitch(double delta) { setManualPitch(manualPitch + delta); }
    void setManualPitch(double value){manualPitch=Math.clamp(value,-maximumPitch,maximumPitch);settingsChanged();}
    void adjustMaximum(double delta) { maximumPitch = Math.clamp(maximumPitch + delta, 5, 45); manualPitch = Math.clamp(manualPitch, -maximumPitch, maximumPitch); settingsChanged(); }
    void toggleRedstoneControl() { redstoneControl = !redstoneControl; settingsChanged(); }
    void toggleReverse() { reverse = !reverse; settingsChanged(); }
    void toggleAutomaticFeather(){automaticFeather=!automaticFeather;settingsChanged();}
    void resetPitch() { manualPitch = 0; reverse = false; settingsChanged(); }

    private void settingsChanged() {
        setChanged();
    }

    private final net.minecraft.world.inventory.ContainerData menuData = new net.minecraft.world.inventory.ContainerData() {
        @Override public int get(int index) {
            return switch(index) {
                case 0 -> (int)Math.round(manualPitch * 10);
                case 1 -> (int)Math.round(maximumPitch * 10);
                case 2 -> redstoneControl ? 1 : 0;
                case 3 -> reverse ? 1 : 0;
                case 4 -> linkSignal;
                case 5 -> frequencyStack(true).isEmpty() ? 0 : net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(frequencyStack(true).getItem());
                case 6 -> frequencyStack(false).isEmpty() ? 0 : net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(frequencyStack(false).getItem());
                case 7 -> automaticFeather ? 1 : 0;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) {}
        @Override public int getCount() { return 8; }
    };

    net.minecraft.world.inventory.ContainerData menuData() { return menuData; }
    @Override public net.minecraft.network.chat.Component getDisplayName() { return net.minecraft.network.chat.Component.literal("螺旋桨桨距控制器"); }
    @Override public net.minecraft.world.inventory.AbstractContainerMenu createMenu(int id,
            net.minecraft.world.entity.player.Inventory inventory, net.minecraft.world.entity.player.Player player) {
        return new PitchControllerMenu(id, inventory, this);
    }

    static double collective(net.minecraft.world.level.Level level, org.joml.Vector3dc hub, org.joml.Vector3dc axis) {
        if (level == null) return 0;
        var shaft = BlockPos.containing(hub.x(), hub.y(), hub.z());
        var entity = level.getBlockEntity(shaft);
        if (entity instanceof dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller propeller)
            return BearingCollective.read(propeller);
        for (var direction : net.minecraft.core.Direction.values()) {
            var adjacent = level.getBlockEntity(shaft.relative(direction));
            if (adjacent instanceof dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller propeller)
                return BearingCollective.read(propeller);
        }
        return 0;
    }

    @Override
    public void invalidate() {
        forgetAutomaticBearing();
        updateBinding(boundBearing, null, boundBearingId, null);
        super.invalidate();
    }

    @Override
    public void remove() {
        forgetAutomaticBearing();
        updateBinding(boundBearing, null, boundBearingId, null);
        super.remove();
    }

    @Override
    protected void write(net.minecraft.nbt.CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putDouble("ManualPitch", manualPitch);
        tag.putDouble("MaximumPitch", maximumPitch);
        tag.putBoolean("RedstoneControl", redstoneControl);
        tag.putBoolean("ReversePitch", reverse);
        tag.putBoolean("AutomaticFeather",automaticFeather);
        net.minecraft.world.ContainerHelper.saveAllItems(tag,frequencies.getItems(),registries);
        tag.putInt("LinkSignal", linkSignal);
        if(boundBearing!=null)tag.putLong("BoundBearing",boundBearing.asLong());
        if(boundBearingId!=null)tag.putUUID("BoundBearingId",boundBearingId);
        if(bindingId!=null)tag.putUUID("PitchControllerId",bindingId);
    }

    @Override
    protected void read(net.minecraft.nbt.CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        manualPitch = tag.contains("ManualPitch") ? tag.getDouble("ManualPitch") : 0;
        maximumPitch = tag.contains("MaximumPitch") ? Math.clamp(tag.getDouble("MaximumPitch"), 5, 45) : 30;
        redstoneControl = tag.getBoolean("RedstoneControl");
        reverse = tag.getBoolean("ReversePitch");
        automaticFeather=tag.getBoolean("AutomaticFeather");
        net.minecraft.world.ContainerHelper.loadAllItems(tag,frequencies.getItems(),registries);
        linkSignal = Math.clamp(tag.getInt("LinkSignal"), 0, 15);
        if (tag.hasUUID("PitchControllerId")) bindingId = tag.getUUID("PitchControllerId");
        setBoundBearing(tag.contains("BoundBearing") ? BlockPos.of(tag.getLong("BoundBearing")) : null,
            tag.hasUUID("BoundBearingId") ? tag.getUUID("BoundBearingId") : null);
        manualPitch = Math.clamp(manualPitch, -maximumPitch, maximumPitch);
        frequencyChanged();
    }

    float angle(float partialTick) {
        return angle + degreesPerTick(getSpeed()) * partialTick;
    }
}
