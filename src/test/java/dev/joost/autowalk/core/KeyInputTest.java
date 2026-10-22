package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/** Any wanted direction becomes one of the nine key combinations a keyboard can press. */
class KeyInputTest {
    @Test
    void snapsToTheNearestKeys() {
        assertArrayEquals(new int[] {1, 0}, KeyInput.nearest(1, 0));          // W
        assertArrayEquals(new int[] {1, 0}, KeyInput.nearest(0.95, 0.3));     // still W (17 deg)
        assertArrayEquals(new int[] {1, 1}, KeyInput.nearest(0.7, 0.7));      // W+A
        assertArrayEquals(new int[] {0, -1}, KeyInput.nearest(0.1, -0.9));    // D
        assertArrayEquals(new int[] {-1, 0}, KeyInput.nearest(-1, 0.05));     // S
        assertArrayEquals(new int[] {-1, -1}, KeyInput.nearest(-0.6, -0.6));  // S+D
        assertArrayEquals(new int[] {0, 0}, KeyInput.nearest(0.1, 0.1));      // nothing
    }

    @Test
    void tappingAveragesToTheWantedDirection() {
        var d = new KeyInput.Dither();
        double want = Math.toRadians(10), sumF = 0, sumL = 0;
        for (int i = 0; i < 200; i++) {
            int[] k = d.keys(Math.cos(want), Math.sin(want));
            org.junit.jupiter.api.Assertions.assertTrue(Math.abs(k[0]) <= 1 && Math.abs(k[1]) <= 1);
            double n = Math.hypot(k[0], k[1]); // vanilla normalises diagonals
            sumF += k[0] / n;
            sumL += k[1] / n;
        }
        org.junit.jupiter.api.Assertions.assertEquals(10, Math.toDegrees(Math.atan2(sumL, sumF)), 2.0);
    }
}
