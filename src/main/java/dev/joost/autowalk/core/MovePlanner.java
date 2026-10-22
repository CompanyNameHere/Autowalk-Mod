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
     */
    public record Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake, int turnTicks, int turnCounts) {
        public Script(int back, int still, int run, boolean sprint, int release, int climb, boolean brake) {
            this(back, still, run, sprint, release, climb, brake, 0, 0);
        }

        /** The same with braking on landing or not. */
        Script braking(boolean b) {
            return new Script(back, still, run, sprint, release, climb, b, turnTicks, turnCounts);
        }
    }

    /** Degrees one mouse count turns the view (vanilla: (sensitivity * 0.6 + 0.2)^3 * 8 * 0.15; 0.15 at the default sensitivity). */
    public static volatile double turnStep = 0.15;
    /** The fastest flick: degrees a tick (600 a second, a parkour player's snap). */
    static final double TURN_RATE = Double.parseDouble(System.getProperty("autowalk.parkour.turnrate", "30"));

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
        private enum Phase { TURN, BACK, WAIT, RUN, AIR, CLIMB, TOP, LAND, DONE }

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
                        return new Keys(held ? 1 : 0, 0, false, held && s.sprint());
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
                        if (fits) out.add(new Target(x, y, z, top, cx, cz));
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
    static final int MAX_RUN = 12, MAX_TICKS = 90;

    /** Ticks a block of distance still to go is worth when choosing between landings (a sprint covers ~3.6 blocks a jump of ~12 ticks). */
    static final double TICKS_PER_BLOCK = Double.parseDouble(System.getProperty("autowalk.parkour.tpb", "5"));

    /**
     * The quickest plan from {@code start} (its exact state, the view at {@code start.yaw}) onto one of {@code targets}, toward (gx, gz): for each target
     * its yaw (and a few degrees either side, and the view's own yaw if that is near: no turn), the fastest robust script ({@link #robust});
     * between targets the one with the least ticks + {@link #TICKS_PER_BLOCK} per block it leaves to the goal. {@code budgetNanos} caps the work.
     */
    public static Plan plan(BodySim.World w, BodySim start, List<Target> targets, boolean ladderNear, long budgetNanos, double gx, double gz) {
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
            int cap = best == null ? MAX_TICKS : (int) Math.min(MAX_TICKS, Math.ceil(bestScore - rest));
            // each landing gets 200 ms at most: out of reach, one ate the whole budget and the reachable ones after it were never tried
            long own = Math.min(deadline, System.nanoTime() + 200_000_000L);
            for (float yaw : aims) {
                if (System.nanoTime() > own) break;
                Plan p = search(w, start, List.of(g), yaw, ladderNear, own, cap);
                if (p != null && p.ticks() + rest < bestScore) {
                    best = p;
                    bestScore = p.ticks() + rest;
                    cap = p.ticks();
                }
                if (System.nanoTime() > deadline) return best;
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
        // the turn from where the view is, in whole mouse counts, at most TURN_RATE a tick, no keys meanwhile
        int counts = (int) Math.round(wrap(aim - start.yaw) / turnStep);
        int turnTicks = counts == 0 ? 0 : (int) Math.ceil(Math.abs(counts * turnStep) / TURN_RATE);
        float yaw = (float) (start.yaw + counts * turnStep);
        double floor = start.y;
        for (Target g : targets) floor = Math.min(floor, g.top());
        floor -= 2.5;
        Plan best = null;
        int bestTicks = maxTicks;
        for (int back : BACKS) {
            int still = back > 0 ? 3 : 0;
            BodySim b = start.copy();
            int t = 0;
            for (int i = 0; i < turnTicks; i++, t++) b.tick(w, 0, 0, false, false, yaw); // (no keys: where the view points does not matter yet)
            for (int i = 0; i < back; i++, t++) b.tick(w, -1, 0, false, false, yaw); // the keys the Runner gives for these phases
            for (int i = 0; i < still; i++, t++) b.tick(w, 0, 0, false, false, yaw);
            if (!b.onGround) continue;
            for (int run = 0; run <= MAX_RUN; run++) {
                if (run > 0) {
                    b.tick(w, 1, 0, false, true, yaw);
                    t++;
                }
                if (!b.onGround) break; // ran off the edge
                for (int release : RELEASES) {
                    boolean climbed = false; // the ladder keys only matter to a flight that reaches a ladder
                    for (int climb = 0; climb < (ladderNear ? CLIMB_KEYS.length : 1); climb++) {
                        if (climb > 0 && !climbed) break;
                        if (System.nanoTime() > deadline) return best;
                        Script s = new Script(back, still, run, true, release, climb, false, turnTicks, counts);
                        Runner fr = Runner.atJump(s);
                        BodySim f = b.copy();
                        int ft = t;
                        double fall = 0;
                        boolean hurt = false;
                        while (ft < bestTicks && !fr.done() && f.y > floor) {
                            Keys k = fr.next(f.onGround, f.climbing(w), Math.hypot(f.vx, f.vz));
                            if (k == null) break; // came down
                            f.tick(w, k.forward(), k.strafe(), k.jump(), k.sprint(), yaw);
                            ft++;
                            climbed |= f.climbing(w);
                            if (f.onGround) fall = Math.max(fall, f.landedFall);
                            hurt |= w.hurts(f);
                        }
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
