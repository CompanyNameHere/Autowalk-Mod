package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Fast mode: sprint-jump only on a straight, level, safe run, already sprinting along it. */
class SprintJumpTest {
    /** Steps east of a walker standing at (0.5, 0.5), feet y 64, one per block; {@code dz[i]} bends step i sideways. */
    private static List<SprintJump.Step> east(int n, int[] dy, int[] dz, boolean[] unsafe) {
        List<SprintJump.Step> s = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            int k = i - 1;
            s.add(new SprintJump.Step(i + 0.5, 64 + (dy == null ? 0 : dy[k]), 0.5 + (dz == null ? 0 : dz[k]), unsafe == null || !unsafe[k]));
        }
        return s;
    }

    private static final double SPRINT = 0.28;

    @Test
    void jumpsOnAStraightLevelRunWhileSprinting() {
        assertTrue(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, east(8, null, null, null)));
    }

    @Test
    void diagonalRunCounts() {
        List<SprintJump.Step> s = new ArrayList<>();
        for (int i = 1; i <= 6; i++) s.add(new SprintJump.Step(i + 0.5, 64, i + 0.5, true));
        assertTrue(SprintJump.shouldJump(0.5, 0.5, 64, 0.2, 0.2, s)); // 0.28 along the diagonal
    }

    @Test
    void notWhenTheRouteTurnsWithinTheRun() {
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, east(6, null, new int[] {0, 0, 0, 1, 2, 3}, null)));
    }

    /** Steps east of a walker at (px, 0.5): blocks x = 1..n at feet level 64 + dy(x). */
    private static List<SprintJump.Step> profile(int n, java.util.function.IntUnaryOperator dy, boolean ice) {
        List<SprintJump.Step> s = new ArrayList<>();
        for (int x = 1; x <= n; x++) s.add(new SprintJump.Step(x + 0.5, 64 + dy.applyAsInt(x), 0.5, true, ice));
        return s;
    }

    /** Takeoff positions (x of the body centre, on block 0) from which a jump onto/over the profile is accepted. */
    private static List<Double> takeoffs(java.util.function.IntUnaryOperator dy) {
        List<Double> ok = new ArrayList<>();
        for (int i = -10; i <= 10; i++) {
            double px = 0.5 + i * 0.05;
            List<SprintJump.Step> s = new ArrayList<>();
            for (int x = 1; x <= 12; x++) s.add(new SprintJump.Step(x + 0.5, 64 + dy.applyAsInt(x), 0.5, true));
            if (SprintJump.shouldJump(px, 0.5, 64, SPRINT, 0, s)) ok.add(px);
        }
        return ok;
    }

    @Test
    void jumpsUpAStepOnlyWhenTheFeetClearTheEdge() {
        // step up at x = 3 (edge at 3.0): a takeoff 1.5-2.5 blocks before the edge sails onto it; closer, the body meets the step's side
        List<Double> ok = takeoffs(x -> x >= 3 ? 1 : 0);
        assertFalse(ok.isEmpty(), "some takeoff point lands on the step");
        for (double px : ok) assertTrue(3.0 - px >= 1.3 && 3.0 - px <= 3.0, "takeoff " + px + " is " + (3.0 - px) + " before the edge");
        // a step right in front: no jump (Baritone climbs it)
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 1 ? 1 : 0, false)));
    }

    @Test
    void jumpsDownAStepButNeverTwo() {
        assertTrue(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 3 ? -1 : 0, false)));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 3 ? -2 : 0, false)));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 3 ? 2 : 0, false)));
    }

    @Test
    void notWhenTheLandingIsAtAStep() {
        // the jump comes down ~4.3 blocks on: a step up there would be hit side-on, a step just after leaves no landing room
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 5 ? 1 : 0, false)));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(12, x -> x >= 6 ? 1 : 0, false)));
    }

    @Test
    void iceNeedsRoomToSlide() {
        assertTrue(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(6, x -> 0, false)));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, profile(6, x -> 0, true)));
        assertTrue(SprintJump.shouldJump(0.5, 0.5, 64, 0.45, 0, profile(14, x -> 0, true))); // fast on ice: still fine with a long run
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, 0.45, 0, profile(9, x -> 0, true)));
    }

    @Test
    void notOverUnsafeGround() {
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, east(6, null, null, new boolean[] {false, false, false, true, false, false})));
    }

    @Test
    void notWhenOffTheRunsCentreLine() {
        assertTrue(SprintJump.shouldJump(0.5, 0.7, 64, SPRINT, 0, east(6, null, null, null)));
        assertFalse(SprintJump.shouldJump(0.5, 0.9, 64, SPRINT, 0, east(6, null, null, null))); // 0.4 off: the body overhangs the next row
    }

    @Test
    void notWhenSlowOrMovingAnotherWay() {
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, 0.2, 0, east(6, null, null, null)));       // walking, not sprinting yet
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, 0.2, 0.2, east(6, null, null, null)));     // 45 degrees off the run
    }

    @Test
    void notNearTheEndOfTheRoute() {
        // the route ends 3 steps on: pointAhead clamps to the last node, so the run bunches up
        List<SprintJump.Step> s = east(3, null, null, null);
        while (s.size() < 6) s.add(s.get(2));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, s));
        assertFalse(SprintJump.shouldJump(0.5, 0.5, 64, SPRINT, 0, east(5, null, null, null))); // too few steps known
    }
}
