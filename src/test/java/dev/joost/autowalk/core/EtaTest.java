package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EtaTest {
    private static double run(Eta eta, double t0, double seconds, double[] remaining, double speed, double pathSeconds) {
        double t = t0;
        for (int i = 0; i < seconds * 20; i++) {
            t += 0.05;
            remaining[0] = Math.max(0, remaining[0] - speed * 0.05);
            eta.update(t, remaining[0], pathSeconds);
        }
        return t;
    }

    @Test
    void settlesOnTheTrueTimeAtASteadyPace() {
        Eta eta = new Eta();
        double[] rem = {1000};
        run(eta, 0, 3, rem, 4.3, Double.NaN);
        assertTrue(Double.isNaN(eta.seconds()), "no number until it has watched for a few seconds");
        run(eta, 3, 117, rem, 4.3, Double.NaN); // two minutes in, a full window of evidence
        double truth = rem[0] / 4.3;
        assertEquals(truth, eta.seconds(), truth * 0.06);
    }

    @Test
    void aStandingStartDoesNotProduceAnAbsurdEta() {
        Eta eta = new Eta();
        double[] rem = {1500};
        double t = run(eta, 0, 12, rem, 0.0, Double.NaN); // the walker is still planning, not moving
        assertTrue(Double.isNaN(eta.seconds()), "nothing to show while standing still");
        run(eta, t, 10, rem, 4.0, Double.NaN);
        double shown = eta.seconds();
        assertTrue(shown < 1500 / 3.0, "once moving it must be a believable number, not hours: " + shown);
    }

    @Test
    void reactsWhenThePaceDrops() {
        Eta eta = new Eta();
        double[] rem = {1000};
        double t = run(eta, 0, 30, rem, 4.3, Double.NaN);
        double before = eta.seconds();
        run(eta, t, 25, rem, 1.4, Double.NaN); // swimming/ice/uphill
        assertTrue(eta.seconds() > before * 1.05, "ETA must rise when the walker slows (damped by the 60 s window): " + before + " -> " + eta.seconds());
    }

    @Test
    void aDetourNeverProducesNonsense() {
        Eta eta = new Eta();
        double[] rem = {500};
        double t = run(eta, 0, 20, rem, 4.3, Double.NaN);
        for (int i = 0; i < 20 * 20; i++) { // walking away from the goal for 20 s
            t += 0.05;
            rem[0] += 3.0 * 0.05;
            eta.update(t, rem[0], Double.NaN);
            double s = eta.seconds();
            assertTrue(Double.isFinite(s) && s >= 0 && s < 99 * 3600, "sane ETA during a detour: " + s);
        }
    }

    @Test
    void usesThePathFinderEstimateWhenItHasOne() {
        Eta eta = new Eta();
        double[] rem = {1000};
        run(eta, 0, 30, rem, 4.3, 140.0); // the planner says 140 s although straight-line pace says ~160 s
        assertTrue(eta.seconds() < rem[0] / 4.3 && eta.seconds() > 100, "pulled toward the planner's figure: " + eta.seconds());
    }

    @Test
    void formatsNeatly() {
        assertEquals("--:--", Eta.format(Double.NaN));
        assertEquals("arriving", Eta.format(2));
        assertEquals("0:42", Eta.format(41.2));
        assertEquals("1:35", Eta.format(94));
        assertEquals("~3:45", Eta.format(223));
        assertEquals("~12 min", Eta.format(700));
        assertEquals("~1h 05m", Eta.format(3900));
        assertEquals("612 blocks", Eta.formatDistance(612.3));
        assertEquals("1.2k blocks", Eta.formatDistance(1234));
    }
}
