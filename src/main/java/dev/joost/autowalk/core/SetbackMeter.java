package dev.joost.autowalk.core;

import java.util.ArrayDeque;

/**
 * Server corrections ("setbacks": the server teleporting the player back because it disagreed with a move). One now and then is lag; several
 * within {@link #WINDOW} ticks mean the server (or its anticheat) does not accept how the walk moves, and it should change how it moves.
 * MC-free, unit-tested.
 */
public final class SetbackMeter {
    public static final int WINDOW = 200, COUNT = 3;
    private final ArrayDeque<Long> times = new ArrayDeque<>();

    /** Record a setback at {@code tick}; true when this makes {@link #COUNT} or more within the window. */
    public boolean record(long tick) {
        times.addLast(tick);
        while (!times.isEmpty() && times.peekFirst() < tick - WINDOW) times.removeFirst();
        return times.size() >= COUNT;
    }

    public void clear() {
        times.clear();
    }
}
