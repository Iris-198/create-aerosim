// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.block.state.BlockState;

final class IntegratedWings {
    private IntegratedWings() {}

    static boolean assembled(KinematicContraption contraption, Map<Long, BlockState> blocks) {
        Object controller = FlapCompatibility.controller(contraption);
        return FlapCompatibility.synaxis(controller) || FlapCompatibility.fcc(controller) || FlapCompatibility.compactBearing(controller)
            || blocks.values().stream().anyMatch(FlapCompatibility::isIntegratedSail);
    }

    static List<WingRecognition.Region> standalone(Map<Long, BlockState> blocks, Collection<LiftProviderContext> providers) {
        if (blocks.values().stream().noneMatch(FlapCompatibility::isIntegratedSail)) return List.of();
        Set<Long> outside = WingRecognition.exterior(blocks);
        var result = new ArrayList<WingRecognition.Region>();
        SailCompatibility.discover(blocks, providers).forEach((position, sail) -> {
            if (outside.contains(position) && FlapCompatibility.isIntegratedSail(sail.state())) {
                result.add(new WingRecognition.Region(sail, Set.of(position), .125));
            }
        });
        return result;
    }

    static WingRecognition.Region exposedGroup(Map<Long, BlockState> blocks, Map<Long, LiftProviderContext> sails) {
        if (sails.isEmpty()) return null;
        Set<Long> outside = WingRecognition.exterior(blocks);
        var exposed = new java.util.TreeSet<Long>();
        for (long position : sails.keySet()) if (outside.contains(position)) exposed.add(position);
        if (exposed.isEmpty()) return null;
        var anchor = exposed.stream().map(sails::get).filter(s -> FlapCompatibility.isIntegratedSail(s.state()))
            .findFirst().orElseGet(() -> sails.get(exposed.first()));
        return new WingRecognition.Region(anchor, exposed, .125);
    }
}
