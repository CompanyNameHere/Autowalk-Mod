package dev.joost.autowalk.core;

import java.util.function.DoublePredicate;

/**
 * Why sideways movement dodges arrows and nothing else does. A skeleton aims at where you ARE (no lead), the arrow flies {@code d / 1.6}
 * ticks, and in that time a sprinting walker (0.28 blocks/tick) moves {@code 0.175 * d * sin(angle)} blocks off the line, where angle is
 * between the walking direction and the line to the skeleton. The hit box is about 1.2 blocks wide, so at 12 blocks anything below
 * ~35 degrees (running toward or away from the shooter) still gets hit, and 40+ degrees mostly misses.
 * All angles are Minecraft yaw degrees (0 = +Z, 90 = -X), like {@link Controls#heading()}.
 */
public final class ArrowGeometry {
    private ArrowGeometry() {}

    /** Smallest sine of the angle to every shooter's line that we accept (0.6 = 37 degrees). */
    public static final double MIN_SIN = 0.62;

    /** The lowest |sin| of (heading - bearing) over all shooters: how "sideways" this heading is to the worst one. */
    public static double worstSin(double heading, double[] bearings) {
        double worst = 1;
        for (double b : bearings) worst = Math.min(worst, Math.abs(Math.sin(Math.toRadians(heading - b))));
        return worst;
    }

    /**
     * The heading closest to {@code wanted} that is sideways enough to every shooter and for which {@code safe} says the ground is fine.
     * {@code side} (+1 / -1 / 0) is the turning direction we used last time, preferred on ties so the walker does not zig-zag.
     * Returns {@code wanted} itself when it already is fine, and the best available compromise when none reaches {@code MIN_SIN}.
     */
    public static double chooseHeading(double wanted, double[] bearings, int side, DoublePredicate safe) {
        if (bearings.length == 0 || worstSin(wanted, bearings) >= MIN_SIN) return wanted;
        double best = wanted, bestScore = -1;
        for (int off = 5; off <= 120; off += 5) {
            for (int sgn : side >= 0 ? new int[] {1, -1} : new int[] {-1, 1}) {
                double h = wanted + sgn * off;
                if (!safe.test(h)) continue;
                double sc = worstSin(h, bearings);
                if (sc >= MIN_SIN) return h; // the smallest turn that is enough
                if (sc > bestScore + 1e-9) {
                    bestScore = sc;
                    best = h;
                }
            }
        }
        return best;
    }
}
