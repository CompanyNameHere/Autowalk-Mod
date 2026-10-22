package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ViewSpringTest {
    private static final double DT = 1.0 / 60;

    @Test
    void turnsSmoothlyWithoutOvershootAndWithinTheSpeedCap() {
        ViewSpring s = new ViewSpring();
        double yaw = 0, prev = 0, prevSpeed = 0, maxSpeed = 0, maxAccel = 0;
        for (int i = 0; i < 60 * 6; i++) {
            yaw = s.step(yaw, 150, DT, 0.75, 130);
            assertTrue(yaw <= 150 + 1e-6, "no overshoot: " + yaw);
            double speed = (yaw - prev) / DT;
            maxSpeed = Math.max(maxSpeed, speed);
            maxAccel = Math.max(maxAccel, Math.abs(speed - prevSpeed) / DT);
            prev = yaw;
            prevSpeed = speed;
        }
        assertEquals(150, yaw, 0.5, "settles on the target");
        assertTrue(maxSpeed < 140, "never faster than ~130 deg/s, was " + maxSpeed);
        assertTrue(maxAccel < 900, "gentle acceleration (deg/s^2), was " + maxAccel); // the old per-tick turn peaked far higher
    }

    @Test
    void takesTheShortWayRound() {
        ViewSpring s = new ViewSpring();
        double yaw = 10;
        yaw = s.step(yaw, 350, DT, 0.75, 130); // 340 degrees one way, 20 the other
        assertTrue(yaw < 10, "should turn the short way (negative), got " + yaw);
    }

    @Test
    void aMouseNudgeIsPulledBackToTheLine() {
        ViewSpring s = new ViewSpring();
        double yaw = 0;
        for (int i = 0; i < 60 * 3; i++) yaw = s.step(yaw, 40, DT, 0.75, 130); // settled on the line
        yaw += 25; // the user flicks the mouse 25 degrees off
        double afterNudge = yaw;
        for (int i = 0; i < 60 * 2; i++) yaw = s.step(yaw, 40, DT, 0.75, 130);
        assertTrue(Math.abs(yaw - 40) < Math.abs(afterNudge - 40) * 0.1, "pulled most of the way back within 2 s: " + yaw);
    }

    @Test
    void worksAtAnyFrameRate() {
        double[] finals = new double[3];
        double[] rates = {30, 60, 144};
        for (int r = 0; r < 3; r++) {
            ViewSpring s = new ViewSpring();
            double yaw = 0;
            for (int i = 0; i < rates[r] * 1.5; i++) yaw = s.step(yaw, 90, 1.0 / rates[r], 0.75, 130);
            finals[r] = yaw;
        }
        assertEquals(finals[0], finals[2], 4.0, "same motion whether 30 or 144 fps");
    }
}
