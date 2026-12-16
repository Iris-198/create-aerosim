// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.nio.file.Path;
import net.neoforged.fml.config.IConfigSpec.ILoadedConfig;
import net.neoforged.fml.config.ModConfig;

public final class ConfigMigrationSmokeTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        var config = CommentedConfig.inMemory();
        AeroConfig.SPEC.correct(config);
        require(config.<Integer>get("skin.panelBudget") == 1000, "fresh fitting budget");
        require(config.<Double>get("aero.referenceDensity") == 0.1, "fresh reference density");
        require(config.<Boolean>get("aero.compensateUniversalDrag"), "fresh drag compensation");

        config.set("aero.referenceDensity", 1.225);
        config.set("aero.suctionFloor", 0.47);
        config.set("aero.accelerationLimit", 0.4);
        config.set("aero.angularAccelerationLimit", 6.0);
        config.set("aero.compensateUniversalDrag", false);
        config.set("aero.physicsLog", true);
        config.set("aero.compensationOnly", true);
        config.set("skin.panelBudget", 1400);
        AeroConfig.SPEC.correct(config);
        var loadedConfig = Class.forName("net.neoforged.fml.config.LoadedConfig")
            .getDeclaredConstructor(CommentedConfig.class, Path.class, ModConfig.class);
        loadedConfig.setAccessible(true);
        AeroConfig.SPEC.acceptConfig((ILoadedConfig) loadedConfig.newInstance(config, null, null));

        var values = AeroConfig.INSTANCE;
        require(AeroConfig.migrateLegacySafetyLimits(), "old safety revision");
        require(AeroConfig.migrateLegacyAerodynamics(), "old aerodynamic revision");
        require(values.referenceDensity.get() == 0.1 && values.accelerationLimit.get() == 80.0, "legacy defaults migrated");
        require(values.suctionFloor.get() == 0.47 && values.angularAccelerationLimit.get() == 6.0, "custom tuning preserved");
        require(values.panelBudget.get() == 1400 && !values.compensateUniversalDrag.get(), "custom options preserved");
        require(!config.contains("aero.physicsLog") && !config.contains("aero.compensationOnly"), "retired options removed");

        values.referenceDensity.set(1.225);
        values.accelerationLimit.set(0.4);
        require(!AeroConfig.migrateLegacyAerodynamics() && !AeroConfig.migrateLegacySafetyLimits(), "reload is idempotent");
        require(values.referenceDensity.get() == 1.225 && values.accelerationLimit.get() == 0.4, "later edits preserved");
        System.out.println("ConfigMigrationSmokeTest: defaults, legacy migration and custom settings passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
