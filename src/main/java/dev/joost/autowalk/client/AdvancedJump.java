package dev.joost.autowalk.client;

import dev.joost.autowalk.core.BodySim;
import dev.joost.autowalk.core.MovePlanner;
import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.mc.McShapes;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Parkour mode's jumps planned by simulation (fence posts, ladders, slabs: anything that is not a whole block): work the jump out from the walker's
 * exact state ({@link MovePlanner}, on a worker thread), the view's turn included (a flick in whole mouse counts), and play the keys tick for tick.
 * While one jump is in the air the next is worked out from where the simulation says it lands, so on a course the walker goes from landing to
 * take-off without stopping. A shadow simulation runs alongside and reports how far reality drifts from it.
 */
final class AdvancedJump {
    private AdvancedJump() {}

    private enum Phase { THINK, SPOT, WALK, RUN, SETTLE }

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "autowalk-parkour");
        t.setDaemon(true);
        return t;
    });

    private static Phase phase;
    private static CompletableFuture<MovePlanner.Plan> future;
    private static MovePlanner.Plan plan;
    private static CompletableFuture<double[]> spotFuture;
    private static double[] spot;
    private static List<MovePlanner.Target> lastTargets;
    private static int moves;
    private static MovePlanner.Runner runner;
    private static McShapes shapes;
    private static BodySim shadow;
    private static boolean ladder;
    private static int ticks, still;
    private static float lastYaw;
    private static double floor, drift;
    static int made, missed;
    private static Pos goal;
    private static int chain;

    static boolean active() {
        return phase != null;
    }

    /** The view holds still (the script was worked out for exactly this yaw). */
    static boolean frozen() {
        return phase == Phase.THINK || phase == Phase.RUN || phase == Phase.SETTLE;
    }

    static void cancel() {
        if (future != null) future.cancel(true);
        if (nextFuture != null) nextFuture.cancel(true);
        phase = null;
        future = null;
        nextFuture = null;
    }

    /** The next jump, worked out while this one is in the air: from {@link #predicted}, the state the simulation says this one ends in. */
    private static CompletableFuture<MovePlanner.Plan> nextFuture;
    private static BodySim predicted, planFrom;
    private static McShapes nextShapes;

    /** Anything within 6 blocks whose collision is not a whole block (fences, slabs, ladders...): the whole-block jump model does not hold there. */
    static boolean advancedArea(LocalPlayer p) {
        var level = p.level();
        var c = new BlockPos.MutableBlockPos();
        int bx = p.getBlockX(), by = p.getBlockY(), bz = p.getBlockZ();
        for (int x = bx - 6; x <= bx + 6; x++)
            for (int z = bz - 6; z <= bz + 6; z++)
                for (int y = by - 3; y <= by + 3; y++) {
                    var s = level.getBlockState(c.set(x, y, z));
                    if (s.isAir()) continue;
                    if (s.is(BlockTags.CLIMBABLE)) return true;
                    var shape = s.getCollisionShape(level, c);
                    if (!shape.isEmpty() && !net.minecraft.world.level.block.Block.isShapeFullBlock(shape) && !groundLike(shape)) return true;
                }
        return false;
    }

    /**
     * Ground as far as jumping goes: one box over the whole footprint (a 1/16 inset allowed) from the bottom to 13/16 or more. Dirt paths,
     * farmland, mud, soul sand, chests, honey. As odd blocks they made the planner take over on every village path (village 300 blocks east:
     * 1579 ticks without parkour mode, 2294 with) and the whole-block jumps refused them as landings.
     */
    static boolean groundLike(net.minecraft.world.phys.shapes.VoxelShape shape) {
        if (shape.isEmpty()) return false;
        var boxes = shape.toAabbs();
        if (boxes.size() != 1) return false;
        var b = boxes.get(0);
        return groundLike(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }

    private static boolean groundLike(double x0, double y0, double z0, double x1, double y1, double z1) {
        double e = 1.0 / 16 + 1e-6;
        return x0 <= e && z0 <= e && x1 >= 1 - e && z1 >= 1 - e && y0 <= 1e-6 && y1 >= 13.0 / 16 - 1e-6 && y1 <= 1 + 1e-6;
    }

    /** {@link #groundLike} for one block's boxes in world coordinates (a {@link McShapes} read). */
    private static boolean groundLike(double[][] bs, int x, int y, int z) {
        if (bs.length != 1) return false;
        double[] b = bs[0];
        return groundLike(b[0] - x, b[1] - y, b[2] - z, b[3] - x, b[4] - y, b[5] - z);
    }

    /** Walk-region size under which the walker is on an island: somewhere only a jump leaves (a course's pad, a pillar, a peak). */
    private static final int ISLAND = 40;
    private static long islandKey = Long.MIN_VALUE;
    private static boolean islandWas;

    /** {@link #island(McShapes, BodySim)} for the real walker (cached per block stood on). */
    static boolean island(LocalPlayer p) {
        long k = ((long) p.getBlockX() << 38) ^ ((long) (Mth.floor(p.getY() * 16) & 0xfff) << 26) ^ (p.getBlockZ() & 0x3ffffff);
        if (k != islandKey) {
            islandKey = k;
            islandWas = island(new McShapes(p.level()), fromPlayer(p));
        }
        return islandWas;
    }

    /**
     * On an island: under 40 surfaces reachable from the feet by walking (a step up of a block, a drop of up to 3), none further than 8 blocks.
     * The walker's platform alone (blocks with the same top) was "small" on every hill terrace and beside village paths (tops 1/16 apart), and
     * the planner then chain-jumped open country greedily toward the goal past the path-finder's route (a 5000-block night ended "no path" in the
     * canyon at x 2660 that way). Reads only {@code w} (a worker thread may call it with a fetched cache).
     */
    static boolean island(McShapes w, BodySim at) {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<double[]> q = new java.util.ArrayDeque<>(); // x, z, top
        int x0 = (int) Math.floor(at.x), z0 = (int) Math.floor(at.z);
        for (double dx = -0.3; dx <= 0.3; dx += 0.6)
            for (double dz = -0.3; dz <= 0.3; dz += 0.6) q.add(new double[] {Math.floor(at.x + dx), Math.floor(at.z + dz), at.y});
        List<double[]> tops = new java.util.ArrayList<>();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            double[] n = q.poll();
            int x = (int) n[0], z = (int) n[1];
            long k = ((long) x << 38) ^ ((long) (Math.round(n[2] * 16) & 0xfff) << 26) ^ (z & 0x3ffffff);
            if (!seen.add(k)) continue;
            if (Math.max(Math.abs(x - x0), Math.abs(z - z0)) > 8 || seen.size() >= ISLAND) return false;
            for (int[] d : dirs) {
                tops.clear();
                surfaces(w, x + d[0], z + d[1], n[2] - 3.01, n[2] + 1.01, tops);
                for (double[] t : tops) q.add(new double[] {x + d[0], z + d[1], t[0]});
            }
        }
        return true;
    }

    /** Box tops in column (x, z) between lo and hi with room above for a standing body (1.8). */
    private static void surfaces(McShapes w, int x, int z, double lo, double hi, List<double[]> out) {
        for (int y = (int) Math.floor(lo) - 1; y <= (int) Math.floor(hi); y++)
            for (double[] b : w.boxesAt(x, y, z)) {
                double t = b[4];
                if (t < lo || t > hi) continue;
                boolean room = true;
                for (int yy = (int) Math.floor(t); yy <= (int) Math.floor(t + 1.8) && room; yy++)
                    for (double[] c : w.boxesAt(x, yy, z)) if (c[1] < t + 1.8 - 1e-6 && c[4] > t + 1e-6) room = false;
                if (room) out.add(new double[] {t});
            }
    }

    /** Standing on something whose collision is not a block ({@link #onOddBlock}), from a block cache (worker thread safe). */
    private static boolean onOdd(McShapes w, BodySim at) {
        int y0 = (int) Math.floor(at.y - 0.01);
        for (int y = y0; y >= y0 - 1; y--)
            for (double dx = -0.3; dx <= 0.3; dx += 0.3)
                for (double dz = -0.3; dz <= 0.3; dz += 0.3) {
                    int x = (int) Math.floor(at.x + dx), z = (int) Math.floor(at.z + dz);
                    double[][] bs = w.boxesAt(x, y, z);
                    boolean top = false;
                    for (double[] b : bs) top |= Math.abs(b[4] - at.y) < 1e-3;
                    if (!top) continue;
                    return !groundLike(bs, x, y, z) || w.climbable(x, y, z);
                }
        return false;
    }

    /** A spot the simulation's jumps are for (an island, or on something that is not a block); elsewhere the path-finder walks. */
    static boolean parkourSpot(McShapes w, BodySim at) {
        return onOdd(w, at) || island(w, at);
    }

    /** Why the planner took over here, for the debug line: the first odd block around, and the size of the platform stood on. */
    static String why(LocalPlayer p) {
        var level = p.level();
        var c = new BlockPos.MutableBlockPos();
        int bx = p.getBlockX(), by = p.getBlockY(), bz = p.getBlockZ();
        String odd = "none";
        for (int x = bx - 6; x <= bx + 6 && odd.equals("none"); x++)
            for (int z = bz - 6; z <= bz + 6 && odd.equals("none"); z++)
                for (int y = by - 3; y <= by + 3; y++) {
                    var s = level.getBlockState(c.set(x, y, z));
                    if (s.isAir()) continue;
                    var shape = s.getCollisionShape(level, c);
                    if (s.is(BlockTags.CLIMBABLE) || (!shape.isEmpty() && !net.minecraft.world.level.block.Block.isShapeFullBlock(shape) && !groundLike(shape))) {
                        odd = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath() + "@" + x + "," + y + "," + z;
                        break;
                    }
                }
        var under = level.getBlockState(BlockPos.containing(p.getX(), p.getY() - 0.01, p.getZ()));
        return (island(p) ? "island" : "open ground") + ", platform " + platform(new McShapes(level), fromPlayer(p)).size() + ", on " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(under.getBlock()).getPath()
                + ", odd " + odd;
    }

    /** Standing on a block whose collision is not whole (a Baritone walk from there walked straight off fence posts and iron bars). */
    static boolean onOddBlock(LocalPlayer p) {
        // what holds the feet: a box whose top is at the feet, under the body (0.6 wide); a fence's box reaches 0.5 into the block above it
        var level = p.level();
        int y0 = Mth.floor(p.getY() - 0.01);
        for (int y = y0; y >= y0 - 1; y--)
            for (double dx = -0.3; dx <= 0.3; dx += 0.3)
                for (double dz = -0.3; dz <= 0.3; dz += 0.3) {
                    var q = BlockPos.containing(p.getX() + dx, y, p.getZ() + dz);
                    var st = level.getBlockState(q);
                    var shape = st.getCollisionShape(level, q);
                    if (shape.isEmpty() || Math.abs(q.getY() + shape.max(net.minecraft.core.Direction.Axis.Y) - p.getY()) > 1e-3) continue;
                    return !st.isCollisionShapeFullBlock(level, q) && !groundLike(shape);
                }
        return false;
    }

    /** The columns of the surface the walker stands on: blocks joined side by side with a top at the feet' height (up to 64). */
    private static java.util.Set<Long> platform(McShapes shapes, BodySim from) {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        List<double[]> boxes = new java.util.ArrayList<>();
        int y = (int) Math.floor(from.y - 0.01);
        for (double dx = -0.3; dx <= 0.3; dx += 0.3)
            for (double dz = -0.3; dz <= 0.3; dz += 0.3) q.add(new int[] {(int) Math.floor(from.x + dx), (int) Math.floor(from.z + dz)});
        while (!q.isEmpty() && seen.size() < 64) {
            int[] c = q.poll();
            long k = ((long) c[0] << 32) ^ (c[1] & 0xffffffffL);
            if (seen.contains(k)) continue;
            boxes.clear();
            shapes.boxes(c[0], y, c[1], boxes);
            boolean top = false;
            for (double[] b : boxes) top |= Math.abs(b[4] - from.y) < 1e-4;
            if (!top) continue;
            seen.add(k);
            q.add(new int[] {c[0] + 1, c[1]});
            q.add(new int[] {c[0] - 1, c[1]});
            q.add(new int[] {c[0], c[1] + 1});
            q.add(new int[] {c[0], c[1] - 1});
        }
        return seen;
    }

    /** The walker as the simulation sees it, from the real player (position, velocity, flags, the held-jump delay). */
    static BodySim fromPlayer(LocalPlayer p) {
        return SimCheck.fromPlayer(p);
    }

    /** Stuck and settled: look for an advanced jump toward the goal; true if one is being worked out. */
    static boolean start(LocalPlayer p, Pos goal) {
        routed = false;
        MovePlanner.turnStep = dev.joost.autowalk.core.MouseHand.degreesPerCount(Minecraft.getInstance().options.sensitivity().get());
        chain = 0;
        moves = 0;
        retries = 0;
        return begin(p, goal);
    }

    /** Where the whole-block route planner wants to land next (feet block), or null: then only landings nearer the goal. */
    private static int[] hint;

    /**
     * The whole-block planners chose a landing (feet block x, y, z; a course winding away from the goal is theirs to route): work out the exact
     * jump onto it (or a block beside it) by simulation instead of their own, rougher one (2 of 2 misses on the long course were theirs). False
     * if not started; a landing the simulation finds no robust jump to is ruled out for the walk.
     */
    static boolean startToward(LocalPlayer p, Pos goal, int x, int y, int z) {
        MovePlanner.turnStep = dev.joost.autowalk.core.MouseHand.degreesPerCount(Minecraft.getInstance().options.sensitivity().get());
        chain = 0;
        moves = 2; // no stepping about for a better spot: the route chose this one
        hint = new int[] {x, y, z};
        boolean ok = begin(p, goal);
        hint = null;
        if (ok) {
            hinted = new int[] {x, y, z};
            routed = true;
        }
        return ok;
    }

    /** The landing a running plan was hinted toward (ruled out if the simulation finds nothing), or null. */
    private static int[] hinted;
    /** Landings stood on this walk: never jumped to again (back to where it came from, the walker undid a stretch the route had taken it along). */
    private static final java.util.Set<Long> visited = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A new walk. */
    static void reset() {
        visited.clear();
        cancel();
    }

    private static long blockKey(MovePlanner.Target t) {
        return ((long) t.bx() << 38) ^ ((long) (t.by() & 0xfff) << 26) ^ (t.bz() & 0x3ffffff);
    }
    /** This run of jumps follows the whole-block route (a stretch away from the goal): the next landing is the route's, not the nearest to the goal. */
    private static boolean routed;

    private static boolean begin(LocalPlayer p, Pos goal) {
        AdvancedJump.goal = goal;
        var v0 = p.getDeltaMovement();
        if (Math.hypot(v0.x, v0.z) > 0.005 || !p.onGround()) return false; // planned from a standstill only (it keeps while worked out)
        shapes = fetched(p.level(), p.getX(), p.getY(), p.getZ());
        BodySim from = fromPlayer(p);
        if (Math.abs(from.vx) < 0.003) from.vx = 0; // (vanilla zeroes these at the next tick's start anyway: a 0.002 left over read as "moved")
        if (Math.abs(from.vz) < 0.003) from.vz = 0;
        planFrom = from;
        List<MovePlanner.Target> ts = landings(shapes, from, p.level());
        if (ts == null) return false;
        final List<MovePlanner.Target> targets = ts;
        lastTargets = ts;
        final boolean ladderNear = ladder;
        final McShapes w = shapes;
        long t0 = System.nanoTime();
        future = CompletableFuture.supplyAsync(() -> {
            var r = MovePlanner.plan(w, from, targets, ladderNear, 1_500_000_000L, goal.x() + 0.5, goal.z() + 0.5);
            AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: worked out %s in %.0f ms (%d landings)",
                    r == null ? "nothing" : "a jump to " + r.target().bx() + "," + r.target().by() + "," + r.target().bz() + " " + r.script() + " " + r.ticks() + " ticks",
                    (System.nanoTime() - t0) / 1e6, targets.size()));
            return r;
        }, POOL);
        phase = Phase.THINK;
        ticks = 0;
        again = false;
        return true;
    }

    /** A block cache around (x, y, z), read now on the client thread (a worker thread then never touches the level). */
    private static McShapes fetched(net.minecraft.world.level.Level level, double x, double y, double z) {
        var s = new McShapes(level);
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        s.prefetch(bx - 9, by - 6, bz - 9, bx + 9, by + 9, bz + 9);
        return s;
    }

    /** Landings from {@code from} toward the goal, best first (null if none); sets {@link #ladder}. Reads the level only through {@code shapes}. */
    private static List<MovePlanner.Target> landings(McShapes shapes, BodySim from, net.minecraft.world.level.Level unused) {
        int bx = Mth.floor(from.x), by = Mth.floor(from.y), bz = Mth.floor(from.z);
        double gx = goal.x() + 0.5, gz = goal.z() + 0.5, here = Math.hypot(gx - from.x, gz - from.z);
        List<MovePlanner.Target> ts = new java.util.ArrayList<>(MovePlanner.targets(shapes, from, 7, 4, 6));
        // progress toward the goal, nearest steps first among those that get somewhere (a far landing is rarely the reachable one)
        // ...and not on the platform the walker stands on (it walks there: a hop to the far corner of a ladder wall's top left it where no jump worked)
        java.util.Set<Long> own = platform(shapes, from);
        if (hint != null) { // the route's landing and the blocks beside it, whether nearer the goal or not
            final int[] h = hint;
            ts.removeIf(t -> Math.abs(t.top() - h[1]) > 0.01 || Math.abs(t.bx() - h[0]) > 1 || Math.abs(t.bz() - h[2]) > 1);
            ts.sort(java.util.Comparator.comparingDouble(t -> Math.hypot(t.bx() - h[0], t.bz() - h[2])));
            return ts.isEmpty() ? null : ts;
        }
        // nearer the goal by 0.8 at least (tried: any landing not yet stood on when none is nearer, for courses that wind away from the goal: the
        // walker wandered, hopping round the finish pad instead of arriving; the whole-block route planner takes those stretches)
        ts.removeIf(t -> here - Math.hypot(gx - t.cx(), gz - t.cz()) < 0.8 || (Math.abs(t.top() - from.y) < 1e-4 && own.contains(((long) t.bx() << 32) ^ (t.bz() & 0xffffffffL)))
                || visited.contains(blockKey(t)));
        // likely quickest first: ~4 ticks a block to get there, 5 a block it leaves to the goal (by what it leaves alone the near ladder wall came
        // late, and the ladder searches ran out of time on the landings before it)
        ts.sort(java.util.Comparator.comparingDouble(t -> 4 * Math.hypot(t.cx() - from.x, t.cz() - from.z) + 5 * Math.hypot(gx - t.cx(), gz - t.cz())));
        boolean lad = false;
        for (int x = bx - 7; x <= bx + 7 && !lad; x++)
            for (int z = bz - 7; z <= bz + 7 && !lad; z++)
                for (int y = by - 2; y <= by + 6; y++)
                    if (shapes.climbable(x, y, z)) {
                        lad = true;
                        break;
                    }
        ladder = lad;
        // a jump rises 1.25: anything higher only by a ladder (the tops of a low ceiling's slabs filled the list and the gap under them was never tried)
        if (!ladder) ts.removeIf(t -> t.top() > from.y + 1.6);
        if (ts.size() > 20) ts = ts.subList(0, 20);
        return ts.isEmpty() ? null : ts;
    }

    /** Client tick while active; false once done (landed, missed, or nothing to do). */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        ticks++;
        switch (phase) {
            case THINK -> {
                if (!future.isDone()) return ticks < 80 || fail("no plan in time");
                plan = future.getNow(null);
                if (plan != null && !matches(fromPlayer(p), planFrom)) { // moved meanwhile (a jump from a different state drifted 0.85 and the next one missed)
                    var n = fromPlayer(p);
                    AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: moved while working it out (%.4f,%.4f,%.4f v%.4f,%.4f %s/%s yaw %.3f/%.3f), again from a standstill",
                            n.x - planFrom.x, n.y - planFrom.y, n.z - planFrom.z, n.vx - planFrom.vx, n.vz - planFrom.vz, n.onGround, planFrom.onGround, n.yaw, planFrom.yaw));
                    phase = Phase.SETTLE;
                    ticks = 0;
                    still = 0;
                    again = true;
                    return true;
                }
                if (plan == null) { // nothing from here: from another spot on this platform? (a player steps to a better take-off first)
                    if (moves >= 2) return fail(null);
                    BodySim here = fromPlayer(p);
                    final List<MovePlanner.Target> targets = lastTargets;
                    final boolean ladderNear = ladder;
                    spotFuture = CompletableFuture.supplyAsync(() -> betterSpot(here, targets, ladderNear), POOL);
                    phase = Phase.SPOT;
                    ticks = 0;
                    return true;
                }
                startRun(p, plan);
            }
            case SPOT -> {
                if (!spotFuture.isDone()) return ticks < 80 || fail("no better spot in time");
                spot = spotFuture.getNow(null);
                if (spot == null) return fail("no spot on this platform works either");
                AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: stepping to %.1f,%.1f first", spot[0], spot[1]));
                moves++;
                phase = Phase.WALK;
                ticks = 0;
                still = 0;
            }
            case WALK -> { // walk over (keys in movementInput), settle, work it out again from there
                AutowalkClient.lookAt(p, new Vec3(spot[0], p.getEyeY() - 1.2, spot[1]));
                var v = p.getDeltaMovement();
                still = Math.hypot(spot[0] - p.getX(), spot[1] - p.getZ()) < 0.35 && p.onGround() && Math.hypot(v.x, v.z) < 0.01 ? still + 1 : 0;
                if (still >= 3) return begin(p, goal) || fail("nothing from the new spot");
                if (ticks > 100 || p.getY() < spotY - 1) return fail("never got to the spot");
            }
            case RUN -> {
                if (p.getY() < floor || ticks > 140 || p.isInWater()) {
                    missed++;
                    AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: missed the advanced jump (drift %.3f)", drift));
                    phase = null;
                    return false;
                }
                if (runner.done()) {
                    made++;
                    AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: advanced jump made (%d ticks, drift from the simulation %.3f)", ticks, drift));
                    // (the next one, if it was ready, took over in movementInput already)
                    if (nextFuture != null && !nextFuture.isDone()) nextFuture.cancel(true);
                    nextFuture = null;
                    phase = Phase.SETTLE;
                    ticks = 0;
                    still = 0;
                }
            }
            case SETTLE -> { // on something the path-finder does not understand (a post, bars, a trapdoor...): the next jump is ours too
                var v = p.getDeltaMovement();
                // (waiting for under 0.003, vanilla's own cut-off, took so long after a landing that Baritone set off first: 13 hand-backs, not 4)
                still = p.onGround() && Math.hypot(v.x, v.z) < 0.005 ? still + 1 : 0; // (what begin() takes for a standstill: 0.01 here let the route's next jump fail to start)
                if (++chain > 60) {
                    phase = null;
                    return false;
                }
                if (still >= 3 && routed) { // on a route: its next landing, jumped by simulation; the route done = back to the path-finder
                    int[] l = JumpAssist.nextRouteLanding(p);
                    Pos g = JumpAssist.routeGoal() != null ? JumpAssist.routeGoal() : goal;
                    if (l != null && startToward(p, g, l[0], l[1], l[2])) return true;
                    routed = false;
                    phase = null;
                    return false;
                }
                if (still >= 3) { // nothing ready on landing: work it out from the standstill; nothing to jump to = back to the path-finder
                    // (off the course, open ground, or monsters about: back to the path-finder too; the greedy chain toward the goal ignored its route)
                    // a re-plan of the same jump only twice and never with a monster close (it pushes the walker off every plan: 10 in a row, hit each time)
                    if (again ? (++retries > 2 || JumpAssist.monsterNear(p, 6)) : (!JumpAssist.calm(p) || !parkourSpot(new McShapes(p.level()), fromPlayer(p)))) {
                        AutowalkClient.debugLine("parkour: off the course, walking on");
                        phase = null;
                        return false;
                    }
                    again = false;
                    if (begin(p, goal)) return true;
                    phase = null;
                    return false;
                }
                if (ticks > 60) return fail("never settled");
            }
        }
        return true;
    }

    private static double spotY;
    /** SETTLE to plan the same jump again (moved while it was worked out), not to go on from a landing. */
    private static boolean again;
    /** Re-plans of the same jump since the planner took over. */
    private static int retries;

    /** Playing a jump's keys: the shield, a fight or a meal must not take the hands now (it slows the body and the jump comes down short). */
    static boolean running() {
        return phase == Phase.RUN;
    }

    /** The real walker is the state the simulation predicted (within 5 mm and 2 mm a tick: plans hold for 3 cm off; 1 mm turned a 2 mm landing away). */
    private static boolean matches(BodySim a, BodySim b) {
        if (Math.abs(a.vx) < 0.003) a.vx = 0;
        if (Math.abs(a.vz) < 0.003) a.vz = 0;
        return Math.abs(a.x - b.x) < 5e-3 && Math.abs(a.y - b.y) < 1e-3 && Math.abs(a.z - b.z) < 5e-3 && Math.abs(a.vx - b.vx) < 2e-3
                && Math.abs(a.vz - b.vz) < 2e-3 && a.onGround == b.onGround && Math.abs(Mth.wrapDegrees(a.yaw - b.yaw)) < 1e-3;
    }

    /** Start playing {@code plan} now, and work out the next jump from where it will end. */
    private static void startRun(LocalPlayer p, MovePlanner.Plan plan) {
        AdvancedJump.plan = plan;
        visited.add(blockKey(plan.target()));
        hinted = null; // found one
        runner = new MovePlanner.Runner(plan.script());
        BodySim now = fromPlayer(p);
        shadow = now.copy();
        drift = 0;
        floor = Math.min(p.getY(), plan.target().top()) - 2.5;
        phase = Phase.RUN;
        ticks = 0;
        predicted = MovePlanner.endOf(shapes, now, plan.script());
        nextFuture = null;
        // (on a route away from the goal the next landing is the route's: worked out in the air toward the goal it jumped straight back)
        if (predicted == null || goal == null || routed) return;
        nextShapes = fetched(p.level(), predicted.x, predicted.y, predicted.z);
        if (!parkourSpot(nextShapes, predicted)) return; // lands on open ground: the path-finder walks on from there
        final McShapes w = nextShapes;
        final BodySim from = predicted.copy();
        final Pos g = goal;
        // as long as this jump takes, less a tick (planned before it lands, or the walker stops and plans from a standstill)
        final long budget = Math.max(150_000_000L, (plan.ticks() - 1) * 50_000_000L);
        long t0 = System.nanoTime();
        nextFuture = CompletableFuture.supplyAsync(() -> {
            List<MovePlanner.Target> ts = landings(w, from, null);
            if (ts == null) return null;
            var r = MovePlanner.plan(w, from, ts, ladder, budget, g.x() + 0.5, g.z() + 0.5);
            AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: next worked out in the air: %s (%.0f ms)",
                    r == null ? "nothing" : r.target().bx() + "," + r.target().by() + "," + r.target().bz() + " " + r.ticks() + " ticks", (System.nanoTime() - t0) / 1e6));
            return r;
        }, POOL);
    }

    /**
     * The nearest other block of the walker's platform (same height, within 3 blocks, a straight walk away) from which a plan exists, as {x, z},
     * or null. Worker thread.
     */
    private static double[] betterSpot(BodySim here, List<MovePlanner.Target> targets, boolean ladderNear) {
        int bx = (int) Math.floor(here.x), bz = (int) Math.floor(here.z);
        List<double[]> spots = new java.util.ArrayList<>();
        List<double[]> boxes = new java.util.ArrayList<>();
        for (int x = bx - 3; x <= bx + 3; x++)
            for (int z = bz - 3; z <= bz + 3; z++) {
                if (x == bx && z == bz) continue;
                boxes.clear();
                shapes.boxes(x, (int) Math.floor(here.y - 0.01), z, boxes);
                boolean top = false;
                for (double[] b : boxes) top |= Math.abs(b[4] - here.y) < 1e-6 && b[0] <= x + 0.2 && b[3] >= x + 0.8 && b[2] <= z + 0.2 && b[5] >= z + 0.8;
                if (!top) continue;
                // a straight walk there stays on the platform
                double cx = x + 0.5, cz = z + 0.5, d = Math.hypot(cx - here.x, cz - here.z);
                boolean ok = true;
                for (double t = 0; t <= d && ok; t += 0.25) {
                    double sx = here.x + (cx - here.x) * t / d, sz = here.z + (cz - here.z) * t / d;
                    boxes.clear();
                    shapes.boxes((int) Math.floor(sx), (int) Math.floor(here.y - 0.01), (int) Math.floor(sz), boxes);
                    boolean under = false;
                    for (double[] b : boxes) under |= Math.abs(b[4] - here.y) < 1e-6;
                    ok = under;
                }
                if (ok) spots.add(new double[] {cx, cz, d});
            }
        spots.sort(java.util.Comparator.comparingDouble(a -> a[2]));
        long deadline = System.nanoTime() + 1_500_000_000L;
        for (double[] sp : spots) {
            if (System.nanoTime() > deadline) break;
            BodySim from = new BodySim(sp[0], here.y, sp[1], here.yaw);
            from.onGround = true;
            from.vy = -0.0784;
            var pl = MovePlanner.plan(shapes, from, targets, ladderNear, Math.max(1, Math.min(150_000_000L, deadline - System.nanoTime())), goal.x() + 0.5, goal.z() + 0.5);
            if (pl != null) {
                spotY = here.y;
                return sp;
            }
        }
        return null;
    }

    private static boolean fail(String why) {
        if (why != null) AutowalkClient.debugLine("parkour: " + why);
        if (hinted != null) { // the route's landing has no robust jump: not again this walk
            JumpAssist.ruleOut(hinted[0], hinted[1], hinted[2]);
            AutowalkClient.debugLine("parkour: no sure jump to the route's " + hinted[0] + "," + hinted[1] + "," + hinted[2] + ", ruled out");
        }
        hinted = null;
        phase = null;
        return false;
    }

    /** Keys while active: still while working it out and turning, the script while running it. */
    static void movementInput(Input in, LocalPlayer p) {
        in.jumping = false;
        in.shiftKeyDown = false;
        if (phase == Phase.WALK) { // walk to the spot: forward when facing it, let go in time to stop on it
            double dx = spot[0] - p.getX(), dz = spot[1] - p.getZ(), d = Math.hypot(dx, dz);
            float want = (float) Math.toDegrees(Math.atan2(-dx, dz));
            var v = p.getDeltaMovement();
            boolean go = d > 0.2 + Math.hypot(v.x, v.z) * 2.2 && Math.abs(Mth.wrapDegrees(p.getYRot() - want)) < 25;
            in.forwardImpulse = go ? 1 : 0;
            in.leftImpulse = 0;
            in.up = go;
            in.down = in.left = in.right = false;
            return;
        }
        if (phase != Phase.RUN) {
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            return;
        }
        double off = Math.sqrt(sq(shadow.x - p.getX()) + sq(shadow.y - p.getY()) + sq(shadow.z - p.getZ()));
        if (off > 0.01 && drift <= 0.01)
            AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: off the simulation by %.3f at tick %d: real %.3f,%.3f,%.3f v%.3f,%.3f yaw %.2f %s, sim %s",
                    off, ticks, p.getX(), p.getY(), p.getZ(), p.getDeltaMovement().x, p.getDeltaMovement().z, p.getYRot(), p.isSprinting() ? "S" : "", shadow));
        drift = Math.max(drift, off);
        if (off > 0.08 && p.onGround() && !runner.airborne()) { // reality left the plan before the jump: stop, work it out again from a standstill
            AutowalkClient.debugLine("parkour: not where the plan said before the jump, stopping");
            again = true;
            phase = Phase.SETTLE;
            ticks = 0;
            still = 0;
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            return;
        }
        var v = p.getDeltaMovement();
        var k = runner.next(p.onGround(), p.onClimbable(), Math.hypot(v.x, v.z));
        if (k == null) { // landed: straight into the next jump if it is ready and reality is where the simulation said (no idle tick, momentum kept)
            var next = nextFuture != null && nextFuture.isDone() ? nextFuture.getNow(null) : null;
            if (next != null && predicted != null && matches(fromPlayer(p), predicted) && JumpAssist.calm(p)) {
                made++;
                AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: jump made, straight on (%d ticks, drift %.3f)", ticks, drift));
                shapes = nextShapes;
                startRun(p, next);
                k = runner.next(p.onGround(), p.onClimbable(), Math.hypot(v.x, v.z));
            }
            if (k == null) {
                var now = fromPlayer(p);
                AutowalkClient.debugLine(nextFuture == null ? "parkour: no next jump being worked out"
                        : !nextFuture.isDone() ? "parkour: next jump not ready on landing"
                        : next == null ? "parkour: no next jump from the landing"
                        : String.format(java.util.Locale.ROOT, "parkour: landed off the prediction by %.4f,%.4f,%.4f v%.4f,%.4f %s/%s yaw %.3f/%.3f",
                                now.x - predicted.x, now.y - predicted.y, now.z - predicted.z, now.vx - predicted.vx, now.vz - predicted.vz, now.onGround, predicted.onGround, now.yaw, predicted.yaw));
                k = new MovePlanner.Keys(0, 0, false, false);
            }
        }
        in.forwardImpulse = k.forward();
        in.leftImpulse = k.strafe();
        in.jumping = k.jump();
        in.up = k.forward() > 0;
        in.down = k.forward() < 0;
        in.left = k.strafe() > 0;
        in.right = k.strafe() < 0;
        if (k.dyaw() != 0) p.setYRot(p.getYRot() + k.dyaw()); // the flick, in whole mouse counts (the simulation turned by exactly this)
        // the sprint key, as the simulation presses it (the sprint then starts by vanilla's own rules)
        if (k.sprint() && k.forward() >= 0.8f && !p.horizontalCollision && !p.isSprinting()) p.setSprinting(true);
        shadow.tick(shapes, k.forward(), k.strafe(), k.jump(), k.sprint(), p.getYRot());
    }

    private static double sq(double d) {
        return d * d;
    }
}
