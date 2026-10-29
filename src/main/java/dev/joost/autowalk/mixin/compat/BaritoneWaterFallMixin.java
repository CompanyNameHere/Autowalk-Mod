package dev.joost.autowalk.mixin.compat;

import dev.joost.autowalk.compat.BaritoneWaterFall;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No deep falls into water ({@link BaritoneWaterFall}), on a Baritone jar with readable names (the unoptimized one). */
@Pseudo
@Mixin(targets = "baritone.pathing.movement.movements.MovementDescend", remap = false)
public abstract class BaritoneWaterFallMixin {
    @Inject(method = "dynamicFallCost", at = @At("RETURN"), remap = false)
    private static void autowalk$noDeepWaterFall(baritone.pathing.movement.CalculationContext ctx, int x, int y, int z, int destX, int destZ,
            double frontBreak, net.minecraft.world.level.block.state.BlockState below, baritone.utils.pathing.MutableMoveResult res,
            CallbackInfoReturnable<Boolean> cir) {
        if (BaritoneWaterFall.deepFall("named", y, res.y, res.cost)
                && BaritoneWaterFall.intoWater(ctx.get(destX, res.y, destZ), ctx.get(destX, res.y - 1, destZ))) res.cost = BaritoneWaterFall.COST_INF;
    }
}
