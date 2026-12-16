// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Uses the same supplied mesh and translucent glass texture as the placed controller. */
final class AeroControllerItemRenderer extends BlockEntityWithoutLevelRenderer {
    AeroControllerItemRenderer(){
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(),Minecraft.getInstance().getEntityModels());
    }
    @Override public void renderByItem(ItemStack stack,ItemDisplayContext context,PoseStack pose,
            MultiBufferSource buffers,int light,int overlay){
        AeroControllerRenderer.drawController(pose, buffers, light, overlay);
    }
}
