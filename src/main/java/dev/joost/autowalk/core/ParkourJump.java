package dev.joost.autowalk.core;

/**
 * Parkour mode's own jumps, for what Baritone never plans: gaps of 4 air blocks at full sprint, and jumps DOWN onto a platform across a gap
 * (Baritone's parkour moves are 1-3 gaps on the level and up one across a short gap). Finds a landing toward the goal and checks the jump
 * with the same arc physics the sprint-jumper uses (vanilla jump: 0.42 up, gravity 0.08, drag 0.98; horizontally the sprint-jump burst, then
 * air drag 0.91 with sprinting air control 0.026), from the lip of the block the walker stands on. MC-free, unit-tested.
 */
public final class ParkourJump {
    private ParkourJump() {}

    /** What the jump planner needs to know about the world. */
    public interface Ground {
        /** Feet can stand in block (x, y, z): solid below, two free blocks (feet, head). */
        boolean standable(int x, int y, int z);

        /** Block (x, y, z) can be flown through. */
        boolean passable(int x, int y, int z);
    }

    /**
     * A planned jump: run along (ux, uz) from the run-up point (rx, rz) to the take-off point (tx, tz) at the lip, sprint-jump, land in block
     * (lx, ly, lz). {@code margin}: how far inside the landing block the feet come down (blocks).
     */
    public record Jump(double rx, double rz, double tx, double tz, double ux, double uz, int lx, int ly, int lz, double margin, Style style) {
        public Jump(double rx, double rz, double tx, double tz, double ux, double uz, int lx, int ly, int lz, double margin) {
            this(rx, rz, tx, tz, ux, uz, lx, ly, lz, margin, Style.RUN);
        }
    }

    /**
     * How a jump is made, like a player judges it: {@code standing} = from a stop at the lip (off a pillar, or a short hop) instead of from a sprint
     * run-up; {@code release} = the tick after take-off at which forward (and with it sprint) is let go, so the jump comes down shorter (0 = held
     * all the way); {@code brake} = back pressed on landing, to stop on a small landing instead of sliding off it.
     */
    public record Style(boolean standing, int release, boolean brake) {
        public static final Style RUN = new Style(false, 0, false);
    }

    /** Where a flight comes down (distance from take-off) and the horizontal step of the landing tick. */
    record Flight(double s, double d) {}

    /** Ground acceleration with forward held and sprinting (0.13 x 0.98), ground and air drag, sprint-jump boost, sprinting air control. */
    static final double GROUND_ACCEL = 0.1274, GROUND_DRAG = 0.546, AIR_DRAG = 0.91, BOOST = 0.2, AIR_ACCEL = 0.026, BRAKE = 0.098;

    /** Horizontal speed (blocks/tick) after sprinting {@code length} blocks from a stop. */
    static double runSpeed(double length) {
        double s = 0, v = 0, d = 0;
        for (int t = 0; t < 40 && s < length; t++) {
            d = v + GROUND_ACCEL;
            s += d;
            v = d * GROUND_DRAG;
        }
        return d;
    }

    /** How far the walker slides after landing with a step of {@code d}: no keys, or back pressed ({@code brake}) until it stops. */
    static double slide(double d, boolean brake) {
        double v = d * AIR_DRAG, total = 0; // the landing tick began in the air
        for (int t = 0; t < 20; t++) {
            double step = brake ? Math.max(0, v - BRAKE) : v;
            total += step;
            v = step * GROUND_DRAG;
            if (step < 0.005) break;
        }
        return total;
    }

    /** Ground speed at take-off: a run-up of 2+ blocks reaches full sprint (0.28 blocks/tick). */
    static final double SPRINT = 0.28;
    /** The feet may leave from this far past the lip (the body is 0.6 wide: still standing on the edge). */
    static final double LIP = 0.29;
    /** Where a standing jump leaves from: a stop that close to the edge is safe (0.29 out, a little slide is a fall). */
    static final double STAND_LIP = 0.15;
    /** How far over the landing's edge the body must be when the feet drop below its top. */
    static final double CLEAR = 0.1;
    static final double HALF_WIDTH = 0.3;
    /** Steady air speed of a sprint-jump (blocks/tick): 0.026 / (1 - 0.91). */
    static final double AIR = 0.289;
    /**
     * Health lost landing {@code dy} blocks below the take-off level after a jump. Vanilla hurts ceil(fall - 3), the fall counted from the top
     * of the arc, but WITHOUT the last tick (the one that lands): down 1 and down 2 are free (2.1 / 2.7), down 3 costs a heart (4.0; measured:
     * 2 damage on a mountain), down 4 too (4.8). Up or level: 0.
     */
    public static int fallDamage(int dy) {
        if (dy >= 0) return 0;
        double y = 0, vy = 0.42, top = 0;
        for (int t = 0; t < 200; t++) {
            double next = y + vy;
            if (vy < 0 && next <= dy) break; // this tick lands: not counted
            y = next;
            top = Math.max(top, y);
            vy = (vy - 0.08) * 0.98;
        }
        double fall = top - y;
        return fall <= 3 ? 0 : (int) Math.ceil(fall - 3 - 1e-9);
    }

    /**
     * Where the arc comes down: horizontal distance travelled from take-off when the feet get back to height {@code dy} (relative to the
     * take-off feet level) while falling, or NaN if they never do within 2 seconds. {@code nearEdge}: distance to the landing block's near
     * side; if the body reaches it while still below the block's top, the jump hits the side (NaN).
     */
    public static double landsAt(double speed, double dy, double nearEdge) {
        return landsAt(speed, dy, nearEdge, false);
    }

    /**
     * {@code marginal}: judge the edge by the position after the tick's step, as if the walker had a little more speed than a plain sprint
     * (an "up 1 across gap 3" passes then: it makes it from a good run-up, 19 of 20 on a course, and hits the side from a poor one).
     */
    public static double landsAt(double speed, double dy, double nearEdge, boolean marginal) {
        Flight f = fly(speed, 0, dy, nearEdge, marginal);
        return f == null ? Double.NaN : f.s();
    }

    /**
     * The flight of a sprint-jump taken at ground speed {@code speed} (0 = from a stop), forward let go at tick {@code release} (0 = never), or
     * null if it misses (short, or into the side). Horizontally, as vanilla: the take-off tick adds the sprint boost and the ground acceleration to
     * the ground velocity; after it ground drag once (the tick began on the ground), then air drag with sprinting air control while forward is held.
     * From a sprint that is a 0.48 take-off tick, then 0.29 a tick (measured on the real client: 0.47-0.48, then 0.28-0.29).
     */
    static Flight fly(double speed, int release, double dy, double nearEdge, boolean marginal) {
        // Vanilla moves an entity vertically first, then sideways: on the tick the feet drop below the landing's top, what counts is where the
        // body was BEFORE that tick's sideways step (an "up 1 across gap 3" judged by the position after it came down 0.3 short, into the side).
        double s = 0, y = 0, vy = 0.42, v = speed * GROUND_DRAG, prevY = 0, prevS = 0;
        for (int t = 1; t <= 40; t++) {
            prevS = s;
            boolean held = release == 0 || t < release;
            double d = t == 1 ? v + BOOST + GROUND_ACCEL : v + (held ? AIR_ACCEL : 0);
            s += d;
            v = d * (t == 1 ? GROUND_DRAG : AIR_DRAG);
            y += vy;
            vy = (vy - 0.08) * 0.98;
            if (s + HALF_WIDTH >= nearEdge && y < dy - 1e-3 && prevY < dy) return null; // into the side of the landing block
            // dropping below the landing's top: the body must already be over it by a margin, or the feet catch its edge
            if (y < dy && prevY >= dy && (marginal ? s : prevS) + HALF_WIDTH < nearEdge + CLEAR) return null;
            if (vy < 0 && y <= dy && s + HALF_WIDTH >= nearEdge) return new Flight(s, d); // comes down on it
            prevY = y;
        }
        return null;
    }

    /**
     * The best jump from (px, pz) with feet in block level {@code feetY} toward the goal (gx, gz): a landing within 10 blocks, 3 below to 1
     * above, that the arc reaches with room to spare, over a gap (otherwise the path-finder would just walk), with headroom along the way.
     * Best = most progress toward the goal. Null if none.
     */
    public static Jump find(Ground g, double px, double pz, int feetY, double gx, double gz) {
        return find(g, px, pz, feetY, gx, gz, 2);
    }

    /** As {@link #find(Ground, double, double, int, double, double)}, only landings that cost at most {@code maxDamage} health. */
    public static Jump find(Ground g, double px, double pz, int feetY, double gx, double gz, int maxDamage) {
        return find(g, px, pz, feetY, gx, gz, maxDamage, false);
    }

    /** {@code marginal}: also jumps that only a good run-up makes (see {@link #landsAt(double, double, double, boolean)}); only where a miss is harmless. */
    public static Jump find(Ground g, double px, double pz, int feetY, double gx, double gz, int maxDamage, boolean marginal) {
        // From where the walker stands, or from a neighbouring spot on the same platform (a player steps to a better take-off first: from one
        // spot on a 3x3 pad no line to the next drop worked, from another it did)
        Jump best = null;
        double bestScore = -1e9;
        int cx0 = (int) Math.floor(px), cz0 = (int) Math.floor(pz);
        for (int sx = -1; sx <= 1; sx++) {
            for (int sz = -1; sz <= 1; sz++) {
                double qx = sx == 0 && sz == 0 ? px : cx0 + sx + 0.5, qz = sx == 0 && sz == 0 ? pz : cz0 + sz + 0.5;
                if (!(sx == 0 && sz == 0) && !g.standable(cx0 + sx, feetY, cz0 + sz)) continue;
                Jump j = findFrom(g, qx, qz, feetY, gx, gz, maxDamage, marginal);
                if (j == null) continue;
                double score = (Math.hypot(gx - px, gz - pz) - Math.hypot(gx - (j.lx() + 0.5), gz - (j.lz() + 0.5))) + j.margin() * 2
                        - (sx != 0 || sz != 0 ? 0.3 : 0); // a little extra walking is worth a safer jump
                if (score > bestScore) {
                    bestScore = score;
                    best = j;
                }
            }
        }
        return best;
    }

    private static Jump findFrom(Ground g, double px, double pz, int feetY, double gx, double gz, int maxDamage, boolean marginal) {
        Jump best = null;
        double bestProgress = 0.5; // must get somewhere
        double startDist = Math.hypot(gx - px, gz - pz);
        int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                for (int dy = 1; dy >= -3; dy--) {
                    if (fallDamage(dy) > maxDamage) continue;
                    int lx = bx + dx, ly = feetY + dy, lz = bz + dz;
                    double cx = lx + 0.5, cz = lz + 0.5, d = Math.hypot(cx - px, cz - pz);
                    if (d < 1.2 || d > 10.5 || !g.standable(lx, ly, lz)) continue; // (a full sprint-jump lands ~4 past the lip, more when dropping; a 1-gap from the front of a pillar is 1.9 away)
                    double progress = startDist - Math.hypot(gx - cx, gz - cz);
                    if (progress <= bestProgress) continue;
                    Jump j = check(g, px, pz, feetY, lx, ly, lz, marginal);
                    if (j != null) {
                        best = j;
                        bestProgress = progress;
                    }
                }
            }
        }
        return best;
    }

    /** A jump that beats walking the planned route: {@code saved} = ticks it saves. */
    public record Shortcut(Jump jump, double saved) {}

    /** Ticks a jump costs beyond its run and flight: lining the view up, and the path-finder planning again from the landing. */
    static final double OVERHEAD = 15;
    /** A shortcut must save at least this many ticks (a second), or it is not worth leaving the planned route. */
    public static final double MIN_SAVED = 20;

    /** Ticks from (px, pz) to the landing: back to the run-up start if it is behind, the run to the lip, the flight, the overhead. */
    static double jumpTicks(Jump j, double px, double pz, double speed) {
        double backX = j.rx() - px, backZ = j.rz() - pz;
        boolean behind = backX * j.ux() + backZ * j.uz() < -0.3;
        double back = behind ? Math.hypot(backX, backZ) / 0.216 : 0; // walking backwards, no sprint
        double runFrom = behind ? Math.hypot(j.tx() - j.rx(), j.tz() - j.rz()) : Math.hypot(j.tx() - px, j.tz() - pz);
        double run = runFrom / Math.max(0.2, behind ? 0.22 : speed);
        double landS = Math.hypot(j.lx() + 0.5 - j.tx(), j.lz() + 0.5 - j.tz());
        double flight = 1 + Math.max(0, landS - 0.47) / AIR;
        return back + run + flight + OVERHEAD + (j.style().standing() ? 12 : 0) + (j.style().brake() ? 4 : 0);
    }

    /**
     * The jump that saves the most time over walking the planned route, or null if none saves {@link #MIN_SAVED} ticks. {@code route}: the
     * next route positions in order (feet x, y, z; block centres), walked at {@code speed} blocks a tick. Landings are route blocks within reach
     * (the arc may come down elsewhere on that platform; timing goes on from the route point nearest the landing). Only landings that cost
     * no health, and at least {@code minMargin} of room on the landing.
     */
    public static Shortcut shortcut(Ground g, double px, double pz, int feetY, double[][] route, double speed, double minMargin) {
        int n = route.length;
        if (n < 3) return null;
        double[] cum = new double[n];
        double lx0 = px, lz0 = pz, ly0 = feetY;
        for (int i = 0; i < n; i++) { // walking distance along the route (a step up or down counts as a block)
            cum[i] = (i == 0 ? 0 : cum[i - 1]) + Math.hypot(route[i][0] - lx0, route[i][2] - lz0) + Math.abs(route[i][1] - ly0) * 0.5;
            lx0 = route[i][0];
            lz0 = route[i][2];
            ly0 = route[i][1];
        }
        Shortcut best = null;
        java.util.Set<Long> tried = new java.util.HashSet<>();
        for (int k = 2; k < n; k++) {
            int lx = (int) Math.floor(route[k][0]), ly = (int) Math.floor(route[k][1] + 0.01), lz = (int) Math.floor(route[k][2]);
            int dy = ly - feetY;
            if (dy > 1 || dy < -3 || fallDamage(dy) > 0) continue;
            double d = Math.hypot(lx + 0.5 - px, lz + 0.5 - pz);
            if (d < 1.2 || d > 10.5 || cum[k] - d < MIN_SAVED * speed * 0.5) continue; // the route itself is about as short
            if (!tried.add(((long) lx << 32) ^ ((long) ly << 20) ^ lz) || !g.standable(lx, ly, lz)) continue;
            Jump j = check(g, px, pz, feetY, lx, ly, lz);
            if (j == null || j.margin() < minMargin) continue;
            // where the jump comes down, rejoin the route at its nearest point on that level
            int m = -1;
            double md = 1e9;
            for (int i = 0; i < n; i++) {
                if ((int) Math.floor(route[i][1] + 0.01) != j.ly()) continue;
                double e = Math.hypot(route[i][0] - (j.lx() + 0.5), route[i][2] - (j.lz() + 0.5));
                if (e < md) {
                    md = e;
                    m = i;
                }
            }
            if (m < 0 || md > 3) continue;
            double saved = cum[m] / speed - jumpTicks(j, px, pz, speed) - md / speed;
            if (saved >= MIN_SAVED && (best == null || saved > best.saved())) best = new Shortcut(j, saved);
        }
        return best;
    }

    /**
     * The jump toward one candidate block (it sets the direction): leave from the lip of the block the walker stands on, cross one clean gap,
     * and come down on the platform beyond (at the candidate's level), wherever along it the arc lands. Null if the arc misses it.
     */
    static Jump check(Ground g, double px, double pz, int feetY, int lx, int ly, int lz) {
        return check(g, px, pz, feetY, lx, ly, lz, false);
    }

    static Jump check(Ground g, double px, double pz, int feetY, int lx, int ly, int lz, boolean marginal) {
        double cx = lx + 0.5, cz = lz + 0.5, d = Math.hypot(cx - px, cz - pz);
        double ux = (cx - px) / d, uz = (cz - pz) / d;
        double lip = -1, near = Double.NaN, far = Double.NaN;
        boolean gap = false;
        int base = Math.max(feetY, ly);
        for (double s = 0; s <= 12; s += 0.05) {
            int x = (int) Math.floor(px + ux * s), z = (int) Math.floor(pz + uz * s);
            if (!gap) {
                if (g.standable(x, feetY, z)) lip = s;
                else gap = true;
            }
            if (gap) {
                boolean ground = g.standable(x, ly, z);
                if (Double.isNaN(near)) {
                    if (ground) near = s;
                    else if (ly != feetY && (g.standable(x, feetY, z) || g.standable(x, feetY - 1, z))) return null; // other ground first
                } else if (ground) {
                    far = s + 0.05;
                } else {
                    break; // the far platform ends here
                }
            }
            if (Double.isNaN(near)) // headroom over the gap, for the whole body (0.6 wide: a pillar beside the centre line was flown into)
                for (double side = -HALF_WIDTH; side <= HALF_WIDTH + 1e-9; side += HALF_WIDTH) {
                    int bx = (int) Math.floor(px + ux * s - uz * side), bz = (int) Math.floor(pz + uz * s + ux * side);
                    for (int h = base; h <= base + 2; h++) if (!g.passable(bx, h, bz)) return null;
                }
        }
        if (!gap || lip < 0 || Double.isNaN(near) || Double.isNaN(far)) return null;
        // run-up start: 2.2 blocks before the lip, as far back as the ground goes
        double rx = px, rz = pz, back = lip;
        for (double s = lip; s >= lip - 2.2; s -= 0.1) {
            if (!g.standable((int) Math.floor(px + ux * s), feetY, (int) Math.floor(pz + uz * s))) break;
            rx = px + ux * s;
            rz = pz + uz * s;
            back = s;
        }
        double runLen = lip + LIP - back;
        double takeRun = lip + LIP, takeStand = lip + STAND_LIP;
        // the way to jump it: from the run-up or from a stop at the lip, forward held or let go early, braking on landing or not; the one that
        // comes down nearest the middle wins, the plainer one (run, held, no brake) when it has room enough (0.45)
        Style best = null;
        double bestScore = -1e9, bestMargin = 0, land = 0;
        int[] releases = {0, 3, 4, 5, 6, 7, 8, 9, 10, 11};
        for (int standing = 0; standing <= 1; standing++) {
            if (standing == 0 && runLen < 0.6) continue;
            double speed = standing == 1 ? 0 : runSpeed(runLen), take = standing == 1 ? takeStand : takeRun;
            double nearT = near - take, farT = far - take;
            for (int release : releases) {
                Flight f = fly(speed, release, ly - feetY, nearT, marginal);
                if (f == null) continue;
                for (int brake = 0; brake <= 1; brake++) {
                    double rest = f.s() + slide(f.d(), brake == 1);
                    double margin = Math.min(f.s() + HALF_WIDTH - nearT, farT + HALF_WIDTH - rest);
                    if (margin < 0.15) continue; // overshoots the platform, or lands on its very edge
                    double score = Math.min(margin, 0.45) - standing * 0.1 - (release > 0 ? 0.03 : 0) - brake * 0.03;
                    if (score > bestScore) {
                        bestScore = score;
                        bestMargin = margin;
                        best = new Style(standing == 1, release, brake == 1);
                        land = f.s();
                    }
                }
            }
        }
        if (best == null) return null;
        double margin = bestMargin, take = best.standing() ? takeStand : takeRun;
        double ls = take + land;
        int tx = (int) Math.floor(px + ux * ls), tz = (int) Math.floor(pz + uz * ls);
        if (best.standing()) { // no run-up: walk to just short of the lip, then creep to it and stop
            double from = Math.max(back, take - 0.6);
            rx = px + ux * from;
            rz = pz + uz * from;
        }
        return new Jump(rx, rz, px + ux * take, pz + uz * take, ux, uz, tx, ly, tz, margin, best);
    }
}
