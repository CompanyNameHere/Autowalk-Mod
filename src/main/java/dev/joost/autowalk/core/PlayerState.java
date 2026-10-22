package dev.joost.autowalk.core;

/** Snapshot of the player's body at the start of a tick. {@code yaw} is Minecraft yaw in degrees (0 = +Z, 90 = -X). */
public record PlayerState(double x, double y, double z, boolean onGround, float yaw, boolean inWater) {
    /** Block the feet are in. The epsilon keeps "standing exactly on a block top" from rounding down. */
    public Pos feetBlock() {
        return new Pos((int) Math.floor(x), (int) Math.floor(y + 1e-4), (int) Math.floor(z));
    }
}
