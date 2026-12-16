// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/** Reads vanilla-synchronised equipment data, including other players' exact worn visor. */
public final class AeroVisorState {
    private AeroVisorState(){}
    public static boolean deployed(LivingEntity entity){
        return AeroGogglesItem.enabled(entity.getItemBySlot(EquipmentSlot.HEAD));
    }
}
