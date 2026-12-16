// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** A session owns tentative choices. Only the frontier and selected blocks can be targeted. */
final class WingMaterialFrontier {
    static final int LIMIT = 4096;
    final AeroRegistry.ShipAero ship;
    final SailWing wing;
    final Map<Long,BlockState> blocks;
    private final Set<Long> sails;
    private final Set<Long> anchors;
    private final Set<Long> exterior;
    private final BlockGetter getter;
    private final Map<Long,SailWing> otherWings = new HashMap<>();
    private final Map<Long,Boolean> eligible = new HashMap<>();

    WingMaterialFrontier(AeroRegistry.ShipAero ship, SailWing wing) {
        this.ship = ship;
        this.wing = wing;
        var moving = wing.contraption();
        blocks = moving == null ? ship.blocks : ShipFitter.readMovingBlocks(moving);
        getter = moving == null ? ship.subLevel.getLevel() : AssemblyBlocks.of(moving, blocks);
        var memberSails = new HashSet<Long>();
        for (long position : wing.positions()) if (SailCompatibility.isSail(blocks.get(position))) memberSails.add(position);
        sails = Set.copyOf(memberSails);
        exterior = wing.integrated() && !memberSails.isEmpty() ? WingRecognition.exterior(blocks) : Set.of();
        if (wing.integrated()) memberSails.retainAll(exterior);
        anchors = Set.copyOf(memberSails);
        for (var other : ship.wings) if (other != wing && other.contraption() == moving) {
            for (long position : other.positions()) otherWings.put(position, other);
        }
    }

    Set<Long> original() {
        var result = new TreeSet<Long>();
        for (long key : ship.settings().selectedFor(wing.scope(), sails)) if (ordinary(key)) result.add(key);
        return result;
    }

    private boolean ordinary(long key) {
        return eligible.computeIfAbsent(key, p -> {
            BlockState state = blocks.get(p);
            return state != null && !state.isAir() && !otherWings.containsKey(p) && !SailCompatibility.isSail(state)
                && (!wing.integrated() || exterior.contains(p))
                && !HullBlockGeometry.ignored(state) && !(state.getBlock() instanceof AeroControllerBlock)
                && WingBlockShape.usable(state,getter,BlockPos.of(p));
        });
    }

    Set<Long> candidates(Set<Long> selected) {
        return candidates(selected,LIMIT);
    }

    Set<Long> candidates(Set<Long> selected, int limit) {
        if (anchors.isEmpty()) return Set.of();
        var found = new TreeSet<Long>();
        found.addAll(selected);
        var seeds = new HashSet<>(anchors);
        for (long key : selected) if (ordinary(key)) seeds.add(key);
        var mergeChoices = new HashMap<SailWing,Boolean>();
        for (long seed : seeds) for (var pos : WingAssembler.neighbors(BlockPos.of(seed))) {
            long key = pos.asLong();
            if (found.size() >= limit) return found;
            var other = otherWings.get(key);
            if (ordinary(key) || other != null && anchors.contains(seed) && diagonal(seed,key)
                && mergeChoices.computeIfAbsent(other, w -> WingMerges.compatible(wing,w))) found.add(key);
        }
        return found;
    }

    private static boolean diagonal(long a, long b) {
        BlockPos x = BlockPos.of(a), y = BlockPos.of(b);
        return Math.abs(x.getX()-y.getX()) + Math.abs(x.getY()-y.getY()) + Math.abs(x.getZ()-y.getZ()) >= 2;
    }

    private Set<Long> reachable(Set<Long> chosen) {
        var remaining = new HashSet<>(chosen);
        var visited = new TreeSet<Long>();
        var queue = new ArrayDeque<Long>(anchors);
        while (!queue.isEmpty()) {
            for (var p : WingAssembler.neighbors(BlockPos.of(queue.removeFirst()))) {
                long key = p.asLong();
                if (remaining.contains(key) && ordinary(key)) {
                    remaining.remove(key);
                    visited.add(key);
                    queue.add(key);
                }
            }
        }
        return visited;
    }

    void prune(Set<Long> selected) {
        var connected = reachable(selected);
        selected.removeIf(key -> ordinary(key) && !connected.contains(key));
    }

    void validate(Set<Long> chosen) {
        if (chosen.size() > LIMIT || anchors.isEmpty()) throw new IllegalArgumentException("翼块选择不可用");
        var connected = reachable(chosen);
        var initial = candidates(Set.of());
        var other = new HashSet<SailWing>();
        for (long key : chosen) {
            if (connected.contains(key)) continue;
            var target = otherWings.get(key);
            if (target == null || !initial.contains(key)) throw new IllegalArgumentException("翼块必须连续贴合原翼");
            other.add(target);
        }
        if (other.size() > 1) throw new IllegalArgumentException("每次只能手动合并两片普通翼面");
    }

    List<PlannerPayloads.Material> rows() {
        if (!wing.enabled() || ship.buriedWings.contains(wing)) return List.of();
        Set<Long> selected = original();
        var rows = new ArrayList<PlannerPayloads.Material>();
        BlockPos origin = BlockPos.of(wing.leader());
        for (long key : candidates(selected)) {
            var p = BlockPos.of(key).subtract(origin);
            String name = "("+p.getX()+","+p.getY()+","+p.getZ()+") " + (otherWings.containsKey(key) ? "合并翼面 · " : "")
                + blocks.get(key).getBlock().getName().getString();
            rows.add(new PlannerPayloads.Material(key, name.length() > 150 ? name.substring(0,150) : name, selected.contains(key)));
        }
        return List.copyOf(rows);
    }
}
