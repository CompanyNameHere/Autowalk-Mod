package dev.joost.autowalk.mixin;

import dev.joost.autowalk.client.CinematicCamera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla stops drawing an entity beyond ~64 blocks (scaled by the entity distance setting) or when its box is outside the view,
 * and the cinematic cameras sit up to 100+ blocks away: the walker would vanish mid-shot. While filming, the player is always drawn.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void autowalk$alwaysDrawWalker(Entity entity, Frustum frustum, double camX, double camY, double camZ, CallbackInfoReturnable<Boolean> cir) {
        if (CinematicCamera.active() && entity == Minecraft.getInstance().player && !CinematicCamera.firstPerson()) cir.setReturnValue(true);
    }
}
