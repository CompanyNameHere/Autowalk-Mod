package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ArrowGeometryTest {
    @Test
    void sidewaysAlreadyIsLeftAlone() {
        assertEquals(0, ArrowGeometry.chooseHeading(0, new double[] {90}, 1, h -> true), 1e-9);
    }

    @Test
    void headingStraightAtAShooterTurnsAboutFortyDegrees() {
        double h = ArrowGeometry.chooseHeading(0, new double[] {0}, 1, x -> true);
        assertTrue(Math.abs(h) >= 38 && Math.abs(h) <= 50, "turned " + h);
        assertTrue(ArrowGeometry.worstSin(h, new double[] {0}) >= ArrowGeometry.MIN_SIN);
    }

    @Test
    void awayFromAShooterIsJustAsBad() {
        double h = ArrowGeometry.chooseHeading(0, new double[] {180}, 1, x -> true);
        assertTrue(Math.abs(h) >= 38, "walking directly away still gets hit; turned " + h);
    }

    @Test
    void keepsTheTurnSideAndSkipsUnsafeGround() {
        double h = ArrowGeometry.chooseHeading(0, new double[] {0}, 1, x -> x > 0 || x < -200); // only turning to the positive side is safe ground
        assertTrue(h > 0);
        double h2 = ArrowGeometry.chooseHeading(0, new double[] {0}, -1, x -> true);
        assertTrue(h2 < 0, "prefers the side it turned last time");
    }

    @Test
    void twoShootersOnOppositeSidesCompromise() {
        double[] b = {20, -20}; // two shooters both nearly ahead: turn further than for one
        double h = ArrowGeometry.chooseHeading(0, b, 1, x -> true);
        assertTrue(ArrowGeometry.worstSin(h, b) >= ArrowGeometry.MIN_SIN && Math.abs(h) >= 55, "turned " + h);
    }
}
