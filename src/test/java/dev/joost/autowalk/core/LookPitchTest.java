package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Follow view looks up the stairs and down the slope, slightly down on the level. */
class LookPitchTest {
    private static final double EYE = 64 + 1.62;

    @Test
    void levelGroundIsAboutEightDegreesDown() {
        assertEquals(8.0, LookPitch.toward(EYE, 64, 8), 0.3);
    }

    @Test
    void looksUpGoingUpAndDownGoingDown() {
        assertTrue(LookPitch.toward(EYE, 68, 8) < -15, "4 up over 8 blocks: looks up");
        assertTrue(LookPitch.toward(EYE, 60, 8) > 30, "4 down over 8 blocks: looks down");
        assertTrue(LookPitch.toward(EYE, 65, 8) < LookPitch.toward(EYE, 64, 8));
    }

    @Test
    void clampedAndStableUpClose() {
        assertEquals(LookPitch.LEVEL, LookPitch.toward(EYE, 70, 1.0), 1e-9);
        assertEquals(-35, LookPitch.toward(EYE, 90, 4), 1e-9);
        assertEquals(45, LookPitch.toward(EYE, 30, 4), 1e-9);
    }
}
