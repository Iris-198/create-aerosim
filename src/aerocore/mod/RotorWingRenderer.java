// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import dev.ryanhcode.sable.Sable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3d;

@EventBusSubscriber(modid = "aerodynamics", value = Dist.CLIENT)
final class RotorWingRenderer {
    private static final RenderType SKIN = RenderType.create("aero_rotor_skin", DefaultVertexFormat.POSITION_COLOR,
        VertexFormat.Mode.TRIANGLES, 65536, false, true, RenderType.CompositeState.builder()
            .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setCullState(RenderStateShard.NO_CULL)
            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
            .createCompositeState(false));
    private record Wing(int entityId, RotorWingPlan.View plan, float angle, float[] vertices) {}
    private static Map<UUID, Wing> active = Map.of();
    private static ClientLevel level;
    private static long received;

    private RotorWingRenderer() {}

    static void receive(RotorPitchState packet) {
        var client = Minecraft.getInstance();
        if (client.level == null || !client.level.dimension().location().equals(packet.dimension())) return;
        var next = new HashMap<UUID, Wing>();
        for (var rotor : packet.rotors()) {
            var previous = level == client.level ? active.get(rotor.id()) : null;
            var plan = rotor.plan() == null && previous != null ? previous.plan() : rotor.plan();
            if (plan == null) continue;
            if (previous != null && plan == previous.plan() && rotor.angle() == previous.angle()
                && rotor.entityId() == previous.entityId()) next.put(rotor.id(), previous);
            else next.put(rotor.id(), new Wing(rotor.entityId(), plan, rotor.angle(), plan.vertices(rotor.angle())));
        }
        level = client.level;
        received = level.getGameTime();
        active = next;
    }

    @SubscribeEvent
    public static void draw(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || active.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (level != mc.level || level.getGameTime() - received > 12) {
            active = Map.of();
            return;
        }
        if (mc.player == null || !RotorPitchState.visibleTo(AeroGogglesItem.isEnabled(mc.player),
                AeroGogglesItem.flag(AeroGogglesItem.worn(mc.player), "SkinVisible", true))) return;
        var camera = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var entry : active.entrySet()) {
            var wing = entry.getValue();
            if (!(level.getEntity(wing.entityId()) instanceof ControlledContraptionEntity entity)
                    || !entry.getKey().equals(entity.getUUID()) || !entity.isAlive()) continue;
            var sub = Sable.HELPER.getContainingClient(entity);
            var pose = event.getPoseStack().last().pose();
            var output = buffers.getBuffer(SKIN);
            var position = new Vector3d();
            for (int i = 0; i < wing.vertices().length; i += 3) {
                var world = entity.toGlobalVector(new Vec3(wing.vertices()[i], wing.vertices()[i + 1], wing.vertices()[i + 2]), partial);
                position.set(world.x, world.y, world.z);
                if (sub != null) sub.renderPose().transformPosition(position);
                output.addVertex(pose, (float) (position.x - camera.x), (float) (position.y - camera.y),
                    (float) (position.z - camera.z)).setColor(94, 217, 230, 118);
            }
        }
        buffers.endBatch(SKIN);
    }
}
