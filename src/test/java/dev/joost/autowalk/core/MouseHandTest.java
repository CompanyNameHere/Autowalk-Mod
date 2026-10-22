package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** View changes become whole mouse counts, nothing is lost to rounding, and a sideways sweep drifts only slightly up or down. */
class MouseHandTest {
    @Test
    void stepMatchesVanillaAtDefaultSensitivity() {
        double d = 0.5 * 0.6 + 0.2;
        assertEquals(d * d * d * 8 * 0.15, MouseHand.degreesPerCount(0.5), 1e-12);
    }

    @Test
    void wholeCountsAndNothingLost() {
        var m = new MouseHand(1);
        double step = MouseHand.degreesPerCount(0.5), total = 0;
        for (int i = 0; i < 100; i++) total += m.counts(0.37, 0, step)[0] * step; // 37 degrees in small pieces
        assertEquals(37, total, step); // within one count of the wanted total
    }

    @Test
    void sweepsArcOnlySlightly() {
        var m = new MouseHand(7);
        double step = MouseHand.degreesPerCount(0.5);
        int x = 0, y = 0;
        for (int i = 0; i < 60; i++) {
            int[] c = m.counts(1.5, 0, step);
            x += c[0];
            y += c[1];
        }
        assertTrue(Math.abs(y) <= Math.abs(x) * 0.06 + 1, "vertical drift " + y + " for " + x + " sideways");
    }
}
