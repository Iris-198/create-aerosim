// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.BlockVolume.Box;
import aerocore.skin.HullSolid.Point;
import aerocore.skin.VisualVoxels;
import aerocore.skin.VisualVoxels.Geometry;
import aerocore.skin.VisualVoxels.Triangle;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.fml.ModList;

/** The server can read static mod models. A local client can also provide procedural baked meshes. */
final class VisualBlockGeometry {
    @FunctionalInterface
    interface LocalBakedModel {
        Geometry geometry(BlockState state, BlockGetter level, BlockPos pos);
    }

    static volatile LocalBakedModel localBaked;
    private record AssetKey(ResourceLocation id, BlockState state) { }
    private static final ConcurrentHashMap<AssetKey, Geometry> ASSETS = new ConcurrentHashMap<>();
    static final Geometry EMPTY = new Geometry(List.of(), List.of(),0);

    private VisualBlockGeometry() { }

    static Geometry geometry(ResourceLocation id, BlockState state, BlockGetter level, BlockPos pos, boolean dynamic) {
        var key = new AssetKey(id, state);
        Geometry asset = ASSETS.get(key);
        if (asset == null) {
            asset = VisualVoxels.geometry(assetTriangles(id, state, VisualBlockGeometry::readAsset));
            if (ASSETS.size() < 8192) ASSETS.putIfAbsent(key, asset);
        }
        if(!asset.isEmpty())return asset;
        LocalBakedModel baked = localBaked;
        return dynamic && baked != null ? baked.geometry(state, level, pos) : EMPTY;
    }

    static List<Box> rasterizeAssets(ResourceLocation id, BlockState state, Function<ResourceLocation, JsonObject> read) {
        return VisualVoxels.rasterize(assetTriangles(id, state, read));
    }

    private static List<Triangle> assetTriangles(ResourceLocation id, BlockState state, Function<ResourceLocation, JsonObject> read) {
        JsonObject root = read.apply(id.withPath(path -> "blockstates/" + path + ".json"));
        if (root == null) return List.of();
        var models = new ArrayList<JsonObject>();
        if (root.has("variants")) for (var variant : root.getAsJsonObject("variants").entrySet()) {
            if (matchesVariant(state, variant.getKey())) {
                models.add(first(variant.getValue()));
                break;
            }
        }
        if (root.has("multipart")) for (JsonElement part : root.getAsJsonArray("multipart")) {
            JsonObject p = part.getAsJsonObject();
            if (!p.has("when") || matches(state, p.getAsJsonObject("when"))) models.add(first(p.get("apply")));
        }
        var triangles = new ArrayList<Triangle>();
        for (JsonObject model : models) {
            ResourceLocation name = ResourceLocation.parse(model.get("model").getAsString());
            int x = integer(model, "x"), y = integer(model, "y");
            JsonObject shape = model(name, read, 0);
            if (shape == null) return List.of();
            for (JsonElement element : shape.getAsJsonArray("elements")) {
                addElement(triangles, element.getAsJsonObject(), p -> rotate(rotate(p, CENTRE, 0, -x, false), CENTRE, 1, -y, false));
            }
        }
        return triangles;
    }

    private static final Point CENTRE = new Point(.5, .5, .5);

    private static void addElement(List<Triangle> triangles, JsonObject element, UnaryOperator<Point> stateRotation) {
        if (!element.has("faces") || element.getAsJsonObject("faces").isEmpty()) return;
        Point from = coordinates(element, "from"), to = coordinates(element, "to");
        UnaryOperator<Point> localRotation = elementRotation(element);
        for (Direction face : Direction.values()) {
            if (!element.getAsJsonObject("faces").has(face.getName())) continue;
            int n = face.getAxis().ordinal(), u = (n + 1) % 3, v = (n + 2) % 3;
            boolean positive = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            double[] position = {from.x(), from.y(), from.z()};
            position[n] = positive ? to.at(n) : from.at(n);
            Point a = transformed(position, localRotation, stateRotation);
            position[u] = to.at(u);
            Point b = transformed(position, localRotation, stateRotation);
            position[v] = to.at(v);
            Point c = transformed(position, localRotation, stateRotation);
            position[u] = from.at(u);
            Point d = transformed(position, localRotation, stateRotation);
            triangles.add(positive ? new Triangle(a, b, c) : new Triangle(a, c, b));
            triangles.add(positive ? new Triangle(a, c, d) : new Triangle(a, d, c));
        }
    }

    private static UnaryOperator<Point> elementRotation(JsonObject element) {
        if (!element.has("rotation")) return UnaryOperator.identity();
        var rotation = element.getAsJsonObject("rotation");
        int axis = "xyz".indexOf(rotation.get("axis").getAsString());
        if (axis < 0) throw new IllegalArgumentException("invalid model rotation axis");
        Point origin = coordinates(rotation, "origin");
        double angle = rotation.get("angle").getAsDouble();
        boolean rescale = rotation.has("rescale") && rotation.get("rescale").getAsBoolean();
        return p -> rotate(p, origin, axis, angle, rescale);
    }

    private static Point transformed(double[] p, UnaryOperator<Point> local, UnaryOperator<Point> state) {
        return state.apply(local.apply(new Point(p[0], p[1], p[2])));
    }

    private static Point rotate(Point p, Point origin, int axis, double degrees, boolean rescale) {
        if (degrees == 0) return p;
        Point d = p.minus(origin);
        double angle = Math.toRadians(degrees), cos = Math.cos(angle), sin = Math.sin(angle);
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        double scale = rescale ? 1 / cos : 1;
        double[] out = new double[3];
        out[axis] = d.at(axis);
        out[u] = scale * (d.at(u) * cos - d.at(v) * sin);
        out[v] = scale * (d.at(u) * sin + d.at(v) * cos);
        return origin.add(new Point(out[0], out[1], out[2]));
    }

    private static Point coordinates(JsonObject json, String name) {
        var a = json.getAsJsonArray(name);
        return new Point(a.get(0).getAsDouble() / 16, a.get(1).getAsDouble() / 16, a.get(2).getAsDouble() / 16);
    }

    private static JsonObject model(ResourceLocation id, Function<ResourceLocation, JsonObject> read, int depth) {
        if (depth > 16) return null;
        JsonObject model = read.apply(id.withPath(path -> "models/" + path + ".json"));
        if (model == null || model.has("loader")) return null;
        if (model.has("elements") && !model.getAsJsonArray("elements").isEmpty()) return model;
        return model.has("parent") ? model(ResourceLocation.parse(model.get("parent").getAsString()), read, depth + 1) : null;
    }

    private static JsonObject first(JsonElement model) {
        return (model.isJsonArray() ? model.getAsJsonArray().get(0) : model).getAsJsonObject();
    }

    private static int integer(JsonObject json, String name) {
        return json.has(name) ? json.get(name).getAsInt() : 0;
    }

    private static boolean matchesVariant(BlockState state, String key) {
        if (key.isEmpty()) return true;
        for (String term : key.split(",")) {
            String[] pair = term.split("=", 2);
            if (pair.length != 2 || !matchesProperty(state, pair[0], pair[1])) return false;
        }
        return true;
    }

    private static boolean matches(BlockState state, JsonObject test) {
        for (var entry : test.entrySet()) {
            if (entry.getKey().equals("OR") || entry.getKey().equals("AND")) {
                boolean or = entry.getKey().equals("OR");
                boolean hit = !or;
                for (JsonElement child : entry.getValue().getAsJsonArray()) {
                    boolean match = matches(state, child.getAsJsonObject());
                    hit = or ? hit || match : hit && match;
                }
                if (!hit) return false;
            } else if (!matchesProperty(state, entry.getKey(), entry.getValue().getAsString())) return false;
        }
        return true;
    }

    private static <T extends Comparable<T>> boolean matchesProperty(BlockState state, String name, String accepted) {
        @SuppressWarnings("unchecked")
        Property<T> property = (Property<T>) state.getBlock().getStateDefinition().getProperty(name);
        if (property == null) return false;
        String actual = property.getName(state.getValue(property));
        boolean invert = accepted.startsWith("!");
        for (String candidate : (invert ? accepted.substring(1) : accepted).split("\\|")) {
            if (candidate.equals(actual)) return !invert;
        }
        return invert;
    }

    private static JsonObject readAsset(ResourceLocation id) {
        String asset = "assets/" + id.getNamespace() + "/" + id.getPath();
        var mods = ModList.get();
        var info = mods == null ? null : mods.getModFileById(id.getNamespace());
        try {
            if (info != null) {
                var path = info.getFile().findResource(asset.split("/"));
                if (Files.isRegularFile(path)) try (Reader file = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    return JsonParser.parseReader(file).getAsJsonObject();
                }
            }
            try (var stream = VisualBlockGeometry.class.getClassLoader().getResourceAsStream(asset)) {
                return stream == null ? null : JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (IOException failure) {
            return null;
        }
    }
}
