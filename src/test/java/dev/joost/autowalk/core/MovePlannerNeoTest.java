package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A neo: round the end of a wall in the air. With a run-up toward the wall's end along its face line (bow out past the face, strafe back in),
 * and even from a 1x1 pad beside a 1x1 pillar once the walker first steps to the pad's corner (a standing jump aimed out, strafing back in);
 * without that step, from the pad's middle, nothing lands.
 */
class MovePlannerNeoTest {
    private static BodySim standing(double x, double y, double z, float yaw) {
        var b = new BodySim(x, y, z, yaw);
        b.onGround = true;
        b.vy = -0.0784;
        return b;
    }

    /** Run-up strip x -8..0 at z 0 (top 65), a pillar at (1, 0) four high, the landing 1x1 at (2, 0) right behind it. */
    private static BodySimTest.TestWorld pillar(int stripFrom) {
        var w = new BodySimTest.TestWorld(0);
        for (int x = stripFrom; x <= 0; x++) w.solid(x, 64, 0);
        for (int y = 64; y <= 67; y++) w.solid(1, y, 0);
        w.solid(2, 64, 0);
        return w;
    }

    private static MovePlanner.Plan planToLanding(BodySim.World w, BodySim from) {
        List<MovePlanner.Target> ts = MovePlanner.targets(w, from, 9, 3, 1).stream().filter(t -> t.bx() == 2 && t.bz() == 0).toList();
        assertTrue(!ts.isEmpty());
        long t0 = System.nanoTime();
        var p = MovePlanner.plan(w, from, ts, false, 5_000_000_000L, 2.5, 0.5, MovePlanner.LONG_RUN);
        System.out.println("neo plan " + p + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        return p;
    }

    @Test
    void roundAPillarWithARunUp() {
        var w = pillar(-8);
        var from = standing(-2.5, 65, 1.1, -90);
        assertTrue(MovePlanner.blocked(w, from, new MovePlanner.Target(2, 64, 0, 65, 2.5, 0.5)), "the pillar is in the way");
        var p = planToLanding(w, from);
        assertNotNull(p, "a neo round the pillar's front");
        assertTrue(p.script().strafeIn() != 0, "strafing in the air: " + p.script());
        // played back, it lands on the landing without touching the pillar
        var end = MovePlanner.endOf(w, from, p.script());
        assertNotNull(end);
        assertTrue(end.x > 1.7 && end.x < 3.3 && end.z < 1.3 && Math.abs(end.y - 65) < 1e-6, "" + end);
        // from the middle of the strip too (aimed further out)
        assertNotNull(planToLanding(w, standing(-3.5, 65, 0.5, -90)), "from the strip's middle");
    }

    /**
     * Course 7's second neo: the first one lands the walker on the far edge of the next strip (z 11.07), but this wall's open end is on the
     * near side (its face at z 10), so the run must start from that edge: a planned side step first (walking to a spot is not exact enough).
     */
    @Test
    void stepToTheEdgeFirst() {
        var w = new BodySimTest.TestWorld(0);
        for (int x = 12; x <= 16; x++) w.solid(x, 64, 10); // the strip, feet 65
        for (int z = 10; z <= 16; z++)
            for (int y = 64; y <= 68; y++) w.solid(17, y, z); // the wall, its open end at z 10's -z face
        for (int x = 18; x <= 20; x++) w.solid(x, 64, 10); // the strip behind it
        var from = standing(13.41, 65, 11.07, -73);
        List<MovePlanner.Target> ts = MovePlanner.targets(w, from, 9, 3, 1).stream().filter(t -> t.bx() >= 18).toList();
        long t0 = System.nanoTime();
        var p = MovePlanner.planInSteps(w, from, ts, false, 5_000_000_000L, 24.5, 10.5, false);
        System.out.println("edge neo " + p + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        assertNotNull(p);
        assertTrue(p.script().strafeIn() != 0 && p.script().side() != 0, "a neo with a side step: " + p.script());
        var end = MovePlanner.endOf(w, from, p.script());
        assertTrue(end != null && end.x > 17.7 && Math.abs(end.y - 65) < 1e-6, "" + end);
    }

    @Test
    void fromAOneByOnePadByItsCorner() {
        var w = pillar(0); // the start is a 1x1 pad beside the pillar
        var from = standing(0.5, 65, 0.5, 0);
        var p = planToLanding(w, from);
        assertNotNull(p, "a step to the corner, then a standing neo");
        assertTrue(p.script().side() != 0 && p.script().strafeIn() != 0, "" + p.script());
        // where on the pad a neo can start from (printed: the walker steps to one first, AdvancedJump.betterSpot)
        StringBuilder map = new StringBuilder("neo from a 1x1, start points (x across, z down; # = a plan):");
        int found = 0;
        for (double z = 0.3; z <= 0.701; z += 0.1) {
            map.append("\n  ");
            for (double x = 0.3; x <= 0.701; x += 0.1) {
                var b = standing(x, 65, z, -90);
                var ts2 = MovePlanner.targets(w, b, 9, 3, 1).stream().filter(t -> t.bx() == 2 && t.bz() == 0).toList();
                boolean ok = MovePlanner.plan(w, b, ts2, false, 2_000_000_000L, 2.5, 0.5, MovePlanner.LONG_RUN) != null;
                found += ok ? 1 : 0;
                map.append(ok ? '#' : '.');
            }
        }
        System.out.println(map);
        assertTrue(found >= 1);
        // the same scripts without the step: nothing (what an earlier search of 576k strafe/flick scripts found)
        var ts = MovePlanner.targets(w, from, 9, 3, 1).stream().filter(t -> t.bx() == 2 && t.bz() == 0).toList();
        assertNull(MovePlanner.searchNeoWithoutSideStep(w, from, ts.get(0)), "no way round from the pad's middle");
    }
}
