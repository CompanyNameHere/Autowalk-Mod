package dev.joost.autowalk.core;

import java.util.Random;

/**
 * The view moved by a hand on a mouse, not set by a program. A mouse reports whole counts; the game turns the view by counts x
 * (sensitivity factor) x 0.15 degrees, so every real rotation is a whole multiple of one step, and anticheats check that ("aim" GCD checks).
 * Here a wanted change of view becomes whole counts per frame (the fraction carried to the next frame, as a real mouse's sub-count movement
 * simply waits), and a sideways sweep drags the pointer a little up or down the way a wrist pivots (each sweep its own small arc, which
 * the aim then corrects like a person would). MC-free, unit-tested.
 */
public final class MouseHand {
    private final Random rng;
    private double carryX, carryY, arc;
    private int sweepSign;
    private final double arcSize;

    public MouseHand(long seed) {
        this(seed, 0.10);
    }

    /** {@code arcSize}: the widest wrist arc, as a share of the sweep (0.04 = up to 2% either way; 0.10 read as sway). */
    public MouseHand(long seed, double arcSize) {
        rng = new Random(seed);
        this.arcSize = arcSize;
    }

    /** Degrees of view per mouse count for a sensitivity option value (0..1), exactly as vanilla's mouse handler computes it. */
    public static double degreesPerCount(double sensitivity) {
        double d = sensitivity * 0.6 + 0.2;
        return d * d * d * 8.0 * 0.15;
    }

    /**
     * Whole mouse counts {x, y} for this frame that move the view by about (dYaw, dPitch) degrees; positive x turns right (+yaw),
     * positive y looks down (+pitch), as vanilla's turn(). The rounding remainder is kept for the next frame.
     */
    public int[] counts(double dYaw, double dPitch, double degPerCount) {
        double fx = dYaw / degPerCount + carryX;
        int sign = fx > 0.5 ? 1 : fx < -0.5 ? -1 : 0;
        if (sign != 0 && sign != sweepSign) arc = (rng.nextDouble() - 0.5) * arcSize; // a new sweep: its own slight wrist arc
        if (sign != 0) sweepSign = sign;
        double fy = dPitch / degPerCount + carryY + Math.abs(fx - carryX) * arc;
        int x = (int) Math.round(fx), y = (int) Math.round(fy);
        carryX = fx - x;
        carryY = fy - y;
        return new int[] {x, y};
    }

    public void reset() {
        carryX = carryY = 0;
        sweepSign = 0;
    }
}
