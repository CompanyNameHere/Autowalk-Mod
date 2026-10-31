package dev.joost.autowalk.mixin.compat;

import dev.joost.autowalk.compat.BaritoneRoads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * {@link BaritoneRoadsMixin} for the api jar players install (baritone-api-neoforge-1.11.3.jar, ProGuard names): {@code AStarPathFinder}
 * is {@code baritone.bv}, {@code calculate0(long, long)} is {@code a(JJ)}, {@code Moves.apply(ctx, x, y, z, res)} is {@code cf.a(ca, III, ga)},
 * {@code CalculationContext.get(x, y, z)} is {@code ca.a(III)}. A redirect gets its arguments from the call, not from local slots (ProGuard
 * reuses those). Another jar or version: no target, nothing applied.
 */
@Pseudo
@Mixin(targets = "baritone.bv", remap = false)
public abstract class BaritoneApiRoadsMixin {
    @Redirect(method = "a(JJ)Ljava/util/Optional;", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lbaritone/cf;a(Lbaritone/ca;IIILbaritone/ga;)V"))
    private void autowalk$roads(baritone.cf move, baritone.ca ctx, int x, int y, int z, baritone.ga res) {
        move.a(ctx, x, y, z, res);
        if (!BaritoneRoads.active) return;
        int rx = (int) BaritoneRoads.Api.X.get(res), ry = (int) BaritoneRoads.Api.Y.get(res), rz = (int) BaritoneRoads.Api.Z.get(res);
        net.minecraft.world.level.block.state.BlockState floor;
        try {
            floor = (net.minecraft.world.level.block.state.BlockState) BaritoneRoads.Api.GET.invoke(ctx, rx, ry - 1, rz);
        } catch (Throwable e) {
            return;
        }
        BaritoneRoads.Api.COST.set(res, BaritoneRoads.scale((double) BaritoneRoads.Api.COST.get(res), floor));
    }
}
