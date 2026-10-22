package dev.joost.autowalk.core;

/**
 * Eases an angle toward a target: turn rate follows the remaining error (slows as it lines up) and may only change
 * by a limited amount per tick, so motion starts and stops softly. Used for the travel heading, and by the optional
 * "follow" view mode; a cinematic camera would replace the latter.
 */
public final class TurnSmoother {
    private static final float MAX_TURN = 24f;
    private static final float GAIN = 0.88f; // 0.22 * 4
    private static final float ACCEL = 3.5f;
    private static final float CRISP_TURN = 45f;
    private static final float CRISP_ACCEL = 12f;

    private float vel;

    public static float wrap(float deg) {
        deg %= 360f;
        if (deg >= 180f) deg -= 360f;
        if (deg < -180f) deg += 360f;
        return deg;
    }

    /** @param crisp turn fast and precisely (ledges, bridges, ice) instead of softly */
    public float next(float current, float target, boolean crisp) {
        float err = wrap(target - current);
        float maxTurn = crisp ? CRISP_TURN : MAX_TURN;
        float accel = crisp ? CRISP_ACCEL : ACCEL;
        float want = Math.max(-maxTurn, Math.min(maxTurn, err * GAIN));
        vel += Math.max(-accel, Math.min(accel, want - vel));
        if (Math.abs(err) < 0.5f) vel *= 0.5f;
        return current + vel;
    }

    public void reset() {
        vel = 0;
    }
}
