// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.world.item.ArmorItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

/** Engineer visor with its own wearable model and per-item display settings. */
public final class AeroGogglesItem extends ArmorItem {
    static final ResourceLocation ORANGE_ARMOR = ResourceLocation.fromNamespaceAndPath("aerodynamics", "textures/models/armor/aero_goggles.png");
    static final ResourceLocation BLUE_ARMOR = ResourceLocation.fromNamespaceAndPath("aerodynamics", "textures/models/armor/aero_goggles_bound.png");
    public static final String BOUND_SHIP="BoundShip";
    public static final String ENABLED="VisorEnabled";
    public static final String SKIN="SkinVisible";
    public static final String EDGES="EdgesVisible";
    public static final String CENTERS="CentersVisible";
    public static final String AXES="AxesVisible";
    public static final String FORCES="ForcesVisible";
    public static final String SHOCKS="ShocksVisible";
    public static final String OVERLAY_COLOR="OverlayColor";
    public static final String EDGE_COLOR="EdgeColor";
    public static final String VERTICAL_OFFSET="VisorVerticalOffset";
    /** Pixel units: positive raises the visor; old items default to zero. */
    public static double verticalOffset(ItemStack stack){double v=read(stack).getDouble(VERTICAL_OFFSET);return Double.isFinite(v)?Math.clamp(v,-6,6):0;}

    public AeroGogglesItem(net.minecraft.core.Holder<net.minecraft.world.item.ArmorMaterial> material,
                          net.minecraft.world.item.Item.Properties properties) {
        super(material,ArmorItem.Type.HELMET,properties);
    }

    @Override public net.minecraft.resources.ResourceLocation getArmorTexture(ItemStack stack,
            net.minecraft.world.entity.Entity entity,EquipmentSlot slot,net.minecraft.world.item.ArmorMaterial.Layer layer,boolean innerModel) {
        return armorTexture(stack);
    }

    static ResourceLocation armorTexture(ItemStack stack) { return bound(stack)==null?ORANGE_ARMOR:BLUE_ARMOR; }
    static float bindingPredicate(ItemStack stack) { return bound(stack)==null?0:1; }

    public static ItemStack worn(Player player) {
        ItemStack stack=player.getItemBySlot(EquipmentSlot.HEAD);
        return stack.getItem() instanceof AeroGogglesItem?stack:ItemStack.EMPTY;
    }
    public static boolean isWorn(Player player) { return !worn(player).isEmpty(); }
    public static boolean enabled(ItemStack stack) {return stack.getItem() instanceof AeroGogglesItem&&flag(stack,ENABLED,false);}
    public static boolean isEnabled(Player player) {return enabled(worn(player));}
    static boolean toggleEnabled(ItemStack stack) {
        boolean next = !enabled(stack);
        var tag = read(stack);
        tag.putBoolean(ENABLED, next);
        write(stack, tag);
        return next;
    }
    public static CompoundTag read(ItemStack stack) { return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag(); }
    public static void write(ItemStack stack,CompoundTag tag) { stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag)); }
    public static boolean flag(ItemStack stack,String key,boolean fallback) {var tag=read(stack);return tag.contains(key)?tag.getBoolean(key):fallback;}
    public static int color(ItemStack stack,String key,int fallback) {var tag=read(stack);return tag.contains(key)?tag.getInt(key):fallback;}
    public static java.util.UUID bound(ItemStack stack) {var tag=read(stack);return tag.hasUUID(BOUND_SHIP)?tag.getUUID(BOUND_SHIP):null;}
    /** HUD follows the physical body bound on the currently worn visor. */
    public static boolean boundTo(Player player,java.util.UUID ship) {
        ItemStack stack=worn(player);return enabled(stack)&&ship.equals(bound(stack));
    }
    public static ItemStack accessible(Player player) {
        for(var hand:InteractionHand.values()) {
            var item=player.getItemInHand(hand);if(item.getItem() instanceof AeroGogglesItem)return item;
        }
        return worn(player);
    }
    public static void unbind(ItemStack stack) {
        if(!(stack.getItem() instanceof AeroGogglesItem))return;
        var tag=read(stack);tag.remove(BOUND_SHIP);write(stack,tag);
    }
    public static int bindingStatus(Player player,java.util.UUID ship) {
        boolean other=false;
        for(var item:java.util.List.of(player.getMainHandItem(),player.getOffhandItem(),worn(player))) {
            var id=bound(item);if(id==null)continue;if(id.equals(ship))return 1;other=true;
        }
        return other?2:0;
    }
    public static void unbindFrom(Player player,java.util.UUID ship) {
        for(var hand:InteractionHand.values()) {
            var s=player.getItemInHand(hand);if(ship.equals(bound(s)))unbind(s);
        }
        var s=worn(player);if(ship.equals(bound(s)))unbind(s);
        player.getInventory().setChanged();
    }

    /** Called from the block item interaction before its ordinary menu opens. */
    public static void interactController(Level level,net.minecraft.core.BlockPos position,Player player,InteractionHand hand) {
        if(level.isClientSide())return;
        var stack=player.getItemInHand(hand);
        if(!(stack.getItem() instanceof AeroGogglesItem))return;
        if(player.isShiftKeyDown()){openSettings(player,hand);return;}
        var sub=dev.ryanhcode.sable.Sable.HELPER.getContaining(level,position);
        if(sub==null){player.displayClientMessage(net.minecraft.network.chat.Component.literal("§c绑定失败：控制器尚未装配到物理体上"),true);return;}
        var tag=read(stack);tag.putUUID(BOUND_SHIP,sub.getUniqueId());write(stack,tag);
        player.getInventory().setChanged();
        player.displayClientMessage(net.minecraft.network.chat.Component.literal("§a已绑定物理体 · "+sub.getUniqueId().toString().substring(0,8)),true);
    }
    private static void openSettings(Player player,InteractionHand hand) {
        player.openMenu(new net.minecraft.world.SimpleMenuProvider((id,inv,ignored)->new GogglesMenu(id,inv,hand),
                net.minecraft.network.chat.Component.literal("气动工程师眼镜 · 显示设置")));
    }
    @Override public net.minecraft.world.InteractionResult useOn(net.minecraft.world.item.context.UseOnContext context) {
        var player=context.getPlayer();if(player==null)return net.minecraft.world.InteractionResult.PASS;
        if(player.isShiftKeyDown()) {
            if(!context.getLevel().isClientSide())openSettings(player,context.getHand());
            return net.minecraft.world.InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }
        if(context.getLevel().getBlockState(context.getClickedPos()).getBlock() instanceof AeroControllerBlock) {
            interactController(context.getLevel(),context.getClickedPos(),player,context.getHand());
            return net.minecraft.world.InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }
        return super.useOn(context);
    }
    public static boolean boundTo(Player player,net.minecraft.world.level.Level level,java.util.UUID ship) {
        ItemStack stack=worn(player);if(!enabled(stack)||!ship.equals(bound(stack)))return false;
        var target=AeroControllerBlockEntity.findShip(ship);
        return target!=null&&target.subLevel!=null&&!target.subLevel.isRemoved()&&target.subLevel.getLevel()==level;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand) {
        ItemStack stack=player.getItemInHand(hand);
        if(player.isShiftKeyDown()) {
            if(level.isClientSide())return InteractionResultHolder.sidedSuccess(stack,true);
            openSettings(player,hand);
            return InteractionResultHolder.sidedSuccess(stack,false);
        }
        var hit=net.minecraft.world.item.Item.getPlayerPOVHitResult(level,player,
                net.minecraft.world.level.ClipContext.Fluid.NONE);
        if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK
                && level.getBlockState(hit.getBlockPos()).getBlock() instanceof AeroControllerBlock) {
            if(level.isClientSide())return InteractionResultHolder.sidedSuccess(stack,true);
            interactController(level,hit.getBlockPos(),player,hand);
            return InteractionResultHolder.sidedSuccess(stack,false);
        }
        return super.use(level,player,hand);
    }

    @Override public void appendHoverText(ItemStack stack,net.minecraft.world.item.Item.TooltipContext context,
                                          java.util.List<net.minecraft.network.chat.Component> tooltip,
                                          net.minecraft.world.item.TooltipFlag flag) {
        tooltip.add(net.minecraft.network.chat.Component.literal(enabled(stack)?"§a眼镜总开关：开启":"§7眼镜总开关：关闭"));
        tooltip.add(net.minecraft.network.chat.Component.literal("§7佩戴并开启总开关后显示气动信息"));
        tooltip.add(net.minecraft.network.chat.Component.literal("§7右键控制器：绑定一个物理体（替换旧绑定）"));
        tooltip.add(net.minecraft.network.chat.Component.literal("§7潜行右键：总开关与显示设置"));
    }
}
