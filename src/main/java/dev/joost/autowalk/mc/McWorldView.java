package dev.joost.autowalk.mc;

import dev.joost.autowalk.core.Cell;
import dev.joost.autowalk.core.WorldView;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Adapts a real {@link Level} to the Minecraft-free {@link WorldView}. {@code origin} shifts local coords (tests).
 * Hot path (millions of calls per plan): chunk lookups are cached and block states are classified once.
 */
public final class McWorldView implements WorldView {
    private static final Map<BlockState, Cell> CLASSIFIED = new ConcurrentHashMap<>();

    private final Level level;
    private final BlockPos origin;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private long lastChunk = Long.MIN_VALUE;
    private ChunkAccess lastChunkAccess;
    private boolean roads;

    public McWorldView(Level level) {
        this(level, BlockPos.ZERO);
    }

    public McWorldView(Level level, BlockPos origin) {
        this.level = level;
        this.origin = origin;
    }

    /** "Take paths": steps onto roads and other crafted floors cost less ({@link McRoads}). */
    public McWorldView preferRoads(boolean on) {
        roads = on;
        return this;
    }

    @Override
    public boolean prefersRoads() {
        return roads;
    }

    @Override
    public double floorFactor(int x, int y, int z) {
        if (!roads || at(x, y, z) == Cell.UNKNOWN) return 1.0; // at() also loads the chunk into lastChunkAccess
        return McRoads.factor(lastChunkAccess.getBlockState(cursor.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z)));
    }

    @Override
    public Cell at(int x, int y, int z) {
        int wx = origin.getX() + x, wy = origin.getY() + y, wz = origin.getZ() + z;
        if (wy < level.getMinBuildHeight() || wy >= level.getMaxBuildHeight()) return Cell.UNKNOWN;
        int cx = wx >> 4, cz = wz >> 4;
        long key = ((long) cx << 32) | (cz & 0xffffffffL);
        if (key != lastChunk || lastChunkAccess == null) {
            lastChunkAccess = level.getChunk(cx, cz, ChunkStatus.FULL, false);
            lastChunk = key;
        }
        if (lastChunkAccess == null) {
            lastChunk = Long.MIN_VALUE; // don't cache "not loaded": it may load next tick
            return Cell.UNKNOWN;
        }
        return CLASSIFIED.computeIfAbsent(lastChunkAccess.getBlockState(cursor.set(wx, wy, wz)), McWorldView::classify);
    }

    private static Cell classify(BlockState state) {
        if (state.getFluidState().is(FluidTags.LAVA)) return Cell.HAZARD;
        if (state.is(BlockTags.ICE)) return Cell.SLIPPERY;
        if (state.is(BlockTags.FIRE)) return Cell.HAZARD;
        if (state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.COBWEB) || state.is(Blocks.POINTED_DRIPSTONE)) {
            return Cell.CONTACT;
        }
        if (!state.getFluidState().isEmpty()) return Cell.WATER;
        // TODO: >1-high collision (fences, walls) must count as taller than one block; slabs/stairs are half-steps.
        return state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() ? Cell.AIR : Cell.SOLID;
    }
}
