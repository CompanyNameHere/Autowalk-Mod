package dev.joost.autowalk.mc;

import dev.joost.autowalk.core.RoadBlocks;
import it.unimi.dsi.fastutil.objects.Reference2DoubleOpenHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * "Take paths" for real blocks: {@link RoadBlocks} per block, looked up once for the whole registry (Baritone's path thread asks this for
 * every node it expands, so it is a plain read-only map after the first call).
 */
public final class McRoads {
    private McRoads() {}

    private static volatile Reference2DoubleOpenHashMap<Block> factors;

    /** Cost factor of a step onto {@code floor} (1 = ordinary ground). */
    public static double factor(BlockState floor) {
        var map = factors;
        if (map == null) map = build();
        return map.getDouble(floor.getBlock());
    }

    private static synchronized Reference2DoubleOpenHashMap<Block> build() {
        if (factors != null) return factors;
        var map = new Reference2DoubleOpenHashMap<Block>();
        map.defaultReturnValue(1.0);
        for (Block b : BuiltInRegistries.BLOCK) {
            double f = RoadBlocks.factor(RoadBlocks.classify(BuiltInRegistries.BLOCK.getKey(b).toString()));
            if (f != 1.0) map.put(b, f);
        }
        factors = map;
        return map;
    }
}
