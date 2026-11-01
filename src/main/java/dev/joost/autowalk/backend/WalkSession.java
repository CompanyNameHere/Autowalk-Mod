package dev.joost.autowalk.backend;

import dev.joost.autowalk.core.Controls;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;

/** One walk to one goal, whoever does the path-finding (Baritone, or our own planner). */
public interface WalkSession {
    enum State { RUNNING, ARRIVED, FAILED }

    String backendName();

    /** Where this walk is going (y may be {@code Pos.ANY_Y}). */
    dev.joost.autowalk.core.Pos goal();

    /** The path-finder's own estimate of the time left in seconds, or NaN if it has none. */
    default double estimatedSeconds() {
        return Double.NaN;
    }

    State state();

    /** Why it failed, or a note on arrival such as "close enough". Empty if nothing to say. */
    String detail();

    /** Called every client tick (before the player ticks). */
    void clientTick(LocalPlayer player);

    /**
     * Human look: make the rotation the server sees (and other players see on the head and body) the view's own human-aimed rotation, and
     * re-express this tick's walking keys relative to it so the walk still goes where the path-finder wants. Called after the path-finder
     * set the keys. No-op where movement is already relative to the view (our own planner).
     */
    default void humanLook(MovementInputUpdateEvent event) {}

    /** Keep the path-finder's own look (Baritone's free look swaps the player's yaw for its target during the tick) on the view, while our jumps drive. */
    default void holdLook(net.minecraft.client.player.LocalPlayer player) {}

    /** The world yaw the path-finder means to move along this tick, or NaN if it has none (the follow view aims there in tight spots). */
    default float intendedYaw(LocalPlayer player) {
        return Float.NaN;
    }

    /**
     * Where a person holding W would point the mouse to follow the route (a point a straight line reaches without leaving it), NaN if
     * there is none: the view steers there and the walk is plain W, no strafe tapping.
     */
    default float steerYaw(LocalPlayer player) {
        return Float.NaN;
    }

    /** The path-finder has no way on from here (its last search failed, or it has gone idle short of the goal). */
    default boolean stuck() {
        return false;
    }

    /** Digging/building out of a trap: the path-finder must aim at blocks itself (no human look over its rotation). */
    default boolean digging() {
        return false;
    }

    /** Whether the path-finder is following a path right now (false while idle or failing to find one). */
    default boolean pathing() {
        return true;
    }

    /** Own backend injects its inputs here; Baritone drives the player itself and ignores this. */
    default void movementInput(MovementInputUpdateEvent event) {}

    /**
     * World-space direction of travel in Minecraft yaw degrees, or NaN while not moving. Only used by the optional
     * "follow" view mode (a cinematic camera can use it too); walking itself never depends on the camera.
     */
    float heading(LocalPlayer player);

    /**
     * Make this tick's movement (and a jump taken now) go toward world yaw {@code yaw} with forward input, without moving the camera.
     * Returns the yaw that forward/strafe impulses are relative to: the given yaw if the path-finder turns movement itself (Baritone's free
     * look), otherwise the view's.
     */
    default float steer(LocalPlayer player, float yaw) {
        return player.getYRot();
    }

    /** A point {@code nodes} steps down the planned route as {x, y, z}, or null if unknown. Feeds cameras. */
    default double[] pointAhead(LocalPlayer player, int nodes) {
        return null;
    }

    void stop();

    /** Human-readable history for debugging and failed-run reports. */
    List<String> events();

    int replans();

    double maxPlanMillis();

    /** One line describing progress, for the debug status line. */
    String progress(LocalPlayer player);

    /** Next few planned positions, for diagnostics. */
    default String pathAhead() {
        return "[]";
    }

    /** What we last asked the player to do (own backend only). */
    default Controls controls() {
        return Controls.NONE;
    }
}
