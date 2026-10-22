package dev.joost.autowalk.client;

import dev.joost.autowalk.core.ArrowGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/**
 * Dodging arrows with movement alone. A skeleton aims at where you are, so only SIDEWAYS movement helps ({@link ArrowGeometry}): while a shooter
 * with a clear view is within range and we are walking toward or away from it, the walking direction is turned ~40 degrees off the line to it
 * (whichever way is safe ground), then handed back. Baritone keeps planning; this only bends the steps, and only while someone is shooting.
 */
final class ArrowDodge {
    private ArrowDodge() {}

    private static final double RANGE = 22.0;
    private static int side = 1, cacheAge = 99;
    private static double[] bearings = new double[0];
    /** For tests: switch the dodge off (A/B). */
    static boolean disabled = !"1".equals(System.getenv("AUTOWALK_DODGE")); // off by default: in the sandbox arrows hit a walking player only 2-3% of the time and the dodge made no measurable difference

    static void reset() {
        bearings = new double[0];
        cacheAge = 99;
    }

    private static boolean standable(Minecraft mc, double x, double y, double z) {
        BlockPos feet = BlockPos.containing(x, y, z);
        var level = mc.level;
        if (!level.getBlockState(feet).getCollisionShape(level, feet).isEmpty() || !level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) return false;
        if (!level.getFluidState(feet).isEmpty()) return false;
        for (int d = 1; d <= 2; d++) { // ground within a block of a drop
            BlockPos below = feet.below(d);
            if (!level.getFluidState(below).isEmpty() || level.getBlockState(below).is(net.minecraft.world.level.block.Blocks.LAVA)) return false;
            if (level.getBlockState(below).isFaceSturdy(level, below, net.minecraft.core.Direction.UP)) return true;
        }
        return false;
    }

    /** Called with the input Baritone (or our own planner) has just set. */
    static void apply(Minecraft mc, LocalPlayer p, Input in) {
        if (disabled || !AutowalkConfig.avoidMonsters || mc.level == null) return;
        float fwd = in.forwardImpulse, left = in.leftImpulse;
        if (Math.abs(fwd) + Math.abs(left) < 0.2f) return;
        if (++cacheAge >= 2) { // shooters with a clear view, re-found every other tick
            cacheAge = 0;
            List<Double> b = new ArrayList<>();
            for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(RANGE, 8, RANGE),
                    e -> (e instanceof AbstractSkeleton || e instanceof Pillager) && e.isAlive())) {
                if (e.distanceTo(p) > RANGE || !e.hasLineOfSight(p)) continue;
                b.add(yawTo(p, e));
            }
            bearings = b.stream().mapToDouble(Double::doubleValue).toArray();
        }
        if (bearings.length == 0) return;
        double wanted = p.getYRot() + Math.toDegrees(Math.atan2(-left, fwd));
        double ox = p.getX(), oy = p.getY(), oz = p.getZ();
        double h = ArrowGeometry.chooseHeading(wanted, bearings, side, hd -> {
            double r = Math.toRadians(hd);
            return standable(mc, ox - Math.sin(r) * 1.6, oy, oz + Math.cos(r) * 1.6);
        });
        double turn = h - wanted;
        if (Math.abs(turn) < 1.0) return;
        side = turn > 0 ? 1 : -1;
        double d = Math.toRadians(h - p.getYRot());
        in.forwardImpulse = (float) Math.cos(d);
        in.leftImpulse = (float) -Math.sin(d);
        in.up = in.forwardImpulse > 0.01f;
        in.down = in.forwardImpulse < -0.01f;
        in.left = in.leftImpulse > 0.01f;
        in.right = in.leftImpulse < -0.01f;
        if (in.forwardImpulse > 0.3f) p.setSprinting(true);
    }

    /** Yaw (degrees, 0 = +Z, 90 = -X) from the player to the entity. */
    private static double yawTo(LocalPlayer p, LivingEntity e) {
        Vec3 d = e.position().subtract(p.position());
        return Math.toDegrees(Math.atan2(-d.x, d.z));
    }
}
