package dev.joost.autowalk.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Remembers every cell it has ever seen, and answers from memory when the live view has forgotten (chunk unloaded).
 * Lets the planner backtrack out of a dead end it already walked past instead of re-discovering it.
 * Stored per 16^3 section, allocated lazily, so memory scales with the surface actually explored.
 */
public final class MemoryView implements WorldView {
    private static final Cell[] CELLS = Cell.values();
    private final WorldView live;
    private final Map<Long, byte[]> sections = new HashMap<>();
    private long lastKey = Long.MIN_VALUE;
    private byte[] lastSection;

    public MemoryView(WorldView live) {
        this.live = live;
    }

    private static long key(int x, int y, int z) {
        return ((long) ((x >> 4) & 0x3FFFFFF) << 38) | ((long) ((z >> 4) & 0x3FFFFFF) << 12) | ((y >> 4) & 0xFFF);
    }

    @Override
    public Cell at(int x, int y, int z) {
        Cell c = live.at(x, y, z);
        long k = key(x, y, z);
        byte[] sec;
        if (k == lastKey) {
            sec = lastSection;
        } else {
            sec = sections.get(k);
            if (sec == null && c != Cell.UNKNOWN) {
                sec = new byte[4096];
                sections.put(k, sec);
            }
            lastKey = k;
            lastSection = sec;
        }
        int idx = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        if (c != Cell.UNKNOWN) {
            if (sec == null) { // cached "no section" from an earlier UNKNOWN lookup
                sec = new byte[4096];
                sections.put(k, sec);
                lastSection = sec;
            }
            sec[idx] = (byte) (c.ordinal() + 1);
            return c;
        }
        if (sec == null) return Cell.UNKNOWN;
        int v = sec[idx];
        return v == 0 ? Cell.UNKNOWN : CELLS[v - 1];
    }

    @Override
    public double floorFactor(int x, int y, int z) {
        return live.floorFactor(x, y, z);
    }

    @Override
    public boolean prefersRoads() {
        return live.prefersRoads();
    }
}
