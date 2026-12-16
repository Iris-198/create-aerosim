// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.imageio.ImageIO;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.core.MappedRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.client.NamedRenderTypeManager;
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.SeparateTransformsModel;
import net.neoforged.neoforge.client.model.geometry.GeometryLoaderManager;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;
import net.neoforged.neoforge.client.model.obj.ObjLoader;
import net.neoforged.neoforge.internal.CommonModLoader;
import sun.misc.Unsafe;

/** CPU-only bake of both real perspective models, including vanilla item override resolution. */
public final class GogglesAppearanceSmokeTest {
    private static final String ROOT = "/assets/aerodynamics/";

    public static void main(String[] args) throws Exception {
        checkTextures();
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        registerLoaders();
        // The production item is registered before freeze. This JVM adds only its local fixture afterward.
        set(MappedRegistry.class,BuiltInRegistries.ITEM,"frozen",false);
        set(MappedRegistry.class,BuiltInRegistries.ITEM,"unregisteredIntrusiveHolders",new IdentityHashMap<>());

        var item = new AeroGogglesItem(ArmorMaterials.CHAIN,new Item.Properties());
        AeroClient.registerGogglesProperty(item);
        // ModelBakery checks this NeoForge lifecycle flag when it initializes the vanilla material tables.
        setStatic(CommonModLoader.class,"registriesLoaded",true);
        var stack = new ItemStack(item);
        var baked = bakeModels("aero_goggles");
        appearance(baked,stack,false);
        var tag = AeroGogglesItem.read(stack);
        tag.putUUID(AeroGogglesItem.BOUND_SHIP,new UUID(1,2));
        AeroGogglesItem.write(stack,tag);
        appearance(baked,stack,true);
        AeroGogglesItem.unbind(stack);
        appearance(baked,stack,false);
        checkWingPlanner();
        System.out.println("GogglesAppearanceSmokeTest: holographic icons, blue animation, held palettes and glint passed");
    }

    private static void appearance(BakedModel original,ItemStack stack,boolean bound) {
        String suffix = bound?"_bound":"";
        var selected = original.getOverrides().resolve(original,stack,null,null,0);
        var gui = selected.applyTransform(ItemDisplayContext.GUI,new PoseStack(),false);
        var held = selected.applyTransform(ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,new PoseStack(),false);
        var icon = gui.getQuads(null,null,RandomSource.create());
        var mesh = held.getQuads(null,null,RandomSource.create());
        check(icon.size()==2 && icon.getFirst().getSprite().contents().name().getPath().equals("item/aero_goggles"+suffix),
            "Inventory resolves the correct native icon");
        check(gui.getRenderTypes(stack,false).contains(net.neoforged.neoforge.client.NeoForgeRenderTypes.ITEM_LAYERED_TRANSLUCENT.get()),
            "The hologram uses the translucent GUI item layer");
        check(mesh.size()>icon.size() && mesh.getFirst().getSprite().contents().name().getPath().equals("item/aero_goggles_model"+suffix),
            "The same binding property resolves the held 3D palette");
        check(mesh.stream().allMatch(quad -> quad.getVertices()[6]==0), "No baked visor face emits fullbright light");
        var item = (AeroGogglesItem) stack.getItem();
        check(item.getArmorTexture(stack,null,EquipmentSlot.HEAD,null,false).getPath().equals("textures/models/armor/aero_goggles"+suffix+".png"),
            "The same stack selects the matching armor palette");
        check(!stack.hasFoil(), "Binding alone cannot make goggles enchanted");
    }

    private static BakedModel bakeModels(String item) throws Exception {
        var key = ResourceLocation.parse("aerodynamics:item/" + item);
        Map<ResourceLocation,BlockModel> models = new HashMap<>();
        Function<ResourceLocation,UnbakedModel> lookup = id -> models.computeIfAbsent(id,k -> {
            String json = modelSource(k);
            var model = BlockModel.fromString(json);
            model.name=k.toString();
            var root = JsonParser.parseString(json).getAsJsonObject();
            if (root.has("loader") && root.get("loader").getAsString().equals("neoforge:separate_transforms")) {
                model.customData.setCustomGeometry(SeparateTransformsModel.Loader.INSTANCE.read(root,new JsonDeserializationContext(){
                    @Override @SuppressWarnings("unchecked")
                    public <T> T deserialize(JsonElement child,java.lang.reflect.Type type) {
                        return (T)BlockModel.fromString(child.toString());
                    }
                }));
            }
            if (root.has("loader") && root.get("loader").getAsString().equals("neoforge:obj")) {
                model.customData.setCustomGeometry(ObjLoader.INSTANCE.read(root, null));
            }
            return model;
        });

        var field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var unsafe = (Unsafe)field.get(null);
        Map<Material,TextureAtlasSprite> atlas = new HashMap<>();
        Function<Material,TextureAtlasSprite> sprites = material -> atlas.computeIfAbsent(material,m -> sprite(unsafe,m));
        var baker = (ModelBaker)Proxy.newProxyInstance(GogglesAppearanceSmokeTest.class.getClassLoader(),
            new Class<?>[]{ModelBaker.class},(proxy,method,args) -> switch(method.getName()) {
                case "getModel" -> lookup.apply((ResourceLocation)args[0]);
                case "getModelTextureGetter" -> sprites;
                case "bake" -> bake((ModelBaker)proxy,(BlockModel)lookup.apply((ResourceLocation)args[0]),lookup,sprites,(ModelState)args[1]);
                default -> throw new UnsupportedOperationException(method.toString());
            });
        return bake(baker,(BlockModel)lookup.apply(key),lookup,sprites,BlockModelRotation.X0_Y0);
    }

    private static BakedModel bake(ModelBaker baker,BlockModel model,Function<ResourceLocation,UnbakedModel> lookup,
                                   Function<Material,TextureAtlasSprite> sprites,ModelState state) {
        model.resolveParents(lookup);
        return model.bake(baker,model,sprites,state,false);
    }

    private static void registerLoaders() throws Exception {
        var loaders = new HashMap<ResourceLocation,IGeometryLoader<?>>();
        AeroClient.geometryLoaders(new ModelEvent.RegisterGeometryLoaders(loaders));
        loaders.put(ResourceLocation.parse("neoforge:separate_transforms"),SeparateTransformsModel.Loader.INSTANCE);
        var field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var client = (Minecraft)((Unsafe)field.get(null)).allocateInstance(Minecraft.class);
        set(client, "resourceManager", new ReloadableResourceManager(PackType.CLIENT_RESOURCES) {
            @Override
            public Optional<Resource> getResource(ResourceLocation id) {
                var path = "/assets/" + id.getNamespace() + "/" + id.getPath();
                return GogglesAppearanceSmokeTest.class.getResource(path) == null ? Optional.empty()
                    : Optional.of(new Resource(null, () -> GogglesAppearanceSmokeTest.class.getResourceAsStream(path)));
            }
        });
        setStatic(Minecraft.class, "instance", client);
        loaders.put(ResourceLocation.parse("neoforge:obj"), ObjLoader.INSTANCE);
        setStatic(GeometryLoaderManager.class,"LOADERS",ImmutableMap.copyOf(loaders));
        var types = new HashMap<ResourceLocation,RenderTypeGroup>();
        var method = NamedRenderTypeManager.class.getDeclaredMethod("preRegisterVanillaRenderTypes",Map.class);
        method.setAccessible(true);
        method.invoke(null,types);
        setStatic(NamedRenderTypeManager.class,"RENDER_TYPES",ImmutableMap.copyOf(types));
    }

    private static void checkWingPlanner() throws Exception {
        var item = new WingPlannerItem(new Item.Properties());
        var bound = new java.util.concurrent.atomic.AtomicBoolean();
        net.minecraft.client.renderer.item.ItemProperties.register(item, ResourceLocation.parse("aerodynamics:bound"),
            (stack, level, entity, seed) -> bound.get() ? 1 : 0);
        var stack = new ItemStack(item);
        var model = bakeModels("wing_planner");
        for (String suffix : List.of("", "_bound")) {
            bound.set(!suffix.isEmpty());
            var selected = model.getOverrides().resolve(model, stack, null, null, 0);
            var faces = selected.getQuads(null, null, RandomSource.create());
            var lightCounts = new HashMap<Integer,Integer>();
            for (var face : faces) {
                int light = face.getVertices()[6];
                for (int vertex = 1; vertex < 4; vertex++) {
                    check(face.getVertices()[vertex * 8 + 6] == light, "An inlay uses one light level across the face");
                }
                lightCounts.merge(light, 1, Integer::sum);
            }
            var expected = bound.get() ? Map.of(0, 24, net.minecraft.client.renderer.LightTexture.pack(9, 9), 20,
                net.minecraft.client.renderer.LightTexture.FULL_BRIGHT, 2) : Map.of(0, 46);
            check(lightCounts.equals(expected), "Only the bound scale and the brighter heel mark emit light: " + lightCounts);
            check(faces.stream().allMatch(face -> face.getSprite().contents().name().getPath()
                .equals("item/wing_planner" + suffix)), "The binding selects the corresponding original brass atlas");
        }
    }

    private static TextureAtlasSprite sprite(Unsafe unsafe,Material material) {
        try {
            var image = png("textures/"+material.texture().getPath()+".png");
            var contents = (SpriteContents)unsafe.allocateInstance(SpriteContents.class);
            set(contents,"width",image.getWidth());
            set(contents,"height",material.texture().getPath().equals("item/aero_goggles_bound") ? 32 : image.getHeight());
            set(contents,"name",material.texture());
            var sprite = (TextureAtlasSprite)unsafe.allocateInstance(TextureAtlasSprite.class);
            set(sprite,"contents",contents);
            set(sprite,"atlasLocation",TextureAtlas.LOCATION_BLOCKS);
            set(sprite,"u1",1f);
            set(sprite,"v1",1f);
            return sprite;
        } catch (Exception e) {
            throw new IllegalStateException(material.toString(),e);
        }
    }

    private static void set(Object object,String field,Object value) throws Exception {
        set(object.getClass(),object,field,value);
    }

    private static void set(Class<?> owner,Object object,String field,Object value) throws Exception {
        var member = owner.getDeclaredField(field);
        member.setAccessible(true);
        member.set(object,value);
    }

    private static void setStatic(Class<?> owner,String field,Object value) throws Exception {
        var member = owner.getDeclaredField(field);
        member.setAccessible(true);
        member.set(null,value);
    }

    private static void checkTextures() throws Exception {
        String installedIcon = "textures/item/aero_goggles";
        var animation = JsonParser.parseString(resource(installedIcon+"_bound.png.mcmeta")).getAsJsonObject().getAsJsonObject("animation");
        var frameTimes = animation.getAsJsonArray("frames");
        check(animation.get("width").getAsInt()==32 && animation.get("height").getAsInt()==32
            && frameTimes.size()==8, "Bound inventory animation uses eight native 32×32 frames");
        for (var suffix : List.of("","_bound")) {
            var icon = png(installedIcon+suffix+".png");
            int count = suffix.isEmpty() ? 1 : frameTimes.size();
            check(icon.getWidth()==32 && icon.getHeight()==32*count,"Icon frames are authored at 32×32");
            var distinct = new java.util.HashSet<Integer>();
            for (int frame=0;frame<count;frame++) {
                int top=frame*32;
                distinct.add(java.util.Arrays.hashCode(icon.getRGB(0,top,32,32,null,0,32)));
                int glass=icon.getRGB(15,top+15);
                int red=glass>>16&255, blue=glass&255;
                check(suffix.isEmpty() ? red>blue && red<125 : blue>red,
                    "The unbound lens is dark orange and each bound frame is blue");
                for (int x=6;x<26;x++) {
                    int alpha = icon.getRGB(x,top+15)>>>24;
                    check(alpha>0 && alpha<255,"The translucent visor is one uninterrupted lens");
                }
                int coverage=0, brass=0;
                for (int y=0;y<32;y++) for (int x=0;x<32;x++) {
                    int alpha=icon.getRGB(x,top+y)>>>24;
                    if (alpha==0) continue;
                    coverage++;
                    check(x>=3 && x<29 && y>=7 && y<25,"Icon must leave transparent margins");
                    if (alpha==255) {
                        check(x<5 || x>=27,"Opaque brass only appears at the outer ear clips");
                        brass++;
                    }
                }
                check(coverage>155 && coverage<255 && brass>=8 && brass<=16,
                    "The icon has a compact hologram and very small ear clips");
                if (count>1) {
                    var metadata = frameTimes.get(frame).getAsJsonObject();
                    check(metadata.get("index").getAsInt()==frame && metadata.get("time").getAsInt()>0,
                        "Every bound frame has a positive duration and a valid index");
                }
            }
            check(distinct.size()==count,"Each blue frame visibly changes");
            var item = png("textures/item/aero_goggles_model"+suffix+".png");
            var armor = png("textures/models/armor/aero_goggles"+suffix+".png");
            check(item.getWidth()==16 && item.getHeight()==16 && armor.getWidth()==16 && armor.getHeight()==16,
                "The existing 3D atlas size is retained");
            check(java.util.Arrays.equals(item.getRGB(0,0,16,16,null,0,16),armor.getRGB(0,0,16,16,null,0,16)),
                "Held and worn models use exactly the same palette");
            int glass = item.getRGB(1,0), red=(glass>>16)&255, blue=glass&255;
            check(suffix.isEmpty()?red>blue:blue>red,"Default glass is orange and bound glass is blue");
        }
    }

    private static String modelSource(ResourceLocation id) {
        return resource("models/"+id.getPath()+".json");
    }

    private static String resource(String path) {
        try (var stream = GogglesAppearanceSmokeTest.class.getResourceAsStream(ROOT+path)) {
            if (stream==null) throw new IllegalStateException(path);
            return new String(stream.readAllBytes(),StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(path,e);
        }
    }

    private static BufferedImage png(String path) throws Exception {
        try (var stream=GogglesAppearanceSmokeTest.class.getResourceAsStream(ROOT+path)) {
            if (stream==null) throw new IllegalStateException(path);
            return ImageIO.read(stream);
        }
    }

    private static void check(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
    }
}
