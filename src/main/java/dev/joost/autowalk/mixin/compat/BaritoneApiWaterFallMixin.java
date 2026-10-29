package dev.joost.autowalk.mixin.compat;

import dev.joost.autowalk.compat.BaritoneWaterFall;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * No deep falls into water ({@link BaritoneWaterFall}), on the api jar players install (baritone-api-neoforge-1.11.3.jar): there
 * {@code MovementDescend} is {@code baritone.dd}, its {@code cost(ctx, x, y, z, destX, destZ, res)} is {@code a(ca, IIIII, ga)} and the
 * {@code dynamicFallCost(ctx, x, y, z, destX, destZ, frontBreak, below, res)} it calls is {@code a(ca, III, D, BlockState, ga)} (ProGuard
 * dropped the unused x and z). The CALL is redirected rather than injecting at the fall method's return: ProGuard reuses the slot of its
 * {@code below} argument for an int, and a callback that reloads the arguments from their slots fails verification (Baritone's path thread
 * died with a VerifyError, nothing ever moved). Not found (another jar or version): nothing is applied.
 */
@Pseudo
@Mixin(targets = "baritone.dd", remap = false)
public abstract class BaritoneApiWaterFallMixin {
    @Redirect(method = "a(Lbaritone/ca;IIIIILbaritone/ga;)V", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lbaritone/dd;a(Lbaritone/ca;IIIDLnet/minecraft/world/level/block/state/BlockState;Lbaritone/ga;)Z"))
    private static boolean autowalk$noDeepWaterFall(@Coerce Object ctx, int y, int destX, int destZ, double frontBreak,
            net.minecraft.world.level.block.state.BlockState below, @Coerce Object res) {
        return BaritoneWaterFall.apiFall(ctx, y, destX, destZ, frontBreak, below, res);
    }
}
