package dev.joost.autowalk.core;

import java.util.Locale;

/**
 * How twitchy the walk looks: the share of walking ticks with a strafe key down, how often A and D swap (within a second), and how often the
 * view's turn reverses direction. A person walking holds W and steers with the mouse; tapping A/D left and right reads as a bot. MC-free.
 */
public final class JitterMeter {
    /** Ticks by why mouse steering was or was not used: off, no point, not forward, the path-finder elsewhere, view off, steered. */
    private final long[] steer = new long[6];
    private long walking, strafing, flips, reversals, pitchReversals, turning;
    private int lastSide, sinceSide = 999, lastTurn, lastNod;
    private float lastYaw = Float.NaN, lastPitch = Float.NaN;

    private final double[] rx = new double[21], rz = new double[21];
    private int filled, head, lastBend;
    private double latSq;
    private long latN, bendFlips;

    /** One tick: the keys pressed ({forward, left} each -1/0/1), the view's yaw and pitch and where the body is. */
    public void tick(int forward, int left, float yaw, float pitch, double x, double z) {
        rx[head] = x;
        rz[head] = z;
        head = (head + 1) % rx.length;
        if (filled < rx.length) filled++;
        else { // the middle of the last second, off the straight line between its ends: the body's sideways wobble
            int a = head, m = (head + 10) % rx.length, b = (head + 20) % rx.length;
            double dx = rx[b] - rx[a], dz = rz[b] - rz[a], len = Math.hypot(dx, dz);
            if (len > 2) {
                double lat = ((rx[m] - rx[a]) * dz - (rz[m] - rz[a]) * dx) / len;
                latSq += lat * lat;
                latN++;
            }
            int p1 = (head + 18) % rx.length, p2 = (head + 19) % rx.length;
            double ax = rx[p2] - rx[p1], az = rz[p2] - rz[p1], bx = rx[b] - rx[p2], bz = rz[b] - rz[p2];
            if (Math.hypot(ax, az) > 0.1 && Math.hypot(bx, bz) > 0.1) {
                double t = Math.toDegrees(Math.atan2(ax * bz - az * bx, ax * bx + az * bz));
                int bend = t > 2 ? 1 : t < -2 ? -1 : 0;
                if (bend != 0 && lastBend != 0 && bend != lastBend) bendFlips++;
                if (bend != 0) lastBend = bend;
            }
        }
        if (!Float.isNaN(lastYaw)) {
            float d = yaw - lastYaw;
            int turn = d > 0.3f ? 1 : d < -0.3f ? -1 : 0;
            if (turn != 0 && lastTurn != 0 && turn != lastTurn) reversals++;
            if (turn != 0) lastTurn = turn;
            if (turn != 0) turning++;
        }
        if (!Float.isNaN(lastPitch)) {
            float d = pitch - lastPitch;
            int nod = d > 0.3f ? 1 : d < -0.3f ? -1 : 0;
            if (nod != 0 && lastNod != 0 && nod != lastNod) pitchReversals++;
            if (nod != 0) lastNod = nod;
        }
        lastYaw = yaw;
        lastPitch = pitch;
        if (forward == 0 && left == 0) return;
        walking++;
        sinceSide++;
        if (left != 0) {
            strafing++;
            if (lastSide != 0 && left != lastSide && sinceSide <= 20) flips++;
            lastSide = left;
            sinceSide = 0;
        }
    }

    public void steer(int why) {
        steer[why]++;
    }

    public String summary() {
        double min = walking / 1200.0;
        return String.format(Locale.ROOT, "body wobble %.1f cm RMS, path bends left<->right %.0f/min; ", 100 * Math.sqrt(latSq / Math.max(1, latN)), bendFlips / Math.max(1e-9, min))
                + String.format(Locale.ROOT, "walking %d ticks; strafe key down %.1f%%; A<->D swaps %.1f/min; view turn reversals %.1f/min, pitch reversals %.1f/min, view turning %.0f%% of ticks",
                walking, 100.0 * strafing / Math.max(1, walking), flips / Math.max(1e-9, min), reversals / Math.max(1e-9, min),
                pitchReversals / Math.max(1e-9, min), 100.0 * turning / Math.max(1, walking))
                + "; steering off/nopoint/notfwd/elsewhere/viewoff/steered " + java.util.Arrays.toString(steer);
    }

    public void reset() {
        walking = strafing = flips = reversals = pitchReversals = turning = 0;
        filled = head = lastBend = 0;
        latSq = 0;
        latN = bendFlips = 0;
        java.util.Arrays.fill(steer, 0);
        lastSide = lastTurn = lastNod = 0;
        sinceSide = 999;
        lastYaw = lastPitch = Float.NaN;
    }
}
