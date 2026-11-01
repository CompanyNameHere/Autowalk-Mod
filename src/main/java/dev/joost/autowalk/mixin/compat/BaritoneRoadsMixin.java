package dev.joost.autowalk.mixin.compat;

import dev.joost.autowalk.compat.BaritoneRoads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * "Take paths" ({@link BaritoneRoads}): A* asks each move for its cost here; the cost is scaled by the block under the move's end.
 * Unoptimized jar (the one dev runs load); {@link BaritoneApiRoadsMixin} is the same for the api jar.
 */
@Pseudo
@Mixin(targets = "baritone.pathing.calc.AStarPathFinder", remap = false)
public abstract class BaritoneRoadsMixin {
    @Redirect(method = "calculate0", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lbaritone/pathing/movement/Moves;apply(Lbaritone/pathing/movement/CalculationContext;IIILbaritone/utils/pathing/MutableMoveResult;)V"))
    private void autowalk$roads(baritone.pathing.movement.Moves move, baritone.pathing.movement.CalculationContext ctx, int x, int y, int z,
            baritone.utils.pathing.MutableMoveResult res) {
        move.apply(ctx, x, y, z, res);
        if (BaritoneRoads.active) res.cost = BaritoneRoads.scale(res.cost, ctx.get(res.x, res.y - 1, res.z));
    }
}
