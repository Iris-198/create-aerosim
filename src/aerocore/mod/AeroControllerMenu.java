// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * Controller GUI. Buttons travel over the vanilla menu-button channel.
 *
 * The menu keeps a direct reference to the block entity: after assembly the
 * controller lives in a sub-level plot, so looking it up through the player's
 * level would fail.
 *
 * Buttons: 0 = toggle aero, 1 = toggle HUD, 2..5 = facing N/E/S/W.
 */
public class AeroControllerMenu extends AbstractContainerMenu {

    private static final int DATA_COUNT = 31;

    public static Direction buttonDirection(int index) {
        return switch (index) {
            case 0 -> Direction.NORTH;
            case 1 -> Direction.EAST;
            case 2 -> Direction.SOUTH;
            case 3 -> Direction.WEST;
            default -> throw new IllegalArgumentException("invalid facing button");
        };
    }

    private final BlockPos pos;
    private final AeroControllerBlockEntity controller;
    private final ContainerData data;

    /** Server side. */
    public AeroControllerMenu(int containerId, Inventory inventory, AeroControllerBlockEntity controller) {
        super(Aerodynamics.AERO_CONTROLLER_MENU.get(), containerId);
        this.controller = controller;
        this.pos = controller.getBlockPos();
        this.data = controller.menuData();
        addDataSlots(this.data);
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return AeroGogglesItem.bindingStatus(inventory.player,shipId());}
            public void set(int value){}
        });
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return (int)Math.round(controller.wingSettings().hullShapeAssist()*100);}
            public void set(int value){}
        });
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return controller.aeroMode().ordinal();}
            public void set(int value){}
        });
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return controller.passiveNativePropellers()?1:0;}
            public void set(int value){}
        });
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return controller.controlStatus();}
            public void set(int value){}
        });
        addDataSlot(new net.minecraft.world.inventory.DataSlot(){
            public int get(){return controller.rotorReaction().ordinal();}
            public void set(int value){}
        });
    }

    /** Client side. */
    public AeroControllerMenu(int containerId, Inventory inventory) {
        super(Aerodynamics.AERO_CONTROLLER_MENU.get(), containerId);
        this.controller = null;
        this.pos = BlockPos.ZERO;
        this.data = new SimpleContainerData(DATA_COUNT);
        addDataSlots(this.data);
    }

    public int state() {
        return data.get(0);
    }

    public boolean hudEnabled() {
        return data.get(1) != 0;
    }

    public Direction facing() {
        return Direction.from2DDataValue(Math.max(0, data.get(2)) & 3);
    }

    public int panels() {
        return data.get(3);
    }

    public int blocks() {
        return data.get(4);
    }

    public aerocore.skin.FitStyle fitStyle() {return aerocore.skin.FitStyle.from(data.get(10));}
    public SailMode sailMode() {return SailMode.from(data.get(11));}
    public aerocore.WingProfile wingProfile() {return aerocore.WingProfile.from(data.get(12));}

    public boolean overlayEnabled() { return data.get(5) != 0; }
    public boolean centersVisible() { return data.get(13)!=0; }
    public boolean edgesVisible() { return data.get(14)!=0; }
    public int edgeColor() { return (data.get(18)<<24)|(data.get(15)<<16)|(data.get(16)<<8)|data.get(17); }
    public int rebuildLimit() { return data.get(19); }
    public boolean axesVisible(){return data.get(20)!=0;}
    public boolean forcesVisible(){return data.get(21)!=0;}
    public double aeroIntensity(){return data.get(24)/100.0;}
    public int bindingStatus(){return controller==null?data.get(25):0;}
    public int axisUp(){return data.get(22)==0?1:-1;}
    public boolean leftHanded(){return data.get(23)!=0;}
    public double hullShapeAssist(){return data.get(26)/100.0;}
    public aerocore.AeroMode aeroMode(){return aerocore.AeroMode.from(data.get(27));}
    public boolean passiveNativePropellers(){return data.get(28)!=0;}
    public int controlStatus(){return data.get(29);}
    RotorReactionMode rotorReaction() { return RotorReactionMode.from(data.get(30)); }
    private java.util.UUID shipId(){var sub=dev.ryanhcode.sable.Sable.HELPER.getContaining(controller);return sub==null?null:sub.getUniqueId();}

    public int overlayColor() {
        return (data.get(9) << 24) | (data.get(6) << 16) | (data.get(7) << 8) | data.get(8);
    }

    public void setOverlayColor(int color) {
        if (controller != null) {
            controller.setOverlayColor(color);
            broadcastChanges();
        }
    }
    public void setEdgeColor(int color) { if(controller!=null){controller.setEdgeColor(color);broadcastChanges();} }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        Aerodynamics.LOGGER.info("menu button {} from {}", id, player.getName().getString());
        if (controller == null) {
            Aerodynamics.LOGGER.warn("menu button {}: controller reference is null (client-side menu?)", id);
            return false;
        }
        try {
            switch (id) {
                case 0 -> player.displayClientMessage(Component.literal(controller.toggleAero(player)), false);
                case 1 -> controller.toggleHud();
                case 2, 3, 4, 5 -> controller.setForward(buttonDirection(id - 2));
                case 6 -> controller.togglePreview();
                case 7 -> controller.cycleFitStyle();
                case 8 -> controller.cycleSailMode();
                case 9 -> {return false;} // Per-wing profile is edited through the planner.
                case 10 -> controller.toggleCenters();
                case 11 -> controller.toggleEdges();
                case 12 -> controller.adjustRebuildLimit(-1);
                case 13 -> controller.adjustRebuildLimit(1);
                case 14 -> controller.toggleAxes();
                case 15 -> controller.toggleForces();
                case 16 -> {var id0=shipId();if(id0!=null)AeroGogglesItem.unbindFrom(player,id0);}
                case 17 -> controller.flipAxisUp();
                case 18 -> controller.flipHandedness();
                case 19 -> controller.adjustAeroIntensity(-1);
                case 20 -> controller.adjustAeroIntensity(1);
                case 21 -> controller.resetAeroIntensity();
                case 22 -> {controller.wingSettings().setHullShapeAssist(controller.wingSettings().hullShapeAssist()-.1);controller.setChanged();}
                case 23 -> {controller.wingSettings().setHullShapeAssist(controller.wingSettings().hullShapeAssist()+.1);controller.setChanged();}
                case 24 -> {controller.wingSettings().setHullShapeAssist(1.0);controller.setChanged();}
                case 25 -> controller.cycleAeroMode();
                case 26 -> controller.togglePassiveNativePropellers();
                case 27 -> controller.cycleRotorReaction();
                default -> {
                    return false;
                }
            }
        } catch (RuntimeException e) {
            Aerodynamics.LOGGER.error("menu button {} failed", id, e);
            return false;
        }
        // Buttons affect no inventory slots; explicitly resend the data snapshot
        // so labels/selection reflect the server result even after plot updates.
        broadcastFullState();
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return controller == null || (!controller.isRemoved() && controller.getLevel() == player.level()
                && dev.ryanhcode.sable.Sable.HELPER.distanceSquaredWithSubLevels(player.level(),
                        player.position(), net.minecraft.world.phys.Vec3.atCenterOf(pos)) <= 64.0);
    }
}
