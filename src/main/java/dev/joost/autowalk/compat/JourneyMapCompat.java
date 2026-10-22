package dev.joost.autowalk.compat;

import dev.joost.autowalk.client.MapWalk;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.event.FullscreenEventRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

/**
 * JourneyMap (official API v2): adds "Autowalk here" to the fullscreen map's right-click menu and to a waypoint's menu. JourneyMap finds
 * this class by its annotation; nothing else in the mod references it, so without JourneyMap it is never loaded.
 */
@JourneyMapPlugin(apiVersion = "2.0.0")
public final class JourneyMapCompat implements IClientPlugin {
    @Override
    public String getModId() {
        return "autowalk";
    }

    @Override
    public void initialize(IClientAPI api) {
        FullscreenEventRegistry.FULLSCREEN_POPUP_MENU_EVENT.subscribe("autowalk", e -> {
            var dim = e.getFullscreen().getUiState().dimension;
            journeymap.api.v2.client.fullscreen.ModPopupMenu.Action walk = pos -> MapWalk.walkTo(pos.getX(), pos.getZ(), dim, "journeymap");
            e.getPopupMenu().addMenuItem(MapWalk.label(), walk);
            MapWalk.offered++;
            MapWalk.lastOffered = walk::doAction;
        });
        FullscreenEventRegistry.WAYPOINT_POPUP_MENU_EVENT.subscribe("autowalk", e -> {
            var w = e.getWaypoint();
            ResourceLocation id = ResourceLocation.tryParse(w.getPrimaryDimension());
            var dim = id == null ? null : ResourceKey.create(Registries.DIMENSION, id);
            journeymap.api.v2.client.fullscreen.ModPopupMenu.Action walk = pos -> MapWalk.walkTo(w.getX(), w.getZ(), dim, "journeymap waypoint " + w.getName());
            e.getPopupMenu().addMenuItem(MapWalk.label(), walk);
            MapWalk.offered++;
            MapWalk.lastOffered = walk::doAction;
        });
    }
}
