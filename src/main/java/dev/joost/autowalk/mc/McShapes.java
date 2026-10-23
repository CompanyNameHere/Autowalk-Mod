package dev.joost.autowalk.mc;

import dev.joost.autowalk.core.BodySim;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * The real collision boxes of a {@link Level} for {@link BodySim}: each block state's shape once (relative boxes, cached for good), each position once per
 * instance (a planner simulates hundreds of jumps over the same few hundred blocks). Climbable = the vanilla climbable tag (ladders, vines, scaffolding...).
 */
public final class McShapes implements BodySim.World {
    private static final Map<BlockState, double[][]> SHAPES = new ConcurrentHashMap<>();
    private static final double[][] NONE = new double[0][];

    private final Level level;
    private final Map<Long, BlockState> states = new HashMap<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    public McShapes(Level level) {
        this.level = level;
    }

    /** Read every block of the box now (on the client thread): a worker thread planning later then never touches the level. */
    public void prefetch(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++)
            for (int y = y0; y <= y1; y++)
                for (int z = z0; z <= z1; z++) state(x, y, z);
        frozen = true;
    }

    private boolean frozen;
    private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

    private BlockState state(int x, int y, int z) {
        long k = ((long) x << 38) ^ ((long) (y & 0xfff) << 26) ^ (z & 0x3ffffff);
        BlockState s = states.get(k);
        if (s == null) {
            if (frozen) return AIR; // outside what was fetched: a worker thread must not read the level
            s = level.getBlockState(cursor.set(x, y, z));
            states.put(k, s);
        }
        return s;
    }

    private final Map<Long, double[][]> absolute = new HashMap<>();

    @Override
    public double[][] boxesAt(int x, int y, int z) {
        long k = ((long) x << 38) ^ ((long) (y & 0xfff) << 26) ^ (z & 0x3ffffff);
        double[][] r = absolute.get(k);
        if (r == null) {
            List<double[]> l = new java.util.ArrayList<>(2);
            boxes(x, y, z, l);
            r = l.toArray(new double[0][]);
            absolute.put(k, r);
        }
        return r;
    }

    @Override
    public void boxes(int x, int y, int z, List<double[]> out) {
        BlockState s = state(x, y, z);
        double[][] rel;
        if (s.hasOffsetFunction()) { // bamboo, dripstone...: the shape moves with the position
            rel = toBoxes(s.getCollisionShape(EmptyBlockGetter.INSTANCE, new BlockPos(x, y, z)).toAabbs()); // (the offset comes from the position alone)
        } else {
            rel = SHAPES.computeIfAbsent(s, st -> toBoxes(st.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()));
        }
        for (double[] b : rel) out.add(new double[] {x + b[0], y + b[1], z + b[2], x + b[3], y + b[4], z + b[5]});
    }

    private static double[][] toBoxes(List<AABB> boxes) {
        if (boxes.isEmpty()) return NONE;
        double[][] r = new double[boxes.size()][];
        for (int i = 0; i < r.length; i++) {
            AABB a = boxes.get(i);
            r[i] = new double[] {a.minX, a.minY, a.minZ, a.maxX, a.maxY, a.maxZ};
        }
        return r;
    }

    @Override
    public boolean climbable(int x, int y, int z) {
        return state(x, y, z).is(BlockTags.CLIMBABLE);
    }

    @Override
    public boolean hurts(BodySim b) {
        int x0 = (int) Math.floor(b.x - BodySim.HALF - 0.01), x1 = (int) Math.floor(b.x + BodySim.HALF + 0.01);
        int z0 = (int) Math.floor(b.z - BodySim.HALF - 0.01), z1 = (int) Math.floor(b.z + BodySim.HALF + 0.01);
        int y0 = (int) Math.floor(b.y - 0.01), y1 = (int) Math.floor(b.y + BodySim.HEIGHT);
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++)
                for (int y = y0; y <= y1; y++)
                    if (harmful(x, y, z)) return true;
        return false;
    }

    @Override
    public boolean harmful(int x, int y, int z) {
        BlockState s = state(x, y, z);
        return s.is(net.minecraft.world.level.block.Blocks.CACTUS) || s.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
                || s.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK) || s.is(BlockTags.FIRE) || s.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                || s.is(net.minecraft.world.level.block.Blocks.POINTED_DRIPSTONE) || s.is(net.minecraft.world.level.block.Blocks.WITHER_ROSE)
                || s.is(net.minecraft.world.level.block.Blocks.COBWEB) || s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
    }

    @Override
    public boolean liquid(int x, int y, int z) {
        return !state(x, y, z).getFluidState().isEmpty();
    }

    @Override
    public float friction(int x, int y, int z) {
        return state(x, y, z).getBlock().getFriction();
    }
}
