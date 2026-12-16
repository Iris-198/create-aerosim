// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.SkinSdf;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

/** 对照拟合时的边界包络，仅边界新增、拆除或更换形状需要重新拟合。 */
public final class BoundarySnapshot {
    private final Map<Long, BlockState> original;
    private final Map<Long, BlockState> boundary=new HashMap<>();
    private final SkinSdf skin;
    private final double margin;
    private final boolean ignoreProviders;
    public BoundarySnapshot(Map<Long,BlockState> blocks,SkinSdf skin,double margin) {
        this(blocks,skin,margin,false);
    }
    public BoundarySnapshot(Map<Long,BlockState> blocks,SkinSdf skin,double margin,boolean ignoreProviders) {
        this.original=new HashMap<>();this.skin=skin;this.margin=margin;this.ignoreProviders=ignoreProviders;
        for(var entry:blocks.entrySet())if(!ignored(entry.getValue()))original.put(entry.getKey(),entry.getValue());
        for(var entry:original.entrySet())if(nearBoundary(BlockPos.of(entry.getKey())))
            boundary.put(entry.getKey(),entry.getValue());
    }
    public boolean nearBoundary(BlockPos position) {
        double[] bounds=skin.bounds();double x=position.getX()+.5,y=position.getY()+.5,z=position.getZ()+.5;
        if(x<bounds[0]-margin-1 || x>bounds[3]+margin+1 || y<bounds[1]-margin-1
                || y>bounds[4]+margin+1 || z<bounds[2]-margin-1 || z>bounds[5]+margin+1)return false;
        double min=skin.sdf(x,y,z),max=min;
        for(int corner=0;corner<8;corner++) {
            double d=skin.sdf(x+((corner&1)==0?-.5:.5),y+((corner&2)==0?-.5:.5),z+((corner&4)==0?-.5:.5));
            min=Math.min(min,d);max=Math.max(max,d);
        }
        return min<=margin && max>=-margin;
    }
    public boolean changed(BlockPos pos,BlockState current) {
        BlockState old=original.get(pos.asLong());
        if(ignored(current))current=null;
        if(equivalent(old,current))return false;
        return boundary.containsKey(pos.asLong()) || nearBoundary(pos);
    }
    /** 埋帆也是翼定义的一部分；普通内部材料修改仍然忽略。 */
    public void watchAnchor(long key){if(original.containsKey(key))boundary.put(key,original.get(key));}
    public boolean changed(Map<Long,BlockState> current) {
        for(var e:boundary.entrySet())if(!equivalent(e.getValue(),current.get(e.getKey())))return true;
        for(var e:current.entrySet())if(changed(BlockPos.of(e.getKey()),e.getValue()))return true;
        return false;
    }
    private boolean ignored(BlockState state) {
        return state!=null&&(HullBlockGeometry.ignored(state)||ignoreProviders&&SailCompatibility.isProvider(state));
    }
    private static boolean equivalent(BlockState a,BlockState b) {
        if(a==null||a.isAir())return b==null||b.isAir();
        if(b==null||b.isAir())return false;
        if(SailCompatibility.isProvider(a)||SailCompatibility.isProvider(b))return a==b;
        return a==b||a.getBlock()==b.getBlock()&&PlacementGeometry.variable(a);
    }
}
