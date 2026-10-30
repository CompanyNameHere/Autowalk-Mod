package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Advanced parkour, planned by trying it: from the walker's exact state, simulate ({@link BodySim}, the real collision boxes) key scripts a player
 * would use (back up for a run-up, run, jump at the lip, let go of forward at a chosen tick, climb a ladder with chosen keys, brake on landing)
 * toward landings found in the blocks around (a fence post's top, a slab, a ladder wall's top...), and keep one that lands, still lands when the
 * aim and the start are a little off, and costs no health. The walker then plays the script tick for tick ({@link Runner}) with the view held still.
 * MC-free, unit-tested.
 */
public final class MovePlanner {
    private MovePlanner() {}

    /** A place to land: the top (height {@code top}) of block (bx, by, bz)'s collision, aimed at (cx, cz). */
    public record Target(int bx, int by, int bz, double top, double cx, double cz) {}

    /**
     * Keys over time, from the walker's state: first {@code turnTicks} ticks turning the view by {@code turnCounts} mouse counts (no keys: a
     * flick, the run then starts in the new direction), {@code back} ticks of S (room for a run-up), {@code still} ticks still, {@code run} ticks of W (+ sprint),
     * then W + jump; in the air forward held until tick {@code release} after the jump (0 = all the way); on a ladder {@code climb} keys
     * (0 W, 1 W+A, 2 W+D, 3 A, 4 D, 5 S+A, 6 S+D) with jump held, the same keys on over its top; on landing S for up to 4 ticks if {@code brake}.
     * A neo (round the end of a wall in the air): {@code strafeIn} +1 (A) or -1 (D) is the side back toward the landing; in the air the other
     * strafe key is held while the air tick is under {@code outUntil} (out past the wall's face), then none, then {@code strafeIn} from tick
     * {@code inFrom} until the landing (0 = no strafing). Before the back-step, {@code side} ticks of A (+) or D (-): a neo's step to the
     * edge of the strip it runs along (planned, so exact: walking to a spot stopped within 0.2 and a neo needs nearer than that).
     */
    public record Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake, int turnTicks, int turnCounts, int strafeIn, int outUntil,
            int inFrom, int side) {
        public Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake, int turnTicks, int turnCounts, int strafeIn, int outUntil,
                int inFrom) {
            this(back, still, run, sprint, release, climb, brake, turnTicks, turnCounts, strafeIn, outUntil, inFrom, 0);
        }

        public Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake) {
            this(back, still, run, sprint, release, climb, brake, 0, 0);
        }

        public Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake, int turnTicks, int turnCounts) {
            this(back, still, run, sprint, release, climb, brake, turnTicks, turnCounts, 0, 0, 0, 0);
        }

        /** The same with braking on landing or not. */
        Script braking(boolean b) {
            return new Script(back, still, run, sprint, release, climb, b, turnTicks, turnCounts, strafeIn, outUntil, inFrom, side);
        }

        /** The strafe key in air tick {@code airT} (the jump is tick 1). */
        float strafeAt(int airT) {
            return strafeIn == 0 ? 0 : airT < outUntil ? -strafeIn : airT >= inFrom ? strafeIn : 0;
        }
    }

    /** Degrees one mouse count turns the view (vanilla: (sensitivity * 0.6 + 0.2)^3 * 8 * 0.15; 0.15 at the default sensitivity). */
    public static volatile double turnStep = 0.15;
    /** The fastest flick: degrees a tick (600 a second, a parkour player's snap). */
    static final double TURN_RATE = Double.parseDouble(System.getProperty("autowalk.parkour.turnrate", "30"));

    /** -Dautowalk.parkour.humanturn=false: the old flick at TURN_RATE a tick (A/B); otherwise a hand's flick ({@link Flick}: 90 deg ~0.4 s). */
    static final boolean HUMAN_TURN = !"false".equals(System.getProperty("autowalk.parkour.humanturn"));

    /** Ticks a script's turn by {@code counts} mouse counts takes. */
    static int turnTicks(int counts) {
        if (counts == 0) return 0;
        double deg = Math.abs(counts * turnStep);
        return HUMAN_TURN ? Flick.ticks(deg) : (int) Math.ceil(deg / TURN_RATE);
    }

    /** Mouse counts of tick {@code i} of an {@code n}-tick turn by {@code counts} (spread evenly, whole counts). */
    static int countsAt(int counts, int n, int i) {
        return Math.round((float) counts * (i + 1) / n) - Math.round((float) counts * i / n);
    }

    /** A plan: the script, the view's yaw after its turn, where it lands, how many ticks it takes. */
    public record Plan(Script script, float yaw, Target target, int ticks) {}

    /** Keys for one tick. */
    public record Keys(float forward, float strafe, boolean jump, boolean sprint, float dyaw) {
        public Keys(float forward, float strafe, boolean jump, boolean sprint) {
            this(forward, strafe, jump, sprint, 0);
        }
    }

    // (S+A / S+D: a ladder entered from its side, the run's momentum taken off while pressing into the wall)
    private static final float[][] CLIMB_KEYS = {{1, 0}, {1, 1}, {1, -1}, {0, 1}, {0, -1}, {-1, 1}, {-1, -1}};

    /** Plays a script: the same code drives the simulation and the real player, so both press the same keys at the same moments. */
    public static final class Runner {
        private enum Phase { TURN, SIDE, BACK, WAIT, RUN, AIR, CLIMB, TOP, LAND, DONE }

        private final Script s;
        private Phase phase = Phase.TURN;
        /** The search stops at the landing to try it with and without braking: then next() gives null there. */
        private boolean holdAtLanding;
        private int t, airT, topT, landT;

        public Runner(Script s) {
            this.s = s;
        }

        private Runner(Runner o, Script s) {
            this.s = s;
            phase = o.phase;
            t = o.t;
            airT = o.airT;
            topT = o.topT;
            landT = o.landT;
        }

        /** A runner whose back-step, wait and run are done: its next keys are the jump. */
        static Runner atJump(Script s) {
            Runner r = new Runner(s);
            r.phase = Phase.RUN;
            r.t = s.run();
            r.holdAtLanding = true;
            return r;
        }

        /** This runner's progress with a script that differs only in what comes later (the search branches here). */
        Runner with(Script later) {
            return new Runner(this, later);
        }

        /** Came down: what follows is the landing (brake or not). */
        boolean landing() {
            return phase == Phase.LAND;
        }



        public boolean done() {
            return phase == Phase.DONE;
        }

        /** The last keys were a tick of the turn (the view may move any way meanwhile: only where it ends up counts). */
        public boolean turning() {
            return phase == Phase.TURN;
        }

        public boolean airborne() {
            return phase == Phase.AIR || phase == Phase.CLIMB || phase == Phase.TOP;
        }

        /** The keys for this tick, given the state before it (on the ground, in a climbable block, horizontal speed); null once done. */
        public Keys next(boolean onGround, boolean climbing, double speed) {
            while (true) {
                switch (phase) {
                    case TURN -> {
                        if (t < s.turnTicks()) {
                            int c = countsAt(s.turnCounts(), s.turnTicks(), t++);
                            return new Keys(0, 0, false, false, (float) (c * turnStep));
                        }
                        phase = Phase.SIDE;
                        t = 0;
                    }
                    case SIDE -> {
                        if (t < Math.abs(s.side())) {
                            t++;
                            return new Keys(0, Math.signum(s.side()), false, false);
                        }
                        phase = Phase.BACK;
                        t = 0;
                    }
                    case BACK -> {
                        if (t < s.back()) {
                            t++;
                            return new Keys(-1, 0, false, false);
                        }
                        phase = Phase.WAIT;
                        t = 0;
                    }
                    case WAIT -> {
                        if (t < s.still()) {
                            t++;
                            return new Keys(0, 0, false, false);
                        }
                        phase = Phase.RUN;
                        t = 0;
                    }
                    case RUN -> {
                        if (t < s.run()) {
                            t++;
                            return new Keys(1, 0, false, s.sprint());
                        }
                        phase = Phase.AIR;
                        airT = 1;
                        return new Keys(1, 0, true, s.sprint()); // the jump
                    }
                    case AIR -> {
                        if (climbing) {
                            phase = Phase.CLIMB;
                            continue;
                        }
                        if (onGround && airT > 2) {
                            phase = Phase.LAND;
                            landT = 0;
                            continue;
                        }
                        airT++;
                        boolean held = s.release() == 0 || airT < s.release();
                        return new Keys(held ? 1 : 0, s.strafeAt(airT), false, held && s.sprint());
                    }
                    case CLIMB -> {
                        if (!climbing) {
                            phase = Phase.TOP;
                            topT = 0;
                            continue;
                        }
                        float[] k = CLIMB_KEYS[s.climb()];
                        return new Keys(k[0], k[1], true, false);
                    }
                    case TOP -> {
                        if (onGround) {
                            phase = Phase.LAND;
                            landT = 0;
                            continue;
                        }
                        if (climbing) {
                            phase = Phase.CLIMB;
                            continue;
                        }
                        if (++topT > 15) {
                            phase = Phase.LAND;
                            continue;
                        }
                        float[] k = CLIMB_KEYS[s.climb()];
                        return new Keys(k[0], k[1], false, false);
                    }
                    case LAND -> {
                        if (holdAtLanding) return null;
                        if (s.brake() && landT < 4 && speed > 0.03) {
                            landT++;
                            return new Keys(-1, 0, false, false);
                        }
                        phase = Phase.DONE;
                    }
                    case DONE -> {
                        return null; // nothing more: the next script (or the path-finder) presses this tick's keys
                    }
                }
            }
        }
    }

    /** Health a fall costs, by vanilla's fall distance at the landing ({@link BodySim#landedFall}): ceil(fall - 3). */
    static int fallDamage(double fall) {
        return fall <= 3 ? 0 : (int) Math.ceil(fall - 3 - 1e-9);
    }

    /** A standing body at (x, y, z) overlaps nothing (a spot beside a pillar 0.25 off a block's centre does: the body is 0.6 wide). */
    public static boolean fits(BodySim.World w, double x, double y, double z) {
        double[] body = {x - BodySim.HALF, y + 1e-6, z - BodySim.HALF, x + BodySim.HALF, y + BodySim.HEIGHT, z + BodySim.HALF};
        List<double[]> around = new ArrayList<>();
        BodySim.collect(w, body, around);
        for (double[] o : around)
            if (o[3] > body[0] + 1e-7 && o[0] < body[3] - 1e-7 && o[4] > body[1] + 1e-7 && o[1] < body[4] - 1e-7 && o[5] > body[2] + 1e-7 && o[2] < body[5] - 1e-7) return false;
        return true;
    }

    /** Places to land within {@code radius} blocks, from {@code down} below to {@code up} above the feet: box tops a standing body fits on. */
    public static List<Target> targets(BodySim.World w, BodySim from, int radius, int down, int up) {
        List<Target> out = new ArrayList<>();
        int fx = (int) Math.floor(from.x), fy = (int) Math.floor(from.y + 1e-6), fz = (int) Math.floor(from.z);
        List<double[]> boxes = new ArrayList<>(), around = new ArrayList<>();
        for (int x = fx - radius; x <= fx + radius; x++)
            for (int z = fz - radius; z <= fz + radius; z++)
                for (int y = fy - down - 1; y <= fy + up; y++) {
                    boxes.clear();
                    w.boxes(x, y, z, boxes);
                    for (double[] b : boxes) {
                        double top = b[4];
                        if (top < from.y - down - 1e-6 || top > from.y + up + 1e-6) continue;
                        double cx = (b[0] + b[3]) / 2, cz = (b[2] + b[5]) / 2;
                        double[] body = {cx - BodySim.HALF, top + 1e-6, cz - BodySim.HALF, cx + BodySim.HALF, top + BodySim.HEIGHT, cz + BodySim.HALF};
                        BodySim.collect(w, body, around);
                        boolean fits = true;
                        for (double[] o : around)
                            if (o[3] > body[0] + 1e-7 && o[0] < body[3] - 1e-7 && o[4] > body[1] + 1e-7 && o[1] < body[4] - 1e-7 && o[5] > body[2] + 1e-7 && o[2] < body[5] - 1e-7) {
                                fits = false;
                                break;
                            }
                        // (feet in water: a river bed; the simulation does not swim, the real walker splashed in and it counted as a miss)
                        // (both blocks: mud or a slab under water has its top inside its own block, the water is in the next)
                        int feet = (int) Math.floor(top + 1e-6);
                        if (fits && !w.liquid(x, feet, z) && !w.liquid(x, feet + 1, z)) out.add(new Target(x, y, z, top, cx, cz));
                    }
                }
        return out;
    }

    /** Where a script ends: the body after it (and 8 still ticks more), the ticks it took, the worst fall, whether it touched something that hurts. */
    record Outcome(BodySim end, int ticks, double fall, boolean hurt) {}

    /** Simulate {@code script} from {@code start} with the view at {@code yaw} (up to {@code maxTicks}). */
    static Outcome run(BodySim.World w, BodySim start, Script script, float yaw, int maxTicks, double floor) {
        BodySim b = start.copy();
        Runner r = new Runner(script);
        double fall = 0;
        boolean hurt = false;
        int t = 0;
        for (; t < maxTicks && !r.done(); t++) {
            double sp = Math.hypot(b.vx, b.vz);
            Keys k = r.next(b.onGround, b.climbing(w), sp);
            if (k == null) break;
            yaw += k.dyaw();
            b.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
            if (b.onGround) fall = Math.max(fall, b.landedFall);
            if (w.hurts(b)) hurt = true;
            if (b.y < floor) break; // fallen past the landing: a miss
        }
        for (int i = 0; i < 8; i++) {
            b.tick(w, 0, 0, false, false, yaw);
            if (w.hurts(b)) hurt = true;
        }
        return new Outcome(b, t, fall, hurt);
    }

    static boolean landsOn(Outcome o, Target g) {
        BodySim b = o.end();
        return b.onGround && !o.hurt() && fallDamage(o.fall()) == 0 && Math.abs(b.y - g.top()) < 1e-4
                && b.x > g.bx() - BodySim.HALF && b.x < g.bx() + 1 + BodySim.HALF && b.z > g.bz() - BodySim.HALF && b.z < g.bz() + 1 + BodySim.HALF;
    }

    static final int[] BACKS = {0, 4, 7}, RELEASES = {0, 2, 3, 4, 5, 6, 7, 8, 10};
    private static final int[] COARSE_BACKS = {0, 4}, COARSE_RELEASES = {0};
    static final int MAX_RUN = 12, MAX_TICKS = 90;
    /** The shortest flight: a jump up a block lands ~7 ticks after take-off. */
    private static final int MIN_FLIGHT = 6;
    /** Run-ups across a whole pad (a shortcut's run of jumps: 5x5 pads joined by walkways), about 5 blocks. */
    public static final int LONG_RUN = 20;
    /** Below this under the feet a jump always hurts (its arc adds ~0.7 to the drop; down 2 is free, down 2.5 is not): not a landing without a ladder. */
    public static final double MAX_FREE_DROP = 2.25;

    /** Ticks a block of distance still to go is worth when choosing between landings (a sprint covers ~3.6 blocks a jump of ~12 ticks). */
    static final double TICKS_PER_BLOCK = Double.parseDouble(System.getProperty("autowalk.parkour.tpb", "5"));

    /**
     * The quickest plan from {@code start} (its exact state, the view at {@code start.yaw}) onto one of {@code targets}, toward (gx, gz): for each target
     * its yaw (and a few degrees either side, and the view's own yaw if that is near: no turn), the fastest robust script ({@link #robust});
     * between targets the one with the least ticks + {@link #TICKS_PER_BLOCK} per block it leaves to the goal. {@code budgetNanos} caps the work.
     */
    public static Plan plan(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz) {
        return plan(w, start, targets, ladderNear, budgetNanos, gx, gz, MAX_RUN);
    }

    /** {@code maxRun}: the longest run-up tried, in ticks. */
    public static Plan plan(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz, int maxRun) {
        return plan(w, start, targets, ladderNear, budgetNanos, gx, gz, maxRun, true);
    }

    /**
     * As the walker plans: straight jumps with run-ups across a whole pad first; neos only if nothing lands straight. {@code standstill}: the
     * walker stands waiting for it (each 50 ms is a tick lost), so the search stops 100 ms after its first find (a course-1 start plan with
     * the long run-ups took ~1 s under load, for a jump no quicker than the first one found).
     */
    public static Plan planInSteps(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz, boolean standstill) {
        long deadline = System.nanoTime() + budgetNanos;
        // with a landing walled off, part of the budget is kept for the neo pass (a spot check of 150 ms spent it all on straight jumps)
        boolean walled = false;
        if (!ladderNear)
            for (Target t : targets)
                if (walled = blocked(w, start, t)) break;
        long straight = walled ? budgetNanos - Math.min(NEO_BUDGET, budgetNanos / 2) : budgetNanos;
        Plan p = plan(w, start, targets, ladderNear, straight, gx, gz, LONG_RUN, false, standstill ? SETTLE_NANOS : 0);
        if (p != null || !walled || System.nanoTime() > deadline) return p;
        return neos(w, start, targets, deadline, gx, gz);
    }

    /** After a first find from a standstill, this much more search (see {@link #planInSteps}). */
    static final long SETTLE_NANOS = 100_000_000L;

    public static Plan plan(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz, int maxRun, boolean neo) {
        return plan(w, start, targets, ladderNear, budgetNanos, gx, gz, maxRun, neo, 0);
    }

    /** {@code neo}: round a wall in the air where nothing straight lands ({@link #searchNeo}); {@code settleNanos} > 0: stop that long after a first find. */
    public static Plan plan(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz, int maxRun, boolean neo,
            long settleNanos) {
        long deadline = System.nanoTime() + budgetNanos;
        // aims: at the target, and (ladders) at each climbable block within 6 blocks of it: a ladder on a pillar's side is run at along the wall
        List<int[]> ladders = new ArrayList<>();
        if (ladderNear) {
            int sx = (int) Math.floor(start.x), sy = (int) Math.floor(start.y), sz = (int) Math.floor(start.z);
            for (int x = sx - 7; x <= sx + 7; x++)
                for (int z = sz - 7; z <= sz + 7; z++)
                    for (int y = sy - 2; y <= sy + 2; y++)
                        if (w.climbable(x, y, z)) {
                            ladders.add(new int[] {x, z});
                            break;
                        }
        }
        Plan best = null;
        double bestScore = Double.MAX_VALUE;
        long foundAt = 0;
        List<Target> walled = new ArrayList<>(); // nothing straight at them, something in the way: neo candidates
        for (Target g : targets) {
            double rest = TICKS_PER_BLOCK * Math.hypot(gx - g.cx(), gz - g.cz());
            if (best != null && rest >= bestScore) continue; // even a 0-tick jump there would not beat it
            List<Float> aims = new ArrayList<>();
            float toward = (float) Math.toDegrees(Math.atan2(-(g.cx() - start.x), g.cz() - start.z));
            for (float d : new float[] {0, 3, -3, 7, -7}) aims.add(toward + d);
            for (int[] l : ladders)
                if (Math.hypot(l[0] + 0.5 - g.cx(), l[1] + 0.5 - g.cz()) < 6) {
                    float at = (float) Math.toDegrees(Math.atan2(-(l[0] + 0.5 - start.x), l[1] + 0.5 - start.z));
                    for (float d : new float[] {0, 3, -3, 7, -7}) aims.add(at + d);
                }
            if (Math.abs(wrap(start.yaw - toward)) < 25) aims.add(0, start.yaw); // straight on as the view already points: no turn at all
            if (best != null && settleNanos > 0 && System.nanoTime() > foundAt + settleNanos) return best;
            int cap = best == null ? MAX_TICKS : (int) Math.min(MAX_TICKS, Math.ceil(bestScore - rest));
            // each landing gets 200 ms at most: out of reach, one ate the whole budget and the reachable ones after it were never tried
            long own = Math.min(deadline, System.nanoTime() + 200_000_000L);
            boolean found = false;
            for (float yaw : aims) {
                if (System.nanoTime() > own) break;
                Plan p = search(w, start, List.of(g), yaw, ladderNear, settleNanos > 0 && best != null ? Math.min(own, foundAt + settleNanos) : own, cap, BACKS, RELEASES, maxRun);
                if (p != null && p.ticks() + rest < bestScore) {
                    if (best == null) foundAt = System.nanoTime();
                    best = p;
                    bestScore = p.ticks() + rest;
                    cap = p.ticks();
                }
                found |= p != null;
                if (System.nanoTime() > deadline) return best;
            }
            if (neo && !found && !ladderNear && blocked(w, start, g)) walled.add(g);
        }
        if (best == null && !walled.isEmpty()) return neos(w, start, walled, deadline, gx, gz);
        return best;
    }

    /**
     * Nothing lands straight anywhere and walls stand in the way: round one in the air (a neo), trying the nearest few walled-off landings (the
     * far end of a strip behind a wall is the hardest; tried first, by the goal ordering, it used up the neo searches).
     */
    static Plan neos(BodySim.World w, BodySim start, List<Target> targets, long deadline, double gx, double gz) {
        List<Target> walled = new ArrayList<>();
        for (Target g : targets)
            if (blocked(w, start, g)) walled.add(g);
        walled.sort(java.util.Comparator.comparingDouble(g -> Math.hypot(g.cx() - start.x, g.cz() - start.z)));
        Plan best = null;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < Math.min(MAX_NEO_LANDINGS, walled.size()); i++) {
            Target g = walled.get(i);
            double rest = TICKS_PER_BLOCK * Math.hypot(gx - g.cx(), gz - g.cz());
            float toward = (float) Math.toDegrees(Math.atan2(-(g.cx() - start.x), g.cz() - start.z));
            long left = Math.max(1, (deadline - System.nanoTime()) / (Math.min(MAX_NEO_LANDINGS, walled.size()) - i)); // (a fair share each)
            Plan p = searchNeo(w, start, g, toward, Math.min(deadline, System.nanoTime() + Math.min(NEO_BUDGET, left)), MAX_TICKS, LONG_RUN);
            if (p != null && p.ticks() + rest < bestScore) {
                best = p;
                bestScore = p.ticks() + rest;
            }
            if (System.nanoTime() > deadline) break;
        }
        return best;
    }

    /** Neo searches per plan (each up to {@link #NEO_BUDGET}): only where no straight jump lands. */
    static final int MAX_NEO_LANDINGS = 3;
    static final long NEO_BUDGET = 400_000_000L;
    /** Aims off the straight line for a neo (degrees): out past the end of the wall, then strafing back in. */
    private static final float[] NEO_AIMS = {5, -5, 8, -8, 11, -11, 14, -14, 17, -17, 20, -20, 24, -24};
    /**
     * A neo needs 3 blocks or so of run-up: from the end of the strip, back up that far first (S walks ~0.2 a tick); on a 1x1 pad a short
     * step back to the right spot (landed 0.2 off its centre, every longer back-step walked off it).
     */
    private static final int[] NEO_BACKS = {0, 2, 4, 7, 12, 18};
    /** ...and a step to the strip's edge first (ticks of strafe toward the side it bows out to): ~0.5, ~1 block. */
    private static int[] NEO_SIDES = {0, 2, 4, 7};

    /** Tests: the neo search with no side step (from where the walker stands). */
    static synchronized Plan searchNeoWithoutSideStep(BodySim.World w, BodySim start, Target g) {
        int[] was = NEO_SIDES;
        NEO_SIDES = new int[] {0};
        try {
            float toward = (float) Math.toDegrees(Math.atan2(-(g.cx() - start.x), g.cz() - start.z));
            return searchNeo(w, start, g, toward, System.nanoTime() + 5_000_000_000L, MAX_TICKS, LONG_RUN);
        } finally {
            NEO_SIDES = was;
        }
    }

    /**
     * Something solid in the way of a body moving straight from {@code start} to the landing at the higher of the two heights (a wall or a
     * pillar between: a neo might go round it).
     */
    static boolean blocked(BodySim.World w, BodySim start, Target g) {
        double y = Math.max(start.y, g.top()) + 0.01, dx = g.cx() - start.x, dz = g.cz() - start.z, d = Math.hypot(dx, dz);
        List<double[]> around = new ArrayList<>();
        for (double t = 0.3; t < d - 0.3; t += 0.2) {
            double x = start.x + dx * t / d, z = start.z + dz * t / d;
            double[] body = {x - BodySim.HALF, y, z - BodySim.HALF, x + BodySim.HALF, y + BodySim.HEIGHT, z + BodySim.HALF};
            BodySim.collect(w, body, around);
            for (double[] o : around)
                if (o[3] > body[0] && o[0] < body[3] && o[4] > body[1] && o[1] < body[4] && o[5] > body[2] && o[2] < body[5]) return true;
        }
        return false;
    }

    /**
     * A neo: run straight at an aim a few degrees out past the wall's end, jump, strafe out for a tick or few, then back in to come down on
     * the landing. Flights that touch anything before they come down are dropped (sliding along the wall's face would be a guess about
     * vanilla's sprint rule for glancing collisions); a run that cannot reach the landing even without strafing skips its strafes.
     */
    static Plan searchNeo(BodySim.World w, BodySim start, Target g, float toward, long deadline, int maxTicks, int maxRun) {
        Plan best = null;
        int bestTicks = maxTicks;
        for (float d : NEO_AIMS) {
            float aim = toward + d;
            int in = d > 0 ? 1 : -1; // aimed out to the right (+): back in with A (left), and the other way round
            int counts = (int) Math.round(wrap(aim - start.yaw) / turnStep);
            int turnTicks = turnTicks(counts);
            float yaw = (float) (start.yaw + counts * turnStep);
            double floor = Math.min(start.y, g.top()) - 2.5;
            double ax = -Math.sin(Math.toRadians(yaw)), az = Math.cos(Math.toRadians(yaw));
            double near = (g.cx() - start.x) * ax + (g.cz() - start.z) * az - 0.8 * (Math.abs(ax) + Math.abs(az)) - 0.05;
            for (int sideTicks : NEO_SIDES)
            for (int back : NEO_BACKS) {
                int side = -in * sideTicks; // toward the side it bows out to (out = the other key from in)
                int still = back > 0 || side != 0 ? 3 : 0;
                BodySim b = start.copy();
                int t = 0;
                for (int i = 0; i < turnTicks; i++, t++) b.tick(w, 0, 0, false, false, yaw);
                boolean off = false;
                for (int i = 0; i < sideTicks; i++, t++) {
                    b.tick(w, 0, Math.signum(side), false, false, yaw);
                    off |= !b.onGround;
                }
                if (off) continue; // stepped off the strip
                for (int i = 0; i < back; i++, t++) b.tick(w, -1, 0, false, false, yaw);
                for (int i = 0; i < still; i++, t++) b.tick(w, 0, 0, false, false, yaw);
                if (!b.onGround) continue;
                for (int run = 0; run <= maxRun; run++) {
                    if (t + MIN_FLIGHT >= bestTicks) break;
                    if (run > 0) {
                        b.tick(w, 1, 0, false, true, yaw);
                        t++;
                    }
                    if (!b.onGround || b.horizontalCollision) break; // ran off the edge, or into the wall
                    { // can this run get there at all? (no strafing: the most forward speed; strafing takes some for the side)
                        Runner fr = Runner.atJump(new Script(back, still, run, true, 0, 0, false, turnTicks, counts, 0, 0, 0, side));
                        BodySim f = b.copy();
                        double reach = Double.NEGATIVE_INFINITY;
                        for (int ft = t; ft < bestTicks && !fr.done() && f.y > floor; ft++) {
                            Keys k = fr.next(f.onGround, false, Math.hypot(f.vx, f.vz));
                            if (k == null) break;
                            f.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                            if (f.y >= g.top() - 1e-3) reach = Math.max(reach, (f.x - start.x) * ax + (f.z - start.z) * az);
                        }
                        // (a plain flight that hit the wall says less: a strafed one might clear it. Not pruning those made the 1x1 neo's
                        // search 4x slower and it ran out of time on course 7, so they are pruned too)
                        if (reach < near) continue;
                    }
                    for (int outUntil = 1; outUntil <= 5; outUntil++)
                        for (int inFrom = outUntil; inFrom <= outUntil + 5; inFrom++) {
                            if (System.nanoTime() > deadline) return best;
                            Script s = new Script(back, still, run, true, 0, 0, false, turnTicks, counts, in, outUntil, inFrom, side);
                            Runner fr = Runner.atJump(s);
                            BodySim f = b.copy();
                            int ft = t;
                            double fall = 0;
                            boolean bad = false;
                            while (ft < bestTicks && !fr.done() && f.y > floor) {
                                Keys k = fr.next(f.onGround, false, Math.hypot(f.vx, f.vz));
                                if (k == null) break;
                                f.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                                ft++;
                                if (!f.onGround && f.horizontalCollision) bad = true; // touched the wall in the air
                                if (f.onGround) fall = Math.max(fall, f.landedFall);
                                bad |= w.hurts(f);
                            }
                            if (bad || !fr.landing() || fallDamage(fall) > 0) continue;
                            for (boolean brake : new boolean[] {false, true}) {
                                Script sb = s.braking(brake);
                                Runner lr = fr.with(sb);
                                BodySim l = f.copy();
                                int lt = ft;
                                while (!lr.done() && lt < MAX_TICKS) {
                                    Keys k = lr.next(l.onGround, false, Math.hypot(l.vx, l.vz));
                                    if (k == null) break;
                                    l.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                                    lt++;
                                }
                                boolean hurt = false;
                                for (int i = 0; i < 8; i++) {
                                    l.tick(w, 0, 0, false, false, yaw);
                                    hurt |= w.hurts(l);
                                }
                                if (hurt || lt >= bestTicks || !landsOn(new Outcome(l, lt, fall, false), g) || !robust(w, start, sb, g)) continue;
                                best = new Plan(sb, yaw, g, lt);
                                bestTicks = lt;
                            }
                        }
                }
            }
        }
        return best;
    }

    static float wrap(float deg) {
        float d = deg % 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    /**
     * All scripts at one yaw, sharing what they have in common: the back-step and run are simulated once per length, the flight once per
     * release and ladder keys, the landing twice (brake or not).
     */
    static Plan search(BodySim.World w, BodySim start, List<Target> targets, float aim, boolean ladderNear, long deadline, int maxTicks) {
        return search(w, start, targets, aim, ladderNear, deadline, maxTicks, BACKS, RELEASES, MAX_RUN);
    }

    static Plan search(BodySim.World w, BodySim start, List<Target> targets, float aim, boolean ladderNear, long deadline, int maxTicks, int[] backs, int[] releases, int maxRun) {
        // the turn from where the view is, in whole mouse counts, as a hand flicks it (turnTicks), no keys meanwhile
        int counts = (int) Math.round(wrap(aim - start.yaw) / turnStep);
        int turnTicks = turnTicks(counts);
        float yaw = (float) (start.yaw + counts * turnStep);
        double floor = start.y;
        for (Target g : targets) floor = Math.min(floor, g.top());
        floor -= 2.5;
        Plan best = null;
        int bestTicks = maxTicks;
        // one landing, no ladder: a run whose full flight (forward held all the way) never gets the body over the landing's near edge while
        // above its top cannot reach it by letting go sooner either; its other releases are skipped (a long run-up's search: 2.1 s -> ...)
        Target only = targets.size() == 1 && !ladderNear ? targets.get(0) : null;
        double ax = -Math.sin(Math.toRadians(yaw)), az = Math.cos(Math.toRadians(yaw));
        double near = only == null ? 0 : (only.cx() - start.x) * ax + (only.cz() - start.z) * az - 0.8 * (Math.abs(ax) + Math.abs(az)) - 0.05;
        for (int back : backs) {
            int still = back > 0 ? 3 : 0;
            BodySim b = start.copy();
            int t = 0;
            for (int i = 0; i < turnTicks; i++, t++) b.tick(w, 0, 0, false, false, yaw); // (no keys: where the view points does not matter yet)
            for (int i = 0; i < back; i++, t++) b.tick(w, -1, 0, false, false, yaw); // the keys the Runner gives for these phases
            for (int i = 0; i < still; i++, t++) b.tick(w, 0, 0, false, false, yaw);
            if (!b.onGround) continue;
            for (int run = 0; run <= maxRun; run++) {
                if (t + MIN_FLIGHT >= bestTicks) break; // a longer run-up cannot beat what is found (no flight lands in under 6 ticks)
                if (run > 0) {
                    b.tick(w, 1, 0, false, true, yaw);
                    t++;
                }
                if (!b.onGround) break; // ran off the edge
                boolean shortRun = false;
                for (int release : releases) {
                    if (shortRun && release != 0) break;
                    boolean climbed = false; // the ladder keys only matter to a flight that reaches a ladder
                    for (int climb = 0; climb < (ladderNear ? CLIMB_KEYS.length : 1); climb++) {
                        if (climb > 0 && !climbed) break;
                        if (System.nanoTime() > deadline) return best;
                        Script s = new Script(back, still, run, true, release, climb, false, turnTicks, counts);
                        Runner fr = Runner.atJump(s);
                        BodySim f = b.copy();
                        int ft = t;
                        double fall = 0, reach = Double.NEGATIVE_INFINITY;
                        boolean hurt = false;
                        while (ft < bestTicks && !fr.done() && f.y > floor) {
                            Keys k = fr.next(f.onGround, f.climbing(w), Math.hypot(f.vx, f.vz));
                            if (k == null) break; // came down
                            f.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                            ft++;
                            climbed |= f.climbing(w);
                            if (f.onGround) fall = Math.max(fall, f.landedFall);
                            hurt |= w.hurts(f);
                            if (only != null && f.y >= only.top() - 1e-3) reach = Math.max(reach, (f.x - start.x) * ax + (f.z - start.z) * az);
                        }
                        if (only != null && release == 0 && reach < near) shortRun = true;
                        if (!fr.landing() || hurt || fallDamage(fall) > 0) continue;
                        for (boolean brake : new boolean[] {false, true}) {
                            Script sb = s.braking(brake);
                            Runner lr = fr.with(sb);
                            BodySim l = f.copy();
                            int lt = ft;
                            while (!lr.done() && lt < MAX_TICKS) {
                                Keys k = lr.next(l.onGround, l.climbing(w), Math.hypot(l.vx, l.vz));
                                if (k == null) break;
                                l.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                                lt++;
                            }
                            boolean bad = false;
                            for (int i = 0; i < 8; i++) {
                                l.tick(w, 0, 0, false, false, yaw);
                                bad |= w.hurts(l);
                            }
                            if (bad || lt >= bestTicks) continue;
                            Outcome o = new Outcome(l, lt, fall, false);
                            for (Target g : targets) {
                                if (!landsOn(o, g) || !robust(w, start, sb, g)) continue;
                                best = new Plan(sb, yaw, g, lt);
                                bestTicks = lt;
                                break;
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Still lands with the aim 0.6 degrees off either way and the start 0.03 off in each direction (what the real walker gets wrong). */
    /** How far off the aim and the start may be and the jump still land (the walker plays scripts exactly; this is the safety margin). */
    static final float YAW_MARGIN = Float.parseFloat(System.getProperty("autowalk.parkour.yawmargin", "0.6"));
    static final double POS_MARGIN = Double.parseDouble(System.getProperty("autowalk.parkour.posmargin", "0.03"));

    static boolean robust(BodySim.World w, BodySim start, Script s, Target g) {
        double floor = Math.min(start.y, g.top()) - 2.5;
        if (!landsOn(run(w, start, s, start.yaw, 90, floor), g)) return false; // the Runner itself, turn and all (the search must agree)
        for (float dy : new float[] {-YAW_MARGIN, YAW_MARGIN})
            if (!landsOn(run(w, start, s, start.yaw + dy, 90, floor), g)) return false;
        for (double[] d : new double[][] {{POS_MARGIN, 0}, {-POS_MARGIN, 0}, {0, POS_MARGIN}, {0, -POS_MARGIN}}) {
            BodySim b = start.copy();
            b.x += d[0];
            b.z += d[1];
            if (!landsOn(run(w, b, s, start.yaw, 90, floor), g)) return false;
        }
        return true;
    }

    /** Where a walker that lets go of the keys comes to rest, and after how many ticks. */
    public record Rest(BodySim body, int ticks) {}

    /**
     * The walker letting go of every key from {@code from}: where it stands still (under 0.005 a tick, on the ground), or null if it leaves
     * the ground on the way (coasting off an edge) or is still moving after {@code max} ticks.
     */
    public static Rest coast(BodySim.World w, BodySim from, int max) {
        BodySim b = from.copy();
        for (int t = 0; t <= max; t++) {
            if (t > 0 && w.hurts(b)) return null;
            if (b.onGround && Math.hypot(b.vx, b.vz) < 0.005) {
                if (Math.abs(b.vx) < 0.003) b.vx = 0;
                if (Math.abs(b.vz) < 0.003) b.vz = 0;
                return new Rest(b, t);
            }
            if (t > 0 && (!b.onGround || w.hurts(b))) return null; // slides off an edge, or into a berry bush / cactus / fire
            b.tick(w, 0, 0, false, false, b.yaw);
        }
        return null;
    }

    /** A jump that beats the path-finder's route: the plan, where it rejoins the route, and the ticks it saves over walking the route there. */
    public record Shortcut(Plan plan, double saved) {}

    /** A shortcut must save at least this many ticks over the route (a second): less is not worth stopping for. */
    public static final double MIN_SAVED = 20;
    /** Ticks a jump of {@code d} blocks takes at the least (a sprint-jump covers ~0.3 a tick), plus the turn: the cheap test before simulating. */
    static double leastJumpTicks(double d) {
        return d / 0.3 + 4;
    }

    /**
     * The path-finder's route ({x, feet y, z} points, block centres, nearest first) as the ticks it takes to walk to each of {@code ts}, by
     * {@code speed} blocks a tick: along the route to the nearest point on the landing's level within a block, then straight to it
     * ({@code NaN} if the route never comes near it). From the walker at (px, py, pz).
     */
    static double[] routeTicks(double[][] route, double px, double py, double pz, double speed, List<Target> ts) {
        int n = route.length;
        double[] cum = new double[n];
        double lx = px, ly = py, lz = pz;
        for (int i = 0; i < n; i++) { // walking distance along the route (a step up or down counts as half a block more)
            cum[i] = (i == 0 ? 0 : cum[i - 1]) + Math.hypot(route[i][0] - lx, route[i][2] - lz) + Math.abs(route[i][1] - ly) * 0.5;
            lx = route[i][0];
            ly = route[i][1];
            lz = route[i][2];
        }
        double[] out = new double[ts.size()];
        for (int j = 0; j < out.length; j++) {
            Target t = ts.get(j);
            double best = Double.NaN;
            for (int i = 0; i < n; i++) {
                if (Math.abs(route[i][1] - t.top()) > 0.6) continue;
                double d = Math.hypot(route[i][0] - t.cx(), route[i][2] - t.cz());
                // (within a block: 2 matched a landing inside the marathon's dead-end pocket to the route outside its 1-thick wall, a
                // "saving" of 120 ticks taken over and over until the walk timed out)
                if (d > 1.01) continue;
                double v = (cum[i] + d) / speed;
                if (Double.isNaN(best) || v < best) best = v;
            }
            out[j] = best;
        }
        return out;
    }

    /**
     * The landings near the route that a jump from {@code from} could reach sooner than walking the route there, by the cheap test
     * ({@link #leastJumpTicks}); each with the route's ticks to it. Empty on open ground (the route is as short as a jump).
     */
    public static List<Target> shortcutTargets(BodySim.World w, BodySim from, double[][] route, double speed, List<Double> routeTicksOut) {
        return shortcutTargets(w, from, route, speed, routeTicksOut, Double.NaN, Double.NaN);
    }

    /**
     * {@code (gx, gz)}: the goal; a landing must also be 2+ blocks nearer it than {@code from}. Baritone exploring a dead-end pocket walks in and
     * back out: a jump back toward the mouth "saved" the trip to the end, Baritone then walked in again, and the marathon looped there for 7000
     * ticks.
     */
    public static List<Target> shortcutTargets(BodySim.World w, BodySim from, double[][] route, double speed, List<Double> routeTicksOut, double gx, double gz) {
        List<Target> out = new ArrayList<>();
        if (!routeWinds(route, from.x, from.z, speed)) return out;
        List<Target> ts = targets(w, from, 8, 3, 1);
        double here = Double.isNaN(gx) ? 0 : Math.hypot(gx - from.x, gz - from.z);
        ts.removeIf(t -> t.top() < from.y - MAX_FREE_DROP || !hazardFree(w, from, t) || (!Double.isNaN(gx) && here - Math.hypot(gx - t.cx(), gz - t.cz()) < 2));
        double[] rt = routeTicks(route, from.x, from.y, from.z, speed, ts);
        for (int i = 0; i < ts.size(); i++) {
            Target t = ts.get(i);
            double d = Math.hypot(t.cx() - from.x, t.cz() - from.z);
            if (Double.isNaN(rt[i]) || d < 1.5 || rt[i] - leastJumpTicks(d) < MIN_SAVED) continue;
            out.add(t);
            routeTicksOut.add(rt[i]);
        }
        return out;
    }

    /**
     * The quick look before any block is read: does the route ({x, feet y, z} points) wind round at all within 8 blocks of (x, z), so that a
     * jump could beat walking it by {@link #MIN_SAVED}? Never on open ground or round a tree.
     */
    public static boolean routeWinds(double[][] route, double x, double z, double speed) {
        if (route.length < 3) return false;
        double cum = 0, lx = x, lz = z;
        for (double[] q : route) {
            cum += Math.hypot(q[0] - lx, q[2] - lz);
            lx = q[0];
            lz = q[2];
            double d = Math.hypot(q[0] - x, q[2] - z);
            if (d <= 8 && cum / speed - leastJumpTicks(d) >= MIN_SAVED) return true;
        }
        return false;
    }

    /**
     * What the whole-block shortcuts ask of a landing too (`JumpAssist.ground(safe)`, `lavaBelow`): nothing harmful (cactus, berry bush, magma,
     * fire, lava) in the 3x3x3 round where the feet land, nor under the straight line from {@code from} to it down to the first solid block (a
     * knock in the air would drop the walker there). Only {@code robust()}'s small aim and start errors are simulated; this is the margin.
     */
    public static boolean hazardFree(BodySim.World w, BodySim from, Target t) {
        int fy = (int) Math.floor(t.top() + 1e-6);
        for (int x = t.bx() - 1; x <= t.bx() + 1; x++)
            for (int z = t.bz() - 1; z <= t.bz() + 1; z++)
                for (int y = fy - 1; y <= fy + 1; y++)
                    if (w.harmful(x, y, z)) return false;
        double dx = t.cx() - from.x, dz = t.cz() - from.z, d = Math.hypot(dx, dz);
        int top = (int) Math.floor(Math.max(from.y, t.top()) + 1e-6);
        List<double[]> boxes = new ArrayList<>();
        // every quarter block along the line, and a block either side of it (a neo bows out round the wall's end; diagonal lines clip corners)
        double ux = d < 1e-9 ? 0 : dx / d, uz = d < 1e-9 ? 0 : dz / d;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (double s = 0; s <= d; s += 0.25)
            for (double side = -1; side <= 1; side += 1) {
                int x = (int) Math.floor(from.x + ux * s - uz * side), z = (int) Math.floor(from.z + uz * s + ux * side);
                if (!seen.add(((long) x << 32) ^ (z & 0xffffffffL))) continue;
                for (int y = top; y >= top - 10; y--) {
                    if (w.harmful(x, y, z)) return false;
                    boxes.clear();
                    w.boxes(x, y, z, boxes);
                    if (!boxes.isEmpty() || w.liquid(x, y, z)) break; // ground (or water) under the line
                }
            }
        return true;
    }

    /**
     * The jump from {@code from} (a standstill) that saves the most ticks over walking the route to where it lands, at least
     * {@link #MIN_SAVED} after {@code lostTicks} (stopping first); null if none. {@code budgetNanos} caps the work.
     */
    public static Shortcut shortcut(BodySim.World w, BodySim from, List<Target> ts, List<Double> routeTicks, double lostTicks, long budgetNanos) {
        return shortcut(w, from, ts, routeTicks, lostTicks, budgetNanos, false);
    }

    /**
     * {@code coarse}: weighing whether to take over at all, while the walk goes on (every half second on a course's walkways): straight at
     * each landing, a full flight, run-ups from where it stands or 4 ticks back; about a millisecond a landing instead of a hundred.
     */
    public static Shortcut shortcut(BodySim.World w, BodySim from, List<Target> ts, List<Double> routeTicks, double lostTicks, long budgetNanos, boolean coarse) {
        long deadline = System.nanoTime() + budgetNanos;
        // the most promising first: the most route ticks over the least jump
        Integer[] order = new Integer[ts.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, java.util.Comparator.comparingDouble(i -> -(routeTicks.get(i) - leastJumpTicks(Math.hypot(ts.get(i).cx() - from.x, ts.get(i).cz() - from.z)))));
        Shortcut best = null;
        for (int i : order) {
            Target g = ts.get(i);
            double worth = routeTicks.get(i) - lostTicks - MIN_SAVED; // the jump must take fewer ticks than this
            if (best != null) worth = Math.min(worth, routeTicks.get(i) - lostTicks - best.saved());
            if (worth < leastJumpTicks(Math.hypot(g.cx() - from.x, g.cz() - from.z))) continue;
            float toward = (float) Math.toDegrees(Math.atan2(-(g.cx() - from.x), g.cz() - from.z));
            long own = Math.min(deadline, System.nanoTime() + (coarse ? 20_000_000L : 100_000_000L));
            for (float d : coarse ? new float[] {0} : new float[] {0, 3, -3, 7, -7}) {
                if (System.nanoTime() > own) break;
                Plan p = coarse ? search(w, from, List.of(g), toward + d, false, own, (int) Math.min(MAX_TICKS, Math.floor(worth)), COARSE_BACKS, COARSE_RELEASES, LONG_RUN)
                        : search(w, from, List.of(g), toward + d, false, own, (int) Math.min(MAX_TICKS, Math.floor(worth)), BACKS, RELEASES, LONG_RUN);
                if (p == null) continue;
                double saved = routeTicks.get(i) - lostTicks - p.ticks();
                if (saved >= MIN_SAVED && (best == null || saved > best.saved())) {
                    best = new Shortcut(p, saved);
                    worth = routeTicks.get(i) - lostTicks - saved;
                }
            }
            if (System.nanoTime() > deadline) break;
        }
        return best;
    }

    /**
     * Walking distances (blocks) from where {@code from} stands to the box tops around it within {@code radius} blocks, keyed by
     * {@link #walkKey}: steps of 8 neighbours (a diagonal only past two free sides) onto a top up to 1 higher (a step or a jump up, 1.5 blocks'
     * worth) or up to 3 lower (a drop). Landings it does not reach are not walkable from here (or only by a long way round).
     */
    public static java.util.Map<Long, Double> walkDistances(BodySim.World w, BodySim from, int radius) {
        int fx = (int) Math.floor(from.x), fz = (int) Math.floor(from.z);
        // the standable tops of every column in the box (a body fits above them)
        java.util.Map<Long, double[]> tops = new java.util.HashMap<>(); // column -> tops
        List<double[]> boxes = new ArrayList<>(), around = new ArrayList<>();
        int ylo = (int) Math.floor(from.y) - 5, yhi = (int) Math.floor(from.y) + 4;
        java.util.function.BiFunction<Integer, Integer, double[]> topsAt = (x, z) -> tops.computeIfAbsent(colKey(x, z), k -> {
            List<Double> l = new ArrayList<>();
            for (int y = ylo; y <= yhi; y++) {
                boxes.clear();
                w.boxes(x, y, z, boxes);
                for (double[] b : boxes) {
                    double top = b[4];
                    // too small to walk across (a post); half a block or more is (a stair's top half: a staircase is no wall)
                    if ((Math.min(b[3], x + 1) - Math.max(b[0], x)) * (Math.min(b[5], z + 1) - Math.max(b[2], z)) < 0.49) continue;
                    double[] body = {x + 0.5 - BodySim.HALF, top + 1e-6, z + 0.5 - BodySim.HALF, x + 0.5 + BodySim.HALF, top + BodySim.HEIGHT, z + 0.5 + BodySim.HALF};
                    BodySim.collect(w, body, around);
                    boolean fits = true;
                    for (double[] o : around)
                        if (o[3] > body[0] + 1e-7 && o[0] < body[3] - 1e-7 && o[4] > body[1] + 1e-7 && o[1] < body[4] - 1e-7 && o[5] > body[2] + 1e-7 && o[2] < body[5] - 1e-7) {
                            fits = false;
                            break;
                        }
                    if (fits && !l.contains(top)) l.add(top);
                }
            }
            double[] a = new double[l.size()];
            for (int i = 0; i < a.length; i++) a[i] = l.get(i);
            return a;
        });
        java.util.Map<Long, Double> dist = new java.util.HashMap<>();
        java.util.PriorityQueue<double[]> q = new java.util.PriorityQueue<>(java.util.Comparator.comparingDouble(a -> a[0]));
        // start: the columns under the body's corners at the feet' height
        for (double dx : new double[] {-0.29, 0.29})
            for (double dz : new double[] {-0.29, 0.29}) {
                int x = (int) Math.floor(from.x + dx), z = (int) Math.floor(from.z + dz);
                for (double top : topsAt.apply(x, z))
                    if (Math.abs(top - from.y) < 1e-3) q.add(new double[] {0, x, z, top});
            }
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int x = (int) c[1], z = (int) c[2];
            long k = walkKey(x, c[3], z);
            if (dist.containsKey(k)) continue;
            dist.put(k, c[0]);
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = x + dx, nz = z + dz;
                    if (Math.abs(nx - fx) > radius || Math.abs(nz - fz) > radius) continue;
                    for (double top : topsAt.apply(nx, nz)) {
                        double rise = top - c[3];
                        if (rise > 1.0 + 1e-6 || rise < -3 - 1e-6) continue;
                        if (dx != 0 && dz != 0 && !(level(topsAt.apply(x + dx, z), c[3]) && level(topsAt.apply(x, z + dz), c[3]))) continue;
                        double step = (dx != 0 && dz != 0 ? Math.sqrt(2) : 1) + (rise > 0.6 ? 0.5 : 0);
                        if (!dist.containsKey(walkKey(nx, top, nz))) q.add(new double[] {c[0] + step, nx, nz, top});
                    }
                }
        }
        return dist;
    }

    private static boolean level(double[] tops, double y) {
        for (double t : tops)
            if (Math.abs(t - y) < 1e-3) return true;
        return false;
    }

    private static long colKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /** A standing place for {@link #walkDistances}: column (x, z), top height. */
    public static long walkKey(int x, double top, int z) {
        return ((long) x << 40) ^ ((long) (Math.round(top * 16) & 0xffff) << 24) ^ (z & 0xffffffL);
    }

    /**
     * Keeps the landings a jump is worth taking to: not reachable by walking, or only by a way round at least {@code detour} blocks longer
     * than the straight line (a jump to somewhere a few steps away on open ground is never worth it).
     */
    public static List<Target> notWalkable(java.util.Map<Long, Double> walk, BodySim from, List<Target> ts, double detour) {
        List<Target> out = new ArrayList<>();
        for (Target t : ts) {
            Double d = walk.get(walkKey(t.bx(), t.top(), t.bz()));
            if (d == null || d - Math.hypot(t.cx() - from.x, t.cz() - from.z) >= detour) out.add(t);
        }
        return out;
    }

    /** The walker's state at the tick {@code s} is done (it has no keys for it: the next script's first keys go there), or null if never. */
    public static BodySim endOf(BodySim.World w, BodySim start, Script s) {
        BodySim b = start.copy();
        Runner r = new Runner(s);
        float yaw = start.yaw;
        for (int t = 0; t < MAX_TICKS + 10; t++) {
            Keys k = r.next(b.onGround, b.climbing(w), Math.hypot(b.vx, b.vz));
            if (k == null) return b;
            yaw += k.dyaw();
            b.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
        }
        return null;
    }
}
