// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;

/** Renders the two offset gear trains and the spoked flywheel along the block shaft. */
final class PitchControllerRenderer implements BlockEntityRenderer<PitchControllerBlockEntity> {
    static final ModelResourceLocation COG = model("create", "block/cogwheel_shaftless");
    static final ModelResourceLocation LARGE_COG = model("create", "block/large_cogwheel_shaftless");
    static final ModelResourceLocation SHAFT = model("aerodynamics", "block/pitch_controller_shaft");
    static final ModelResourceLocation RODS = model("aerodynamics", "block/pitch_controller_rods");
    static final ModelResourceLocation FLYWHEEL = model("aerodynamics", "block/pitch_controller_flywheel");
    record Part(String name, ModelResourceLocation model, float x, float y, float z, float scale,
                float phase, float ratio) {}
    static final java.util.List<Part> PARTS = parts();

    private static java.util.List<Part> parts() {
        var parts = new java.util.ArrayList<>(java.util.List.of(
            new Part("flywheel", FLYWHEEL, 0, 0, 0, .81f, 0, 1),
            new Part("upper_small", COG, 0, .278f, 0, .22f, 0, 1),
            new Part("upper_large", LARGE_COG, 0, .16875f, 0, .29f, 0, 1),
            new Part("lower_large", LARGE_COG, 0, -.16875f, 0, .29f, 0, 1),
            new Part("lower_small", COG, 0, -.278f, 0, .22f, 0, 1)));
        for (boolean upper : new boolean[]{true, false}) {
            for (String corner : java.util.List.of("nw", "ne", "sw", "se")) {
                parts.add(new Part((upper ? "upper_" : "lower_") + corner, COG,
                    corner.endsWith("w") ? -.225f : .225f, upper ? .16875f : -.16875f,
                    corner.startsWith("n") ? -.225f : .225f, .155f, 22.5f, -2));
            }
        }
        return java.util.List.copyOf(parts);
    }

    PitchControllerRenderer(BlockEntityRendererProvider.Context context) {}

    private static ModelResourceLocation model(String namespace, String path) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(namespace, path));
    }

    @Override
    public void render(PitchControllerBlockEntity controller, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        float angle = controller.angle(partial);
        var facing = controller.getBlockState().getValue(PitchControllerBlock.FACING).getNormal();
        pose.pushPose();
        pose.translate(.5, .5, .5);
        pose.mulPose(new org.joml.Quaternionf().rotationTo(0, 1, 0, facing.getX(), facing.getY(), facing.getZ()));
        pose.translate(-.5, -.5, -.5);
        draw(SHAFT, .5f, .5f, .5f, 1, angle, pose, buffers, light, overlay);
        draw(RODS, .5f, .5f, .5f, 1, 0, pose, buffers, light, overlay);
        for (Part part : PARTS) {
            draw(part.model(), .5f + part.x(), .5f + part.y(), .5f + part.z(), part.scale(),
                part.phase() + angle * part.ratio(), pose, buffers, light, overlay);
        }
        pose.popPose();
    }

    private static void draw(ModelResourceLocation id, float x, float y, float z, float scale, float degrees,
                             PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var mc = Minecraft.getInstance();
        var model = mc.getModelManager().getModel(id);
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(Axis.YP.rotationDegrees(degrees));
        pose.scale(scale, scale, scale);
        pose.translate(-.5f, -.5f, -.5f);
        mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(), buffers.getBuffer(RenderType.solid()),
            Blocks.AIR.defaultBlockState(), model, 1, 1, 1, light, overlay);
        pose.popPose();
    }
}
