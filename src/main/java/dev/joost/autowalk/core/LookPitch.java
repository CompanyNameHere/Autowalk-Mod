package dev.joost.autowalk.core;

/**
 * Follow view, vertically: a person walking looks a little below the horizon at the ground ahead, and up a slope or stairs they look up
 * at the steps, down a slope down. The view aims at a point half a block above the route node it already turns toward, so on level
 * ground (node ~8 blocks on, eyes 1.62 up) it settles about 8 degrees down, as before. MC-free so it can be unit-tested.
 */
public final class LookPitch {
    private LookPitch() {}

    /** Level-ground pitch, also used when the target is too close to give a stable angle. */
    public static final double LEVEL = 8.0;
    static final double AIM_ABOVE_FEET = 0.5, MIN_DIST = 2.5, UP_LIMIT = -35, DOWN_LIMIT = 45;

    /** Pitch (MC convention: positive looks down) from eyes at {@code eyeY} toward a route node at feet level {@code nodeY}, {@code dist} away horizontally. */
    public static double toward(double eyeY, double nodeY, double dist) {
        if (!(dist >= MIN_DIST)) return LEVEL;
        double p = Math.toDegrees(Math.atan2(eyeY - (nodeY + AIM_ABOVE_FEET), dist));
        return Math.max(UP_LIMIT, Math.min(DOWN_LIMIT, p));
    }
}
