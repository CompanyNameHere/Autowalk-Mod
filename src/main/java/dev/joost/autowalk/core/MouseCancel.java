package dev.joost.autowalk.core;

/**
 * Decides when mouse movement means "I want to look around myself": the path length the cursor has travelled over the last
 * second must exceed a threshold. Small bumps and a hand resting on the mouse never add up to it.
 */
public final class MouseCancel {
    private static final double SPIKE_CAP_PX = 400; // a focus change or cursor re-centre is not the player looking around

    private final double[] window;
    private int next;
    private double sum;

    /** @param ticks how many game ticks make up the window (20 = one second) */
    public MouseCancel(int ticks) {
        this.window = new double[ticks];
    }

    /** Feed this tick's mouse movement in pixels. */
    public void push(double px) {
        double v = Math.min(Math.max(0, px), SPIKE_CAP_PX);
        sum -= window[next];
        window[next] = v;
        sum += v;
        next = (next + 1) % window.length;
    }

    /** Pixels travelled over the window. */
    public double recent() {
        return Math.max(0, sum);
    }

    public boolean exceeds(double thresholdPx) {
        return thresholdPx > 0 && recent() > thresholdPx;
    }

    public void clear() {
        java.util.Arrays.fill(window, 0);
        sum = 0;
    }
}
