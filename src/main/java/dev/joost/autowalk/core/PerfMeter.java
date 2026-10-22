package dev.joost.autowalk.core;

import java.util.Locale;

/**
 * Where our own client code spends its time, per section (tick, movement input, frame, HUD...): total, mean and worst call in
 * microseconds. Cheap (two nanoTime calls per section), single-threaded (render thread). MC-free so it can be unit-tested.
 */
public final class PerfMeter {
    public enum Section {
        TICK, INPUT, FRAME, HUD,
        /** parts of TICK / INPUT */
        BOAT, EAT, FIGHT, SESSION, JUMP
    }

    private static final long[] total = new long[Section.values().length], worst = new long[Section.values().length];
    private static final long[] calls = new long[Section.values().length];

    private PerfMeter() {}

    public static long start() {
        return System.nanoTime();
    }

    public static void stop(Section s, long startedAt) {
        long d = System.nanoTime() - startedAt;
        int i = s.ordinal();
        total[i] += d;
        calls[i]++;
        if (d > worst[i]) worst[i] = d;
    }

    public static void reset() {
        java.util.Arrays.fill(total, 0);
        java.util.Arrays.fill(worst, 0);
        java.util.Arrays.fill(calls, 0);
    }

    public static long calls(Section s) {
        return calls[s.ordinal()];
    }

    public static double meanMicros(Section s) {
        int i = s.ordinal();
        return calls[i] == 0 ? 0 : total[i] / 1000.0 / calls[i];
    }

    public static double worstMicros(Section s) {
        return worst[s.ordinal()] / 1000.0;
    }

    /** One line: "tick 41.2us (max 3120us, 5000 calls) | input ..." */
    public static String summary() {
        StringBuilder b = new StringBuilder();
        for (Section s : Section.values()) {
            int i = s.ordinal();
            if (calls[i] == 0) continue;
            if (b.length() > 0) b.append(" | ");
            b.append(String.format(Locale.ROOT, "%s %.1fus (max %.0fus, %d calls)", s.name().toLowerCase(Locale.ROOT), meanMicros(s), worstMicros(s), calls[i]));
        }
        return b.toString();
    }
}
