package dev.joost.autowalk.core;

import java.util.ArrayDeque;

/**
 * A variable ETA that re-estimates as conditions change and is honest about how sure it is.
 *
 * <p>Measured on a real 1500-block walk (hills, ice, swimming): speed-only estimates sit around 35% median error, and
 * even the last two minutes around 18%, because the terrain ahead is unknown. So: the pace is the closing speed over the
 * last minute (blended with a typical-pace prior until a minute has been observed), the path-finder's own estimate is
 * allowed to pull the figure only modestly (and is clamped so a wild value cannot), nothing is shown until the walker has
 * really moved, and the display rounds coarsely while the ETA is long.
 */
public final class Eta {
    private static final double WINDOW_S = 60.0;
    private static final double PRIOR_SPEED = 3.4;   // blocks/s, typical over mixed terrain
    private static final double MIN_SPEED = 0.8;
    private static final double MAX_SPEED = 7.0;
    private static final double PATH_WEIGHT = 0.35;
    private static final double MAX_ETA_S = 99 * 3600;

    private record Sample(double t, double remaining) {}

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private double firstT = Double.NaN;
    private double lastT = Double.NaN;
    private double startRemaining = Double.NaN;
    private double remainingNow = Double.NaN;
    private double shown = Double.NaN;
    private boolean started;               // the walker has really begun to move
    private double lastBySpeed = Double.NaN;
    private double lastPath = Double.NaN;

    /**
     * @param t           time in seconds (monotonic)
     * @param remaining   blocks left to the goal
     * @param pathSeconds the path-finder's own estimate in seconds, or NaN if it has none
     */
    public void update(double t, double remaining, double pathSeconds) {
        if (Double.isNaN(firstT)) {
            firstT = t;
            startRemaining = remaining;
        }
        double dt = Double.isNaN(lastT) ? 0 : Math.max(0, t - lastT);
        lastT = t;
        remainingNow = remaining;
        if (!started && startRemaining - remaining >= 2.0) { // first movement: forget the standing start (it says nothing about pace)
            started = true;
            samples.clear();
        }
        samples.addLast(new Sample(t, remaining));
        while (samples.size() > 1 && t - samples.peekFirst().t > WINDOW_S) samples.removeFirst();

        Sample oldest = samples.peekFirst();
        double span = t - oldest.t;
        double speed = PRIOR_SPEED;
        if (span >= 2.0) {
            double measured = (oldest.remaining - remaining) / span; // closing speed; detours read as slow, which is true
            double w = Math.min(1.0, span / WINDOW_S);               // trust the measurement as the window fills
            speed = w * Math.max(0, measured) + (1 - w) * PRIOR_SPEED;
        }
        double bySpeed = remaining / Math.min(MAX_SPEED, Math.max(MIN_SPEED, speed));
        lastBySpeed = bySpeed;
        lastPath = pathSeconds;
        double raw = bySpeed;
        if (pathSeconds > 0 && Double.isFinite(pathSeconds)) {
            double p = Math.min(1.6 * bySpeed, Math.max(0.6 * bySpeed, pathSeconds));
            raw = (1 - PATH_WEIGHT) * bySpeed + PATH_WEIGHT * p;
        }
        raw = Math.min(MAX_ETA_S, Math.max(0, raw));
        shown = Double.isNaN(shown) ? raw : shown + (raw - shown) * (1 - Math.exp(-Math.max(dt, 0.05) / 4.0));
    }

    /** Seconds left, or NaN until the walker has really got going (a standing start says nothing about pace). */
    public double seconds() {
        boolean moving = !Double.isNaN(firstT) && lastT - firstT >= 6.0 && startRemaining - remainingNow >= 8.0;
        return moving ? shown : Double.NaN;
    }

    /** Diagnostics: the two ingredients before blending. */
    public double speedSeconds() { return lastBySpeed; }
    public double pathSeconds() { return lastPath; }

    /** Precision follows magnitude: exact when close, "~" and coarse when far. */
    public static String format(double s) {
        if (Double.isNaN(s)) return "--:--";
        if (s < 4) return "arriving";
        if (s < 60) return String.format("0:%02d", (int) Math.ceil(s));
        if (s < 120) {
            int r = (int) (Math.round(s / 5.0) * 5);
            return String.format("%d:%02d", r / 60, r % 60);
        }
        if (s < 600) {
            int r = (int) (Math.round(s / 15.0) * 15);
            return String.format("~%d:%02d", r / 60, r % 60);
        }
        if (s < 3600) return String.format("~%d min", (int) Math.round(s / 60.0));
        int m = (int) (Math.round(s / 300.0) * 5); // 5-minute steps for hour-long walks
        return String.format("~%dh %02dm", m / 60, m % 60);
    }

    public static String formatDistance(double blocks) {
        return blocks >= 1000 ? String.format("%.1fk blocks", blocks / 1000.0) : String.format("%d blocks", (int) Math.round(blocks));
    }
}
