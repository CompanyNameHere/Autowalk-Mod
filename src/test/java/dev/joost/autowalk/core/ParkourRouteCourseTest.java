package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The jump route on stretches of the generated parkour course (course 4) where "finish" mode used to give up: the course doubles back away
 * from the goal, so the route forward takes many jumps before any platform is nearer the goal than the walker's. Pads copied from the
 * harness log ({x1, x2, z1, z2, top block y}).
 */
class ParkourRouteCourseTest {
    // seed 1, pads 38-60: from pad 43 (160..162, 36..38) the way on goes north round a loop and comes back south to the finish (182, 36..42)
    static final int[][] SEED1 = {{143, 143, 44, 44, -27}, {145, 145, 44, 44, -27}, {144, 146, 39, 41, -27}, {150, 152, 36, 38, -27},
            {156, 157, 37, 38, -28}, {160, 162, 36, 38, -27}, {161, 161, 32, 32, -27}, {161, 161, 30, 30, -26}, {161, 161, 21, 27, -26},
            {158, 159, 17, 18, -26}, {162, 166, 17, 17, -26}, {168, 169, 17, 18, -26}, {172, 173, 17, 18, -27}, {172, 172, 21, 21, -26},
            {174, 174, 21, 21, -26}, {177, 179, 20, 22, -26}, {182, 182, 21, 21, -26}, {184, 184, 21, 21, -26}, {182, 182, 24, 24, -26},
            {182, 183, 27, 28, -26}, {182, 182, 31, 31, -27}, {182, 183, 33, 34, -27}, {182, 182, 36, 42, -27}};
    // seed 4, pads 28-42: a run of 1x1 pillars north (z falling) from x 107, then east
    static final int[][] SEED4 = {{97, 97, 33, 33, -33}, {99, 100, 30, 31, -33}, {103, 103, 30, 30, -33}, {104, 104, 33, 33, -33},
            {107, 107, 33, 33, -33}, {107, 107, 30, 30, -33}, {107, 107, 27, 27, -33}, {107, 107, 22, 25, -33}, {106, 108, 16, 18, -35},
            {107, 107, 12, 12, -35}, {110, 115, 12, 12, -35}, {117, 117, 12, 12, -36}, {119, 124, 12, 12, -36}, {128, 130, 11, 13, -36},
            {134, 134, 12, 12, -38}};

    static ParkourJump.Ground course(int[][] pads) {
        java.util.Set<Long> solid = new java.util.HashSet<>();
        for (int[] p : pads)
            for (int x = p[0]; x <= p[1]; x++)
                for (int z = p[2]; z <= p[3]; z++) solid.add(key(x, p[4], z));
        return new ParkourJump.Ground() {
            public boolean standable(int x, int y, int z) {
                return solid.contains(key(x, y - 1, z)) && !solid.contains(key(x, y, z)) && !solid.contains(key(x, y + 1, z));
            }

            public boolean passable(int x, int y, int z) {
                return !solid.contains(key(x, y, z));
            }
        };
    }

    private static long key(int x, int y, int z) {
        return ((long) x << 38) ^ ((long) (y & 0xfff) << 26) ^ (z & 0x3ffffff);
    }

    @Test
    void seed1LoopAwayFromTheGoal() {
        var g = course(SEED1);
        long t0 = System.nanoTime();
        var plan = ParkourRoute.plan(g, 162.56, 38.54, -26, 182.5, 39.5, 32, 120_000_000L);
        System.out.printf("seed1 from pad 43: %s in %.1f ms%n", plan, (System.nanoTime() - t0) / 1e6);
        assertNotNull(plan, "a route round the loop");
        assertTrue(plan.jump().lz() == 32 && plan.jump().lx() == 161, "first onto pad 44: " + plan.jump());
    }

    @Test
    void seed1FromPad44NotBack() {
        var g = course(SEED1);
        var plan = ParkourRoute.plan(g, 161.5, 32.5, -26, 182.5, 39.5, 32, 120_000_000L);
        System.out.println("seed1 from pad 44: " + plan);
        assertNotNull(plan);
        assertTrue(plan.jump().lz() < 32, "on along the loop, not back to pad 43: " + plan.jump());
    }

    @Test
    void seed4StandingOnAPillarsOverhang() {
        // feet centre over air beside the 1x1 pillar at 107,30 (the body still stands on its edge)
        var g = course(SEED4);
        var plan = ParkourRoute.plan(g, 108.25, 30.54, -32, 187.5, 30.5, 32, 120_000_000L);
        System.out.println("seed4 overhang: " + plan);
        assertNotNull(plan, "the planner starts from the block the walker stands on");
        assertTrue(plan.jump().lz() == 27, "on to the pillar at 107,27: " + plan.jump());
    }
}
