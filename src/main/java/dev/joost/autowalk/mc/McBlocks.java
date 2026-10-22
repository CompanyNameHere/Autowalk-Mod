package dev.joost.autowalk.mc;

import dev.joost.autowalk.core.Cell;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class McBlocks {
    private McBlocks() {}

    /** Flags for scenario placement: send to clients, skip neighbour shape updates (so cactus/bushes don't pop off stone). */
    public static final int PLACE_FLAGS = 2 | 16;

    /** Block used to materialise a scenario cell in a real world. */
    public static BlockState state(Cell cell) {
        return switch (cell) {
            case AIR, UNKNOWN -> Blocks.AIR.defaultBlockState();
            case SOLID -> Blocks.STONE.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            case HAZARD -> Blocks.LAVA.defaultBlockState();
            case SLIPPERY -> Blocks.PACKED_ICE.defaultBlockState(); // doesn't melt, same friction as ice
            // Age 3 bushes hurt anything that moves through them (age 0 are harmless).
            case CONTACT -> Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3);
        };
    }
}
