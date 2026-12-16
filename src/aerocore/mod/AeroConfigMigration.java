// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
/** Migrate existing saves too: changing a default alone leaves the old TOML clamp active. */
@EventBusSubscriber(modid=Aerodynamics.MODID,bus=EventBusSubscriber.Bus.MOD)
public final class AeroConfigMigration {
 private AeroConfigMigration(){}
 @SubscribeEvent public static void loading(ModConfigEvent.Loading event){migrate(event);}
 @SubscribeEvent public static void reloading(ModConfigEvent.Reloading event){migrate(event);}
 private static void migrate(ModConfigEvent event){
  if(event.getConfig().getSpec()!=AeroConfig.SPEC)return;
  boolean changed=AeroConfig.migrateLegacySafetyLimits();
  changed|=AeroConfig.migrateLegacyAerodynamics();
  if(changed){AeroConfig.SPEC.save();Aerodynamics.LOGGER.info("Updated legacy aerodynamic limits/density; linear={} blocks/s^2 angular={} rad/s^2 density={}",AeroConfig.INSTANCE.accelerationLimit.get(),AeroConfig.INSTANCE.angularAccelerationLimit.get(),AeroConfig.INSTANCE.referenceDensity.get());}
 }
}
