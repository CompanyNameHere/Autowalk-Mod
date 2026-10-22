package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Parkour mode's own jumps: what a sprint-jump reaches (flat 4-gaps yes, 5 no; drops across gaps), and the landing search. */
class ParkourJumpTest {
    /** Platforms along +x at z 0..2: blocks [from, to] at floor height (feet level = y). */
    private static ParkourJump.Ground pads(int[][] pads) {
        return new ParkourJump.Ground() {
            public boolean standable(int x, int y, int z) {
                if (z < 0 || z > 2) return false;
                for (int[] p : pads) if (x >= p[0] && x <= p[1] && y == p[2]) return true;
                return false;
            }

            public boolean passable(int x, int y, int z) {
                for (int[] p : pads) if (x >= p[0] && x <= p[1] && y == p[2] - 1 && z >= 0 && z <= 2) return false; // the pad block itself
                return true;
            }
        };
    }

    @Test
    void flatGapsUpToThreeNotFive() {
        for (int gap = 1; gap <= 3; gap++) { // (a flat 4-gap is borderline even for players: the arc comes down ~0.15 inside the landing block)
            var g = pads(new int[][] {{0, 4, 64}, {5 + gap, 9 + gap, 64}});
            var j = ParkourJump.find(g, 2.5, 1.5, 64, 40.5, 1.5);
            assertNotNull(j, "gap " + gap);
            assertEquals(64, j.ly());
            assertTrue(j.lx() >= 5 + gap, "lands on the far pad");
        }
        assertNull(ParkourJump.find(pads(new int[][] {{0, 4, 64}, {10, 14, 64}}), 2.5, 1.5, 64, 40.5, 1.5), "a 5-gap is out of reach");
    }

    @Test
    void dropsAcrossAGap() {
        var g = pads(new int[][] {{0, 4, 64}, {8, 12, 62}}); // gap 3, two lower
        var j = ParkourJump.find(g, 2.5, 1.5, 64, 40.5, 1.5);
        assertNotNull(j);
        assertEquals(62, j.ly());
    }

    @Test
    void noJumpWhereItCouldWalk() {
        assertNull(ParkourJump.find(pads(new int[][] {{0, 20, 64}}), 2.5, 1.5, 64, 40.5, 1.5));
    }

    @Test
    void notIntoALowCeiling() {
        var open = pads(new int[][] {{0, 4, 64}, {8, 12, 64}});
        ParkourJump.Ground roofed = new ParkourJump.Ground() {
            public boolean standable(int x, int y, int z) { return open.standable(x, y, z); }
            public boolean passable(int x, int y, int z) { return open.passable(x, y, z) && !(x >= 5 && x <= 7 && y == 65); }
        };
        assertNull(ParkourJump.find(roofed, 2.5, 1.5, 64, 40.5, 1.5));
    }

    @Test
    void fallDamageCountsFromTheApex() {
        assertEquals(0, ParkourJump.fallDamage(1));
        assertEquals(0, ParkourJump.fallDamage(0));
        assertEquals(0, ParkourJump.fallDamage(-1));
        assertEquals(0, ParkourJump.fallDamage(-2), "the landing tick does not count: 2.7 blocks of fall (course 2: 0 damage in 10 runs)");
        assertEquals(2, ParkourJump.fallDamage(-3), "a heart (measured on a mountain)");
        assertEquals(2, ParkourJump.fallDamage(-4), "4.8 blocks: still a heart");
        assertNotNull(ParkourJump.find(pads(new int[][] {{0, 4, 64}, {8, 12, 62}}), 2.5, 1.5, 64, 40.5, 1.5, 0), "down 2 is free");
        assertNull(ParkourJump.find(pads(new int[][] {{0, 4, 64}, {8, 12, 61}}), 2.5, 1.5, 64, 40.5, 1.5, 0), "down 3 hurts");
    }

    /** Start strip x 0..4 and far strip x 8..12 (feet y {@code farY}) at z 0..2, a 3-gap between; a walkway round it at z 6..8 joined at both ends. */
    private static ParkourJump.Ground uShape(int farY) {
        return new ParkourJump.Ground() {
            public boolean standable(int x, int y, int z) {
                boolean start = x >= 0 && x <= 4 && z >= 0 && z <= 2, far = x >= 8 && x <= 12 && z >= 0 && z <= 2;
                boolean walk = x >= 0 && x <= 12 && z >= 6 && z <= 8, joins = (x <= 2 || x >= 10) && x >= 0 && x <= 12 && z >= 3 && z <= 5;
                return (y == 64 && (start || walk || joins)) || (y == farY && far);
            }

            public boolean passable(int x, int y, int z) {
                return !standable(x, y + 1, z);
            }
        };
    }

    /** The planned route round the U: +z up the start side, +x along the walkway, -z down the far side, on along +x. */
    private static double[][] uRoute(int farY) {
        var r = new java.util.ArrayList<double[]>();
        for (int z = 2; z <= 7; z++) r.add(new double[] {2.5, 64, z + 0.5});
        for (int x = 3; x <= 11; x++) r.add(new double[] {x + 0.5, 64, 7.5});
        for (int z = 6; z >= 1; z--) r.add(new double[] {11.5, z <= 2 ? farY : 64, z + 0.5});
        r.add(new double[] {12.5, farY, 1.5});
        return r.toArray(double[][]::new);
    }

    @Test
    void jumpsTheGapInsteadOfWalkingRound() {
        var sc = ParkourJump.shortcut(uShape(64), 2.5, 1.5, 64, uRoute(64), 0.28, 0.3);
        assertNotNull(sc);
        assertTrue(sc.jump().lx() >= 8 && sc.jump().lz() <= 2, "lands on the far strip: " + sc.jump());
        assertTrue(sc.saved() > ParkourJump.MIN_SAVED, "saved " + sc.saved());
    }

    @Test
    void noShortcutOnAStraightRoute() {
        var g = pads(new int[][] {{0, 20, 64}});
        var r = new double[18][];
        for (int i = 0; i < r.length; i++) r[i] = new double[] {3.5 + i, 64, 1.5};
        assertNull(ParkourJump.shortcut(g, 2.5, 1.5, 64, r, 0.28, 0.3));
    }

    @Test
    void noShortcutThatHurts() {
        assertNull(ParkourJump.shortcut(uShape(61), 2.5, 1.5, 64, uRoute(61), 0.28, 0.3), "down 3 across the gap costs a heart: walk round");
        assertNotNull(ParkourJump.shortcut(uShape(62), 2.5, 1.5, 64, uRoute(62), 0.28, 0.3), "down 2 is free");
    }

    @Test
    void upOneAcrossThreeOnlyAsAMarginalJump() {
        var g = pads(new int[][] {{0, 4, 64}, {8, 12, 65}});
        assertNull(ParkourJump.find(g, 2.5, 1.5, 64, 40.5, 1.5), "from a plain sprint the body comes down against the side");
        var j = ParkourJump.find(g, 2.5, 1.5, 64, 40.5, 1.5, 0, true);
        assertNotNull(j, "a good run-up makes it");
        assertEquals(65, j.ly());
    }

    /** Boxes {x1, x2, z1, z2, feetY} of standable ground, anywhere. */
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

    @Test
    void ontoAPillarItShortensTheJump() {
        // a full sprint-jump over 2 air blocks flies ~3.6 and would sail past a 1x1 pillar
        var g = boxes(new int[][] {{0, 4, 0, 2, 64}, {7, 7, 1, 1, 64}});
        var j = ParkourJump.find(g, 2.5, 1.5, 64, 7.5, 1.5);
        assertNotNull(j);
        assertEquals(7, j.lx());
        assertTrue(!j.style().equals(ParkourJump.Style.RUN), "lets go, stands or brakes: " + j.style());
        var plain = ParkourJump.fly(ParkourJump.runSpeed(2.2), 0, 0, 1.71, false);
        assertTrue(plain.s() + ParkourJump.slide(plain.d(), false) > 2.71 + 0.3, "the plain jump overshoots");
    }

    @Test
    void offAPillarWithoutARunUp() {
        var g = boxes(new int[][] {{0, 0, 0, 0, 64}, {3, 5, 0, 0, 64}});
        assertNotNull(ParkourJump.find(g, 0.5, 0.5, 64, 4.5, 0.5), "gap 2 from a 1x1 pillar");
        var g2 = boxes(new int[][] {{0, 0, 0, 0, 64}, {5, 7, 0, 0, 64}});
        assertNull(ParkourJump.find(g2, 0.5, 0.5, 64, 6.5, 0.5), "gap 4 from a pillar: no run-up, no");
    }

    @Test
    void flightMatchesTheMeasuredSprintJump() {
        // real client: take-off tick 0.47-0.48, then 0.28-0.29 a tick
        double v = ParkourJump.runSpeed(3);
        assertEquals(0.28, v, 0.005);
        var f = ParkourJump.fly(v, 0, 0, 3.0, false);
        assertNotNull(f);
        assertEquals(0.288, f.d(), 0.004);
    }

    @Test
    void pillarToPillarUpOne() {
        // long course #35: 1x1 to a 1x1 one block up across a 1-gap ("no path" before)
        var g = boxes(new int[][] {{0, 0, 0, 0, 64}, {2, 2, 0, 0, 65}});
        var j = ParkourJump.find(g, 0.5, 0.5, 64, 10.5, 8.5);
        assertNotNull(j);
        assertEquals(65, j.ly());
        assertNotNull(ParkourJump.find(g, 0.63, 0.48, 64, 10.5, 8.5), "from the front of the pillar too (the landing 1.9 away)");
    }
}
