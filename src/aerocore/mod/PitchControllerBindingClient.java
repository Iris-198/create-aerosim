// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.content.equipment.wrench.WrenchItem;
import dev.ryanhcode.sable.Sable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3d;

@EventBusSubscriber(modid = "aerodynamics", bus = Bus.GAME, value = Dist.CLIENT)
final class PitchControllerBindingClient {
    private record Overlay(ClientLevel level, PitchControllerBindingState state, long expires) {}
    private enum BoxColor {
        CONTROLLER(.21f,.75f,1f), BOUND(.15f,1f,.25f), AVAILABLE(1f,.58f,.08f), UNAVAILABLE(.95f,.22f,.25f);
        final float r,g,b;
        BoxColor(float r,float g,float b) { this.r=r;this.g=g;this.b=b; }
    }
    private static volatile Overlay overlay;

    private PitchControllerBindingClient() {}

    static void receive(PitchControllerBindingState state) {
        var level = Minecraft.getInstance().level;
        overlay = level == null || !state.active() && state.bound() == null ? null
            : new Overlay(level, state, state.active() ? Long.MAX_VALUE : level.getGameTime() + 50);
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        var current = overlay;
        var mc = Minecraft.getInstance();
        if (current == null) return;
        if (mc.level != current.level() || mc.level.getGameTime() >= current.expires() || mc.player == null) {
            overlay = null;
            return;
        }
        if (!(mc.player.getMainHandItem().getItem() instanceof WrenchItem)) return;
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.debugFilledBox();
        var vertices = buffers.getBuffer(type);
        var camera = event.getCamera().getPosition();
        double projection = Math.abs(event.getProjectionMatrix().m11()) * mc.getWindow().getHeight();
        var pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        var state = current.state();
        if (state.active() && state.controller() != null)
            draw(pose, vertices, state.controller(), BoxColor.CONTROLLER, camera, projection);
        for (var candidate : state.candidates()) {
            if (candidate.position().equals(state.bound())) continue;
            draw(pose, vertices, candidate.position(), candidate.available() ? BoxColor.AVAILABLE : BoxColor.UNAVAILABLE,
                camera, projection);
        }
        if (state.bound() != null) draw(pose, vertices, state.bound(), BoxColor.BOUND, camera, projection);
        pose.popPose();
        buffers.endBatch(type);
    }

    private static void draw(PoseStack pose, VertexConsumer vertices, BlockPos pos, BoxColor color,
                             Vec3 camera, double projection) {
        var center = new Vector3d(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
        var sub = Sable.HELPER.getContainingClient(pos);
        if (sub != null) sub.renderPose().transformPosition(center);
        pose.pushPose();
        pose.translate(center.x, center.y, center.z);
        if (sub != null) pose.mulPose(new Quaternionf(sub.renderPose().orientation()));
        double distance = center.distance(camera.x, camera.y, camera.z);
        double halfWidth = Math.clamp(3.75 * distance / Math.max(1, projection), .012, .20);
        double extent = .52 + halfWidth;
        // Keep the bars outside the block volume. Each axis gets four solid edges.
        for (int i=-1;i<=1;i+=2) for (int j=-1;j<=1;j+=2) {
            double a=i*extent,b=j*extent;
            bar(pose, vertices, color, -extent-halfWidth,a-halfWidth,b-halfWidth,extent+halfWidth,a+halfWidth,b+halfWidth);
            bar(pose, vertices, color, a-halfWidth,-extent-halfWidth,b-halfWidth,a+halfWidth,extent+halfWidth,b+halfWidth);
            bar(pose, vertices, color, a-halfWidth,b-halfWidth,-extent-halfWidth,a+halfWidth,b+halfWidth,extent+halfWidth);
        }
        pose.popPose();
    }

    private static void bar(PoseStack pose, VertexConsumer vertices, BoxColor color,
                            double x0,double y0,double z0,double x1,double y1,double z1) {
        LevelRenderer.addChainedFilledBoxVertices(pose,vertices,x0,y0,z0,x1,y1,z1,color.r,color.g,color.b,.83f);
    }
}
