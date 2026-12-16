// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.AirState;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import org.joml.Vector3dc;

@EventBusSubscriber(modid = "aerodynamics")
public final class Atmosphere {
    private static volatile Map<ResourceLocation, Double> temperatures = Map.of();

    private Atmosphere() {}

    static AirState sample(Level level, Vector3dc worldPosition) {
        return AirState.fromPressure(DimensionPhysicsData.getAirPressure(level, worldPosition),
            temperatures.getOrDefault(level.dimension().location(), referenceTemperature()));
    }

    static double referenceTemperature() {
        double sound = AeroConfig.INSTANCE.soundSpeedAtSea.get();
        return sound * sound / (AirState.GAMMA * AirState.GAS_CONSTANT);
    }

    public static double density(ServerSubLevel sub) { return density(sub, sub.logicalPose().position()); }

    public static double density(ServerSubLevel sub, Vector3dc position) {
        return sample(sub.getLevel(), position).densityInGame(AeroConfig.INSTANCE.referenceDensity.get());
    }

    public static double pressureFactor(ServerSubLevel sub, Vector3dc position) {
        double pressure = DimensionPhysicsData.getAirPressure(sub.getLevel(), position);
        return Double.isFinite(pressure) ? Math.max(0, pressure) : 0;
    }

    public static double fromPressureFactor(double factor, double referenceDensity) {
        return AirState.fromPressure(factor, referenceTemperature()).densityInGame(referenceDensity);
    }

    @SubscribeEvent
    public static void reload(AddReloadListenerEvent event) {
        event.addListener(new SimpleJsonResourceReloadListener(new Gson(), "aerosim_atmosphere") {
            @Override protected void apply(Map<ResourceLocation, JsonElement> resources, ResourceManager manager, ProfilerFiller profiler) {
                var next = new HashMap<ResourceLocation, Double>();
                resources.forEach((dimension, json) -> {
                    try {
                        double temperature = json.getAsJsonObject().get("reference_temperature_kelvin").getAsDouble();
                        if (!Double.isFinite(temperature) || temperature < 170 || temperature > 400)
                            throw new IllegalArgumentException("Expected 170–400 K");
                        next.put(dimension, temperature);
                    } catch (RuntimeException invalid) {
                        Aerodynamics.LOGGER.warn("Invalid AeroSim atmosphere for {}: {}", dimension, invalid.getMessage());
                    }
                });
                temperatures = Map.copyOf(next);
            }
        });
    }
}
