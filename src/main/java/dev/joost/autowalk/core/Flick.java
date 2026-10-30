package dev.joost.autowalk.core;

/**
 * A quick turn of the view as a hand makes it on a mouse: a minimum-jerk primary movement (bell-shaped speed: slow start, fast middle,
 * soft landing) that ends a few percent off, then a small corrective movement onto the exact spot. Takes longer the bigger the turn
 * (Fitts-like: 90 deg ~0.4 s, 5 deg ~0.2 s). Only where the view points at the end matters to a parkour script (no keys are pressed
 * while it turns), so the shape is free to look human. MC-free, unit-tested.
 */
public final class Flick {
    private Flick() {}

    /** Share of the time the primary movement takes; the corrective one the rest. */
    static final double PRIMARY = 0.72;

    /** Ticks a flick of {@code degrees} takes (at least 2). */
    public static int ticks(double degrees) {
        double d = Math.abs(degrees);
        return d == 0 ? 0 : Math.max(2, (int) Math.ceil(20 * (0.08 + 0.05 * Math.log(1 + d) / Math.log(2))));
    }

    /** Share of the turn done at time share {@code s} (0..1); {@code overshoot} is the primary's error (+0.03 = 3 % past, -0.05 = 5 % short). */
    public static double at(double s, double overshoot) {
        if (s <= 0) return 0;
        if (s >= 1) return 1;
        if (s < PRIMARY) return (1 + overshoot) * minJerk(s / PRIMARY);
        return 1 + overshoot - overshoot * minJerk((s - PRIMARY) / (1 - PRIMARY));
    }

    /** A primary's error as people make it: more often short than past (-6 % .. +3 %), from a 0..1 random number. */
    public static double overshoot(double r) {
        return -0.06 + 0.09 * r;
    }

    private static double minJerk(double u) {
        return u * u * u * (10 - 15 * u + 6 * u * u);
    }
}
