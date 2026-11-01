package dev.joost.autowalk.mc;

import dev.joost.autowalk.cinematic.Occlusion;
import dev.joost.autowalk.cinematic.V3;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Terrain queries for the cinematic camera, answered by ray casts against the real world. */
public final class McOcclusion implements Occlusion {
    private final Level level;
    private final Entity context;

    public McOcclusion(Level level, Entity context) {
        this.level = level;
        this.context = context;
    }

    private static Vec3 vec(V3 v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    private HitResult clip(V3 a, V3 b) {
        return level.clip(new ClipContext(vec(a), vec(b), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, context));
    }

    @Override
    public boolean blocked(V3 a, V3 b) {
        return clip(a, b).getType() != HitResult.Type.MISS;
    }

    /** Leaf blocks a sight line may pass through and still count as clear: a tree's edge has gaps, a whole canopy does not. */
    static final int LEAVES_SEEN_THROUGH = 2;

    @Override
    public boolean blockedSolid(V3 a, V3 b) {
        Vec3 from = vec(a), to = vec(b);
        if (from.distanceToSqr(to) < 1e-6) return false;
        // vanilla's own block-by-block ray walk; a few leaf blocks are seen through, a canopy (3+ deep along the line) is not.
        // (Leaves never counting at all framed whole shots through tree crowns: a far shot that was 90% leaves, 2026-11-01.)
        int[] leaves = {0};
        Boolean hit = net.minecraft.world.level.BlockGetter.traverseBlocks(from, to, level, (lvl, pos) -> {
            BlockState st = lvl.getBlockState(pos);
            if (st.isAir()) return null;
            if (st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock) return ++leaves[0] > LEAVES_SEEN_THROUGH ? Boolean.TRUE : null;
            var shape = st.getVisualShape(lvl, pos, net.minecraft.world.phys.shapes.CollisionContext.empty());
            return shape.isEmpty() || lvl.clipWithInteractionOverride(from, to, pos, shape, st) == null ? null : Boolean.TRUE;
        }, lvl -> Boolean.FALSE);
        return hit;
    }

    @Override
    public boolean solidAt(V3 p) {
        BlockPos bp = BlockPos.containing(p.x(), p.y(), p.z());
        BlockState s = level.getBlockState(bp);
        return !s.getCollisionShape(level, bp).isEmpty();
    }

    @Override
    public V3 floorBelow(V3 from, double depth) {
        Vec3 a = vec(from), b = new Vec3(from.x(), from.y() - depth, from.z());
        HitResult hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context));
        if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceTo(a) < 0.01) return null;
        return new V3(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
    }

    @Override
    public double viewRange() {
        return net.minecraft.client.Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 - 8;
    }

    @Override
    public boolean inFluid(V3 p) {
        return !level.getFluidState(BlockPos.containing(p.x(), p.y(), p.z())).isEmpty();
    }

    @Override
    public V3 surfaceBelow(V3 from, double depth) {
        Vec3 a = vec(from), b = new Vec3(from.x(), from.y() - depth, from.z());
        // Fluid.ANY: rest on the water's surface, not on the sea floor beneath it (that would plant the camera underwater).
        HitResult hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, context));
        if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceTo(a) < 0.01) return null; // nothing below, or we started inside terrain
        return new V3(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
    }

    @Override
    public V3 clearAlong(V3 from, V3 to, double margin) {
        HitResult hit = clip(from, to);
        if (hit.getType() == HitResult.Type.MISS) return to;
        double len = from.dist(to);
        if (len < 1e-6) return to;
        double d = Math.max(0, vec(from).distanceTo(hit.getLocation()) - margin);
        return from.add(to.sub(from).scale(d / len));
    }
}
