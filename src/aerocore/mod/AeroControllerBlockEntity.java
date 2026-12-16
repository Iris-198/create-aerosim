// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingProfile;
import aerocore.ctrl.ControllerLogic;
import aerocore.skin.FitStyle;
import aerocore.skin.Mesh;
import aerocore.skin.SkinCodec;
import aerocore.skin.SkinSdf;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

public class AeroControllerBlockEntity extends BlockEntity implements MenuProvider {
   private static final String TAG_STATE = "State";
   private static final String TAG_SKIN = "Skin";
   private static final String TAG_FITS = "Fits";
   private static final String TAG_STALE = "Stales";
   private static final String TAG_HUD = "Hud";
   private final ControllerLogic logic = new ControllerLogic();
   private byte[] skinData;
   private SkinSdf skinSdf;
   private boolean hudEnabled = true;
   private int overlayColor = 1077460180;
   private int edgeColor = -789198502;
   private boolean centersVisible = true;
   private boolean edgesVisible = true;
   private boolean axesVisible = true;
   private boolean forcesVisible = true;
   private int rebuildLimit = 5;
   private int axisUp = 1;
   private boolean leftHanded;
   private volatile double aeroIntensity = 1.0;
   private boolean restoreActive;
   private boolean aircraftActive;
   private static final Set<AeroControllerBlockEntity> RESTORE_QUEUE = Collections.newSetFromMap(new WeakHashMap<>());
   private FitStyle fitStyle = FitStyle.BLENDED;
   private SailMode sailMode = SailMode.AERODYNAMICS;
   private volatile aerocore.AeroMode aeroMode=aerocore.AeroMode.SIMULATION;
   private volatile boolean passiveNativePropellers = true;
   private volatile RotorReactionMode rotorReaction = RotorReactionMode.OFF;
   private boolean integratedFlaps = true;
   private WingProfile wingProfile = WingProfile.LAMINAR;
   private final WingSettings wingSettings = new WingSettings();
   private final java.util.Map<UUID,WingSettings> childWings=new java.util.HashMap<>();
   private WingDirectory wingDirectory=new WingDirectory();
   public WingDirectory wingDirectory(){if(wingDirectory==null)wingDirectory=new WingDirectory();return wingDirectory;}
   private int cachedPanels;
   private int cachedBlocks;
   /** Controller-wide independent-skin policy shared by every island in the assembly. */
   private int maxIndependentSkins=32;
   private int childResolution=25;
   static final int[] CHILD_RESOLUTIONS={12,16,20,25,32,40,50,64,80,100,125,150,200};
   private final ContainerData data = new ContainerData() {
      public int get(int index) {
         return switch (index) {
            case 0 -> AeroControllerBlockEntity.this.logic.state().ordinal();
            case 1 -> AeroControllerBlockEntity.this.hudEnabled ? 1 : 0;
            case 2 -> ((Direction)AeroControllerBlockEntity.this.getBlockState().getValue(AeroControllerBlock.FACING)).get2DDataValue();
            case 3 -> {
               AeroRegistry.ShipAero ship = AeroControllerBlockEntity.this.registeredShip();
               yield ship == null ? AeroControllerBlockEntity.this.cachedPanels : RigidIslands.totalPanels(ship);
            }
            case 4 -> AeroControllerBlockEntity.this.cachedBlocks;
            case 5 -> {
               AeroRegistry.ShipAero ship = AeroControllerBlockEntity.this.registeredShip();
               yield ship != null && ship.previewEnabled ? 1 : 0;
            }
            case 6 -> AeroControllerBlockEntity.this.overlayColor >>> 16 & 0xFF;
            case 7 -> AeroControllerBlockEntity.this.overlayColor >>> 8 & 0xFF;
            case 8 -> AeroControllerBlockEntity.this.overlayColor & 0xFF;
            case 9 -> AeroControllerBlockEntity.this.overlayColor >>> 24 & 0xFF;
            case 10 -> AeroControllerBlockEntity.this.fitStyle.ordinal();
            case 11 -> AeroControllerBlockEntity.this.sailMode.ordinal();
            case 12 -> AeroControllerBlockEntity.this.wingProfile.ordinal();
            case 13 -> AeroControllerBlockEntity.this.centersVisible ? 1 : 0;
            case 14 -> AeroControllerBlockEntity.this.edgesVisible ? 1 : 0;
            case 15 -> AeroControllerBlockEntity.this.edgeColor >>> 16 & 0xFF;
            case 16 -> AeroControllerBlockEntity.this.edgeColor >>> 8 & 0xFF;
            case 17 -> AeroControllerBlockEntity.this.edgeColor & 0xFF;
            case 18 -> AeroControllerBlockEntity.this.edgeColor >>> 24 & 0xFF;
            case 19 -> AeroControllerBlockEntity.this.rebuildLimit;
            case 20 -> AeroControllerBlockEntity.this.axesVisible ? 1 : 0;
            case 21 -> AeroControllerBlockEntity.this.forcesVisible ? 1 : 0;
            case 22 -> AeroControllerBlockEntity.this.axisUp < 0 ? 1 : 0;
            case 23 -> AeroControllerBlockEntity.this.leftHanded ? 1 : 0;
            case 24 -> (int)Math.round(AeroControllerBlockEntity.this.aeroIntensity * 100.0);
            default -> 0;
         };
      }

      public void set(int index, int value) {
      }

      public int getCount() {
         return 25;
      }
   };

   public WingSettings wingSettings() {
      return this.wingSettings;
   }

   public int maxIndependentSkins(){return this.maxIndependentSkins>0?this.maxIndependentSkins:32;}
   public void adjustMaxIndependentSkins(int direction){this.maxIndependentSkins=Math.clamp(maxIndependentSkins()+Integer.signum(direction),1,128);this.settingsChanged();}
   public double childSpacing(){return childResolution()/100.0;}
   public int childResolution(){return this.childResolution>0?this.childResolution:25;}
   public void adjustChildResolution(int direction){int at=0;for(int i=0;i<CHILD_RESOLUTIONS.length;i++)if(CHILD_RESOLUTIONS[i]==childResolution()){at=i;break;}this.childResolution=CHILD_RESOLUTIONS[Math.clamp(at+Integer.signum(direction),0,CHILD_RESOLUTIONS.length-1)];this.settingsChanged();}
   static int nearestChildResolution(int value){int best=25;long error=Long.MAX_VALUE;for(int candidate:CHILD_RESOLUTIONS){long delta=Math.abs((long)value-candidate);if(delta<error){error=delta;best=candidate;}}return best;}
   public aerocore.skin.FitStyle fitStyle() {
      return this.fitStyle == null ? aerocore.skin.FitStyle.BLENDED : this.fitStyle;
   }
   public SailMode sailMode() {return sailMode==null?SailMode.AERODYNAMICS:sailMode;}
   public void cycleCompatibility(){sailMode=sailMode()==SailMode.COMPATIBLE?SailMode.AERODYNAMICS:SailMode.COMPATIBLE;settingsChanged();}
   public aerocore.AeroMode aeroMode(){return aeroMode==null?aerocore.AeroMode.SIMULATION:aeroMode;}
   public boolean passiveNativePropellers(){return passiveNativePropellers;}
   public void togglePassiveNativePropellers(){passiveNativePropellers=!passiveNativePropellers;settingsChanged();}
   RotorReactionMode rotorReaction() { return rotorReaction; }
   void cycleRotorReaction() { rotorReaction = rotorReaction.next(); setChanged(); }
   public int controlStatus(){
      AeroRegistry.ShipAero ship=registeredShip();
      if(ship==null)return 0;
      if(ship.fitRequested||ship.rebuildPending)return 3;
      if(logic.state()!=ControllerLogic.State.ACTIVE)return 1;
      var sub=Sable.HELPER.getContaining(this);
      if(!(sub instanceof ServerSubLevel serverSub))return 0;
      var ownerId=BodyConstraints.activeOwner(serverSub);
      var owner=ownerId==null?null:AeroRegistry.peek(ownerId);
      return owner!=null&&owner.controller==this?2:4;
   }
   public boolean integratedFlaps() { return integratedFlaps; }
   public void toggleIntegratedFlaps() { integratedFlaps = !integratedFlaps; settingsChanged(); }
   public aerocore.WingProfile wingProfile() { return this.wingProfile; }
   public net.minecraft.core.Direction forward() { var state=getBlockState();return state==null?net.minecraft.core.Direction.EAST:state.getValue(AeroControllerBlock.FACING); }

   public WingSettings childWings(UUID id){return childWings.computeIfAbsent(id,k->new WingSettings());}


   public AeroControllerBlockEntity(BlockPos pos, BlockState state) {
      super((BlockEntityType)Aerodynamics.AERO_CONTROLLER_BE.get(), pos, state);
   }

   public ControllerLogic logic() {
      return this.logic;
   }

   public byte[] skinData() {
      return this.skinData;
   }

   public SkinSdf skinSdf() {
      return this.skinSdf;
   }

   private AeroRegistry.ShipAero registeredShip() {
      if (!(Sable.HELPER.getContaining(this) instanceof ServerSubLevel serverSub)) {
         return null;
      } else {
         AeroRegistry.ShipAero ship = AeroRegistry.peek(serverSub.getUniqueId());
         return ship != null && ship.controller == this ? ship : null;
      }
   }

   public void togglePreview() {
      AeroRegistry.ShipAero ship = this.registeredShip();
      if (ship != null && ship.skinBlob != null) {
         ship.previewEnabled = !ship.previewEnabled;
      }

      this.setChanged();
   }

   public ContainerData menuData() {
      return this.data;
   }

   public boolean hudEnabled() {
      return this.hudEnabled;
   }

   public int overlayColor() {
      return this.overlayColor;
   }

   public int edgeColor() {
      return this.edgeColor;
   }

   public boolean centersVisible() {
      return this.centersVisible;
   }

   public boolean edgesVisible() {
      return this.edgesVisible;
   }

   public void toggleCenters() {
      this.centersVisible = !this.centersVisible;
      this.setChanged();
   }

   public void toggleEdges() {
      this.edgesVisible = !this.edgesVisible;
      this.setChanged();
   }

   public void setEdgeColor(int color) {
      this.edgeColor = color;
      this.setChanged();
   }

   public boolean axesVisible() {
      return this.axesVisible;
   }

   public boolean forcesVisible() {
      return this.forcesVisible;
   }

   public void toggleAxes() {
      this.axesVisible = !this.axesVisible;
      this.setChanged();
   }

   public void toggleForces() {
      this.forcesVisible = !this.forcesVisible;
      this.setChanged();
   }

   public int axisUp() {
      return this.axisUp;
   }

   public void flipAxisUp() {
      this.axisUp = -this.axisUp;
      this.setChanged();
   }

   public boolean leftHanded() {
      return this.leftHanded;
   }

   public void flipHandedness() {
      this.leftHanded = !this.leftHanded;
      this.setChanged();
   }

   public int rebuildLimit() {
      return this.rebuildLimit;
   }

   public void adjustRebuildLimit(int delta) {
      this.rebuildLimit = Math.max(2, Math.min(30, this.rebuildLimit + delta));
      this.setChanged();
   }

   public double aeroIntensity() {
      return this.aeroIntensity;
   }

   public void adjustAeroIntensity(int delta) {
      this.setAeroIntensity(this.aeroIntensity + (double)delta * 0.1);
   }

   public void resetAeroIntensity() {
      this.setAeroIntensity(1.0);
   }

   private static double validIntensity(double v) {
      return Double.isFinite(v) ? Math.max(0.1, Math.min(10.0, (double)Math.round(v * 10.0) / 10.0)) : 1.0;
   }

   private void setAeroIntensity(double value) {
      double next = validIntensity(value);
      if (next != this.aeroIntensity) {
         AeroRegistry.ShipAero ship = this.registeredShip();
         if (ship != null) {
            synchronized (ship) {
               this.aeroIntensity = next;
               ship.definitionEpoch++;
               ship.clearPhysics(null);
            }
         } else {
            this.aeroIntensity = next;
         }

         this.setChanged();
      }
   }

   public static AeroRegistry.ShipAero findShip(UUID id) {
      return id == null ? null : AeroRegistry.peek(id);
   }

   public void setOverlayColor(int color) {
      this.overlayColor = color;
      this.setChanged();
   }

   public void cycleFitStyle() {
      this.fitStyle = FitStyle.from(this.fitStyle.ordinal() + 1);
      this.settingsChanged();
   }

   public void cycleSailMode() {
      this.sailMode=SailMode.from(sailMode().ordinal()+1);
      this.settingsChanged();
   }

   public void cycleAeroMode() {
      this.aeroMode=aeroMode()==aerocore.AeroMode.SIMPLE?aerocore.AeroMode.SIMULATION:aerocore.AeroMode.SIMPLE;
      var ship=registeredShip();if(ship!=null){var members=new java.util.ArrayList<AeroRegistry.ShipAero>();members.add(ship);if(ship.assembly!=null)for(var id:ship.assembly.members()){var child=AeroRegistry.peek(id);if(child!=null&&child!=ship)members.add(child);}for(var member:members)synchronized(member){member.definitionEpoch++;member.clearPhysics(null);member.unsteady.clear();member.assemblyWings=java.util.Map.of();}}
      this.settingsChanged();
   }

   public void cycleWingProfile() {
      this.wingProfile = WingProfile.from(this.wingProfile.ordinal() + 1);
      this.settingsChanged();
   }

   private void settingsChanged() {
      AeroRegistry.ShipAero ship = this.registeredShip();
      if (ship != null && (ship.logic.aeroEnabled()||ship.fitRequested)) {
         AeroEvents.scheduleRebuild(ship);
      }

      this.setChanged();
   }

   public Component getDisplayName() {
      return Component.literal("空气动力学控制器");
   }

   public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
      return new AeroControllerMenu(containerId, inventory, this);
   }

   public String toggleAero(Player player) {
      if (this.logic.state() == ControllerLogic.State.ACTIVE || this.registeredShip()!=null&&this.registeredShip().fitRequested) {
         AeroRegistry.ShipAero ship = this.registeredShip();
         if (ship != null) {
            ship.clearSkin();
         }

         this.logic.deactivate();BodyConstraints.controllersChanged();
         this.setChanged();
         syncAircraft();
         return "§7气动已关闭";
      } else {
         AeroRegistry.ShipAero retry = this.registeredShip();
         if (retry != null) {
            retry.rebuildHistory.clear();
            retry.lastValidPosition = null;
         }

         return this.activate(player);
      }
   }

   public void toggleHud() {
      this.hudEnabled = !this.hudEnabled;
      AeroRegistry.ShipAero ship = this.registeredShip();
      if (ship != null) {
         ship.hudEnabled = this.hudEnabled;
      }

      this.setChanged();
   }

   public void setForward(Direction direction) {
      Direction target = direction.getAxis().isHorizontal() ? direction : (Direction)this.getBlockState().getValue(AeroControllerBlock.FACING);

      try {
         if (this.level != null) {
            SubLevel sub = Sable.HELPER.getContaining(this);
            BlockState next = (BlockState)this.getBlockState().setValue(AeroControllerBlock.FACING, target);
            if (sub instanceof ServerSubLevel serverSub) {
               ServerLevelPlot plot = serverSub.getPlot();
               plot.getEmbeddedLevelAccessor().setBlock(this.worldPosition.subtract(plot.getCenterBlock()), next, 3, 512);
            } else {
               this.level.setBlock(this.worldPosition, next, 3);
            }

            if (!this.level.getBlockState(this.worldPosition).equals(next)) {
               throw new IllegalStateException("controller facing was not stored in plot");
            }

            this.setBlockState(next);
         }
      } catch (RuntimeException var7) {
         Aerodynamics.LOGGER.warn("setForward: block update failed", var7);
         throw var7;
      }

      Direction old = (Direction)this.getBlockState().getValue(AeroControllerBlock.FACING);
      this.applyForward(target);
      this.setChanged();
   }

   private void applyForward(Direction direction) {
      if (Sable.HELPER.getContaining(this) instanceof ServerSubLevel serverSub) {
         AeroRegistry.ShipAero ship = AeroRegistry.peek(serverSub.getUniqueId());
         if (ship != null && ship.controller == this) {
            ship.forwardX = (double)direction.getStepX();
            ship.forwardZ = (double)direction.getStepZ();
         }
      }
   }

   public String activate(Player player) {
      if(!(Sable.HELPER.getContaining(this) instanceof ServerSubLevel sub))return "§c控制器必须装在已装配物理体上";
      this.restoreActive=false;RESTORE_QUEUE.remove(this);
      RigidIslands.request(this,sub);this.setChanged();return "§b已排队异步拟合，完成前继续使用原蒙皮";
   }
   void publish(AeroRegistry.ShipAero ship,ShipFitter.Fitted fitted) {
      skinData=fitted.blob();skinSdf=ship.fittedHull;
      if(skinSdf!=null){logic.setSkin(skinSdf);double[] b=skinSdf.bounds();logic.setShipBounds(b[0],b[1],b[2],b[3],b[4],b[5]);}
      logic.activate();cachedPanels=ship.panels;cachedBlocks=ship.blockCount;setChanged();
      syncAircraft();
   }

   boolean aircraftActive() {
      return aircraftActive;
   }

   private void syncAircraft() {
      if (!(level instanceof ServerLevel server)) return;
      boolean active = logic.aeroEnabled();
      if (aircraftActive == active) return;
      aircraftActive = active;
      if (Sable.HELPER.getContaining(this) instanceof ServerSubLevel sub) {
         var packet = getUpdatePacket();
         for (UUID id : sub.getTrackingPlayers()) {
            var player = server.getServer().getPlayerList().getPlayer(id);
            if (player != null) player.connection.send(packet);
         }
      } else {
         var state = getBlockState();
         server.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
      }
   }

   @Override
   public CompoundTag getUpdateTag(Provider registries) {
      var tag = new CompoundTag();
      tag.putBoolean("AircraftActive", aircraftActive);
      return tag;
   }

   @Override
   public ClientboundBlockEntityDataPacket getUpdatePacket() {
      return ClientboundBlockEntityDataPacket.create(this);
   }

   @Override
   public void handleUpdateTag(CompoundTag tag, Provider registries) {
      aircraftActive = tag.getBoolean("AircraftActive");
   }

   @Override
   public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet, Provider registries) {
      handleUpdateTag(packet.getTag(), registries);
   }
   private String unavailable(ServerSubLevel sub, Player player, String detail) {
      String message = "§c气动不可用 · " + detail;
      if (player == null) {
         Vector3d position = sub.logicalPose().position();

         for (ServerPlayer nearby : sub.getLevel().players()) {
            if (nearby.distanceToSqr(position.x(), position.y(), position.z()) <= 4096.0) {
               nearby.displayClientMessage(Component.literal(message), false);
            }
         }
      }

      return message;
   }
   void updateAssemblySkin(byte[] blob) {
      if(blob==null)return;Mesh mesh=SkinCodec.decode(blob);
      if(mesh.tCount>0){this.skinSdf=new SkinSdf(mesh);this.logic.setSkin(this.skinSdf);}
   }
   void notifyUnavailable(String reason) {
      if(Sable.HELPER.getContaining(this) instanceof ServerSubLevel sub)unavailable(sub,null,reason);
   }

   public void onRemoved() {
      RESTORE_QUEUE.remove(this);
      AeroRegistry.ShipAero ship = this.registeredShip();
      if (ship != null) {
         ship.clearSkin();
      }

      this.logic.deactivate();BodyConstraints.controllersChanged();
      this.skinSdf = null;
      this.skinData = null;
   }

   protected void saveAdditional(CompoundTag tag, Provider registries) {
      super.saveAdditional(tag, registries);
      tag.putString("State", this.restoreActive ? ControllerLogic.State.ACTIVE.name() : this.logic.state().name());
      tag.putInt("Fits", this.logic.fitCount());
      tag.putInt("Stales", this.logic.staleCount());
      tag.putBoolean("Hud", this.hudEnabled);
      tag.putInt("OverlayColor", this.overlayColor);
      tag.putInt("EdgeColor", this.edgeColor);
      tag.putBoolean("CentersVisible", this.centersVisible);
      tag.putBoolean("EdgesVisible", this.edgesVisible);
      tag.putInt("RebuildLimit", this.rebuildLimit);
      tag.putBoolean("AxesVisible", this.axesVisible);
      tag.putBoolean("ForcesVisible", this.forcesVisible);
      tag.putInt("AxisUp", this.axisUp);
      tag.putBoolean("LeftHanded", this.leftHanded);
      tag.putDouble("AeroIntensity", this.aeroIntensity);
      tag.putInt("FitStyle", this.fitStyle.ordinal());
      tag.putInt("SailMode", sailMode().ordinal());
      tag.putInt("AeroMode",aeroMode().ordinal());
      tag.putBoolean("PassiveNativePropellers",passiveNativePropellers);
      tag.putInt("RotorReaction", rotorReaction.ordinal());
      tag.putBoolean("IntegratedFlaps", integratedFlaps);
      tag.putInt("WingProfile", this.wingProfile.ordinal());
      tag.put("WingSettings", this.wingSettings.save());
      tag.put("WingDirectory",wingDirectory().save());
      CompoundTag children=new CompoundTag();childWings.forEach((id,w)->children.put(id.toString(),w.save()));tag.put("ChildWings",children);
      tag.putInt("MaxIndependentSkins", this.maxIndependentSkins);
      tag.putInt("ChildResolution", this.childResolution);
      tag.putInt("Panels", this.cachedPanels);
      tag.putInt("Blocks", this.cachedBlocks);
      if (this.skinData != null) {
         tag.putByteArray("Skin", this.skinData);
      }
   }

   protected void loadAdditional(CompoundTag tag, Provider registries) {
      super.loadAdditional(tag, registries);
      ControllerLogic.State savedState = parseState(tag.getString("State"));
      this.restoreActive = savedState == ControllerLogic.State.ACTIVE;
      this.logic.restore(this.restoreActive ? ControllerLogic.State.OFFLINE : savedState, tag.getInt("Fits"), tag.getInt("Stales"));
      this.hudEnabled = !tag.contains("Hud") || tag.getBoolean("Hud");
      this.overlayColor = tag.contains("OverlayColor") ? tag.getInt("OverlayColor") : 1077460180;
      this.edgeColor = tag.contains("EdgeColor") ? tag.getInt("EdgeColor") : -789198502;
      this.centersVisible = !tag.contains("CentersVisible") || tag.getBoolean("CentersVisible");
      this.edgesVisible = !tag.contains("EdgesVisible") || tag.getBoolean("EdgesVisible");
      this.rebuildLimit = tag.contains("RebuildLimit") ? Math.max(2, Math.min(30, tag.getInt("RebuildLimit"))) : 5;
      this.axesVisible = !tag.contains("AxesVisible") || tag.getBoolean("AxesVisible");
      this.forcesVisible = !tag.contains("ForcesVisible") || tag.getBoolean("ForcesVisible");
      this.axisUp = tag.getInt("AxisUp") < 0 ? -1 : 1;
      this.leftHanded = tag.getBoolean("LeftHanded");
      this.aeroIntensity = tag.contains("AeroIntensity") ? validIntensity(tag.getDouble("AeroIntensity")) : 1.0;
      this.fitStyle = FitStyle.from(tag.contains("FitStyle") ? tag.getInt("FitStyle") : 1);
      this.sailMode=tag.contains("SailMode")?SailMode.from(tag.getInt("SailMode")):SailMode.AERODYNAMICS;
      this.aeroMode=tag.contains("AeroMode")?aerocore.AeroMode.from(tag.getInt("AeroMode")):aerocore.AeroMode.SIMULATION;
      this.passiveNativePropellers=!tag.contains("PassiveNativePropellers")||tag.getBoolean("PassiveNativePropellers");
      this.rotorReaction = RotorReactionMode.from(tag.getInt("RotorReaction"));
      integratedFlaps = !tag.contains("IntegratedFlaps") || tag.getBoolean("IntegratedFlaps");
      this.wingProfile = WingProfile.from(tag.contains("WingProfile") ? tag.getInt("WingProfile") : 1);
      this.wingSettings.load(tag.getCompound("WingSettings"));
      wingDirectory().load(tag.getCompound("WingDirectory"));
      childWings.clear();CompoundTag children=tag.contains("ChildWings")?tag.getCompound("ChildWings"):tag.getCompound("SubBodySettings").getCompound("Wings");
      for(String key:children.getAllKeys())if(childWings.size()<256)try{var w=new WingSettings();w.load(children.getCompound(key));childWings.put(UUID.fromString(key),w);}catch(IllegalArgumentException ignored){}
      this.maxIndependentSkins = tag.contains("MaxIndependentSkins") ? Math.clamp(tag.getInt("MaxIndependentSkins"),1,128) : 32;
      this.childResolution = tag.contains("ChildResolution") ? nearestChildResolution(tag.getInt("ChildResolution")) : 25;
      this.cachedPanels = tag.getInt("Panels");
      this.cachedBlocks = tag.getInt("Blocks");
      this.skinData = tag.contains("Skin") ? tag.getByteArray("Skin") : null;
      if (this.skinData != null && this.skinData.length > 0) {
         try {
            Mesh mesh = SkinCodec.decode(this.skinData);
            this.skinSdf = new SkinSdf(mesh);
         } catch (RuntimeException var51) {
            this.skinData = null;
            this.skinSdf = null;
         }
      }
   }

   public void onLoad() {
      super.onLoad();
      if (this.restoreActive && this.level != null && !this.level.isClientSide()) {
         RESTORE_QUEUE.add(this);
      }
   }

   public static void restoreLoaded() {
      for (AeroControllerBlockEntity controller : List.copyOf(RESTORE_QUEUE)) {
         if (controller.isRemoved() || controller.level == null) {
            RESTORE_QUEUE.remove(controller);
         } else if (Sable.HELPER.getContaining(controller) instanceof ServerSubLevel) {
            controller.activate(null);
         }
      }
   }

   public static void clearRestoreQueue() {
      RESTORE_QUEUE.clear();
   }

   private static ControllerLogic.State parseState(String name) {
      try {
         return ControllerLogic.State.valueOf(name);
      } catch (IllegalArgumentException var2) {
         return ControllerLogic.State.OFFLINE;
      }
   }
}
