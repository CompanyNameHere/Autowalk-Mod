package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.LongPredicate;

/**
 * A* over standable feet positions. Moves: walk (8 dirs), step up 1, drop up to {@link #MAX_DROP}.
 * Deliberately conservative: it never plans anything it can't verify is safe.
 */
public final class Pathfinder {
    public static final int MAX_DROP = 3;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /**
     * @param reach per node: index of the furthest later node reachable by a straight, clear, level line (corner cutting)
     * @param careful per node: ice underfoot, or a drop/lava/water right beside it. No sprinting, no corner cutting there.
     */
    public record Result(List<Pos> path, boolean complete, int expanded, int[] reach, boolean[] careful) {
        public static Result empty(int expanded) {
            return new Result(List.of(), false, expanded, new int[0], new boolean[0]);
        }
    }

    /** How many nodes ahead a straight line may skip. */
    private static final int MAX_LOOK = 10;

    private final WorldView world;
    private final int maxNodes;
    /** Below 1 while roads are cheaper than ordinary ground: an estimate of 1 per block would overrate the road and A* would never try it. */
    private final double hWeight;

    public Pathfinder(WorldView world, int maxNodes) {
        this.world = world;
        this.maxNodes = maxNodes;
        this.hWeight = world.prefersRoads() ? RoadBlocks.HEURISTIC_WEIGHT : 1.0;
    }

    /** Safe to have the body (2 blocks tall) in this column at feet level y. */
    boolean bodyClear(int x, int y, int z) {
        return world.at(x, y, z).passable() && world.at(x, y + 1, z).passable();
    }

    boolean standable(int x, int y, int z) {
        return bodyClear(x, y, z) && world.solid(x, y - 1, z) && !contactNear(x, y, z) && !iceEdge(x, y, z);
    }

    /**
     * Ice carries momentum, so never stand on ice with lava, a drop or void beside it. Water is fine: sliding in just
     * means swimming.
     */
    private boolean iceEdge(int x, int y, int z) {
        if (world.at(x, y - 1, z) != Cell.SLIPPERY) return false;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                Cell c = world.at(x + dx, y - 1, z + dz);
                if (c != Cell.SOLID && c != Cell.SLIPPERY && c != Cell.WATER) return true;
            }
        return false;
    }

    /** Touching a cactus/berry bush/etc. hurts, so never stand in a column adjacent to one. */
    private boolean contactNear(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                for (int dy = 0; dy <= 1; dy++)
                    if (world.at(x + dx, y + dy, z + dz) == Cell.CONTACT) return true;
        return false;
    }

    private boolean hazardNear(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.at(x + dx, y, z + dz) == Cell.HAZARD || world.at(x + dx, y - 1, z + dz) == Cell.HAZARD) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @param radius horizontal goal tolerance in blocks (0 = exact column); vertical tolerance is 1.
     * @return a complete path, or (if the node budget ran out) a partial one to the closest node found.
     */
    public Result find(Pos start, Pos goal, int radius) {
        return find(start, goal, radius, k -> false, false);
    }

    /** Coarse 8x8 cell key, used to remember dead-end regions that partial paths must not aim for again. */
    public static long cellKey(int x, int z) {
        return ((long) (x >> 3) << 32) | ((z >> 3) & 0xffffffffL);
    }

    /**
     * @param tabu cell keys ({@link #cellKey}) that must not be chosen as the target of a <em>partial</em> path
     *             (dead ends already explored). They can still be walked through.
     * @param frontierOnly after a dead end, prefer nodes bordering unknown terrain (they can reveal new routes) over
     *                     known interior ground, which is penalised
     */
    public Result find(Pos start, Pos goal, int radius, LongPredicate tabu, boolean frontierOnly) {
        record Node(Pos pos, double g, double f) {}
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
        Map<Pos, Double> best = new HashMap<>();
        Map<Pos, Pos> parent = new HashMap<>();
        best.put(start, 0.0);
        open.add(new Node(start, 0, hWeight * heuristic(start, goal)));
        Pos closest = null;
        double closestScore = Double.MAX_VALUE;
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxNodes) {
            Node n = open.poll();
            if (n.g > best.getOrDefault(n.pos, Double.MAX_VALUE)) continue;
            expanded++;
            Pos p = n.pos;
            if (reached(p, goal, radius)) {
                return annotate(rebuild(parent, p), true, expanded);
            }
            double h = heuristic(p, goal);
            if (!tabu.test(cellKey(p.x(), p.z()))) {
                // Exploring after a dead end: frontier nodes can reveal new routes, so they win; but known ground that is
                // genuinely close to the goal still beats a frontier far from it.
                double score = frontierOnly ? h + 0.25 * n.g + (bordersUnknown(p) ? 0 : 40) : h;
                if (score < closestScore) {
                    closestScore = score;
                    closest = p;
                }
            }
            for (Move m : neighbors(p)) {
                double g = n.g + m.cost;
                if (g < best.getOrDefault(m.to, Double.MAX_VALUE)) {
                    best.put(m.to, g);
                    parent.put(m.to, p);
                    open.add(new Node(m.to, g, g + hWeight * heuristic(m.to, goal)));
                }
            }
        }
        if (closest == null || closest.equals(start)) return Result.empty(expanded);
        return annotate(rebuild(parent, closest), false, expanded);
    }

    private boolean bordersUnknown(Pos p) {
        return world.at(p.x() + 1, p.y(), p.z()) == Cell.UNKNOWN || world.at(p.x() - 1, p.y(), p.z()) == Cell.UNKNOWN
                || world.at(p.x(), p.y(), p.z() + 1) == Cell.UNKNOWN || world.at(p.x(), p.y(), p.z() - 1) == Cell.UNKNOWN;
    }

    private static boolean reached(Pos p, Pos goal, int radius) {
        return Math.abs(p.x() - goal.x()) <= radius && Math.abs(p.z() - goal.z()) <= radius
                && (goal.isAnyY() || Math.abs(p.y() - goal.y()) <= 1);
    }

    public static double heuristic(Pos a, Pos b) {
        double dx = Math.abs(a.x() - b.x());
        double dz = Math.abs(a.z() - b.z());
        double diag = Math.min(dx, dz);
        return (dx + dz) + (Math.sqrt(2) - 2) * diag + (b.isAnyY() ? 0 : Math.abs(a.y() - b.y()) * 0.5);
    }

    private static List<Pos> rebuild(Map<Pos, Pos> parent, Pos end) {
        List<Pos> out = new ArrayList<>();
        for (Pos p = end; p != null; p = parent.get(p)) out.add(p);
        Collections.reverse(out);
        return out;
    }

    private record Move(Pos to, double cost) {}

    /** Cost per block of swimming; high so land wins whenever it is not much longer. */
    private static final double SWIM_COST = 3.0;

    /**
     * Surface swimming: feet in water, head in air (never dives, so never drowns), solid or water underneath.
     */
    private boolean swimNode(int x, int y, int z) {
        if (world.at(x, y, z) != Cell.WATER || world.at(x, y + 1, z) != Cell.AIR) return false;
        Cell below = world.at(x, y - 1, z);
        return below == Cell.WATER || below == Cell.SOLID || below == Cell.SLIPPERY;
    }

    private List<Move> neighbors(Pos p) {
        List<Move> out = new ArrayList<>(12);
        boolean swimming = world.at(p.x(), p.y(), p.z()) == Cell.WATER;
        for (int i = 0; i < DIRS.length; i++) {
            int dx = DIRS[i][0];
            int dz = DIRS[i][1];
            boolean diagonal = dx != 0 && dz != 0;
            int nx = p.x() + dx;
            int nz = p.z() + dz;
            double base = diagonal ? Math.sqrt(2) : 1.0;

            if (diagonal) {
                // Squeezing past a corner: both orthogonal neighbours must be open at body height.
                if (!bodyClear(p.x() + dx, p.y(), p.z()) || !bodyClear(p.x(), p.y(), p.z() + dz)) continue;
            }

            // ---- water: swim along the surface; wade or step in from the shore (exits are the ordinary moves below) ----
            if (swimming) {
                boolean cornerOk = !diagonal || (swimNode(p.x() + dx, p.y(), p.z()) && swimNode(p.x(), p.y(), p.z() + dz));
                if (cornerOk && swimNode(nx, p.y(), nz)) {
                    out.add(new Move(new Pos(nx, p.y(), nz), base * SWIM_COST + hazardPenalty(nx, p.y(), nz)));
                }
            } else if (!diagonal) {
                if (swimNode(nx, p.y(), nz)) {
                    out.add(new Move(new Pos(nx, p.y(), nz), base * SWIM_COST + 1.0 + hazardPenalty(nx, p.y(), nz)));
                } else if (bodyClear(nx, p.y(), nz) && swimNode(nx, p.y() - 1, nz)) {
                    out.add(new Move(new Pos(nx, p.y() - 1, nz), base * SWIM_COST + 2.0 + hazardPenalty(nx, p.y() - 1, nz)));
                }
            }

            // Walk on the level.
            if (standable(nx, p.y(), nz)) {
                out.add(new Move(new Pos(nx, p.y(), nz), base * world.floorFactor(nx, p.y() - 1, nz) + hazardPenalty(nx, p.y(), nz)));
                continue;
            }
            if (diagonal) continue;

            // Step up one: needs a 3-high column at the origin (head clearance) and a 2-high gap at the target.
            if (world.at(p.x(), p.y() + 2, p.z()).passable() && standable(nx, p.y() + 1, nz)) {
                out.add(new Move(new Pos(nx, p.y() + 1, nz), base * world.floorFactor(nx, p.y(), nz) + 0.5 + hazardPenalty(nx, p.y() + 1, nz)));
                continue;
            }

            // Walk off an edge and drop. The first column must be open at body height to step into.
            if (bodyClear(nx, p.y(), nz) && !contactNear(nx, p.y(), nz)) {
                for (int d = 1; d <= MAX_DROP; d++) {
                    int y = p.y() - d;
                    if (!bodyClear(nx, y, nz)) break;
                    if (world.solid(nx, y - 1, nz)) {
                        if (contactNear(nx, y, nz) || iceEdge(nx, y, nz)) break;
                        // Falling carries you ~2 blocks onward at sprint speed: the landing needs a platform, not a pillar.
                        if (!(world.solid(nx + dx, y - 1, nz + dz) || !world.at(nx + dx, y, nz + dz).passable())) break;
                        // Drops are one-way: price them so a partial path doesn't casually jump into pits.
                        out.add(new Move(new Pos(nx, y, nz), base + 1.0 * d + hazardPenalty(nx, y, nz)));
                        break;
                    }
                    if (world.at(nx, y - 1, nz) != Cell.AIR) break; // water/lava/unknown below: don't.
                }
            }
        }
        return out;
    }

    private double hazardPenalty(int x, int y, int z) {
        return (hazardNear(x, y, z) ? 20.0 : 0.0) + (world.at(x, y - 1, z) == Cell.SLIPPERY ? 1.5 : 0.0)
                + (dropNear(x, y, z) ? 3.0 : 0.0);
    }

    /** A cactus/bush/etc. within {@code r} blocks: slow down and steer precisely even though the path keeps 1 block clear. */
    private boolean contactWithin(int x, int y, int z, int r) {
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                for (int dy = 0; dy <= 1; dy++)
                    if (world.at(x + dx, y + dy, z + dz) == Cell.CONTACT) return true;
        return false;
    }

    private boolean waterNear(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (world.at(x + dx, y - 1, z + dz) == Cell.WATER || world.at(x + dx, y, z + dz) == Cell.WATER) return true;
        return false;
    }

    /** A pit or cliff (2+ deep) right beside this cell: leave a block of margin when it is cheap to do so. */
    private boolean dropNear(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (!world.solid(x + dx, y - 1, z + dz) && !world.solid(x + dx, y - 2, z + dz)) return true;
        return false;
    }

    // ---- path annotations (computed on the planner thread so the game thread never touches the world) ----

    private Result annotate(List<Pos> path, boolean complete, int expanded) {
        int n = path.size();
        int[] reach = new int[n];
        boolean[] careful = new boolean[n];
        for (int i = 0; i < n; i++) {
            Pos p = path.get(i);
            boolean tight = world.at(p.x(), p.y() - 1, p.z()) == Cell.SLIPPERY || hazardNear(p.x(), p.y(), p.z())
                    || dropNear(p.x(), p.y(), p.z()) || waterNear(p.x(), p.y(), p.z()) || contactWithin(p.x(), p.y(), p.z(), 2);
            careful[i] = tight && world.at(p.x(), p.y(), p.z()) != Cell.WATER;
        }
        for (int i = 0; i < n; i++) {
            reach[i] = Math.min(i + 1, n - 1);
            if (careful[i]) continue;
            for (int k = i + 2; k < n && k <= i + MAX_LOOK; k++) {
                if (path.get(k).y() != path.get(i).y() || path.get(k - 1).y() != path.get(i).y() || careful[k] || careful[k - 1]) break;
                if (!corridorClear(path.get(i), path.get(k))) break;
                reach[i] = k;
            }
        }
        return new Result(path, complete, expanded, reach, careful);
    }

    /** The player's box (plus slack) can slide along the straight line a->b without leaving safe, level ground. */
    private boolean corridorClear(Pos a, Pos b) {
        double ax = a.centerX(), az = a.centerZ(), bx = b.centerX(), bz = b.centerZ();
        int steps = (int) Math.ceil(Math.hypot(bx - ax, bz - az) / 0.25);
        int y = a.y();
        for (int s = 0; s <= steps; s++) {
            double px = ax + (bx - ax) * s / steps, pz = az + (bz - az) * s / steps;
            for (int cx = -1; cx <= 1; cx += 2) {
                for (int cz = -1; cz <= 1; cz += 2) {
                    int x = (int) Math.floor(px + 0.45 * cx), z = (int) Math.floor(pz + 0.45 * cz);
                    if (!(bodyClear(x, y, z) && world.at(x, y - 1, z) == Cell.SOLID && !contactNear(x, y, z))) return false;
                }
            }
        }
        return true;
    }
}
