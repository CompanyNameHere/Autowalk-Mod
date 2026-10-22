package dev.joost.autowalk.client;

import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.core.Cell;
import dev.joost.autowalk.core.SprintJump;
import dev.joost.autowalk.mc.McWorldView;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Fast mode ({@link AutowalkConfig#fast}): holds jump on top of whatever the path-finder does, whenever {@link SprintJump} says the route
 * ahead is a straight, level, safe run and we are already sprinting along it. Baritone turns the jump toward its own target direction, so the
 * boost goes along the route; with our own planner the boost follows the view, so the view must point along the run too.
 */
final class SprintJumper {
    private SprintJumper() {}

    /** Jumps taken during the current walk (tests and the debug status). */
    static int jumps;
    /** In the air from a jump we asked for. */
    private static boolean airborne;
    /** World yaw of the straight run the current jump was taken along. */
    private static float runHeading;
    private static double lastX = Double.NaN, lastZ, vx, vz;
    private static McWorldView view;
    private static net.minecraft.world.level.Level viewLevel;

    /** AUTOWALK_JUMPLOG=1: one line per tick (ground, real speed, keys) to see where a sprint-jump chain loses speed. */
    private static final boolean LOG = "1".equals(System.getenv("AUTOWALK_JUMPLOG"));

    private static void log(LocalPlayer p, Input in, String note) {
        Cell under = new McWorldView(p.level()).at(Mth.floor(p.getX()), Mth.floor(p.getY() - 0.2), Mth.floor(p.getZ()));
        System.out.printf(java.util.Locale.ROOT, "[autowalk-jump] t=%d pos=%.2f,%.2f,%.2f g=%b spd=%.3f sprint=%b jumpKey=%b fwd=%.2f left=%.2f air=%b under=%s %s%n",
                p.tickCount, p.getX(), p.getY(), p.getZ(), p.onGround(), Math.hypot(vx, vz), p.isSprinting(), in.jumping, in.forwardImpulse, in.leftImpulse,
                airborne, under, note == null ? "" : note);
    }

    static void reset() {
        jumps = 0;
        lastX = Double.NaN;
        airborne = false;
    }

    /** No berry bush, cactus, magma, lava... within {@code r} blocks of (x, y, z) at feet and head level, nor below them: the body is 0.6 wide
     * (r = 1). On ice r = 2: a slide carries the walker sideways further than a stumble on grass. */
    private static boolean nothingSharpAround(McWorldView view, int x, int y, int z, int r) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    Cell c = view.at(x + dx, y + dy, z + dz);
                    if (c == Cell.CONTACT || c == Cell.HAZARD) return false;
                }
            }
        }
        return true;
    }

    static void apply(LocalPlayer p, Input in, WalkSession s) {
        boolean ground = p.onGround();
        // real displacement per tick: getDeltaMovement() is already cut by ground friction here (0.15 while sprinting), and xo == x
        vx = Double.isNaN(lastX) ? 0 : p.getX() - lastX;
        vz = Double.isNaN(lastX) ? 0 : p.getZ() - lastZ;
        lastX = p.getX();
        lastZ = p.getZ();
        if (ground) airborne = false;
        // In the air Baritone either lets go of every key (feet above the block it expects, ~6 ticks of each jump, sprint too) or steers back
        // toward a block it has already flown past; both brake the jump below plain sprinting. The run was checked straight for the whole jump,
        // so until we land we push along it ourselves.
        if (airborne && AutowalkConfig.fast && !p.isInWater()) {
            var c = new dev.joost.autowalk.core.Controls(runHeading, true, false, true);
            float base = s.steer(p, runHeading);
            float fwd = c.forwardInput(base), left = c.leftInput(base);
            in.forwardImpulse = fwd;
            in.leftImpulse = left;
            in.up = fwd > 0.01f;
            in.down = fwd < -0.01f;
            in.left = left > 0.01f;
            in.right = left < -0.01f;
            p.setSprinting(true);
        }
        if (LOG) log(p, in, ground ? null : "air");
        if (!AutowalkConfig.fast || in.jumping || !ground || !p.isSprinting() || p.isInWater() || p.isUsingItem() || p.isShiftKeyDown()) return;
        float lineYaw = s.heading(p);
        if (!"baritone".equals(s.backendName()) && (Float.isNaN(lineYaw) || Math.abs(Mth.wrapDegrees(p.getYRot() - lineYaw)) > 20)) return;
        int feetY = Mth.floor(p.getY() + 0.1251); // the block the feet stand in, also on dirt paths and farmland
        if (view == null || viewLevel != p.level()) { // one view per level: it caches the last chunk looked up
            view = new McWorldView(p.level());
            viewLevel = p.level();
        }
        boolean onIce = view.at(Mth.floor(p.getX()), feetY - 1, Mth.floor(p.getZ())) == Cell.SLIPPERY;
        // First the route's shape with the cheap per-block checks; the scan for cactus/lava around every step (27-75 blocks each) can only add
        // reasons to say no, so it runs only when the jump is otherwise on (most ground ticks are refused for speed or angle before that).
        List<SprintJump.Step> ahead = new ArrayList<>(SprintJump.LOOK);
        for (int n = 1; n <= SprintJump.LOOK; n++) {
            double[] pt = s.pointAhead(p, n);
            if (pt == null) break;
            int x = Mth.floor(pt[0]), y = (int) Math.round(pt[1]), z = Mth.floor(pt[2]);
            Cell floor = view.at(x, y - 1, z);
            boolean ice = floor == Cell.SLIPPERY; // ice sprint-jumps are the fastest way over it: little friction between the hops
            boolean safe = (floor == Cell.SOLID || ice) && view.at(x, y, z) == Cell.AIR && view.at(x, y + 1, z) == Cell.AIR && view.at(x, y + 2, z) == Cell.AIR;
            ahead.add(new SprintJump.Step(x + 0.5, y, z + 0.5, safe, ice));
        }
        String why = SprintJump.whyNot(p.getX(), p.getZ(), feetY, onIce, vx, vz, ahead);
        if (why == null) {
            for (int i = 0; i < ahead.size(); i++) {
                var st = ahead.get(i);
                int x = Mth.floor(st.x()), z = Mth.floor(st.z());
                if (st.safe() && !nothingSharpAround(view, x, st.y(), z, st.slippery() || onIce ? 2 : 1))
                    ahead.set(i, new SprintJump.Step(st.x(), st.y(), st.z(), false, st.slippery()));
            }
            why = SprintJump.whyNot(p.getX(), p.getZ(), feetY, onIce, vx, vz, ahead);
        }
        if (LOG) System.out.println("[autowalk-jump] why=" + why);
        if (why == null) {
            in.jumping = true;
            airborne = true;
            var end = ahead.get(SprintJump.runEnd(p.getX(), p.getZ(), ahead));
            runHeading = (float) Math.toDegrees(Math.atan2(-(end.x() - p.getX()), end.z() - p.getZ()));
            s.steer(p, runHeading); // the jump boost goes along the run (the takeoff happens later this same tick)
            jumps++;
        }
    }
}
