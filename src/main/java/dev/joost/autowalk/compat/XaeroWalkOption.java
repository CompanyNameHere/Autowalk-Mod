package dev.joost.autowalk.compat;

import dev.joost.autowalk.client.MapWalk;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/** Xaero's World Map: the "Autowalk here" line of the map's right-click menu (added by {@code XaeroGuiMapMixin}). */
public final class XaeroWalkOption extends RightClickOption {
    private final int x, z;
    private final ResourceKey<Level> dim;

    public XaeroWalkOption(int index, IRightClickableElement target, int x, int z, ResourceKey<Level> dim) {
        super(MapWalk.LABEL, index, target);
        this.x = x;
        this.z = z;
        this.dim = dim;
    }

    @Override
    public void onAction(Screen screen) {
        MapWalk.walkTo(x, z, dim, "xaero");
    }
}
