// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/** Draws the supplied Blockbench housing and animates its aircraft bone independently. */
public final class AeroControllerRenderer implements BlockEntityRenderer<AeroControllerBlockEntity> {
    static final ResourceLocation MESH = ResourceLocation.fromNamespaceAndPath(
        "aerodynamics", "renderer/aero_controller.json");
    static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
        "aerodynamics", "textures/block/aero_controller_model.png");
    static final ResourceLocation ETCHING = ResourceLocation.fromNamespaceAndPath(
        "aerodynamics", "textures/block/aero_controller_glass_etching.png");
    private static volatile Mesh mesh;
    private final Map<AeroControllerBlockEntity, PitotRotation> headings = new WeakHashMap<>();
    private final Map<AeroControllerBlockEntity, FlightAnimation> flight = new WeakHashMap<>();

    private record Quad(float[] positions, float[] uv, float[] normal) {}
    private record Mesh(List<Quad> shell, List<Quad> accents, List<Quad> glass, List<Quad> etching, List<Quad> aircraft,
                        float[] pivot, float[][] support, float baseTop, Idle idle) {}
    record FlightPose(float pitch, float clearance) {}

    static final class FlightAnimation {
        private static final double RISE_TICKS = 36;
        private double lastTick = Double.NaN;
        private double progress;
        private double cycle;
        private boolean active;

        FlightPose sample(double tick, boolean enabled, Idle idle, float restPitch) {
            if (Double.isFinite(lastTick)) {
                double elapsed = Math.max(0, tick - lastTick);
                if (active) {
                    cycle = (cycle + Math.max(0, elapsed - (1 - progress) * RISE_TICKS) / 20) % idle.duration();
                }
                progress = Math.clamp(progress + (active ? elapsed : -elapsed) / RISE_TICKS, 0, 1);
                if (progress == 0) cycle = 0;
            }
            lastTick = tick;
            active = enabled;
            float blend = (float) (progress * progress * (3 - 2 * progress));
            float pitch = restPitch + blend * (idle.pitchAt(cycle) - restPitch);
            return new FlightPose(pitch, blend * (2 / 16f + idle.liftAt(cycle)));
        }
    }
    private record Key(double time, float value, boolean easeOutQuad) {}
    record Idle(double duration, List<Key> pitch, List<Key> lift) {
        float pitchAt(double seconds) { return interpolate(pitch, seconds % duration); }
        float liftAt(double seconds) { return interpolate(lift, seconds % duration); }
    }

    public AeroControllerRenderer(BlockEntityRendererProvider.Context context) {}

    private static Mesh mesh() {
        var current = mesh;
        if (current != null) return current;
        synchronized (AeroControllerRenderer.class) {
            if (mesh != null) return mesh;
            try {
                var resource = Minecraft.getInstance().getResourceManager().getResource(MESH).orElseThrow();
                try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                    var model = JsonParser.parseReader(reader).getAsJsonObject();
                    mesh = new Mesh(quads(model.getAsJsonArray("shell")), quads(model.getAsJsonArray("accents")),
                        quads(model.getAsJsonArray("glass")),
                        quads(model.getAsJsonArray("etching")), quads(model.getAsJsonArray("aircraft")),
                        floats(model.getAsJsonArray("pivot")), support(model.getAsJsonArray("support")),
                        model.get("base_top").getAsFloat(), idle(model.getAsJsonObject("idle")));
                }
            } catch (Exception exception) {
                Aerodynamics.LOGGER.error("Unable to load aerodynamic controller Blockbench model", exception);
                mesh = new Mesh(List.of(), List.of(), List.of(), List.of(), List.of(), new float[3], new float[0][], 0,
                    new Idle(1, List.of(), List.of()));
            }
            return mesh;
        }
    }

    private static List<Quad> quads(JsonArray data) {
        List<Quad> result = new ArrayList<>(data.size());
        for (var value : data) {
            var quad = value.getAsJsonObject();
            result.add(new Quad(floats(quad.getAsJsonArray("p")), floats(quad.getAsJsonArray("uv")),
                floats(quad.getAsJsonArray("n"))));
        }
        return List.copyOf(result);
    }

    private static float[] floats(JsonArray data) {
        float[] values = new float[data.size()];
        for (int i = 0; i < values.length; i++) values[i] = data.get(i).getAsFloat();
        return values;
    }

    static float[][] support(JsonArray data) {
        float[][] points = new float[data.size()][];
        for (int i = 0; i < points.length; i++) points[i] = floats(data.get(i).getAsJsonArray());
        return points;
    }

    static Idle idle(JsonObject data) {
        return new Idle(data.get("seconds").getAsDouble(), keys(data.getAsJsonArray("pitch")), keys(data.getAsJsonArray("lift")));
    }

    private static List<Key> keys(JsonArray data) {
        List<Key> keys = new ArrayList<>(data.size());
        for (var value : data) {
            var key = value.getAsJsonArray();
            keys.add(new Key(key.get(0).getAsDouble(), key.get(1).getAsFloat(), "easeOutQuad".equals(key.get(2).getAsString())));
        }
        return List.copyOf(keys);
    }

    private static float interpolate(List<Key> keys, double seconds) {
        if (keys.isEmpty()) return 0;
        Key previous = keys.getFirst();
        for (int i = 1; i < keys.size(); i++) {
            Key next = keys.get(i);
            if (seconds <= next.time()) {
                double t = Math.clamp((seconds - previous.time()) / (next.time() - previous.time()), 0, 1);
                if (next.easeOutQuad()) t = t * (2 - t);
                return (float) (previous.value() + (next.value() - previous.value()) * t);
            }
            previous = next;
        }
        return previous.value();
    }

    public static double targetYaw(net.minecraft.core.Direction direction) {
        return switch (direction) {
            case EAST -> -90;
            case SOUTH -> 180;
            case WEST -> 90;
            default -> 0;
        };
    }

    @Override
    public void render(AeroControllerBlockEntity controller, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        double ticks = controller.getLevel() == null ? 0 : controller.getLevel().getGameTime() + partialTick;
        double yaw = headings.computeIfAbsent(controller, ignored -> new PitotRotation())
            .sample(ticks, targetYaw(controller.getBlockState().getValue(AeroControllerBlock.FACING)));
        var model = mesh();
        if (model.aircraft().isEmpty()) return;
        FlightPose motion = flight.computeIfAbsent(controller, ignored -> new FlightAnimation())
            .sample(ticks, controller.aircraftActive(), model.idle(), restPitch(model.support()));
        drawController(model, pose, buffers, light, overlay, (float) yaw, motion);
    }

    static void drawController(PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var model = mesh();
        if (model.aircraft().isEmpty()) return;
        drawController(model, pose, buffers, light, overlay, 0, new FlightPose(restPitch(model.support()), 0));
    }

    private static void drawController(Mesh model, PoseStack pose, MultiBufferSource buffers, int light, int overlay,
                                       float yaw, FlightPose motion) {
        pose.pushPose();
        pose.translate(.5, 0, .5);
        draw(model.shell(), pose.last(), buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE)), light, overlay);
        var translucent = buffers.getBuffer(RenderType.entityTranslucent(TEXTURE));
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        float pitch = motion.pitch();
        float[] pivot = model.pivot();
        float height = model.baseTop() - lowestSupport(model.support(), pivot[1], pivot[2], pitch)
            + motion.clearance();
        pose.translate(pivot[0], height, pivot[2]);
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.translate(-pivot[0], -pivot[1], -pivot[2]);
        draw(model.aircraft(), pose.last(), translucent, light, overlay);
        pose.popPose();
        draw(model.accents(), pose.last(), translucent, light, overlay);
        draw(model.glass(), pose.last(), translucent, light, overlay);
        draw(model.etching(), pose.last(), buffers.getBuffer(RenderType.entityTranslucent(ETCHING)), light, overlay);
        pose.popPose();
    }

    private static void draw(List<Quad> quads, PoseStack.Pose pose, VertexConsumer vertices, int light, int overlay) {
        for (Quad quad : quads) {
            for (int corner = 0; corner < 4; corner++) {
                int offset = corner * 3;
                vertices.addVertex(pose, quad.positions()[offset], quad.positions()[offset + 1], quad.positions()[offset + 2])
                    .setColor(255, 255, 255, 255)
                    .setUv(quad.uv()[corner * 2], quad.uv()[corner * 2 + 1])
                    .setOverlay(overlay)
                    .setLight(light)
                    .setNormal(pose, quad.normal()[0], quad.normal()[1], quad.normal()[2]);
            }
        }
    }

    static float lowestSupport(float[][] support, float pivotY, float pivotZ, float pitch) {
        double radians = Math.toRadians(pitch);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        double lowest = Double.POSITIVE_INFINITY;
        for (float[] point : support) lowest = Math.min(lowest, (point[0] - pivotY) * cos - (point[1] - pivotZ) * sin);
        return (float) lowest;
    }

    static float restPitch(float[][] support) {
        float[] tail = support[0];
        float[] nose = support[support.length - 1];
        return (float) Math.toDegrees(Math.atan2(nose[0] - tail[0], nose[1] - tail[1]));
    }

    @Override public boolean shouldRenderOffScreen(AeroControllerBlockEntity controller) { return true; }
    @Override public int getViewDistance() { return 96; }
}
