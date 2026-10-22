package dev.joost.autowalk.mixin.compat;

import dev.joost.autowalk.client.MapWalk;
import dev.joost.autowalk.compat.XaeroWalkOption;
import java.util.ArrayList;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/**
 * Xaero's World Map has no API for "pick a destination", so this adds "Autowalk here" to the end of the map's right-click menu (the menu that
 * already offers "teleport here" for the same block). Optional: its own mixin config is not required and skips when the mod is absent.
 */
@Pseudo
@Mixin(targets = "xaero.map.gui.GuiMap", remap = false)
public abstract class XaeroGuiMapMixin {
    @Shadow private int rightClickX;
    @Shadow private int rightClickZ;
    @Shadow private ResourceKey<Level> rightClickDim;

    @Inject(method = "getRightClickOptions", at = @At("RETURN"), remap = false)
    private void autowalk$walkHere(CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        ArrayList<RightClickOption> options = cir.getReturnValue();
        XaeroWalkOption walk = new XaeroWalkOption(options.size(), (IRightClickableElement) (Object) this, rightClickX, rightClickZ, rightClickDim);
        options.add(walk);
        MapWalk.offered++;
        MapWalk.lastOffered = pos -> walk.onAction(null);
    }
}
