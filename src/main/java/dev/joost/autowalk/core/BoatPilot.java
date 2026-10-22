package dev.joost.autowalk.core;

/**
 * Steering a vanilla boat, Minecraft-free. A boat only has left / right / forward: left and right add or remove one degree
 * per tick of spin, which then decays by 10% per tick on water, so it keeps turning for a while after you let go (about 9x
 * the current spin). We let go early enough to land on the heading, and only row forward when roughly facing the way.
 */
public final class BoatPilot {
    private BoatPilot() {}

    /** How much further a boat spinning at {@code yawRate} degrees/tick turns once nothing is pressed (geometric decay 0.9). */
    public static final double COAST_FACTOR = 9.0;

    public record Steer(boolean left, boolean right, boolean forward) {
        public static final Steer NONE = new Steer(false, false, false);
    }

    /**
     * @param boatYaw   the boat's yaw (Minecraft convention), degrees
     * @param yawRate   degrees the boat turned during the last tick
     * @param targetYaw where it should point
     */
    public static Steer steer(double boatYaw, double yawRate, double targetYaw) {
        double err = TurnSmoother.wrap((float) (targetYaw - boatYaw));
        // The spin that would coast to a stop exactly on the heading; press only when next tick's (decayed) spin is far off it.
        double wanted = Math.max(-9, Math.min(9, err / (COAST_FACTOR + 1)));
        double gap = wanted - 0.9 * yawRate;
        boolean right = gap > 0.5, left = gap < -0.5;
        boolean forward = Math.abs(err) < 45;
        return new Steer(left, right, forward);
    }

    /** Minecraft yaw that faces from (x, z) toward (tx, tz). */
    public static double yawTo(double x, double z, double tx, double tz) {
        return Math.toDegrees(Math.atan2(-(tx - x), tz - z));
    }
}
