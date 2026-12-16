// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** Freezes variable states at the first assembled snapshot, preserving the actual assembled shape. */
final class AssemblyBlocks implements BlockGetter {
    private static final Map<KinematicContraption,Map<Long,BlockState>> INITIAL=new WeakHashMap<>();
    private final Map<Long,BlockState> states;
    private final BlockGetter delegate;
    private AssemblyBlocks(Map<Long,BlockState> states,BlockGetter delegate){this.states=states;this.delegate=delegate;}
    static synchronized AssemblyBlocks of(KinematicContraption c,Map<Long,BlockState> live) {
        var stored=INITIAL.computeIfAbsent(c,k->new HashMap<>());stored.keySet().retainAll(live.keySet());
        var result=new HashMap<Long,BlockState>();
        for(var e:live.entrySet()) {
            BlockState state=e.getValue(),old=stored.get(e.getKey());
            if(old==null||old.getBlock()!=state.getBlock()){old=state;stored.put(e.getKey(),old);}
            result.put(e.getKey(),PlacementGeometry.variable(state)?old:state);
        }
        return new AssemblyBlocks(Map.copyOf(result),c.sable$blockGetter());
    }
    public BlockState getBlockState(BlockPos pos){return states.getOrDefault(pos.asLong(),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());}
    public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos pos){return delegate.getBlockEntity(pos);}
    public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos){return getBlockState(pos).getFluidState();}
    public int getHeight(){return delegate.getHeight();}public int getMinBuildHeight(){return delegate.getMinBuildHeight();}
}
