// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(
   modid = "aerodynamics",
   bus = Bus.MOD
)
public final class AeroNetwork {
   public static final String PROTOCOL_VERSION = "57";
   public static Consumer<FlightSoundState> clientFlightSounds=p->{};
   public static Consumer<WingDirectoryPayloads.Chunk> clientDirectory=p->{};
   static Consumer<WingPreviewPayload.Scene> clientWingPreview = p -> {};
   static Consumer<WingMaterialFrames.State> clientMaterialFrames = p -> {};
   static Consumer<SonicBoom> clientBoom = p -> {
   };
   static Consumer<AeroHud> clientHud = p -> {
   };
   public static Consumer<ShockUpdate> clientShocks = p -> {
   };
   public static Consumer<AeroOverlayPayloads.PublicMach> clientPublicMach = p -> {
   };
   public static Consumer<MeshTransfer.Chunk> clientChunk=p->{};
   public static Consumer<AeroOverlayPayloads.MeshData> clientMesh = p -> {
   };
   public static Consumer<AeroOverlayPayloads.WingSkin> clientWing = p -> {
   };
   public static Consumer<AeroOverlayPayloads.BodySkin> clientBodies = p -> {
   };
   public static Consumer<AeroOverlayPayloads.State> clientState = p -> {
   };
   public static Consumer<AeroOverlayPayloads.WingMotion> clientMotion = p -> {
   };
   public static Consumer<PlannerPayloads.Bindings> clientBindings = p -> {
   };
   public static Consumer<PlannerPayloads.View> clientPlanner = p -> {
   };
   public static Consumer<PlannerPayloads.PickState> clientPick = p -> {
   };
   public static Consumer<PlannerPayloads.PickPose> clientPickPose = p -> {
   };
   public static Consumer<PitchControllerPreview> clientPitchPreview = p -> {};
   public static Consumer<PitchControllerBindingState> clientPitchBinding = p -> {};
   public static Consumer<NativePropellerAudioState> clientNativePropellerAudio = p -> {};
   static Consumer<RotorPitchState> clientRotorPitch = p -> {};
   static Consumer<PlannerRotorPitch> clientPlannerRotorPitch = p -> {};

   private AeroNetwork() {
   }

   @SubscribeEvent
   public static void register(RegisterPayloadHandlersEvent event) {
      PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
      registrar.playToClient(PlannerRotorPitch.TYPE, PlannerRotorPitch.CODEC, (p,c) -> clientPlannerRotorPitch.accept(p));
      registrar.playToClient(RotorPitchState.TYPE, RotorPitchState.CODEC, (p,c) -> clientRotorPitch.accept(p));
      registrar.playToClient(NativePropellerAudioState.TYPE, NativePropellerAudioState.CODEC,
         (p,c) -> clientNativePropellerAudio.accept(p));
      registrar.playToClient(PitchControllerPreview.TYPE, PitchControllerPreview.CODEC, (p,c) -> clientPitchPreview.accept(p));
      registrar.playToServer(PitchControllerPreviewRequest.TYPE,PitchControllerPreviewRequest.CODEC,(p,c)->{
         if(c.player() instanceof ServerPlayer player
               &&player.containerMenu instanceof PitchControllerMenu menu
               &&menu.containerId==p.menuId()&&menu.controllerPos().equals(p.pos()))
            PitchControllerPreview.update(player,menu,true);
      });
      registrar.playToServer(PitchControllerSetPitch.TYPE,PitchControllerSetPitch.CODEC,(p,c)->{
         if(c.player() instanceof ServerPlayer player
               &&player.containerMenu instanceof PitchControllerMenu menu)menu.applySlider(player,p);
      });
      registrar.playToClient(PitchControllerBindingState.TYPE, PitchControllerBindingState.CODEC, (p,c) -> clientPitchBinding.accept(p));
      registrar.playToClient(WingMaterialFrames.State.TYPE, WingMaterialFrames.State.CODEC, (p,c) -> clientMaterialFrames.accept(p));
      registrar.playToServer(WingMaterialFrames.Click.TYPE, WingMaterialFrames.Click.CODEC, (p,c) -> PlannerSelection.clickFrame(c.player(),p));
      registrar.playToServer(WingMaterialFrames.Merge.TYPE, WingMaterialFrames.Merge.CODEC, (p,c) -> {
         var menu = PlannerScreenSession.get(c.player());
         if (menu != null) menu.mergeWings(p);
      });
      registrar.playToClient(WingPreviewPayload.Scene.TYPE, WingPreviewPayload.Scene.CODEC, (p, c) -> clientWingPreview.accept(p));
      registrar.playToServer(WingPreviewPayload.Request.TYPE, WingPreviewPayload.Request.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null) menu.requestPreview(p);
      });
      registrar.playToClient(MeshTransfer.Chunk.TYPE,MeshTransfer.Chunk.CODEC,(p,c)->clientChunk.accept(p));
      registrar.playToClient(FlightSoundState.TYPE,FlightSoundState.CODEC,(p,c)->clientFlightSounds.accept(p));
      registrar.playToClient(WingDirectoryPayloads.Chunk.TYPE,WingDirectoryPayloads.Chunk.CODEC,(p,c)->clientDirectory.accept(p));
      registrar.playToServer(WingDirectoryPayloads.Edit.TYPE,WingDirectoryPayloads.Edit.CODEC,(p,c)->{var menu=PlannerScreenSession.get(c.player());if(menu!=null)menu.requestDirectory(c.player(),p);});
      registrar.playToClient(SonicBoom.TYPE, SonicBoom.CODEC, (p, c) -> clientBoom.accept(p));
      registrar.playToClient(AeroHud.TYPE, AeroHud.CODEC, (p, c) -> clientHud.accept(p));
      registrar.playToServer(PlannerPayloads.FitEdit.TYPE, PlannerPayloads.FitEdit.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null) {
            menu.requestFit(c.player(), p);
         }
      });
      registrar.playToClient(ShockUpdate.TYPE, ShockUpdate.CODEC, (p, c) -> clientShocks.accept(p));
      registrar.playToServer(ToggleWornVisor.TYPE, ToggleWornVisor.CODEC, (packet, context) -> {
         if (context.player() instanceof ServerPlayer player) {
            ToggleWornVisor.handle(player);
         }
      });
      registrar.playToClient(AeroOverlayPayloads.PublicMach.TYPE, AeroOverlayPayloads.PublicMach.CODEC, (p, c) -> clientPublicMach.accept(p));
      registrar.playToServer(PlannerPayloads.PartitionEdit.TYPE, PlannerPayloads.PartitionEdit.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null) {
            menu.requestPartition(c.player(), p);
         }
      });
      registrar.playToClient(PlannerPayloads.PickState.TYPE, PlannerPayloads.PickState.CODEC, (p, c) -> clientPick.accept(p));
      registrar.playToClient(PlannerPayloads.PickPose.TYPE, PlannerPayloads.PickPose.CODEC, (p, c) -> clientPickPose.accept(p));
      registrar.playToServer(PlannerPayloads.PickClick.TYPE, PlannerPayloads.PickClick.CODEC, (p, c) -> PlannerSelection.click(c.player(), p));
      registrar.playToServer(PlannerPayloads.NameEdit.TYPE, PlannerPayloads.NameEdit.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null) {
            menu.requestName(c.player(), p);
         }
      });
      registrar.playToClient(PlannerPayloads.Bindings.TYPE, PlannerPayloads.Bindings.CODEC, (p, c) -> clientBindings.accept(p));
      registrar.playToClient(PlannerPayloads.View.TYPE, PlannerPayloads.View.CODEC, (p, c) -> clientPlanner.accept(p));
      registrar.playToServer(PlannerPayloads.Edit.TYPE, PlannerPayloads.Edit.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null && menu.requestEdit(c.player(), p) && (p.action() == 13||p.action()==19)) {
            PlannerScreenSession.close(c.player());
         }
      });
      registrar.playToServer(PlannerPayloads.MaterialEdit.TYPE, PlannerPayloads.MaterialEdit.CODEC, (p, c) -> {
         WingPlannerMenu menu = PlannerScreenSession.get(c.player());
         if (menu != null) {
            menu.requestMaterials(c.player(), p);
         }
      });
      registrar.playToServer(PlannerScreenSession.Open.TYPE, PlannerScreenSession.Open.CODEC, (p, c) -> PlannerScreenSession.open(c.player(), p.request()));
      registrar.playToServer(PlannerScreenSession.Command.TYPE, PlannerScreenSession.Command.CODEC, (p, c) -> p.run(c.player()));
      registrar.playToServer(AeroOverlayPayloads.GogglesColor.TYPE, AeroOverlayPayloads.GogglesColor.CODEC, (p, context) -> {
         Player player = context.player();
         if (!p.goggles() && player.containerMenu instanceof AeroControllerMenu menu && menu.containerId == p.containerId() && menu.stillValid(player)) {
            if (p.edge()) {
               menu.setEdgeColor(p.argb());
            } else {
               menu.setOverlayColor(p.argb());
            }
         }
      });
      registrar.playToClient(AeroOverlayPayloads.WingMotion.TYPE, AeroOverlayPayloads.WingMotion.CODEC, (p, context) -> clientMotion.accept(p));
      registrar.playToClient(AeroOverlayPayloads.MeshData.TYPE, AeroOverlayPayloads.MeshData.CODEC, (p, context) -> clientMesh.accept(p));
      registrar.playToClient(AeroOverlayPayloads.WingSkin.TYPE, AeroOverlayPayloads.WingSkin.CODEC, (p, context) -> clientWing.accept(p));
      registrar.playToClient(AeroOverlayPayloads.BodySkin.TYPE, AeroOverlayPayloads.BodySkin.CODEC, (p, context) -> clientBodies.accept(p));
      registrar.playToClient(AeroOverlayPayloads.State.TYPE, AeroOverlayPayloads.State.CODEC, (p, context) -> clientState.accept(p));
      registrar.playToServer(AeroOverlayPayloads.Color.TYPE, AeroOverlayPayloads.Color.CODEC, (p, context) -> {
         Player player = context.player();
         if (player.containerMenu instanceof AeroControllerMenu menu && menu.containerId == p.containerId() && menu.stillValid(player)) {
            if (p.edge()) {
               menu.setEdgeColor(p.argb());
            } else {
               menu.setOverlayColor(p.argb());
            }
         }
      });
   }
}
