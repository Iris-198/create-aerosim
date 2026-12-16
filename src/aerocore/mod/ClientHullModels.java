// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.HullSolid.Point;
import aerocore.skin.VisualVoxels;
import aerocore.skin.VisualVoxels.Geometry;
import aerocore.skin.VisualVoxels.Triangle;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Used by the integrated server for procedural models with no static elements. */
final class ClientHullModels {
    private ClientHullModels() { }

    static Geometry geometry(BlockState state, BlockGetter getter, BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSingleplayerServer() == null || mc.level == null) return VisualBlockGeometry.EMPTY;
        var model = mc.getBlockRenderer().getBlockModel(state);
        if (model == mc.getModelManager().getMissingModel()) return VisualBlockGeometry.EMPTY;
        var triangles = new ArrayList<Triangle>();
        try {
            var view = new IsolatedBlock(getter, mc.level, pos, state);
            var data = model.getModelData(view, pos, state, ModelData.EMPTY);
            Direction[] sides = Direction.values();
            for (int i = -1; i < sides.length; i++) {
                Direction face = i < 0 ? null : sides[i];
                var quads = model.getQuads(state, face, RandomSource.create(state.getSeed(pos)), data, null);
                for (var quad : quads) {
                    int[] v = quad.getVertices();
                    if (v.length % 4 != 0 || v.length < 12 || triangles.size() >= 4096) return VisualBlockGeometry.EMPTY;
                    int stride = v.length / 4;
                    Point a = vertex(v, 0), b = vertex(v, stride), c = vertex(v, 2 * stride), d = vertex(v, 3 * stride);
                    triangles.add(new Triangle(a, b, c));
                    triangles.add(new Triangle(a, c, d));
                }
            }
        } catch (RuntimeException unavailableModelData) {
            return VisualBlockGeometry.EMPTY;
        }
        return VisualVoxels.geometry(triangles);
    }

    private static Point vertex(int[] data, int at) {
        return new Point(Float.intBitsToFloat(data[at]), Float.intBitsToFloat(data[at + 1]), Float.intBitsToFloat(data[at + 2]));
    }

    private record IsolatedBlock(BlockGetter blocks, BlockAndTintGetter lighting, BlockPos origin, BlockState state)
            implements BlockAndTintGetter {
        public BlockEntity getBlockEntity(BlockPos pos) { return pos.equals(origin) ? blocks.getBlockEntity(pos) : null; }
        public BlockState getBlockState(BlockPos pos) { return pos.equals(origin) ? state : Blocks.AIR.defaultBlockState(); }
        public FluidState getFluidState(BlockPos pos) { return Fluids.EMPTY.defaultFluidState(); }
        public int getHeight() { return blocks.getHeight(); }
        public int getMinBuildHeight() { return blocks.getMinBuildHeight(); }
        public float getShade(Direction side, boolean shade) { return 1; }
        public LevelLightEngine getLightEngine() { return lighting.getLightEngine(); }
        public int getBlockTint(BlockPos pos, ColorResolver resolver) { return -1; }
    }
}
