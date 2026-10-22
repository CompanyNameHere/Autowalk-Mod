package dev.joost.autowalk.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Parkour mode's route through jumps the path-finder cannot plan (diagonal gaps, short hops onto pillars, drops across gaps): when it is
 * stuck, map the platforms around (standable blocks joined by walking), find the jumps between them ({@link ParkourJump#check}), and search
 * the chain of jumps that gets nearest the goal, however it winds (a course that doubles back away from the goal had no single jump toward
 * it, so the greedy search found nothing). Only the first jump of the chain is made; the path-finder tries again from its landing.
 * MC-free, unit-tested.
 */
public final class ParkourRoute {
    private ParkourRoute() {}

    /**
     * The first jump of the route and where the route ends up (feet block), with how many jumps it takes; {@code fromDist} / {@code toDist}:
     * how near the walker's own platform and the route's last one get to the goal.
     */
    public record Plan(ParkourJump.Jump jump, int ex, int ey, int ez, int jumps, double fromDist, double toDist) {}

    /** Platforms beyond this many: too much open ground to map (a field, not a course); the greedy search is used instead. */
    static final int MAX_PLATFORMS = 400;

    /**
     * The best route from the walker at (px, feetY, pz) toward (gx, gz) within {@code radius} blocks, or null if no jump gets the walker
     * nearer than it is now. {@code budgetNanos} caps the work (the jump checks); what is found by then counts.
     */
    public static Plan plan(ParkourJump.Ground ground, double px, double pz, int feetY, double gx, double gz, int radius, long budgetNanos) {
        int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
        // every block asked once (a jump check samples the same few hundred blocks over and over: through the client's cell map that was
        // most of the 120 ms); a jump line runs up to 12 blocks past the box, platforms sit 6 below to 4 above, headroom 2 over that
        var g = new Cached(ground, bx, feetY, bz, radius + 13, 8, 7);
        // 1. standable blocks in the box, grouped into platforms (4-neighbours, a step of at most 1 up or down)
        Map<Long, Integer> platformOf = new HashMap<>();
        List<List<int[]>> platforms = new ArrayList<>();
        for (int x = bx - radius; x <= bx + radius; x++) {
            for (int z = bz - radius; z <= bz + radius; z++) {
                for (int y = feetY - 6; y <= feetY + 4; y++) {
                    if (platformOf.containsKey(key(x, y, z)) || !g.standable(x, y, z)) continue;
                    if (platforms.size() >= MAX_PLATFORMS) return null;
                    int id = platforms.size();
                    List<int[]> cells = new ArrayList<>();
                    ArrayDeque<int[]> q = new ArrayDeque<>();
                    q.add(new int[] {x, y, z});
                    platformOf.put(key(x, y, z), id);
                    while (!q.isEmpty()) {
                        int[] c = q.poll();
                        cells.add(c);
                        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                            int nx = c[0] + d[0], nz = c[2] + d[1];
                            if (Math.abs(nx - bx) > radius || Math.abs(nz - bz) > radius) continue;
                            for (int dy = -1; dy <= 1; dy++) {
                                int ny = c[1] + dy;
                                if (ny < feetY - 6 || ny > feetY + 4 || platformOf.containsKey(key(nx, ny, nz)) || !g.standable(nx, ny, nz)) continue;
                                platformOf.put(key(nx, ny, nz), id);
                                q.add(new int[] {nx, ny, nz});
                                break;
                            }
                        }
                    }
                    platforms.add(cells);
                }
            }
        }
        Integer start = platformOf.get(key(bx, feetY, bz));
        // standing on an edge with the feet's centre over air (the body still on the block beside: the lip of a 1x1 pillar): that block
        for (int c = 0; c < 4 && start == null; c++)
            start = platformOf.get(key((int) Math.floor(px + (c % 2 == 0 ? -0.29 : 0.29)), feetY, (int) Math.floor(pz + (c < 2 ? -0.29 : 0.29))));
        if (start == null) return null;
        long deadline = System.nanoTime() + budgetNanos; // the budget is for the search; mapping the platforms is cheap
        // how near each platform gets to the goal
        int n = platforms.size();
        double[] best = new double[n];
        int[][] bestCell = new int[n][];
        for (int i = 0; i < n; i++) {
            best[i] = Double.MAX_VALUE;
            for (int[] c : platforms.get(i)) {
                double d = Math.hypot(c[0] + 0.5 - gx, c[2] + 0.5 - gz);
                if (d < best[i]) {
                    best[i] = d;
                    bestCell[i] = c;
                }
            }
        }
        // 2. fewest jumps (then least distance) over platforms, from the walker's; the first jump of the route to the one nearest the goal wins
        int[] jumps = new int[n], prev = new int[n];
        ParkourJump.Jump[] via = new ParkourJump.Jump[n];
        java.util.Arrays.fill(jumps, Integer.MAX_VALUE);
        java.util.Arrays.fill(prev, -1);
        jumps[start] = 0;
        // toward the goal first (jumps so far + the distance still to go at ~4 blocks a jump): a winding 16-jump route was not reached in
        // 40 ms when the search spread evenly
        PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[1], b[1]));
        open.add(new double[] {start, best[start] / 4});
        boolean[] done = new boolean[n];
        int[][] boxes = new int[n][];
        for (int i = 0; i < n; i++) boxes[i] = box(platforms.get(i));
        while (!open.isEmpty() && System.nanoTime() < deadline) {
            int a = (int) open.poll()[0];
            if (done[a]) continue;
            done[a] = true;
            for (int b = 0; b < n; b++) {
                if (done[b] || jumps[a] + 1 >= jumps[b] || !near(boxes[a], boxes[b], 10.5)) continue;
                // (the arc comes down on the first platform along its line: one in between makes it a jump to that one, not to b)
                final int onto = b;
                ParkourJump.Jump j = jumpBetween(g, platforms.get(a), platforms.get(b), a == start ? px : Double.NaN, a == start ? pz : Double.NaN, feetY,
                        jj -> Integer.valueOf(onto).equals(platformOf.get(key(jj.lx(), jj.ly(), jj.lz()))));
                if (j == null) continue;
                jumps[b] = jumps[a] + 1;
                prev[b] = a;
                via[b] = j;
                open.add(new double[] {b, jumps[b] + best[b] / 4});
            }
        }
        int target = -1;
        for (int i = 0; i < n; i++)
            if (i != start && jumps[i] != Integer.MAX_VALUE && best[i] < best[start] - 1.0 && (target < 0 || best[i] < best[target] - 0.5
                    || (Math.abs(best[i] - best[target]) <= 0.5 && jumps[i] < jumps[target]))) target = i;
        if (target < 0) return null;
        int first = target;
        while (prev[first] != start) first = prev[first];
        int[] e = bestCell[target];
        return new Plan(via[first], e[0], e[1], e[2], jumps[target], best[start], best[target]);
    }

    /** {@code g}'s answers inside a box, each block asked once. */
    static final class Cached implements ParkourJump.Ground {
        private final ParkourJump.Ground g;
        private final int x0, y0, z0, sx, sy;
        private final byte[] standable, passable; // 0 not asked yet, 1 no, 2 yes

        Cached(ParkourJump.Ground g, int cx, int cy, int cz, int r, int below, int above) {
            this.g = g;
            x0 = cx - r;
            z0 = cz - r;
            y0 = cy - below;
            sx = 2 * r + 1;
            sy = below + above + 1;
            standable = new byte[sx * sx * sy];
            passable = new byte[standable.length];
        }

        private int index(int x, int y, int z) {
            int ix = x - x0, iy = y - y0, iz = z - z0;
            return ix < 0 || ix >= sx || iz < 0 || iz >= sx || iy < 0 || iy >= sy ? -1 : (ix * sx + iz) * sy + iy;
        }

        public boolean standable(int x, int y, int z) {
            int i = index(x, y, z);
            if (i < 0) return g.standable(x, y, z);
            if (standable[i] == 0) standable[i] = (byte) (g.standable(x, y, z) ? 2 : 1);
            return standable[i] == 2;
        }

        public boolean passable(int x, int y, int z) {
            int i = index(x, y, z);
            if (i < 0) return g.passable(x, y, z);
            if (passable[i] == 0) passable[i] = (byte) (g.passable(x, y, z) ? 2 : 1);
            return passable[i] == 2;
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) x << 38) ^ ((long) (y & 0xfff) << 26) ^ (z & 0x3ffffff);
    }

    /** Bounding boxes {@code ba} and {@code bb} come within {@code d} of each other (horizontally). */
    private static boolean near(int[] ba, int[] bb, double d) {
        double dx = Math.max(0, Math.max(ba[0] - bb[1] - 1, bb[0] - ba[1] - 1)), dz = Math.max(0, Math.max(ba[2] - bb[3] - 1, bb[2] - ba[3] - 1));
        return Math.hypot(dx, dz) <= d;
    }

    private static int[] box(List<int[]> cells) {
        int x1 = Integer.MAX_VALUE, x2 = Integer.MIN_VALUE, z1 = Integer.MAX_VALUE, z2 = Integer.MIN_VALUE;
        for (int[] c : cells) {
            x1 = Math.min(x1, c[0]);
            x2 = Math.max(x2, c[0]);
            z1 = Math.min(z1, c[2]);
            z2 = Math.max(z2, c[2]);
        }
        return new int[] {x1, x2, z1, z2};
    }

    /**
     * A jump from platform {@code a} to platform {@code b}: take-off from {@code a}'s cells nearest {@code b} (or from where the walker stands,
     * (wx, wz), when {@code a} is its own platform and that works), onto {@code b}'s cells nearest {@code a}; the safest one found. Only jumps
     * that cost no health.
     */
    static ParkourJump.Jump jumpBetween(ParkourJump.Ground g, List<int[]> a, List<int[]> b, double wx, double wz, int wy,
            java.util.function.Predicate<ParkourJump.Jump> lands) {
        List<int[]> from = nearest(a, b, 8), to = nearest(b, a, 8);
        ParkourJump.Jump best = null;
        for (int[] t : to) {
            if (!Double.isNaN(wx) && ParkourJump.fallDamage(t[1] - wy) == 0) { // from where the walker stands (no walk to a take-off spot first)
                ParkourJump.Jump j = ParkourJump.check(g, wx, wz, wy, t[0], t[1], t[2]);
                if (j != null && lands.test(j) && (best == null || j.margin() > best.margin() - 0.1)) best = j;
            }
            for (int[] f : from) {
                if (f[1] != t[1] && Math.abs(t[1] - f[1]) > 3) continue;
                if (ParkourJump.fallDamage(t[1] - f[1]) > 0) continue;
                ParkourJump.Jump j = ParkourJump.check(g, f[0] + 0.5, f[2] + 0.5, f[1], t[0], t[1], t[2]);
                if (j != null && lands.test(j) && (best == null || j.margin() > best.margin())) best = j;
            }
        }
        return best != null && best.margin() >= 0.2 ? best : null;
    }

    /** The {@code k} cells of {@code a} nearest (horizontally) to any cell of {@code b} (to its bounding box when it is big: a field of 4000 cells). */
    private static List<int[]> nearest(List<int[]> a, List<int[]> b, int k) {
        List<double[]> scored = new ArrayList<>();
        int[] bb = b.size() > 64 ? box(b) : null;
        for (int i = 0; i < a.size(); i++) {
            int[] c = a.get(i);
            double d = Double.MAX_VALUE;
            if (bb != null) d = Math.hypot(Math.max(0, Math.max(bb[0] - c[0], c[0] - bb[1])), Math.max(0, Math.max(bb[2] - c[2], c[2] - bb[3])));
            else for (int[] o : b) d = Math.min(d, Math.hypot(c[0] - o[0], c[2] - o[2]));
            scored.add(new double[] {d, i});
        }
        scored.sort((x, y) -> Double.compare(x[0], y[0]));
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < Math.min(k, scored.size()); i++) out.add(a.get((int) scored.get(i)[1]));
        return out;
    }
}
