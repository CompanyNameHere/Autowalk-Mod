package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** A parkour script's turn looks like a hand's flick: ends exactly, bell-shaped speed, a slight miss corrected, longer for bigger turns. */
class FlickTest {
    @Test
    void endsExactlyWhateverTheMiss() {
        for (double miss : new double[] {-0.06, 0, 0.03}) {
            assertEquals(0, Flick.at(0, miss), 1e-12);
            assertEquals(1, Flick.at(1, miss), 1e-12);
            assertEquals(1 + miss, Flick.at(Flick.PRIMARY, miss), 1e-9); // the primary lands off by the miss
        }
    }

    @Test
    void speedIsBellShaped() {
        int n = 100;
        double peak = 0, peakAt = 0, first = Flick.at(1.0 / n, 0) - Flick.at(0, 0);
        for (int i = 0; i < n * Flick.PRIMARY; i++) {
            double v = Flick.at((i + 1.0) / n, 0) - Flick.at((double) i / n, 0);
            if (v > peak) { peak = v; peakAt = (double) i / n; }
        }
        assertTrue(first < peak * 0.05, "slow start");
        assertEquals(Flick.PRIMARY / 2, peakAt, 0.03); // fastest in the middle of the primary movement
    }

    @Test
    void biggerTurnsTakeLonger() {
        assertEquals(0, Flick.ticks(0));
        assertTrue(Flick.ticks(1) >= 2);
        assertTrue(Flick.ticks(5) < Flick.ticks(30) && Flick.ticks(30) < Flick.ticks(90));
        assertEquals(9, Flick.ticks(90)); // ~0.4 s, like HumanAim's quick mode
    }

    @Test
    void missesMoreOftenShort() {
        assertEquals(-0.06, Flick.overshoot(0), 1e-12);
        assertEquals(0.03, Flick.overshoot(1), 1e-12);
    }
}
