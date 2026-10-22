package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HumanAimTest {
    private static final double DT = 1.0 / 60;

    /** Runs a 60-degree turn and returns the yaw at every frame. */
    private static double[] turn(long seed, double amount, double seconds) {
        HumanAim a = new HumanAim(seed, 2.0, 0.25);
        double yaw = 0;
        double[] out = new double[(int) (seconds * 60)];
        a.update(0, yaw, 0);
        for (int i = 0; i < out.length; i++) {
            double t = (i + 1) * DT;
            yaw = a.update(t, yaw, amount);
            out[i] = yaw;
        }
        return out;
    }

    @Test
    void easesInRushesThenSettlesLikeAPerson() {
        double[] y = turn(1, 60, 3);
        double peak = 0;
        for (int i = 1; i < y.length; i++) peak = Math.max(peak, (y[i] - y[i - 1]) / DT);
        // ease-in: nothing in the reaction delay, a slow first stretch, the fast part in the middle
        assertEquals(0.0, y[5], 1e-9, "reaction delay: no movement in the first ~80 ms");
        int start = 0;
        while (start < y.length && Math.abs(y[start]) < 0.02) start++;
        double earlySpeed = (y[start + 4] - y[start + 3]) / DT; // ~70 ms after it begins to move
        assertTrue(earlySpeed < 0.35 * peak, "ease-in: slow first moments (" + earlySpeed + " vs peak " + peak + ")");
        assertTrue(peak > 60 && peak < 200, "a brisk but human peak speed (deg/s): " + peak);
        assertEquals(60, y[y.length - 1], 3.0, "ends up on the target");
    }

    @Test
    void accelerationStaysGentle() {
        double[] y = turn(2, 90, 3);
        double maxAcc = 0, prevV = 0;
        for (int i = 1; i < y.length; i++) {
            double v = (y[i] - y[i - 1]) / DT;
            maxAcc = Math.max(maxAcc, Math.abs(v - prevV) / DT);
            prevV = v;
        }
        assertTrue(maxAcc < 700, "smooth: no jolts, peak acceleration (deg/s^2) " + maxAcc);
    }

    @Test
    void landsSlightlyOffThenTidiesUp() {
        // Across many seeds a big turn sometimes overshoots or undershoots a little, and ends within a degree or two.
        int offAtFirstArrival = 0;
        for (long seed = 0; seed < 40; seed++) {
            double[] y = turn(seed, 80, 4);
            double atOneSecond = y[75]; // roughly when the main movement ends
            if (Math.abs(atOneSecond - 80) > 0.5) offAtFirstArrival++;
            assertEquals(80, y[y.length - 1], 2.5, "seed " + seed + " settles on target");
            for (double v : y) assertTrue(v < 80 + 9, "never wildly overshoots, seed " + seed + ": " + v);
        }
        assertTrue(offAtFirstArrival >= 8, "a human-like landing is not always perfect: " + offAtFirstArrival + "/40 off");
    }

    @Test
    void neverFreezesWhileSettledButNeverShakes() {
        HumanAim a = new HumanAim(5, 2.0, 0.25);
        double yaw = 0;
        a.update(0, yaw, 0);
        double min = 1e9, max = -1e9, travelled = 0, prev = yaw;
        for (int i = 0; i < 60 * 30; i++) {
            yaw = a.update((i + 1) * DT, yaw, 0);
            if (i > 60 * 5) {
                min = Math.min(min, yaw);
                max = Math.max(max, yaw);
                travelled += Math.abs(yaw - prev);
            }
            prev = yaw;
        }
        assertTrue(max - min > 0.05, "alive: tiny corrections happen, range " + (max - min));
        assertTrue(max - min < 2.0, "but never shaky, range " + (max - min));
        assertTrue(travelled < 40, "overall movement stays small");
    }

    @Test
    void pullsBackWhenTheMouseNudgesIt() {
        HumanAim a = new HumanAim(7, 2.0, 0.25);
        double yaw = 0;
        a.update(0, yaw, 40);
        double t = 0;
        for (int i = 0; i < 60 * 4; i++) { t += DT; yaw = a.update(t, yaw, 40); } // settled on the line
        yaw += 25; // the user flicks the mouse
        double kicked = yaw;
        for (int i = 0; i < 60 * 2; i++) { t += DT; yaw = a.update(t, yaw, 40); }
        assertTrue(Math.abs(yaw - 40) < Math.abs(kicked - 40) * 0.12, "pulled back within 2 s: " + yaw + " from " + kicked);
    }

    @Test
    void followsATargetThatKeepsMoving() {
        HumanAim a = new HumanAim(9, 2.0, 0.25);
        double yaw = 0, maxLag = 0, peak = 0, prev = 0;
        a.update(0, yaw, 0);
        for (int i = 0; i < 60 * 10; i++) {
            double t = (i + 1) * DT;
            double target = 20 * t; // a long curve: the route swings 20 degrees every second
            yaw = a.update(t, yaw, target);
            if (t > 2) maxLag = Math.max(maxLag, target - yaw);
            peak = Math.max(peak, Math.abs(yaw - prev) / DT);
            prev = yaw;
        }
        assertTrue(maxLag < 25, "keeps up with a steadily moving target, lag " + maxLag);
        assertTrue(peak < 220, "without frantic speed: " + peak);
    }
}
