package dev.joost.autowalk.core;

import java.util.ArrayDeque;
import java.util.HashSet;

/**
 * Is a walker at the bottom of a pit it cannot walk out of? Flood-fills the spots it can reach on foot (a step up of 1, drops of up to 3,
 * 2 blocks of room) and says yes when none of them is {@code reach} or more blocks (horizontally) from the start. MC-free, unit-tested.
 */
public final class Pit {
    private Pit() {}

    /** Searched spots at most (a big cave is "not a pit" long before this). */
    static final int LIMIT = 4000;

    public static boolean enclosed(WorldView v, int x0, int y0, int z0, int reach) {
        var seen = new HashSet<Long>();
        var todo = new ArrayDeque<int[]>();
        todo.add(new int[] {x0, y0, z0});
        seen.add(key(x0, y0, z0));
        while (!todo.isEmpty()) {
            if (seen.size() > LIMIT) return false;
            int[] c = todo.poll();
            if (Math.max(Math.abs(c[0] - x0), Math.abs(c[2] - z0)) >= reach) return false;
            for (int d = 0; d < 4; d++) {
                int x = c[0] + (d == 0 ? 1 : d == 1 ? -1 : 0), z = c[2] + (d == 2 ? 1 : d == 3 ? -1 : 0);
                for (int y = c[1] + 1; y >= c[1] - 3; y--) {
                    if (!stand(v, x, y, z)) continue;
                    if (y > c[1] && !open(v.at(c[0], c[1] + 2, c[2]))) break; // no room to jump up
                    boolean clear = true; // the way down: room above the landing column from our height
                    for (int yy = y + 2; yy <= c[1] + 1; yy++) if (!open(v.at(x, yy, z))) clear = false;
                    if (clear && seen.add(key(x, y, z))) todo.add(new int[] {x, y, z});
                    break;
                }
            }
        }
        return true;
    }

    private static boolean stand(WorldView v, int x, int y, int z) {
        Cell below = v.at(x, y - 1, z);
        return open(v.at(x, y, z)) && open(v.at(x, y + 1, z)) && (below == Cell.SOLID || below == Cell.SLIPPERY || below == Cell.WATER);
    }

    private static boolean open(Cell c) {
        return c == Cell.AIR || c == Cell.WATER;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }
}
