package dev.joost.autowalk.core;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Turns (player state, goal) into per-tick {@link Controls}.
 * <ul>
 *   <li>Plans lazily: with the goal beyond the known world it walks a partial path to the closest known point and
 *       extends it as terrain streams in (while still walking).</li>
 *   <li>Planning runs on the supplied {@link Executor}; the game thread never blocks. The default executor is
 *       synchronous, which keeps tests deterministic.</li>
 *   <li>Steers like a person: pure-pursuit toward the furthest clear point ahead (cuts corners), turns at a limited
 *       rate, sprints on solid straight ground, walks on ice.</li>
 *   <li>Remembers dead ends and goes exploring frontiers instead of retrying them.</li>
 * </ul>
 */
public final class Navigator {
    public static final int DEFAULT_MAX_NODES = 25000;

    public enum Status { RUNNING, ARRIVED, FAILED }

    private enum Kind { INITIAL, EXTEND, REPLAN }

    private record Pending(CompletableFuture<Pathfinder.Result> future, Kind kind) {}

    private static final int STUCK_WINDOW = 25;
    private static final double STUCK_MOVE = 0.15;
    private static final int MAX_STUCK_STRIKES = 4;
    /** Start extending a partial path when this few nodes remain (planning takes a while; keep walking meanwhile). */
    private static final int LOOKAHEAD = 40;
    private static final int REPLAN_INTERVAL = 10;
    private static final double PROGRESS = 1.0;
    private static final int DEAD_END_IDLE = 40;
    private static final int MAX_TABU_ROUNDS = 7;
    /** A dead end this close to the goal counts as arriving (the goal itself may be water, a cliff top, inside a tree...). */
    private static final double NEAR_ENOUGH = 8.0;

    private final Pos goal;
    private final int goalRadius;
    private final Pathfinder pathfinder;
    private final Executor executor;

    private List<Pos> path = List.of();
    private int[] reach = new int[0];
    private boolean[] careful = new boolean[0];
    private int index;
    private boolean pathComplete;
    private Pending pending;
    private PlayerState last;
    private Status status = Status.RUNNING;
    private String failReason = "";
    private int replans;
    private int stuckStrikes;
    private final Set<Long> tabu = new HashSet<>();
    private int tabuRounds;
    private int idleAtEnd;
    private double bestEndH = Double.MAX_VALUE;
    private double closestEver = Double.MAX_VALUE;
    private final TurnSmoother smoother = new TurnSmoother();
    private float heading;
    private boolean headingInit;
    private int tickCount;
    private final java.util.ArrayList<String> events = new java.util.ArrayList<>();
    private int ticksSincePlan;
    private volatile long maxPlanNanos;
    private double windowX = Double.NaN;
    private double windowZ;
    private int windowTicks;

    public Navigator(WorldView world, Pos goal, int goalRadius, int maxNodes) {
        this(world, goal, goalRadius, maxNodes, Runnable::run);
    }

    public Navigator(WorldView world, Pos goal, int goalRadius, int maxNodes, Executor executor) {
        this.goal = goal;
        this.goalRadius = goalRadius;
        this.pathfinder = new Pathfinder(world, maxNodes);
        this.executor = executor;
    }

    public Status status() { return status; }
    public String failReason() { return failReason; }
    public List<Pos> path() { return path; }
    public int replans() { return replans; }
    public double maxPlanMillis() { return maxPlanNanos / 1e6; }
    /** Human-readable history (replans, extensions, dead ends...) for diagnosing a failed walk. */
    public List<String> events() { return events; }
    public double bestApproach() { return closestEver; }
    public int pathLength() { return path.size(); }
    public int pathIndex() { return index; }
    public boolean pathIsComplete() { return pathComplete; }

    /** Where we think we are on the path: the next few nodes, for diagnostics. */
    public String pathAhead() {
        if (path.isEmpty()) return "[]";
        return path.subList(Math.max(0, index - 1), Math.min(path.size(), index + 5)).toString() + " idx=" + index + "/" + path.size();
    }

    private void log(String what) {
        if (events.size() < 5000) {
            String at = last == null ? "" : String.format(" @%.0f,%.0f,%.0f", last.x(), last.y(), last.z());
            events.add("t" + tickCount + at + " " + what);
        }
    }

    private Controls idle(PlayerState s) {
        smoother.reset();
        return new Controls(headingInit ? heading : s.yaw(), false, false, false);
    }

    public Controls tick(PlayerState s) {
        if (status != Status.RUNNING) return idle(s);
        last = s;
        tickCount++;
        Pos feet = s.feetBlock();

        if (Math.abs(feet.x() - goal.x()) <= goalRadius && Math.abs(feet.z() - goal.z()) <= goalRadius
                && (goal.isAnyY() || Math.abs(feet.y() - goal.y()) <= 1)) {
            status = Status.ARRIVED;
            return idle(s);
        }

        poll();
        if (status != Status.RUNNING) return idle(s);
        if (path.isEmpty()) {
            if (pending == null) request(Kind.INITIAL, feet);
            poll();
            if (path.isEmpty() || status != Status.RUNNING) return idle(s);
        }

        ticksSincePlan++;
        trackStuck(s);
        if (status != Status.RUNNING) return idle(s);
        advance(s);

        boolean atPartialEnd = !pathComplete && index >= path.size() - 1;
        idleAtEnd = atPartialEnd ? idleAtEnd + 1 : 0;

        if (pending == null && !pathComplete && supported(s) && ticksSincePlan >= REPLAN_INTERVAL
                && path.size() - index <= LOOKAHEAD) {
            request(Kind.EXTEND, feet);
        }
        if (offPath(s)) {
            if (pending == null) startReplan(feet, "off path");
            else if (pending.kind() == Kind.REPLAN) return idle(s);
            poll();
            if (status != Status.RUNNING) return idle(s);
        }
        if (path.isEmpty()) return idle(s);
        return steer(s, feet);
    }

    // ---- steering -------------------------------------------------------------------------------------------

    private Controls steer(PlayerState s, Pos feet) {
        Pos node = path.get(index);
        // Aim at the node itself (we must hit its cell, e.g. to line up with a step); take the carrot further ahead only
        // across a verified straight cut, or once we are standing on the node.
        int r = Math.min(reach[index], path.size() - 1);
        boolean onNode = Math.hypot(node.centerX() - s.x(), node.centerZ() - s.z()) < 0.6;
        int lookIdx = r > index + 1 ? r : (onNode ? Math.min(index + 1, path.size() - 1) : index);
        // The corner-cut segment was verified from node to node, not from wherever we happen to be: only trust it
        // while we are actually on it; otherwise rejoin the path at the next node.
        if (lookIdx > index + 1 && distanceToSegment(s, path.get(index), path.get(lookIdx)) > 0.6) lookIdx = Math.min(index + 1, path.size() - 1);
        Pos look = path.get(lookIdx);

        double dx = look.centerX() - s.x();
        double dz = look.centerZ() - s.z();
        float desired = (float) Math.toDegrees(Math.atan2(-dx, dz));
        if (!headingInit) {
            heading = desired;
            headingInit = true;
        }

        boolean tight = false;
        for (int i = Math.max(0, index - 1); i <= Math.min(careful.length - 1, index + 3); i++) tight |= careful[i];

        // The travel heading eases toward the desired one (open ground) or snaps crisply (ledges, bridges, ice).
        heading = smoother.next(heading, desired, tight);
        float headingErr = TurnSmoother.wrap(desired - heading);
        boolean forward = Math.hypot(dx, dz) > 0.12 && Math.abs(headingErr) < (tight ? 12 : 80);

        // Vanilla only sprints with a forward input component, so sprint needs the view to be roughly ahead of us.
        // (Whatever the view is doing is the camera's business; we merely notice.)
        boolean viewAhead = Math.abs(TurnSmoother.wrap(heading - s.yaw())) < 80;

        boolean farFromEnd = path.size() - 1 - index > 4 || pathComplete && path.size() - 1 - index > 1;
        boolean straight = Math.abs(headingErr) < 25;
        boolean sprint = forward && straight && farFromEnd && !tight && viewAhead;

        boolean jump = s.inWater(); // swimming: hold jump to stay on the surface and to climb out
        if (s.onGround()) {
            double thr = sprint ? 1.25 : 1.1;
            for (int i = index; i <= Math.min(index + 1, path.size() - 1); i++) {
                Pos n = path.get(i);
                if (n.y() > feet.y() && Math.hypot(n.centerX() - s.x(), n.centerZ() - s.z()) < thr) jump = true;
            }
        }
        return new Controls(heading, forward, jump, sprint);
    }

    private static double distanceToSegment(PlayerState s, Pos a, Pos b) {
        double ax = a.centerX(), az = a.centerZ(), bx = b.centerX(), bz = b.centerZ();
        double vx = bx - ax, vz = bz - az, len2 = vx * vx + vz * vz;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((s.x() - ax) * vx + (s.z() - az) * vz) / len2));
        return Math.hypot(s.x() - (ax + t * vx), s.z() - (az + t * vz));
    }

    /** Track progress as the nearest node in a short forward window (we cut corners, so we are rarely *on* a node). */
    private void advance(PlayerState s) {
        int hi = Math.min(path.size() - 1, index + 12);
        double best = Double.MAX_VALUE;
        int bi = index;
        for (int i = index; i <= hi; i++) {
            Pos n = path.get(i);
            double d = Math.hypot(n.centerX() - s.x(), n.centerZ() - s.z()) + 2 * Math.abs(n.y() - s.y());
            if (d <= best) {
                best = d;
                bi = i;
            }
            if (n.y() > s.y() + 0.5) break; // a step up still lies ahead: never skip past it
        }
        index = bi;
        while (index < path.size() - 1) { // standing on it: it's done
            Pos n = path.get(index);
            if (Math.hypot(n.centerX() - s.x(), n.centerZ() - s.z()) < 0.4 && Math.abs(n.y() - s.y()) < 1.2) index++;
            else break;
        }
    }

    /** Standing or floating: i.e. not mid-jump or mid-fall, so position-based checks are meaningful. */
    private static boolean supported(PlayerState s) {
        return s.onGround() || s.inWater();
    }

    private boolean offPath(PlayerState s) {
        Pos target = path.get(index);
        return Math.hypot(target.centerX() - s.x(), target.centerZ() - s.z()) > 4.5 && supported(s);
    }

    private void trackStuck(PlayerState s) {
        if (Double.isNaN(windowX)) {
            windowX = s.x();
            windowZ = s.z();
        }
        windowTicks++;
        if (windowTicks >= STUCK_WINDOW) {
            double moved = Math.hypot(s.x() - windowX, s.z() - windowZ);
            windowX = s.x();
            windowZ = s.z();
            windowTicks = 0;
            boolean idleAtPartialEnd = !pathComplete && index >= path.size() - 1;
            if (moved < STUCK_MOVE && supported(s) && !idleAtPartialEnd && pending == null) {
                startReplan(s.feetBlock(), "stuck");
            }
        }
    }

    // ---- planning (async) -----------------------------------------------------------------------------------

    private void request(Kind kind, Pos feet) {
        Set<Long> tabuSnapshot = Set.copyOf(tabu);
        boolean frontier = !tabuSnapshot.isEmpty();
        CompletableFuture<Pathfinder.Result> f = CompletableFuture.supplyAsync(() -> {
            long t0 = System.nanoTime();
            Pathfinder.Result r = pathfinder.find(feet, goal, goalRadius, tabuSnapshot::contains, frontier);
            maxPlanNanos = Math.max(maxPlanNanos, System.nanoTime() - t0);
            return r;
        }, executor);
        pending = new Pending(f, kind);
    }

    private void startReplan(Pos feet, String why) {
        replans++;
        log("replan: " + why + " (strike " + (stuckStrikes + 1) + ")");
        if (++stuckStrikes > MAX_STUCK_STRIKES) {
            fail("gave up after " + MAX_STUCK_STRIKES + " replans (" + why + ")");
            return;
        }
        request(Kind.REPLAN, feet);
    }

    private void poll() {
        if (pending == null || !pending.future().isDone()) return;
        Pending p = pending;
        pending = null;
        Pathfinder.Result r;
        try {
            r = p.future().join();
        } catch (RuntimeException e) {
            fail("planner error: " + e.getCause());
            return;
        }
        switch (p.kind()) {
            case INITIAL -> {
                if (r.path().size() < 2) {
                    fail("no path (expanded " + r.expanded() + ")");
                    return;
                }
                adopt(r);
                if (!r.complete()) {
                    bestEndH = endH(r);
                    closestEver = Math.min(closestEver, bestEndH);
                }
            }
            case REPLAN -> {
                if (r.path().size() < 2) fail("no path after replan");
                else adopt(r);
            }
            case EXTEND -> onExtended(r);
        }
    }

    private void adopt(Pathfinder.Result r) {
        int swimNodes = 0, carefulNodes = 0;
        for (boolean b : r.careful()) if (b) carefulNodes++;
        log(String.format("plan: %d nodes (%s), %d searched, %d careful%s", r.path().size(), r.complete() ? "complete" : "partial",
                r.expanded(), carefulNodes, r.path().isEmpty() ? "" : ", ends at " + r.path().get(r.path().size() - 1)));
        path = r.path();
        reach = r.reach();
        careful = r.careful();
        pathComplete = r.complete();
        ticksSincePlan = 0;
        idleAtEnd = 0;
        index = 1;
        if (last != null) { // the plan started where we were a moment ago; resume from the nearest node
            double best = Double.MAX_VALUE;
            for (int i = 0; i < Math.min(path.size(), 80); i++) {
                Pos n = path.get(i);
                double d = Math.hypot(n.centerX() - last.x(), n.centerZ() - last.z()) + 2 * Math.abs(n.y() - last.y());
                if (d < best) {
                    best = d;
                    index = i;
                }
            }
            if (index == 0 && path.size() > 1) index = 1;
        }
    }

    private double endH(Pathfinder.Result r) {
        return r.path().size() >= 2 ? Pathfinder.heuristic(r.path().get(r.path().size() - 1), goal) : Double.MAX_VALUE;
    }

    /** The partial path was nearly used up and more world may be known now: see what the new search found. */
    private void onExtended(Pathfinder.Result r) {
        replans++;
        if (r.complete()) {
            adopt(r);
            return;
        }
        if (!tabu.isEmpty() && r.path().size() < 2) { // frontier-only search found nothing: every lead is exhausted
            fail(String.format("nothing left to explore; closest approach %.0f blocks from goal", closestEver));
            return;
        }
        double h = endH(r);
        Pos curEnd = path.get(path.size() - 1);
        boolean exploring = !tabu.isEmpty() && r.path().size() >= 2 && !r.path().get(r.path().size() - 1).equals(curEnd);
        if (h < bestEndH - PROGRESS || exploring) {
            log(String.format("%s to %s (h=%.0f)", exploring ? "explore" : "extend", r.path().get(r.path().size() - 1), h));
            bestEndH = h;
            closestEver = Math.min(closestEver, h);
            if (!exploring) stuckStrikes = 0;
            adopt(r);
            return;
        }
        ticksSincePlan = 0;
        if (idleAtEnd < DEAD_END_IDLE) return; // still walking to (or waiting at) the frontier; chunks may be on their way

        double gap = Math.hypot(curEnd.x() - goal.x(), curEnd.z() - goal.z());
        if (gap <= NEAR_ENOUGH) { // as close as the ground allows
            failReason = String.format("close enough: %.0f blocks from an unreachable goal", gap);
            log("ARRIVED (" + failReason + ")");
            status = Status.ARRIVED;
            return;
        }
        // Stood at the end of the path long enough: this region leads nowhere. Remember it, look elsewhere.
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                tabu.add(Pathfinder.cellKey(curEnd.x() + dx * 8, curEnd.z() + dz * 8));
        if (++tabuRounds > MAX_TABU_ROUNDS) {
            fail(String.format("explored %d dead ends; closest approach %.0f blocks from goal", tabuRounds - 1, closestEver));
            return;
        }
        log("dead end #" + tabuRounds + " at " + curEnd + "; exploring frontiers");
        idleAtEnd = 0;
        bestEndH = Double.MAX_VALUE; // whatever frontier we pick next is the new baseline
        request(Kind.EXTEND, last != null ? last.feetBlock() : curEnd);
    }

    private void fail(String reason) {
        log("FAILED: " + reason);
        status = Status.FAILED;
        failReason = reason;
    }
}
