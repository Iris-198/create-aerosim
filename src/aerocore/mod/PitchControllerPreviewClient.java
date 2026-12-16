// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class PitchControllerPreviewClient {
    private static final Map<Integer, PitchControllerPreview> VIEWS = new ConcurrentHashMap<>();
    private PitchControllerPreviewClient() {}
    static void receive(PitchControllerPreview preview) {
        VIEWS.put(preview.menuId(), preview);
        if (VIEWS.size() > 16) VIEWS.keySet().removeIf(id -> id != preview.menuId());
    }
    static PitchControllerPreview get(int menuId) { return VIEWS.get(menuId); }
    static void remove(int menuId) { VIEWS.remove(menuId); }
}
