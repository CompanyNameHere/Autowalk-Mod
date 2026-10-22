package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The jump route through platforms when the path-finder is stuck: chains that wind away from the goal first. */
class ParkourRouteTest {
    /** Boxes {x1, x2, z1, z2, feetY} of standable ground. */
    private static ParkourJump.Ground boxes(int[][] boxes) {
        return new ParkourJump.Ground() {
            public boolean standable(int x, int y, int z) {
                for (int[] b : boxes) if (x >= b[0] && x <= b[1] && z >= b[2] && z <= b[3] && y == b[4]) return true;
                return false;
            }

            public boolean passable(int x, int y, int z) {
                return !standable(x, y + 1, z);
            }
        };
    }

    // start (0..2, 0..2), the goal straight on along +x across open air; the only way on is a 3-gap to +z (farther from the goal), then
    // 3-gaps along +x, the last platform reaching back in beside the goal
    private static final int[][] DOGLEG = {{0, 2, 0, 2, 64}, {0, 2, 6, 8, 64}, {6, 8, 6, 8, 64}, {12, 14, 6, 8, 64}, {18, 20, 4, 8, 64}};

    @Test
    void firstJumpAwayFromTheGoal() {
        var g = boxes(DOGLEG);
        var plan = ParkourRoute.plan(g, 1.5, 1.5, 64, 19.5, 1.5, 24, 200_000_000L);
        assertNotNull(plan);
        assertTrue(plan.jump().lz() >= 6 && plan.jump().lx() <= 2, "first onto the +z platform: " + plan.jump());
        assertEquals(4, plan.jumps(), "jumps of " + plan);
        assertTrue(plan.ex() >= 18, "ends on the goal's platform");
    }

    @Test
    void nothingWhenCutOff() {
        var g = boxes(new int[][] {{0, 2, 0, 2, 64}, {12, 14, 0, 2, 64}});
        assertNull(ParkourRoute.plan(g, 1.5, 1.5, 64, 13.5, 1.5, 24, 200_000_000L), "9 blocks of air: no jump reaches");
    }

    @Test
    void neverAJumpThatHurts() {
        // the only way on drops 3 (a heart)
        var g = boxes(new int[][] {{0, 2, 0, 2, 64}, {5, 7, 0, 2, 61}, {11, 13, 0, 2, 61}});
        assertNull(ParkourRoute.plan(g, 1.5, 1.5, 64, 12.5, 1.5, 24, 200_000_000L));
    }
}
