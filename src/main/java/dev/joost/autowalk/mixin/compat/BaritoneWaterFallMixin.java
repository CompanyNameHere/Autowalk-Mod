package dev.joost.autowalk.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Baritone takes a fall of any height as long as it lands in water. As a walker (no breaking, no placing) that drops it into canyon pools and
 * ravines it cannot climb out of: every failed 5000-block night run fell 12 blocks from a ridge into the same canyon pool and stayed there
 * (drowned, or "no path" until killed), while the runs that kept to the ridge got through. A careful player does not jump 12 blocks into
 * unknown water either. Falls of more than {@link #MAX_WATER_FALL} blocks into water are ruled out; Baritone walks down instead.
 */
@Pseudo
@Mixin(targets = "baritone.pathing.movement.movements.MovementDescend", remap = false)
public abstract class BaritoneWaterFallMixin {
    private static final int MAX_WATER_FALL = 5;
    private static final double COST_INF = 1000000;

    @Inject(method = "dynamicFallCost", at = @At("RETURN"), remap = false)
    private static void autowalk$noDeepWaterFall(baritone.pathing.movement.CalculationContext ctx, int x, int y, int z, int destX, int destZ,
            double frontBreak, net.minecraft.world.level.block.state.BlockState below, baritone.utils.pathing.MutableMoveResult res,
            CallbackInfoReturnable<Boolean> cir) {
        if (res.cost >= COST_INF || y - res.y <= MAX_WATER_FALL) return;
        if (!ctx.get(destX, res.y, destZ).getFluidState().isEmpty() || !ctx.get(destX, res.y - 1, destZ).getFluidState().isEmpty()) res.cost = COST_INF;
    }
}
