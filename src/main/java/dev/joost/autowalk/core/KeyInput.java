package dev.joost.autowalk.core;

/**
 * Movement as keys. A keyboard gives each axis exactly -1, 0 or 1 (W/S, A/D; diagonals are both), and a server-side anticheat rebuilds
 * the player's movement from those nine combinations: an in-between impulse (0.7 forward and 0.7 sideways, to steer in any direction relative
 * to the view) matches none of them. GrimAC flagged "Simulation" every few ticks and set the walker back until it was stuck. So whatever
 * direction a part of the mod wants, it is pressed as the nearest of the eight key directions relative to the view. MC-free, unit-tested.
 */
public final class KeyInput {
    private KeyInput() {}

    /** {forward, left}, each -1, 0 or 1: the key combination nearest to the wanted (forward, left) direction; both 0 below a dead zone. */
    public static int[] nearest(double forward, double left) {
        if (Math.hypot(forward, left) < 0.3) return new int[] {0, 0};
        double a = Math.atan2(left, forward);
        long sector = Math.round(a / (Math.PI / 4));
        double s = sector * Math.PI / 4;
        return new int[] {(int) Math.round(Math.cos(s)), (int) Math.round(Math.sin(s))};
    }

    /**
     * Steering finer than eight directions, the way a keyboard player does it: tapping. Each tick presses one of the two key directions on
     * either side of the wanted one, in the proportion that makes the average exactly the wanted direction (wanting 10 degrees left of the
     * view: W most ticks, W+A some). Plain nearest-key snapping could not make small corrections, and a walker 0.2 off the middle of a lane
     * grazed a berry bush.
     */
    public static final class Dither {
        private double acc;

        /** {forward, left} for this tick (each -1, 0 or 1). */
        public int[] keys(double forward, double left) {
            if (Math.hypot(forward, left) < 0.3) {
                acc = 0;
                return new int[] {0, 0};
            }
            double a = Math.atan2(left, forward) / (Math.PI / 4); // in units of 45 degrees
            double lo = Math.floor(a), w = a - lo;
            acc += w;
            double pick = lo;
            if (acc >= 0.5) {
                pick = lo + 1;
                acc -= 1;
            }
            double sct = pick * Math.PI / 4;
            return new int[] {(int) Math.round(Math.cos(sct)), (int) Math.round(Math.sin(sct))};
        }
    }

    /**
     * Keys as a person holds them: the combination stays down until the wanted direction is clearly another one (more than {@link #HOLD}
     * degrees from it), instead of switching at every 22.5-degree boundary. Outside tight spots a path-finder's direction saw-tooths by tens of
     * degrees tick to tick; pressed as-is that tapped A and D ~100 times a minute and the body wobbled left and right.
     */
    public static final class Steady {
        static final double HOLD = 40;
        private int[] held = {0, 0};

        public int[] keys(double forward, double left) {
            if (Math.hypot(forward, left) < 0.3) return held = new int[] {0, 0};
            if (held[0] != 0 || held[1] != 0) {
                double d = Math.toDegrees(Math.atan2(left, forward) - Math.atan2(held[1], held[0]));
                d = ((d + 540) % 360) - 180;
                if (Math.abs(d) <= HOLD) return held.clone();
            }
            return (held = nearest(forward, left)).clone();
        }

        public void reset() {
            held = new int[] {0, 0};
        }
    }
}
