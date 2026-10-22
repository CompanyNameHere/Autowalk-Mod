package dev.joost.autowalk.core;

import java.util.List;

/**
 * Fast mode: when to hold jump while sprinting. A sprint-jump adds a burst of speed along the facing direction and carries the walker
 * ~4 blocks (more on ice) before it lands, steering only weakly in the air. So it is only taken on a straight, safe run of route with
 * headroom, with the walker already sprinting along it. The run may step up or down one block: the jump's arc is simulated tick by tick
 * against the route's heights, so a step-up is only jumped when the feet clear the edge and land on top (sprint-jumping up a step keeps the
 * speed; Baritone's own step-up jump lets go of sprint and drops to ~0.16 b/tick). MC-free so it can be unit-tested.
 */
public final class SprintJump {
    private SprintJump() {}

    /** Route steps to ask for: enough to cover a long ice jump (~6 blocks) plus the sliding room after it. */
    public static final int LOOK = 14;
    /** How far a step may sit from the straight line through the run (diagonal staircase steps are ~0.35 off). */
    static final double CORRIDOR = 0.6;
    /** Ground speed (blocks/tick) below which a jump is not worth it: walking is 0.216, sprinting 0.28 (so: only once really sprinting). */
    static final double MIN_SPEED = 0.25;
    /** Velocity must point along the run within this many degrees: the jump boost goes where we face, not where the route turns. */
    static final double MAX_ANGLE = 20;
    /** The run's direction is taken toward the first step at least this far away. */
    static final double MIN_RUN = 5.0;
    /** Straight, same-level route needed past the landing point (the path-finder needs a step of straight route after it; landing at the
     * very end of the run made Baritone walk back half a block). On ice the walker slides on at speed, so it needs much more. */
    static final double LAND_ROOM = 1.5, LAND_ROOM_ICE = 4.5;

    /** How far off the run's centre line the walker may be at takeoff: a jump carries any offset along, and the body is 0.6 wide (a jump
     * taken 0.4 off centre landed in the berry bush beside the route in marathon_1000). */
    static final double MAX_OFFSET = 0.3;
    /** Half the body width plus slack for the approximate arc: a step edge closer than this to the body counts as touched. */
    static final double REACH = 0.45;

    /**
     * One route step ahead: its block centre, its feet level, whether it is safe to fly over and land on (solid or ice underfoot, air for feet,
     * head and the jump above, nothing that hurts to touch around it), and whether its floor is ice.
     */
    public record Step(double x, int y, double z, boolean safe, boolean slippery) {
        public Step(double x, int y, double z, boolean safe) {
            this(x, y, z, safe, false);
        }
    }

    /** True if a sprint-jump taken now, at feet level {@code feetY} moving with ground velocity (vx, vz), lands safely on the same straight run. */
    public static boolean shouldJump(double px, double pz, int feetY, double vx, double vz, List<Step> ahead) {
        return whyNot(px, pz, feetY, false, vx, vz, ahead) == null;
    }

    /** Index of the step that sets the run's direction (the first at least {@link #MIN_RUN} away), or -1. */
    public static int runEnd(double px, double pz, List<Step> ahead) {
        for (int i = 0; i < ahead.size(); i++) {
            if (Math.hypot(ahead.get(i).x() - px, ahead.get(i).z() - pz) >= MIN_RUN) return i;
        }
        return -1;
    }

    /** Null if a jump is fine now, else the first rule that says no (debug logs). {@code onIce}: the walker stands on ice. */
    public static String whyNot(double px, double pz, int feetY, boolean onIce, double vx, double vz, List<Step> ahead) {
        double speed = Math.hypot(vx, vz);
        if (speed < MIN_SPEED) return "slow";
        int endIdx = runEnd(px, pz, ahead);
        if (endIdx < 0) return "short";
        Step end = ahead.get(endIdx);
        double lx = end.x() - px, lz = end.z() - pz, len = Math.hypot(lx, lz);
        double ux = lx / len, uz = lz / len;
        if ((vx * ux + vz * uz) / speed < Math.cos(Math.toRadians(MAX_ANGLE))) return "angle";
        Step first = ahead.get(0);
        double cx = end.x() - first.x(), cz = end.z() - first.z(), clen = Math.hypot(cx, cz);
        if (clen > 0.5 && Math.abs((px - first.x()) * cz - (pz - first.z()) * cx) / clen > MAX_OFFSET) return "offset";

        // the run as a height profile along its line: one entry per step, plus the block we stand on
        int n = ahead.size();
        double[] along = new double[n + 1];
        int[] level = new int[n + 1];
        boolean[] ice = new boolean[n + 1];
        along[0] = 0;
        level[0] = feetY;
        ice[0] = onIce;
        double prevAlong = 0;
        int known = 0; // steps that passed the corridor/safety checks, in order
        String stop = null;
        for (int i = 0; i < n; i++) {
            Step s = ahead.get(i);
            double sx = s.x() - px, sz = s.z() - pz;
            double a = sx * ux + sz * uz, off = Math.abs(sx * uz - sz * ux);
            if (a < prevAlong - 0.01) { stop = "back"; break; }
            if (off > CORRIDOR) { stop = "bent"; break; }
            if (!s.safe()) { stop = "unsafe"; break; }
            if (Math.abs(s.y() - feetY) > 1) { stop = "level"; break; }
            prevAlong = a;
            along[i + 1] = a;
            level[i + 1] = s.y();
            ice[i + 1] = s.slippery();
            known = i + 1;
        }

        // the arc: vanilla jump (0.42 up, then gravity 0.08 and drag 0.98 per tick); horizontally the sprint-jump burst, then air drag 0.91
        // with sprinting air control 0.026 per tick (measured on flat ground: 0.61, 0.36, 0.353, 0.347 ... blocks per tick)
        double s = 0, y = 0, vy = 0.42, v = speed + 0.047, prevY = 0;
        boolean anyIce = onIce;
        for (int t = 1; t <= 40; t++) {
            s += t == 1 ? speed + 0.3 : v;
            if (t > 1) v = v * 0.91 + 0.026;
            y += vy;
            vy = (vy - 0.08) * 0.98;
            double top = Double.NEGATIVE_INFINITY;
            int centre = -1;
            double best = Double.MAX_VALUE;
            for (int k = 0; k <= known; k++) {
                double d = Math.abs(along[k] - s);
                if (d < 0.5 + REACH) top = Math.max(top, level[k] - feetY);
                if (d < best) { best = d; centre = k; }
            }
            if (s > along[known] + 0.5) return stop != null ? stop : "short"; // flying past what we know is safe
            if (top > prevY + 1e-3) return "bump";                          // the body meets the side of a step
            if (y <= top) {
                if (level[centre] - feetY != top) return "edge";              // would land on the very lip of a step
                int landLevel = level[centre];
                for (int k = 1; k <= known; k++) anyIce |= along[k] <= s && ice[k];
                anyIce |= ice[centre];
                double need = s + (anyIce ? LAND_ROOM_ICE : LAND_ROOM);
                for (int k = 1; k <= known; k++) {
                    if (along[k] > s + 0.5 && along[k] - 0.5 <= need && level[k] != landLevel) return "landing";
                }
                if (along[known] < need) return stop != null ? stop : "short";
                return null;
            }
            prevY = y;
        }
        return "short";
    }
}
