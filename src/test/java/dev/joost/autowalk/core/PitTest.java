package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PitTest {
    /** Ground everywhere below y 0; a 1-wide crack along z at x 0 whose floor drops 2, 2 and 3 (the crack a night walk got stuck in). */
    private static Cell crack(int x, int y, int z) {
        int floor = x != 0 || z < 0 || z > 12 ? 0 : z == 0 ? -2 : z == 1 ? -4 : -7; // (12 long: past the old 6-block reach)
        return y < floor ? Cell.SOLID : Cell.AIR;
    }

    @Test
    void bottomOfACrackIsAPit() {
        assertTrue(Pit.enclosed(PitTest::crack, 0, -7, 4, 16));
    }

    @Test
    void openGroundIsNot() {
        assertFalse(Pit.enclosed(PitTest::crack, 10, 0, 10, 16));
    }

    @Test
    void aStaircaseOfSingleStepsIsNot() {
        WorldView stairs = (x, y, z) -> {
            int floor = x != 0 || z < 0 || z > 6 ? 0 : -1 - z; // one block down per step: walkable back up
            return y < floor ? Cell.SOLID : Cell.AIR;
        };
        assertFalse(Pit.enclosed(stairs, 0, -7, 6, 16));
    }

    @Test
    void aBigCaveIsNot() {
        WorldView cave = (x, y, z) -> y < -10 || y > -6 ? Cell.SOLID : Cell.AIR; // a wide flat room, roofed
        assertFalse(Pit.enclosed(cave, 0, -10, 0, 16));
    }
}
