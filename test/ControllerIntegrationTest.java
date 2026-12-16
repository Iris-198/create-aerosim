// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingProfile;
import aerocore.skin.SkinCodec;
import dev.ryanhcode.sable.api.block.propeller.BlockEntityPropeller;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;

public final class ControllerIntegrationTest {
    public static void main(String[] args) {
        checkClientStateAndLayout();
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        Bootstrap.bootStrap();
        checkNativeSailRecognition();
        checkPublishedFit();
        System.out.println("ControllerIntegrationTest: menu synchronization, grid, and native sail skin passed");
    }

    private static void checkPublishedFit(){
        var surface=new aerocore.WingSurface(0,0,0,1,0,0,0,0,1,0,1,0,WingProfile.LOW_SPEED,
            aerocore.WingPlanform.rectangle(2,4),.125);
        var wing=new SailWing(surface,Set.of(0L),0L,null);
        var captured=new WingSettings();
        var expected=captured.domain(wing);
        var published=new WingSettings();
        published.loadFitted(captured);
        require(published.domain(wing)==expected,"Publishing fitted settings must reuse the worker's compiled wing");
        published.toggleControl(wing);
        require(published.domain(wing)!=expected,"Editing the wing invalidates the published domain");
        var part=new IslandGeometry.Part(java.util.UUID.randomUUID(),surface.mesh(),new dev.ryanhcode.sable.companion.math.Pose3d());
        IslandGeometry.bake(List.of(part));
        require(part.geometry.count==part.mesh.tCount-part.mesh.qCount&&part.geometry.compression.count()>0,
            "An isolated hull has physical pressure panels after the one-pass fit");
        require(java.util.Arrays.stream(part.coefficients.exposure()).allMatch(value->value==1),
            "An isolated hull must have full exposure");
    }

    private static void checkClientStateAndLayout() {
        var slot = PitchControllerMenu.sync(null, () -> { throw new AssertionError("Client evaluated server state"); });
        slot.set(2);
        require(slot.get() == 2, "Client must retain the server bearing result");
        slot.set(0);
        require(slot.get() == 0, "Client must clear stale bearing and power values");
        for (int row = 0; row < PitchControllerLayout.ROWS; row++) {
            int y = PitchControllerLayout.frequencyY(row);
            require(y + PitchControllerLayout.SLOT_SIZE <= 122, "Frequency slots overlap the inventory");
            require(PitchControllerLayout.frequencyX(1) - PitchControllerLayout.frequencyX(0) > PitchControllerLayout.SLOT_SIZE,
                "A and B slots overlap");
        }
        require(PitchControllerLayout.HOTBAR_Y + PitchControllerLayout.SLOT_SIZE < PitchControllerLayout.FOOTER_TOP,
            "The hotbar overlaps the footer");
    }

    private static void checkNativeSailRecognition() {
        var a = new BlockPos(1, 0, 0);
        var b = new BlockPos(2, 0, 0);
        var blade = Blocks.OAK_TRAPDOOR.defaultBlockState();
        var hub = Blocks.STONE.defaultBlockState();
        var blocks = Map.of(a.asLong(), blade, b.asLong(), blade, BlockPos.ZERO.asLong(), hub);
        var sails = NativePropeller.sails(new Bearing(List.of(a, b)), blocks, List.of());
        require(sails.keySet().equals(Set.of(a.asLong(), b.asLong())), "Native-only sail positions were discarded");
        var report = WingRecognition.identifyKnownSails(blocks, sails, pos -> true);
        var wings = WingAssembler.recognized(report, null, Direction.EAST, WingProfile.LOW_SPEED,
            new Vector3d(0, 0, .5), new Vector3d(0, 1, 0), Map.of(), blocks, EmptyBlockGetter.INSTANCE);
        require(wings.size() == 1 && wings.getFirst().positions().equals(sails.keySet()),
            "Native blade positions did not become a planner wing");
        byte[] blob = AeroOverlaySync.prepareWing(wings.getFirst(), new WingSettings());
        require(SkinCodec.decode(blob).tCount > 0, "Recognized native blade did not produce a transferable skin");
        require(!MovingHull.pressureOwns(a.asLong(), blade, SailMode.COMPATIBLE, Set.of(), sails.keySet()),
            "Native-only blades must stay out of the moving hull pressure fit");
        require(MovingHull.pressureOwns(BlockPos.ZERO.asLong(), hub, SailMode.COMPATIBLE, Set.of(), sails.keySet()),
            "The hub should still be part of the moving hull");
    }

    private static final class Bearing implements BlockEntityPropeller {
        private final List<BlockPos> sailPositions;
        Bearing(List<BlockPos> sails) { sailPositions = sails; }
        @Override public Direction getBlockDirection() { return Direction.NORTH; }
        @Override public double getAirflow() { return 0; }
        @Override public double getThrust() { return 0; }
        @Override public boolean isActive() { return true; }
        @Override public Level getLevel() { return null; }
        @Override public BlockPos getBlockPos() { return BlockPos.ZERO; }
    }

    private static void require(boolean assertion, String message) {
        if (!assertion) throw new AssertionError(message);
    }
}
