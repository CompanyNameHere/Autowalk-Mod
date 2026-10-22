package dev.joost.autowalk.core;

/**
 * What the navigator wants this tick. Deliberately camera-free: {@code heading} is a world-space direction of travel
 * (Minecraft yaw convention: 0 = +Z, 90 = -X), never a view direction. Platform adapters turn it into forward/strafe
 * inputs relative to whatever the player's view happens to be, so any camera (mouse, cinematic, third person) works.
 */
public record Controls(float heading, boolean move, boolean jump, boolean sprint) {
    public static final Controls NONE = new Controls(0, false, false, false);

    /** Forward input (-1..1) that moves along {@code heading} for a player whose view currently faces {@code viewYaw}. */
    public float forwardInput(float viewYaw) {
        return move ? (float) Math.cos(Math.toRadians(TurnSmoother.wrap(heading - viewYaw))) : 0f;
    }

    /** Strafe-left input (-1..1); positive = left, as in vanilla. */
    public float leftInput(float viewYaw) {
        return move ? (float) -Math.sin(Math.toRadians(TurnSmoother.wrap(heading - viewYaw))) : 0f;
    }
}
