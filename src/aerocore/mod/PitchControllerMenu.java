// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import java.util.function.IntSupplier;

public final class PitchControllerMenu extends AbstractContainerMenu {
    private static final int DATA_COUNT=8;
    private final PitchControllerBlockEntity controller;
    private final ContainerData data;
    private final BlockPos controllerPos;
    private final Player viewer;
    private final DataSlot page=new DataSlot(){@Override public int get(){return pageValue;}@Override public void set(int v){pageValue=Math.clamp(v,0,1);}};
    private final DataSlot bearing;
    private final DataSlot powered;
    private final DataSlot rpm;
    private final DataSlot applied;
    private int pageValue;
    private long nextPreviewTick;
    private long nextRequestTick;
    private Object previewAssembly;
    private PitchControllerPreview previewPacket;

    PitchControllerMenu(int id,Inventory inventory,PitchControllerBlockEntity controller){
        this(id, inventory, controller.getBlockPos(), controller);
    }

    public PitchControllerMenu(int id,Inventory inventory,RegistryFriendlyByteBuf buffer){this(id,inventory,buffer.readBlockPos());}
    public PitchControllerMenu(int id,Inventory inventory){this(id,inventory,BlockPos.ZERO);}
    private PitchControllerMenu(int id,Inventory inventory,BlockPos pos){this(id, inventory, pos, null);}

    private PitchControllerMenu(int id, Inventory inventory, BlockPos pos, PitchControllerBlockEntity controller) {
        super(Aerodynamics.PITCH_CONTROLLER_MENU.get(), id);
        this.controller = controller;
        viewer = inventory.player;
        controllerPos=pos;
        data = controller == null ? new SimpleContainerData(DATA_COUNT) : controller.menuData();
        addDataSlots(data);
        bearing = addDataSlot(sync(controller, () -> {
            if (PitchControllerBlockEntity.hasBearingConnection(controller.getLevel(), controller)) return 2;
            return controller.boundBearing() == null ? 0 : 1;
        }));
        powered = addDataSlot(sync(controller, () -> controller.outputAvailable() ? 2 : controller.selectedForBearing() ? 1 : 0));
        addDataSlot(page);
        rpm = addDataSlot(sync(controller, controller == null ? () -> 0 : controller::bearingRpm));
        applied = addDataSlot(sync(controller, () -> (int)Math.round(controller.appliedPitch() * 10)));
        Container frequencies = controller == null ? new net.minecraft.world.SimpleContainer(6) : controller.frequencyInventory();
        for(int row=0;row<PitchControllerLayout.ROWS;row++)for(int col=0;col<2;col++)
            addSlot(new Slot(frequencies,row*2+col,PitchControllerLayout.frequencyX(col),PitchControllerLayout.frequencyY(row)){
                @Override public boolean isActive(){return pageValue==1;}
                @Override public int getMaxStackSize(){return 1;}
            });
        addPlayerInventory(inventory);
    }

    static DataSlot sync(PitchControllerBlockEntity controller, IntSupplier serverValue) {
        if (controller == null) return DataSlot.standalone();
        return new DataSlot() {
            @Override public int get() { return serverValue.getAsInt(); }
            @Override public void set(int value) {}
        };
    }

    private void addPlayerInventory(Inventory inventory){
        for(int row=0;row<PitchControllerLayout.ROWS;row++)for(int col=0;col<9;col++)
            addSlot(new Slot(inventory,col+row*9+9,PitchControllerLayout.inventoryX(col),PitchControllerLayout.inventoryY(row)){
                @Override public boolean isActive(){return pageValue==1;}
            });
        for(int col=0;col<9;col++)addSlot(new Slot(inventory,col,PitchControllerLayout.inventoryX(col),PitchControllerLayout.HOTBAR_Y){
            @Override public boolean isActive(){return pageValue==1;}
        });
    }

    public int page(){return page.get();}
    public BlockPos controllerPos(){return controllerPos;}
    PitchControllerBlockEntity controller(){return controller;}
    boolean pollPreview(Player player, boolean requested) {
        if (controller == null || !stillValid(player) || pageValue != 0) return false;
        long now = player.level().getGameTime();
        if (requested) {
            if (now < nextRequestTick) return false;
            nextRequestTick = now + 20;
        } else if (now < nextPreviewTick) return false;
        nextPreviewTick = now + 20;
        return true;
    }
    boolean hasPreview(Object assembly, PitchControllerPreview.Status status) {
        return previewPacket != null && java.util.Objects.equals(previewAssembly, assembly) && previewPacket.status() == status;
    }
    PitchControllerPreview previewPacket() { return previewPacket; }
    void recordPreview(Object assembly, PitchControllerPreview packet) { previewAssembly = assembly; previewPacket = packet; }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (controller != null && viewer instanceof net.minecraft.server.level.ServerPlayer player && player.containerMenu == this)
            PitchControllerPreview.update(player, this, false);
    }
    boolean applySlider(Player player,PitchControllerSetPitch packet){
        if(controller==null||pageValue!=0||!Double.isFinite(packet.pitch())||packet.menuId()!=containerId
                ||!packet.pos().equals(controllerPos)||!stillValid(player))return false;
        controller.setManualPitch(packet.pitch());broadcastChanges();return true;
    }
    public double manualPitch(){return data.get(0)/10.0;}
    public double maximumPitch(){return data.get(1)/10.0;}
    public boolean redstoneControl(){return data.get(2)!=0;}
    public boolean reverse(){return data.get(3)!=0;}
    public boolean automaticFeather(){return data.get(7)!=0;}
    public boolean bearingConnected(){return bearing.get()==2;}
    public boolean bearingAssigned(){return bearing.get()!=0;}
    public boolean outputAvailable(){return powered.get()==2;}
    public boolean waitingForOutput(){return powered.get()==1;}
    public double appliedPitch(){return applied.get()/10.0;}
    public int linkSignal(){return data.get(4);}
    public int rpm(){return rpm.get();}
    public ItemStack frequencyStack(boolean first){return controller==null?ItemStack.EMPTY:controller.frequencyStack(first);}

    @Override public boolean clickMenuButton(Player player,int id){
        if(controller==null||controller.isRemoved()||!stillValid(player))return false;
        switch(id){
            case 0 -> controller.adjustPitch(-1);
            case 1 -> controller.adjustPitch(1);
            case 2 -> controller.adjustMaximum(-1);
            case 3 -> controller.adjustMaximum(1);
            case 4 -> controller.toggleReverse();
            case 5 -> controller.resetPitch();
            case 6 -> controller.toggleAutomaticFeather();
            case 7 -> {page.set(0);nextPreviewTick=0;previewPacket=null;}
            case 8 -> page.set(1);
            case 9 -> controller.setManualPitch(0);
            case 10 -> controller.toggleRedstoneControl();
            default -> {return false;}
        }
        broadcastChanges();return true;
    }

    @Override public ItemStack quickMoveStack(Player player,int index){
        if(controller==null||page.get()!=1||index<0||index>=slots.size())return ItemStack.EMPTY;
        Slot slot=slots.get(index);if(!slot.hasItem())return ItemStack.EMPTY;
        ItemStack original=slot.getItem();ItemStack copy=original.copy();
        if(index<6){if(!moveItemStackTo(original,6,slots.size(),true))return ItemStack.EMPTY;}
        else if(!moveItemStackTo(original,0,6,false))return ItemStack.EMPTY;
        if(original.isEmpty())slot.set(ItemStack.EMPTY);else slot.setChanged();
        return copy;
    }

    @Override public boolean stillValid(Player player){
        if(controller==null)return true;
        BlockPos pos=controller.getBlockPos();
          return !controller.isRemoved()&&controller.getLevel()==player.level()
            &&dev.ryanhcode.sable.Sable.HELPER.distanceSquaredWithSubLevels(player.level(),player.position(),
                net.minecraft.world.phys.Vec3.atCenterOf(pos))<=64;
    }
}
