// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.platform.InputConstants.Type;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterLayerDefinitions;
import net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers;
import net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional;
import net.neoforged.neoforge.client.event.ModelEvent.RegisterGeometryLoaders;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

@EventBusSubscriber(
   modid = "aerodynamics",
   bus = Bus.MOD,
   value = {Dist.CLIENT}
)
public final class AeroClient {
   public static final KeyMapping PLANNER_KEY = new KeyMapping(
      "key.aerodynamics.wing_planner", KeyConflictContext.IN_GAME, Type.KEYSYM, 346, "key.categories.aerodynamics"
   );
   public static final KeyMapping VISOR_KEY = new KeyMapping(
      "key.aerodynamics.toggle_visor", KeyConflictContext.IN_GAME, Type.KEYSYM, 341, "key.categories.aerodynamics"
   );

   @SubscribeEvent
   public static void keys(RegisterKeyMappingsEvent e) {
      e.register(PLANNER_KEY);
      e.register(VISOR_KEY);
   }

   @SubscribeEvent
   public static void reloadGpu(RegisterClientReloadListenersEvent event) {
      event.registerReloadListener(new SimplePreparableReloadListener<Object>() {
         protected Object prepare(ResourceManager manager, ProfilerFiller profiler) {
            return new Object();
         }

         protected void apply(Object value, ResourceManager manager, ProfilerFiller profiler) {
            GpuAeroRenderer.reload();
         }
      });
   }

   private AeroClient() {
   }

   @SubscribeEvent
   public static void geometryLoaders(RegisterGeometryLoaders event) {
      event.register(ResourceLocation.fromNamespaceAndPath("aerodynamics", "visor"), VisorGeometry.LOADER);
   }

   @SubscribeEvent
   public static void registerRenderers(RegisterRenderers event) {
      event.registerBlockEntityRenderer((BlockEntityType)Aerodynamics.AERO_CONTROLLER_BE.get(), AeroControllerRenderer::new);
      event.registerBlockEntityRenderer(Aerodynamics.PITCH_CONTROLLER_BE.get(), PitchControllerRenderer::new);
   }

   @SubscribeEvent
   public static void registerModels(RegisterAdditional event) {
      event.register(PitchControllerRenderer.COG);
      event.register(PitchControllerRenderer.LARGE_COG);
      event.register(PitchControllerRenderer.SHAFT);
      event.register(PitchControllerRenderer.RODS);
      event.register(PitchControllerRenderer.FLYWHEEL);
   }

   @SubscribeEvent
   public static void registerLayers(RegisterLayerDefinitions event) {
      event.registerLayerDefinition(AeroGogglesModel.LAYER, AeroGogglesModel::layer);
   }

   @SubscribeEvent
   public static void registerExtensions(RegisterClientExtensionsEvent event) {
      event.registerItem(new IClientItemExtensions() {
         private final AeroControllerItemRenderer renderer=new AeroControllerItemRenderer();
         @Override public net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer getCustomRenderer(){return renderer;}
      },Aerodynamics.AERO_CONTROLLER_ITEM.get());
      event.registerItem(new IClientItemExtensions() {
         private AeroGogglesModel model;

         public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity, ItemStack stack, EquipmentSlot slot, HumanoidModel<?> original) {
            if (slot != EquipmentSlot.HEAD) {
               return original;
            } else {
               if (this.model == null) {
                  this.model = new AeroGogglesModel(Minecraft.getInstance().getEntityModels().bakeLayer(AeroGogglesModel.LAYER));
               }

               this.model.setDeployed(AeroGogglesItem.enabled(stack));
               this.model.prepareWorn(entity,stack,Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
               return this.model;
            }
         }
      }, new Item[]{(Item)Aerodynamics.AERO_GOGGLES.get()});
   }

   @SubscribeEvent
   public static void setup(FMLClientSetupEvent event) {
      event.enqueueWork(
         () -> {
            VisualBlockGeometry.localBaked = ClientHullModels::geometry;
            AeroNetwork.clientPitchPreview = PitchControllerPreviewClient::receive;
            AeroNetwork.clientPitchBinding = PitchControllerBindingClient::receive;
            AeroNetwork.clientNativePropellerAudio = NativePropellerAudio::receive;
            AeroNetwork.clientRotorPitch = RotorWingRenderer::receive;
            AeroNetwork.clientFlightSounds=FlightSoundClient::receive;
            AeroNetwork.clientBoom = SonicBoomClient::receive;
            AeroNetwork.clientHud = AeroHudClient::receive;
            registerGogglesProperty(Aerodynamics.AERO_GOGGLES.get());
            ItemProperties.register(
               (Item)Aerodynamics.WING_PLANNER.get(), ResourceLocation.fromNamespaceAndPath("aerodynamics", "bound"), (stack, level, entity, seed) -> {
                  if (entity instanceof Player p && !PlannerPlayerData.bodies(p).isEmpty()) {
                     return 1.0F;
                  }

                  return 0.0F;
               }
            );
            AeroNetwork.clientBindings = p -> PlannerPlayerData.receive(Minecraft.getInstance().player, p.ships(), p.selected());
            AeroNetwork.clientPick = WingSelectionClient::receive;
            AeroNetwork.clientPickPose = WingSelectionClient::receivePose;
            var directoryReceiver=new WingDirectoryPayloads.Receiver();
            AeroNetwork.clientDirectory=chunk->{var p=directoryReceiver.accept(chunk);if(p==null)return;var screen=Minecraft.getInstance().screen;if(screen instanceof WingPlannerScreen planner)planner.receiveDirectory(p);};
            AeroNetwork.clientPlanner = p -> {
               Minecraft mc = Minecraft.getInstance();
               if (mc.screen instanceof WingPlannerScreen m) {
                  m.receive(p);
               }
            };
            AeroNetwork.clientWingPreview = p -> {
               if (Minecraft.getInstance().screen instanceof WingPlannerScreen planner) planner.receivePreview(p);
            };
            AeroNetwork.clientPlannerRotorPitch = p -> {
               if (Minecraft.getInstance().screen instanceof WingPlannerScreen planner) planner.receiveRotorPitch(p);
            };
            AeroNetwork.clientPublicMach = AeroSkinRenderer::receivePublicMach;
            AeroNetwork.clientShocks = AeroSkinRenderer::receiveShocks;
            AeroNetwork.clientChunk = AeroSkinRenderer::receiveChunk;
      AeroNetwork.clientMesh = AeroSkinRenderer::receiveMesh;
            AeroNetwork.clientWing = AeroSkinRenderer::receiveWingSkin;
            AeroNetwork.clientBodies = AeroSkinRenderer::receiveBodySkins;
            AeroNetwork.clientState = AeroSkinRenderer::receiveState;
            AeroNetwork.clientMotion = AeroSkinRenderer::receiveMotion;
         }
      );
   }

   static void registerGogglesProperty(Item goggles) {
      ItemProperties.register(goggles, ResourceLocation.fromNamespaceAndPath("aerodynamics", "visor_bound"),
         (stack, level, entity, seed) -> AeroGogglesItem.bindingPredicate(stack));
   }

   @SubscribeEvent
   public static void onRegisterScreens(RegisterMenuScreensEvent event) {
      event.register((MenuType)Aerodynamics.AERO_CONTROLLER_MENU.get(), AeroControllerScreen::new);
      event.register((MenuType)Aerodynamics.GOGGLES_MENU.get(), GogglesScreen::new);
      event.register((MenuType)Aerodynamics.PITCH_CONTROLLER_MENU.get(), PitchControllerScreen::new);
   }
}



