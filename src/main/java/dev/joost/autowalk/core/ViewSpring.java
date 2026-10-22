package dev.joost.autowalk.core;

/**
 * A critically damped spring for an angle (the view yaw or pitch), stepped once per rendered frame so motion is silky at any
 * frame rate. It always starts from where the view actually is *right now* (including anything the mouse just did), so a mouse
 * nudge is gently pulled back toward the target rather than ignored: the view "fights" the mouse, and only a big move wins.
 */
public final class ViewSpring {
    private double velocity; // degrees per second

    /**
     * @param current    where the view points now (degrees)
     * @param target     where it should point (degrees; any wrap)
     * @param dt         seconds since the last frame
     * @param smoothTime roughly how long a turn takes to settle (bigger = lazier)
     * @param maxSpeed   cap on turning speed, degrees per second
     * @return the new angle (continuous with {@code current}, not wrapped)
     */
    public double step(double current, double target, double dt, double smoothTime, double maxSpeed) {
        dt = Math.max(1e-4, Math.min(dt, 0.1));
        double delta = TurnSmoother.wrap((float) (target - current));
        double goal = current + delta; // shortest way round
        double omega = 2.0 / Math.max(1e-3, smoothTime);
        double x = omega * dt;
        double exp = 1.0 / (1.0 + x + 0.48 * x * x + 0.235 * x * x * x);
        double change = current - goal;
        double maxChange = maxSpeed * smoothTime;
        change = Math.max(-maxChange, Math.min(maxChange, change)); // limits the peak speed
        double clampedGoal = current - change;
        double temp = (velocity + omega * change) * dt;
        velocity = (velocity - omega * temp) * exp;
        double out = clampedGoal + (change + temp) * exp;
        // Never overshoot the real target: if we crossed it, land on it.
        if ((out - goal) * (current - goal) < 0) {
            out = goal;
            velocity = 0;
        }
        return out;
    }

    public double velocity() {
        return velocity;
    }

    public void reset() {
        velocity = 0;
    }
}
