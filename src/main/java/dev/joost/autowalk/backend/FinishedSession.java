package dev.joost.autowalk.backend;

import java.util.List;
import net.minecraft.client.player.LocalPlayer;

/**
 * A walk that ended outside the path-finder: a boat trip that reached a goal lying on the water. Keeps the goal and history of the
 * session it replaces and reports ARRIVED, so the usual end-of-walk handling (readout, cinematic, test harnesses) sees an arrival
 * instead of a fresh path-finder session that cannot plan from a boat and retries forever.
 */
public final class FinishedSession implements WalkSession {
    private final WalkSession from;
    private final String detail;

    public FinishedSession(WalkSession from, String detail) {
        this.from = from;
        this.detail = detail;
    }

    @Override public String backendName() { return from.backendName(); }
    @Override public dev.joost.autowalk.core.Pos goal() { return from.goal(); }
    @Override public State state() { return State.ARRIVED; }
    @Override public String detail() { return detail; }
    @Override public void clientTick(LocalPlayer player) {}
    @Override public float heading(LocalPlayer player) { return Float.NaN; }
    @Override public void stop() {}
    @Override public List<String> events() { return from.events(); }
    @Override public int replans() { return from.replans(); }
    @Override public double maxPlanMillis() { return from.maxPlanMillis(); }
    @Override public String progress(LocalPlayer player) { return "arrived (" + detail + ")"; }
}
