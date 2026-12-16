// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BlockEntityType.Builder;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig.Type;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredRegister.Blocks;
import net.neoforged.neoforge.registries.DeferredRegister.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod("aerodynamics")
public final class Aerodynamics {
   public static final String MODID = "aerodynamics";
   public static final Logger LOGGER = LoggerFactory.getLogger("aerodynamics");
   public static final Blocks BLOCKS = DeferredRegister.createBlocks("aerodynamics");
   public static final Items ITEMS = DeferredRegister.createItems("aerodynamics");
   public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, "aerodynamics");
   public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, "aerodynamics");
   public static final DeferredHolder<MenuType<?>, MenuType<AeroControllerMenu>> AERO_CONTROLLER_MENU = MENUS.register(
      "aero_controller", () -> new MenuType(AeroControllerMenu::new, FeatureFlags.DEFAULT_FLAGS)
   );
   public static final DeferredHolder<MenuType<?>, MenuType<GogglesMenu>> GOGGLES_MENU = MENUS.register(
      "aero_goggles", () -> new MenuType(GogglesMenu::client, FeatureFlags.DEFAULT_FLAGS)
   );
   public static final DeferredHolder<Item, AeroGogglesItem> AERO_GOGGLES = ITEMS.registerItem(
      "aero_goggles", p -> new AeroGogglesItem(ArmorMaterials.CHAIN, p.durability(363))
   );
   public static final DeferredHolder<Item, WingPlannerItem> WING_PLANNER = ITEMS.registerItem("wing_planner", WingPlannerItem::new);
   public static final DeferredHolder<MenuType<?>, MenuType<WingPlannerMenu>> WING_PLANNER_MENU = MENUS.register(
      "wing_planner", () -> new MenuType(WingPlannerMenu::client, FeatureFlags.DEFAULT_FLAGS)
   );
   public static final DeferredHolder<MenuType<?>, MenuType<PitchControllerMenu>> PITCH_CONTROLLER_MENU = MENUS.register(
      "pitch_controller", () -> net.neoforged.neoforge.common.extensions.IMenuTypeExtension.create(PitchControllerMenu::new)
   );
   public static final DeferredHolder<Block, AeroControllerBlock> AERO_CONTROLLER = BLOCKS.registerBlock(
      "aero_controller", AeroControllerBlock::new, Properties.of().noOcclusion()
   );
   public static final DeferredHolder<Item, BlockItem> AERO_CONTROLLER_ITEM = ITEMS.registerItem(
      "aero_controller", properties -> new BlockItem((Block)AERO_CONTROLLER.get(), properties)
   );
   public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AeroControllerBlockEntity>> AERO_CONTROLLER_BE = BLOCK_ENTITIES.register(
      "aero_controller", () -> Builder.of(AeroControllerBlockEntity::new, new Block[]{(Block)AERO_CONTROLLER.get()}).build(null)
   );
   static final DeferredHolder<Block, PitchControllerBlock> PITCH_CONTROLLER = BLOCKS.registerBlock(
      "pitch_controller", PitchControllerBlock::new, Properties.of().strength(2f, 6f).noOcclusion()
         .sound(net.minecraft.world.level.block.SoundType.METAL).requiresCorrectToolForDrops()
   );
   static final DeferredHolder<Item, BlockItem> PITCH_CONTROLLER_ITEM = ITEMS.registerItem(
      "pitch_controller", properties -> new BlockItem(PITCH_CONTROLLER.get(), properties)
   );
   static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PitchControllerBlockEntity>> PITCH_CONTROLLER_BE = BLOCK_ENTITIES.register(
      "pitch_controller", () -> Builder.of(PitchControllerBlockEntity::new, PITCH_CONTROLLER.get()).build(null)
   );

   public static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,MODID);
   public static final DeferredHolder<CreativeModeTab,CreativeModeTab> AERO_TAB=TABS.register("aerodynamics",()->CreativeModeTab.builder()
       .title(Component.literal("航空学：气动外形")).icon(()->AERO_CONTROLLER_ITEM.get().getDefaultInstance())
       .withTabsBefore(CreativeModeTabs.FUNCTIONAL_BLOCKS)
       .displayItems((parameters,output)->{output.accept(AERO_CONTROLLER_ITEM.get());output.accept(AERO_GOGGLES.get());output.accept(WING_PLANNER.get());output.accept(PITCH_CONTROLLER_ITEM.get());}).build());
   public Aerodynamics(IEventBus modBus, ModContainer container) {
      BLOCKS.register(modBus);
      ITEMS.register(modBus);
      BLOCK_ENTITIES.register(modBus);
      MENUS.register(modBus);
      TABS.register(modBus);
      AeroSounds.SOUNDS.register(modBus);
      container.registerConfig(Type.SERVER, AeroConfig.SPEC);
   }

   public static double soundSpeedAt(double altitude) {
      return aerocore.AirState.fromPressure(1, Atmosphere.referenceTemperature()).soundSpeed();
   }

}
