package dev.joost.autowalk.mixin;

import dev.joost.autowalk.client.CinematicCamera;
import dev.joost.autowalk.cinematic.Pose;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets the cinematic director place the camera. The player stays the camera entity (swapping it, as spectating does,
 * makes vanilla ignore the player's input), we simply overwrite where the finished camera sits and where it looks.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow protected abstract void setPosition(double x, double y, double z);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);
    @Shadow private boolean detached;

    @Inject(method = "setup", at = @At("TAIL"))
    private void autowalk$cinematic(BlockGetter level, Entity entity, boolean detached, boolean reverse, float partialTick, CallbackInfo ci) {
        Pose p = CinematicCamera.active() ? CinematicCamera.pose() : null;
        if (p == null || CinematicCamera.firstPerson()) return; // the eye-level shot is the player's own view, untouched
        this.detached = true; // so the local player's model is drawn
        setPosition(p.pos().x(), p.pos().y(), p.pos().z());
        setRotation((float) p.yaw(), (float) p.pitch(), (float) p.roll());
    }
}
