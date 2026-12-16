// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.BlockModelDefinition;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ModelEvent;
import org.joml.Vector3f;

/** Checks the controller assets on the packaged model test classpath without starting a client. */
public final class ControllerModelSmokeTest {
    // The offline compile cache has Create's assets. These roots and particles ship with Minecraft.
    private static final Set<ResourceLocation> VANILLA_PARENTS = Set.of(
        ResourceLocation.parse("minecraft:block/block"), ResourceLocation.parse("minecraft:block/cube_all"));
    private static final Set<ResourceLocation> VANILLA_TEXTURES = Set.of(
        ResourceLocation.parse("minecraft:block/stripped_spruce_log"),
        ResourceLocation.parse("minecraft:block/stripped_spruce_log_top"));
    private static final ResourceLocation BRASS = ResourceLocation.parse("create:block/brass_casing");
    private static final ResourceLocation PITCH_CASING = aero("block/pitch_controller");

    public static void main(String[] args) throws IOException {
        checkPitchController();
        checkAeroController();

        Set<ModelResourceLocation> registered = new HashSet<>();
        AeroClient.registerModels(new ModelEvent.RegisterAdditional(registered));
        checkEquipment();
        for (var model : Set.of(PitchControllerRenderer.COG, PitchControllerRenderer.LARGE_COG, PitchControllerRenderer.RODS,
                                PitchControllerRenderer.FLYWHEEL, PitchControllerRenderer.SHAFT)) {
            require(registered.contains(model), "Controller renderer model is not registered: " + model);
            checkModel(model.id());
        }
        System.out.println("ControllerModelSmokeTest: controller models and six pitch facings passed");
    }

    private static void checkPitchController() throws IOException {
        var states = checkBlockStates("pitch_controller", PITCH_CASING, EnumSet.allOf(Direction.class));
        for (Direction direction : Direction.values()) {
            String state = "facing=" + direction.getSerializedName();
            var variant = states.getVariant(state).getVariants().getFirst();
            Direction top = Direction.rotate(variant.getRotation().getMatrix(), Direction.UP);
            require(top == direction, "Pitch controller " + state + " rotates its top to " + top);
        }

        var casing = checkModel(PITCH_CASING);
        require(!casing.getElements().isEmpty(), "Pitch controller casing has no elements");
        require(casing.getMaterial("particle").texture().equals(BRASS), "Pitch casing particle must use brass casing");
        require(casing.getMaterial("opening").texture().equals(ResourceLocation.parse("create:block/brass_gearbox")),
            "The input opening needs the brass encased-shaft face texture");
        require(casing.getElements().stream().anyMatch(element -> element.from.y() < 14 && element.to.y() > 14
            && element.from.x() <= 1 && element.from.z() <= 1 && element.to.x() >= 15 && element.to.z() >= 15),
            "The top needs a continuous brass plate");
        require(casing.getElements().stream().noneMatch(element -> element.from.y() < 1 && element.to.y() > 1
            && element.from.x() < 8 && element.to.x() > 8 && element.from.z() < 8 && element.to.z() > 8),
            "The brass bottom plate needs a real open shaft socket");
        require(casing.getElements().stream().noneMatch(element -> element.from.y() < 8 && element.to.y() > 8
            && (element.from.x() < 8 && element.to.x() > 8 || element.from.z() < 8 && element.to.z() > 8)),
            "The center of each side must stay open");

        var item = json(aero("models/item/pitch_controller.json"));
        require("neoforge:composite".equals(item.get("loader").getAsString()), "Pitch controller item needs its composite loader");
        var children = item.getAsJsonObject("children");
        require(childParent(children, "case").equals(PITCH_CASING), "Pitch controller item needs the rebuilt casing");
        require(childParent(children, "shaft").equals(PitchControllerRenderer.SHAFT.id()),
            "Pitch controller item needs its shaft model");
        for (var element : checkModel(PitchControllerRenderer.SHAFT.id()).getElements()) {
            require(element.to.y() <= 13.5f, "The pitch controller shaft must stop inside the top plate");
        }
        for (String child : children.keySet()) {
            checkModel(childParent(children, child));
        }
        require(childParent(children, "rods").equals(PitchControllerRenderer.RODS.id()), "The item needs the four guide rods");
        require(children.size() == PitchControllerRenderer.PARTS.size() + 3, "Item and block must contain the same mechanism");
        for (var part : PitchControllerRenderer.PARTS) {
            require(childParent(children, part.name()).equals(part.model().id()), part.name() + " differs in the item");
            var transform = children.getAsJsonObject(part.name()).getAsJsonObject("transform");
            require(vertex(transform.getAsJsonArray("translation"), 0).equals(new Vector3f(part.x(), part.y(), part.z()))
                && vertex(transform.getAsJsonArray("scale"), 0).equals(new Vector3f(part.scale()))
                && transform.getAsJsonObject("rotation").get("y").getAsFloat() == part.phase(),
                part.name() + " must have the same rest transform in the item and block");
        }
        require(PitchControllerRenderer.PARTS.stream().filter(p -> p.x() == 0 && p.z() == 0).count() == 5
            && PitchControllerRenderer.PARTS.stream().filter(p -> p.model().equals(PitchControllerRenderer.LARGE_COG)).count() == 2,
            "One central flywheel, two large gears and two small gears share the shaft");
        require(checkModel(PitchControllerRenderer.RODS.id()).getElements().stream().filter(element -> element.to.y() - element.from.y() > 10).count() == 4,
            "Each corner pinion stack needs a single guide rod");
        require(checkModel(PitchControllerRenderer.FLYWHEEL.id()).getElements().size() >= 24,
            "The flywheel needs a rim and spokes");
    }

    private static void checkAeroController() throws IOException {
        var model = aero("block/aero_controller");
        checkBlockStates("aero_controller", model, EnumSet.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST));
        checkModel(model);
        var item = json(aero("models/item/aero_controller.json"));
        require(ResourceLocation.parse(item.get("parent").getAsString()).equals(ResourceLocation.parse("minecraft:builtin/entity")),
            "Aero controller item needs the built-in entity model to use its custom renderer");
        require(item.getAsJsonObject("display").getAsJsonObject("gui").getAsJsonArray("rotation").get(1).getAsInt() == 225,
            "The aero controller item must use the standard diagonal block view");

        var mesh = json(AeroControllerRenderer.MESH);
        var shell = mesh.getAsJsonArray("shell");
        var accents = mesh.getAsJsonArray("accents");
        var glass = mesh.getAsJsonArray("glass");
        var etching = mesh.getAsJsonArray("etching");
        var aircraft = mesh.getAsJsonArray("aircraft");
        require(!AeroControllerRenderer.MESH.getPath().startsWith("models/")
            && ControllerModelSmokeTest.class.getResource("/assets/aerodynamics/models/controller_mesh.json") == null,
            "The controller renderer data must stay outside Minecraft's model loader");
        require(mesh.get("source_cube_count").getAsInt() == 254 && shell.size() == 12 && accents.size() == 72 && glass.size() == 6
            && etching.size() == 4 && aircraft.size() == 1440 && mesh.get("base_top").getAsFloat() == 3.25f / 16,
            "The Blockbench aircraft must have a thickened plinth and four etched glass sides");
        for (var quads : java.util.List.of(shell, accents, glass, etching, aircraft)) {
            for (int i = 0; i < quads.size(); i++) {
                var quad = quads.get(i).getAsJsonObject();
                checkMeshVector(quad, i, "p", 12);
                checkMeshVector(quad, i, "uv", 8);
                checkMeshVector(quad, i, "n", 3);
                var positions = quad.getAsJsonArray("p");
                var base = vertex(positions, 0);
                require(vertex(positions, 3).sub(base).cross(vertex(positions, 6).sub(base))
                    .dot(vertex(quad.getAsJsonArray("n"), 0)) > 0, "Aero controller quad " + i + " must wind outward");
            }
        }
        var idle = AeroControllerRenderer.idle(mesh.getAsJsonObject("idle"));
        require(idle.duration() == 5.66667 && idle.pitchAt(1.5) == 5 && idle.pitchAt(3.5) == -5
            && idle.pitchAt(idle.duration() + 1.5) == 5 && idle.liftAt(1.5) == 1 / 16f,
            "The BBModel idle animation must preserve its authored loop and keyframes");
        require(idle.pitchAt(.75) == 3.75f, "The BBModel idle animation must preserve easeOutQuad");
        var pivot = vertex(mesh.getAsJsonArray("pivot"), 0);
        var support = AeroControllerRenderer.support(mesh.getAsJsonArray("support"));
        float rest = AeroControllerRenderer.restPitch(support);
        checkActivation(idle, rest);
        for (float pitch : new float[]{rest, -5, -2.5f, 0, 2.5f, 5}) {
            double rad = Math.toRadians(pitch);
            double lowest = Double.POSITIVE_INFINITY;
            for (var quad : aircraft) {
                var positions = quad.getAsJsonObject().getAsJsonArray("p");
                for (int i = 0; i < positions.size(); i += 3) {
                    double y = positions.get(i + 1).getAsFloat() - pivot.y();
                    double z = positions.get(i + 2).getAsFloat() - pivot.z();
                    lowest = Math.min(lowest, y * Math.cos(rad) - z * Math.sin(rad));
                }
            }
            require(Math.abs(lowest - AeroControllerRenderer.lowestSupport(support, pivot.y(), pivot.z(), pitch)) < .00001,
                "The aircraft support profile must follow the original mesh at pitch " + pitch);
        }
        checkPng(AeroControllerRenderer.TEXTURE);
        checkPng(AeroControllerRenderer.ETCHING);
        try (var texture = asset(AeroControllerRenderer.TEXTURE)) {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(texture.readAllBytes()));
            require(hash.equals(mesh.get("texture_sha256").getAsString()), "The packaged texture must match the embedded BBModel texture");
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void checkEquipment() throws IOException {
        var planner = json(aero("models/item/wing_planner.json"));
        var boundPlanner = json(aero("models/item/wing_planner_bound.json"));
        require("neoforge:obj".equals(planner.get("loader").getAsString())
            && planner.get("loader").equals(boundPlanner.get("loader"))
            && planner.get("model").equals(boundPlanner.get("model")),
            "Both planner states should use the same three-dimensional set square");
        var goggles = json(aero("models/item/aero_goggles.json"));
        require("neoforge:separate_transforms".equals(goggles.get("loader").getAsString())
            && "aerodynamics:item/aero_goggles_icon".equals(goggles.getAsJsonObject("perspectives").getAsJsonObject("gui").get("parent").getAsString()),
            "The engineer visor keeps a flat inventory branch and a separate held mesh");
        var mesh = VisorMesh.get();
        float left = 0, right = 0;
        for (int i = 0; i < mesh.vertexCount(); i++) if (mesh.part(i) == VisorMesh.PART_STRUCTURE) {
            left = Math.min(left, mesh.vertex(i, 0));
            right = Math.max(right, mesh.vertex(i, 0));
        }
        require(left == -5.25f && right == 5.25f, "The original ear hook geometry must be restored");
        for (String name : java.util.List.of("wing_planner", "wing_planner_bound")) {
            var model = json(aero("models/item/" + name + ".json"));
            var rotation = model.getAsJsonObject("display")
                .getAsJsonObject("gui").getAsJsonArray("rotation");
            require(vertex(rotation, 0).lengthSquared() == 0, name + " must face the player straight-on in the inventory");
            require(model.getAsJsonObject("textures").get("brass").getAsString().equals("aerodynamics:item/" + name),
                "The set square uses its original brass atlas");
            checkPng(aero("textures/item/" + name + ".png"));
        }
        checkPng(aero("textures/item/aero_goggles_model.png"));
        checkPng(aero("textures/models/armor/aero_goggles.png"));
    }

    private static void checkActivation(AeroControllerRenderer.Idle idle, float restPitch) {
        require(restPitch < -15 && restPitch > -20, "Rest must compensate for the original aircraft's slope");
        var motion = new AeroControllerRenderer.FlightAnimation();
        var rest = motion.sample(0, false, idle, restPitch);
        require(rest.pitch() == restPitch && rest.clearance() == 0
            && motion.sample(200, true, idle, restPitch).equals(rest), "The aircraft needs to stay flat while disabled");
        var halfway = motion.sample(218, true, idle, restPitch);
        require(halfway.clearance() > 0 && halfway.clearance() < 2 / 16f && halfway.pitch() > restPitch,
            "The aircraft must ease away from its parked pose");
        require(motion.sample(236, true, idle, restPitch).clearance() == 2 / 16f, "Full rise takes 36 ticks");
        var hover = motion.sample(266, false, idle, restPitch);
        require(hover.pitch() == 5 && hover.clearance() == 3 / 16f, "Hover must play the authored track after the rise");
        var landing = motion.sample(284, true, idle, restPitch);
        require(landing.clearance() > 0 && landing.clearance() < hover.clearance(), "Disabling must land smoothly");
        require(motion.sample(284, false, idle, restPitch).equals(landing), "Reversing direction must preserve the visible pose");
        require(motion.sample(320, false, idle, restPitch).equals(rest), "Landing must finish flush with the plinth");
    }

    private static BlockModelDefinition checkBlockStates(String name, ResourceLocation model,
                                                          Set<Direction> facings) throws IOException {
        var path = aero("blockstates/" + name + ".json");
        BlockModelDefinition states;
        try (var input = reader(path)) {
            states = BlockModelDefinition.fromStream(new BlockModelDefinition.Context(), input);
        }
        var expected = facings.stream().map(direction -> "facing=" + direction.getSerializedName()).collect(Collectors.toSet());
        require(states.getVariants().keySet().equals(expected), path + " must provide " + expected);
        for (String state : expected) {
            var variants = states.getVariant(state).getVariants();
            require(variants.size() == 1 && variants.getFirst().getModelLocation().equals(model),
                path + " " + state + " must reference " + model);
        }
        return states;
    }

    private static ResourceLocation childParent(JsonObject children, String child) {
        require(children.has(child), "Pitch controller item is missing its " + child + " child");
        return ResourceLocation.parse(children.getAsJsonObject(child).get("parent").getAsString());
    }

    private static BlockModel checkModel(ResourceLocation id) throws IOException {
        var model = readModel(id);
        Set<ResourceLocation> parents = new HashSet<>();
        parents.add(id);
        for (var current = model; current.getParentLocation() != null; current = current.parent) {
            var parent = current.getParentLocation();
            if (VANILLA_PARENTS.contains(parent)) {
                break;
            }
            require(parents.add(parent), "Circular model parent in " + id + ": " + parent);
            current.parent = readModel(parent);
        }

        Set<String> references = new HashSet<>(model.textureMap.keySet());
        for (var element : model.getElements()) {
            element.faces.values().forEach(face -> references.add(face.texture()));
        }
        for (String reference : references) {
            var texture = model.getMaterial(reference).texture();
            require(!texture.equals(MissingTextureAtlasSprite.getLocation()), id + " has unresolved texture " + reference);
            if (!VANILLA_TEXTURES.contains(texture)) {
                checkPng(texture.withPath(path -> "textures/" + path + ".png"));
            }
        }
        return model;
    }

    private static void checkMeshVector(JsonObject quad, int index, String key, int size) {
        var data = quad.getAsJsonArray(key);
        require(data != null && data.size() == size, "Invalid aero controller quad " + index + " " + key + " length");
        for (var component : data) {
            require(Float.isFinite(component.getAsFloat()), "Non-finite aero controller quad " + index + " " + key);
        }
    }

    private static Vector3f vertex(com.google.gson.JsonArray values, int offset) {
        return new Vector3f(values.get(offset).getAsFloat(), values.get(offset + 1).getAsFloat(),
            values.get(offset + 2).getAsFloat());
    }

    private static BlockModel readModel(ResourceLocation id) throws IOException {
        try (var input = reader(id.withPath(path -> "models/" + path + ".json"))) {
            var model = BlockModel.fromStream(input);
            model.name = id.toString();
            return model;
        }
    }

    private static JsonObject json(ResourceLocation path) throws IOException {
        try (var input = reader(path)) {
            return JsonParser.parseReader(input).getAsJsonObject();
        }
    }

    private static InputStreamReader reader(ResourceLocation path) {
        return new InputStreamReader(asset(path), StandardCharsets.UTF_8);
    }

    private static void checkPng(ResourceLocation path) throws IOException {
        try (var input = asset(path)) {
            require(ImageIO.read(input) != null, "Invalid controller texture: " + path);
        }
    }

    private static InputStream asset(ResourceLocation path) {
        var input = ControllerModelSmokeTest.class.getResourceAsStream("/assets/" + path.getNamespace() + "/" + path.getPath());
        require(input != null, "Missing controller resource: " + path);
        return input;
    }

    private static ResourceLocation aero(String path) {
        return ResourceLocation.fromNamespaceAndPath("aerodynamics", path);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
