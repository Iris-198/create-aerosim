// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.serialization.MapCodec;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The aerodynamic controller.
 *
 * Right-click to fit and activate, sneak + right-click to switch it off. While
 * off, the ship keeps the stock Aeronautics behaviour: this block still receives
 * the lift callback but contributes nothing.
 */
public class AeroControllerBlock extends BaseEntityBlock implements BlockSubLevelLiftProvider {

    public static final MapCodec<AeroControllerBlock> CODEC = simpleCodec(AeroControllerBlock::new);

    /** Which way the ship's nose points. The player sets it by placement. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public AeroControllerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AeroControllerBlockEntity(pos, state);
    }

    // ---------------------------------------------------------------- Sable

    @Override
    public Direction sable$getNormal(BlockState state) {
        return SableAeroBridge.normal(state);
    }

    @Override
    public void sable$contributeLiftAndDrag(LiftProviderContext ctx,
                                            ServerSubLevel subLevel,
                                            @Nullable Pose3d localPose,
                                            double timeStep,
                                            Vector3dc linearVelocity,
                                            Vector3dc angularVelocity,
                                            Vector3d linearImpulse,
                                            Vector3d angularImpulse,
                                            @Nullable LiftProviderGroup group) {
        SableAeroBridge.contribute(this, ctx, subLevel, localPose, timeStep,
                linearVelocity, angularVelocity, linearImpulse, angularImpulse);
    }

    // ------------------------------------------------------------ gameplay

    @Override protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack,
            BlockState state,Level level,BlockPos pos,Player player,net.minecraft.world.InteractionHand hand,BlockHitResult hit) {
        if(stack.getItem() instanceof WingPlannerItem){WingPlannerItem.interact(level,pos,player,hand);return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide());}
        if(stack.getItem() instanceof AeroGogglesItem) {
            AeroGogglesItem.interactController(level,pos,player,hand);
            return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        // Empty main hand must not steal an off-hand goggles interaction.
        for(var hand:net.minecraft.world.InteractionHand.values())if(player.getItemInHand(hand).getItem() instanceof AeroGogglesItem) {
            AeroGogglesItem.interactController(level,pos,player,hand);
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof AeroControllerBlockEntity controller)) {
            return InteractionResult.PASS;
        }

        player.openMenu(controller, buf -> buf.writeBlockPos(pos));


        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.END_ROD,
                    pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5,
                    6, 0.25, 0.15, 0.25, 0.01);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock())
                && level.getBlockEntity(pos) instanceof AeroControllerBlockEntity controller) {
            controller.onRemoved();
        }
        super.onRemove(state, level, pos, newState, moved);
    }
}
