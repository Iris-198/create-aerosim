// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.function.Function;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.model.IModelBuilder;
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.model.geometry.IGeometryBakingContext;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;
import net.neoforged.neoforge.client.model.geometry.IUnbakedGeometry;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Minecraft-style stepped visor inspired by the reference; merged quads and pixel palette. */
public final class VisorGeometry implements IUnbakedGeometry<VisorGeometry> {
    public static final IGeometryLoader<VisorGeometry> LOADER=(json,context)->new VisorGeometry();
    static boolean oldLightOverlay(VisorMesh mesh,int quad) {
        return mesh.vertex(mesh.quadIndex(quad,0),8)>.5;
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker,
                           Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        var material = context.hasMaterial("visor") ? context.getMaterial("visor") : new Material(
            TextureAtlas.LOCATION_BLOCKS, ResourceLocation.fromNamespaceAndPath("aerodynamics", "item/aero_goggles_model"));
        var sprite = sprites.apply(material);
        var hint = context.getRenderTypeHint();
        var types = hint == null ? RenderTypeGroup.EMPTY : context.getRenderType(hint);
        var builder = IModelBuilder.of(false, false, false, context.getTransforms(), overrides, sprite, types);
        var mesh = VisorMesh.get();
        var rotation = state.getRotation();
        var positionMatrix = rotation.getMatrix();
        var normalMatrix = rotation.getNormalMatrix();

        for (int quad = 0; quad < mesh.quadCount(); quad++) {
            if (oldLightOverlay(mesh, quad)) continue;
            for (int side = 0; side < 2; side++) {
                int[] packed = new int[32];
                var faceNormal = new Vector3f();
                float sign = side == 0 ? 1 : -1;
                for (int corner = 0; corner < 4; corner++) {
                    int index = mesh.quadIndex(quad, side == 0 ? corner : 3 - corner);
                    int offset = corner * 8;
                    var position = new Vector4f(.5f + mesh.vertex(index, 0)/16,
                        .5f - (mesh.vertex(index, 1) + 5.2f)/16, .5f - mesh.vertex(index, 2)/16, 1);
                    positionMatrix.transform(position);
                    packed[offset] = Float.floatToRawIntBits(position.x);
                    packed[offset + 1] = Float.floatToRawIntBits(position.y);
                    packed[offset + 2] = Float.floatToRawIntBits(position.z);
                    packed[offset + 3] = 0xffffffff;
                    packed[offset + 4] = Float.floatToRawIntBits(sprite.getU(mesh.vertex(index, 3)));
                    packed[offset + 5] = Float.floatToRawIntBits(sprite.getV(mesh.vertex(index, 4)));
                    var normal = new Vector3f(sign * mesh.vertex(index, 5), -sign * mesh.vertex(index, 6),
                        -sign * mesh.vertex(index, 7));
                    normalMatrix.transform(normal).normalize();
                    packed[offset + 7] = ((int)(normal.x * 127) & 255)
                        | (((int)(normal.y * 127) & 255) << 8) | (((int)(normal.z * 127) & 255) << 16);
                    faceNormal.add(normal);
                }
                builder.addUnculledFace(new BakedQuad(packed, -1,
                    Direction.getNearest(faceNormal.x, faceNormal.y, faceNormal.z), sprite, true, false));
            }
        }
        return builder.build();
    }
}
