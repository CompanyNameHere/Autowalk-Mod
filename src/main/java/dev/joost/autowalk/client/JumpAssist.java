package dev.joost.autowalk.client;

import dev.joost.autowalk.core.Cell;
import dev.joost.autowalk.core.Controls;
import dev.joost.autowalk.core.ParkourJump;
import dev.joost.autowalk.core.ParkourRoute;
import dev.joost.autowalk.mc.McWorldView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Parkour mode's own jump ({@link ParkourJump}), done the way a player does it: when the path-finder has no way on and a platform is in
 * reach, aim at the landing (the view flicks there like a mouse), walk back for a run-up if needed, sprint to the lip, jump at the lip, hold
 * forward and sprint in the air, land. Then the walk goes on from there.
 */
final class JumpAssist {
    private JumpAssist() {}

    private enum Phase { BACK, RUN, EDGE, AIR, SETTLE, NEXT }

    private static ParkourJump.Jump jump;
    private static Phase phase;
    private static int ticks, feetY, airTicks, settleTicks, stillTicks;
    private static double lastX, lastZ, speed;
    static int jumps, misses;
    /** Jumps that did not work this walk (landing block), never tried again; and how many misses this walk (3 = no more own jumps). */
    private static final java.util.Set<Long> tabu = new java.util.HashSet<>();
    private static int walkMisses;

    /** A new walk: forget what failed on the last one. */
    static void reset() {
        AdvancedJump.reset();
        advTried = 0;
        jump = null;
        tabu.clear();
        walkMisses = 0;
        shortcutClock = 0;
        reportedNone = false;
        routeTried = 0;
        routeFloor = Double.NaN;
    }

    private static long key(int x, int y, int z) {
        return ((long) x << 38) ^ ((long) (y & 0xfff) << 26) ^ (z & 0x3ffffff);
    }

    static boolean active() {
        return jump != null || AdvancedJump.active();
    }

    static void cancel() {
        AdvancedJump.cancel();
        jump = null;
        routeFloor = Double.NaN;
    }

    /** Cells looked up once per search (a jump check samples the same few blocks hundreds of times). */
    private static ParkourJump.Ground ground(LocalPlayer p, boolean safe) {
        var view = new McWorldView(p.level());
        var cells = new java.util.HashMap<Long, Cell>();
        java.util.function.Function<int[], Cell> at = c -> cells.computeIfAbsent(key(c[0], c[1], c[2]), k -> view.at(c[0], c[1], c[2]));
        return new ParkourJump.Ground() {
            Cell cell(int x, int y, int z) {
                return at.apply(new int[] {x, y, z});
            }

            final java.util.Map<Long, Boolean> wholes = new java.util.HashMap<>();

            boolean whole(int x, int y, int z) {
                return wholes.computeIfAbsent(key(x, y, z), k -> {
                    var pos = new net.minecraft.core.BlockPos(x, y, z);
                    var st = p.level().getBlockState(pos);
                    return st.isCollisionShapeFullBlock(p.level(), pos) || AdvancedJump.groundLike(st.getCollisionShape(p.level(), pos));
                });
            }

            public boolean standable(int x, int y, int z) {
                if (!tabu.isEmpty() && tabu.contains(key(x, y, z))) return false; // landings that failed this walk do not count as landings
                if (cell(x, y - 1, z) != Cell.SOLID || cell(x, y, z) != Cell.AIR || cell(x, y + 1, z) != Cell.AIR) return false;
                if (!whole(x, y - 1, z)) return false; // a fence or slab is no whole-block landing (AdvancedJump plans those)
                if (safe) // a shortcut never lands next to a berry bush, cactus, magma or lava
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++)
                            for (int dy = -1; dy <= 1; dy++) {
                                Cell c = cell(x + dx, y + dy, z + dz);
                                if (c == Cell.CONTACT || c == Cell.HAZARD) return false;
                            }
                return true;
            }

            public boolean passable(int x, int y, int z) {
                return cell(x, y, z) == Cell.AIR;
            }
        };
    }

    /** The path-finder is stuck: look for a jump toward the goal; true if one starts. */
    private static int settled;
    private static double seenX, seenZ;

    /** Every client tick of a walk: how long the walker has stood still on the ground. */
    static void observe(LocalPlayer p) {
        boolean still = p.onGround() && Math.hypot(p.getX() - seenX, p.getZ() - seenZ) < 0.03;
        settled = still ? settled + 1 : 0;
        seenX = p.getX();
        seenZ = p.getZ();
    }

    static boolean maybeStart(Minecraft mc, LocalPlayer p, dev.joost.autowalk.core.Pos goal) {
        if (!AutowalkConfig.parkour || jump != null || !p.onGround() || p.isInWater() || walkMisses >= 3 || AutoEat.busy()) return false; // (not mid-meal)
        // stop first, then work out the jump (planned while still sliding from a landing, the run-up back-step carried the walker off a pillar)
        if (settled < 3) return false;
        // stuck among monsters (Baritone's avoidance found no way past them): standing to plan and run up a jump is when they hit
        // (both no-shield nights died on a snowy ridge at x ~1810-1845, re-planning jumps with zombies 1-2 blocks away)
        if (monsterNear(p, 6)) return false;
        feetY = Mth.floor(p.getY() + 0.1);
        int maxDamage = 0; // even with no other way on, never a landing that hurts (down 3+); the walk then ends "no path" and the player decides
        // fences, slabs, ladders around: the whole-block model does not hold there; simulate the real shapes instead (once per spot)
        long here = key(p.getBlockX(), feetY, p.getBlockZ()) ^ ((long) goal.x() * 31 + goal.z());
        if (here != advTried && (AdvancedJump.advancedArea(p) || (PLAN_ALL && AdvancedJump.island(p)))) {
            advTried = here;
            if (AdvancedJump.start(p, goal)) return takenOver(p, "stuck");
        }
        var g = ground(p, false);
        // first a route through the platforms around (a chain of jumps, even one that starts away from the goal), worked out once per spot;
        // then the single jump that gets nearest the goal
        ParkourJump.Jump j = null;
        long spot = key(p.getBlockX(), feetY, p.getBlockZ()) ^ ((long) goal.x() * 31 + goal.z());
        if (spot != routeTried) {
            routeTried = spot;
            var plan = route(p, g, goal);
            if (plan != null) {
                j = plan.jump();
                // a route that first leads away from the goal is jumped all the way (see next()): handed back after its first jump, the
                // path-finder's partial path toward the goal took the walker back onto the platform it came from (seed 1 #44, seed 4 #36)
                routeFloor = plan.fromDist();
                routeGoal = goal;
            }
        }
        if (j == null) j = ParkourJump.find(g, p.getX(), p.getZ(), feetY, goal.x() + 0.5, goal.z() + 0.5, maxDamage);
        if (j == null) { // a jump that needs a good run-up, only where a miss falls into water or a block down
            j = ParkourJump.find(g, p.getX(), p.getZ(), feetY, goal.x() + 0.5, goal.z() + 0.5, maxDamage, true);
            if (j != null && !harmlessMiss(p, j)) j = null;
        }
        if (j == null) {
            if (!reportedNone) {
                reportedNone = true;
                AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: stuck, no jump from %.2f,%.2f,%.2f (feet %d, on %s) toward %s",
                        p.getX(), p.getY(), p.getZ(), feetY, new McWorldView(p.level()).at(Mth.floor(p.getX()), feetY - 1, Mth.floor(p.getZ())), goal));
            }
            return false;
        }
        begin(p, j, "parkour: jumping to %d,%d,%d (margin %.2f)");
        return true;
    }

    /** Route reach (blocks around the walker) and its search budget (a hitch while standing still). */
    private static final int ROUTE_RADIUS = 32;
    private static final long ROUTE_BUDGET = 120_000_000L;

    private static ParkourRoute.Plan route(LocalPlayer p, ParkourJump.Ground g, dev.joost.autowalk.core.Pos goal) {
        long t0 = System.nanoTime();
        var plan = ParkourRoute.plan(g, p.getX(), p.getZ(), feetY, goal.x() + 0.5, goal.z() + 0.5, ROUTE_RADIUS, ROUTE_BUDGET);
        AutowalkClient.debugLine(plan == null ? String.format(java.util.Locale.ROOT, "parkour: no route (%.0f ms)", (System.nanoTime() - t0) / 1e6)
                : String.format(java.util.Locale.ROOT, "parkour: route of %d jumps to %d,%d,%d, %.0f -> %.0f from the goal (%.0f ms)", plan.jumps(), plan.ex(), plan.ey(),
                        plan.ez(), plan.fromDist(), plan.toDist(), (System.nanoTime() - t0) / 1e6));
        return plan;
    }

    /**
     * On a route (NaN: none): how near the goal the platforms stood on so far get. While the walker's platform is no nearer than that, the
     * route's next jump is taken straight away instead of handing back to the path-finder.
     */
    private static double routeFloor = Double.NaN;
    private static dev.joost.autowalk.core.Pos routeGoal;

    /** Landed on a route: stand still, then its next jump (true), or hand back to the path-finder (false). */
    /**
     * On a route away from the goal (see {@link #next}): its next landing (feet block) from where the walker stands, or null when the route is
     * done (nearer the goal than anywhere before on it, or no better way on). For {@link AdvancedJump}, which jumps it by simulation.
     */
    static int[] nextRouteLanding(LocalPlayer p) {
        if (Double.isNaN(routeFloor) || routeGoal == null) return null;
        feetY = Mth.floor(p.getY() + 0.1);
        var plan = route(p, ground(p, false), routeGoal);
        double floor = routeFloor;
        if (plan == null || plan.fromDist() < floor - 1.0 || plan.toDist() >= floor - 1.0) {
            routeFloor = Double.NaN;
            return null;
        }
        routeFloor = Math.min(floor, plan.fromDist());
        return new int[] {plan.jump().lx(), plan.jump().ly(), plan.jump().lz()};
    }

    static dev.joost.autowalk.core.Pos routeGoal() {
        return routeGoal;
    }

    private static boolean next(LocalPlayer p) {
        if (settled < 3) return ++ticks < 60; // (stopping first, as in maybeStart; 3 s at most)
        feetY = Mth.floor(p.getY() + 0.1);
        var plan = route(p, ground(p, false), routeGoal);
        double floor = routeFloor;
        if (plan == null || plan.fromDist() < floor - 1.0 || plan.toDist() >= floor - 1.0) {
            // nearer the goal than anywhere before on the route (the path-finder will not turn back from here), or no better way on
            AutowalkClient.debugLine(plan == null || plan.toDist() >= floor - 1.0 ? "parkour: route ends here" : "parkour: route made progress, walking on");
            routeFloor = Double.NaN;
            jump = null;
            return false;
        }
        routeFloor = Math.min(floor, plan.fromDist());
        begin(p, plan.jump(), "parkour: on along the route, jumping to %d,%d,%d (margin %.2f)");
        return true;
    }

    private static int shortcutClock;
    private static boolean reportedNone;
    private static long routeTried, advTried;
    /** Plan every jump by simulation on a parkour course (a small platform), not only among odd blocks (-Dautowalk.parkour.planall=false: off). */
    static final boolean PLAN_ALL = !"false".equals(System.getProperty("autowalk.parkour.planall"));
    /** -Dautowalk.parkour.shortcuts=false: own jumps only when stuck (for A/B runs). */
    private static final boolean SHORTCUTS = !"false".equals(System.getProperty("autowalk.parkour.shortcuts"));
    /** -Dautowalk.parkour.simshortcuts=false: shortcuts off the route by the whole-block model only (A/B). */
    private static final boolean SIM_SHORTCUTS = !"false".equals(System.getProperty("autowalk.parkour.simshortcuts"));

    /**
     * While walking a planned route: a jump that is quicker than the route (across a gap the route walks round, diagonally where the
     * path-finder only jumps straight, down a block across a gap), never one that costs health. True if one starts.
     */
    static boolean maybeShortcut(Minecraft mc, LocalPlayer p, dev.joost.autowalk.backend.WalkSession s) {
        // (every tick while a shortcut is being weighed: its answer is acted on at once, the walker moves on meanwhile)
        if (!AutowalkConfig.parkour || !SHORTCUTS || jump != null || walkMisses >= 3 || AutoEat.busy()
                || (++shortcutClock % 5 != 0 && AutowalkClient.walkAge(p) >= 12 && !AdvancedJump.weighing())) return false;
        // standing still on a course (an island, or on a post, bars, a ladder's top: the start of a walk, Baritone thinking): our planner at once,
        // before Baritone gets stuck (at the very start of a walk too: with its path cached Baritone set off before the walker had stood still 3 ticks).
        // Not merely near odd blocks, and not on open ground: dirt paths and farmland made it take over all through villages, and a takeover
        // on a hill terrace chain-jumped the country past the path-finder's route. Not with monsters about or a fight on either.
        var v = p.getDeltaMovement();
        boolean fresh = AutowalkClient.walkAge(p) < 12 && Math.hypot(v.x, v.z) < 0.005;
        if ((settled >= 3 || fresh) && p.onGround()) {
            int feet = Mth.floor(p.getY() + 0.1);
            long here = key(p.getBlockX(), feet, p.getBlockZ()) ^ ((long) s.goal().x() * 31 + s.goal().z());
            if (here != advTried && calm(p) && (AdvancedJump.onOddBlock(p) || (PLAN_ALL && AdvancedJump.island(p)))) {
                advTried = here;
                if (AdvancedJump.start(p, s.goal())) return takenOver(p, fresh ? "walk start" : "standing");
            }
        }
        if (!p.onGround() || !calm(p)) return false;
        var route = new java.util.ArrayList<double[]>();
        double[] last = null;
        for (int i = 1; i <= 40; i++) {
            double[] q = s.pointAhead(p, i);
            if (q == null) break;
            if (last != null && last[0] == q[0] && last[1] == q[1] && last[2] == q[2]) break; // the end of what is planned
            route.add(q);
            last = q;
        }
        if (route.size() < 3) return false;
        feetY = Mth.floor(p.getY() + 0.1);
        double speed = p.isSprinting() ? 0.28 : 0.216;
        // a jump worked out by simulation that beats the route (course 3: walkways join every pad into one big platform, so the planner's
        // small-platform rule never let it drive there); while one is being weighed the whole-block shortcut waits for its answer
        if (PLAN_ALL && SIM_SHORTCUTS && AdvancedJump.shortcut(p, s.goal(), route.toArray(double[][]::new), speed)) {
            shortcuts++;
            return true;
        }
        if (AdvancedJump.weighing()) return false;
        var g = ground(p, true);
        var sc = ParkourJump.shortcut(g, p.getX(), p.getZ(), feetY, route.subList(0, Math.min(30, route.size())).toArray(double[][]::new), speed, 0.3);
        if (sc == null || lavaBelow(p, sc.jump())) return false;
        begin(p, sc.jump(), "parkour: shortcut to %d,%d,%d (margin %.2f, saves " + Math.round(sc.saved()) + " ticks)", true);
        shortcuts++;
        return true;
    }

    static int shortcuts;

    /**
     * Nothing that needs the controls or makes a jump a gamble: not in water or lava, health 10 or more, no server setbacks, no fight, hunt, shield
     * or meal, no monster within 10 (no lining up with monsters about) and no shooter within 24 (a stray 11 blocks off shot a walker that stood
     * re-planning a jump on a mountain path from 14 health to 4). Own jumps start, and chains of them go on, only then (unless stuck).
     */
    static boolean calm(LocalPlayer p) {
        if (p.isInWater() || p.isInLava() || p.getHealth() < 10 || AutowalkClient.careful()) return false;
        if (AutoFight.active() || AutoFight.collecting() || AutoFight.hunting() || AutoShield.active() || AutoEat.busy()) return false;
        return p.level().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, p.getBoundingBox().inflate(24), e -> e.isAlive()
                && e instanceof net.minecraft.world.entity.monster.Enemy && (e.distanceToSqr(p) < 100 || e instanceof net.minecraft.world.entity.monster.RangedAttackMob)).isEmpty();
    }

    /** A monster (melee or not) within r blocks. */
    static boolean monsterNear(LocalPlayer p, double r) {
        return !p.level().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, p.getBoundingBox().inflate(r), e -> e.isAlive()
                && e instanceof net.minecraft.world.entity.monster.Enemy && e.distanceToSqr(p) < r * r).isEmpty();
    }

    /** A jump is being played (run-up, flight, landing): the shield, fight-back and meals wait (using an item slows the body mid-jump). */
    static boolean committed() {
        return AdvancedJump.running() || (jump != null && phase != Phase.BACK && phase != Phase.NEXT);
    }
    /** Times the simulation planner took over from the path-finder this run (counted by the world test). */
    static int takeovers;

    private static boolean takenOver(LocalPlayer p, String when) {
        takeovers++;
        AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "parkour: planner takes over (%s) at %.1f,%.1f,%.1f: %s", when, p.getX(), p.getY(), p.getZ(), AdvancedJump.why(p)));
        return true;
    }

    /** Lava (or fire) under the flight line: a slip there is not worth any time saved. */
    private static boolean lavaBelow(LocalPlayer p, ParkourJump.Jump j) {
        var view = new McWorldView(p.level());
        double len = Math.hypot(j.lx() + 0.5 - j.tx(), j.lz() + 0.5 - j.tz());
        for (double s = 0; s <= len; s += 0.5) {
            int x = Mth.floor(j.tx() + j.ux() * s), z = Mth.floor(j.tz() + j.uz() * s);
            for (int y = feetY - 1; y >= feetY - 10; y--) {
                Cell c = view.at(x, y, z);
                if (c == Cell.HAZARD) return true;
                if (c == Cell.SOLID) break;
            }
        }
        return false;
    }

    /** Under the whole flight line, the first thing below the take-off level is water, or ground at most a block down (a fall from the jump's top that does not hurt). */
    private static boolean harmlessMiss(LocalPlayer p, ParkourJump.Jump j) {
        var view = new McWorldView(p.level());
        double len = Math.hypot(j.lx() + 0.5 - j.tx(), j.lz() + 0.5 - j.tz());
        for (double s = 0; s <= len; s += 0.3) {
            int x = Mth.floor(j.tx() + j.ux() * s), z = Mth.floor(j.tz() + j.uz() * s);
            boolean ok = false;
            for (int y = feetY - 1; y >= feetY - 40; y--) {
                Cell c = view.at(x, y, z);
                if (c == Cell.AIR) continue;
                ok = c == Cell.WATER || (c == Cell.SOLID && y >= feetY - 2);
                break;
            }
            if (!ok) return false;
        }
        return true;
    }

    /** One of the simulation's own jumps missed: it counts toward the walk's 3 (then no more own jumps this walk). */
    static void countMiss() {
        walkMisses++; // (the harness's count is AdvancedJump.missed)
    }

    /** A landing the simulation found no sure jump to: the whole-block planners do not choose it again this walk. */
    static void ruleOut(int x, int y, int z) {
        tabu.add(key(x, y, z));
    }

    private static void begin(LocalPlayer p, ParkourJump.Jump j, String what) {
        begin(p, j, what, false);
    }

    private static void begin(LocalPlayer p, ParkourJump.Jump j, String what, boolean shortcut) {
        // parkour courses: the whole-block planners choose where to land, the simulation works out the jump (theirs missed where it did not)
        if (PLAN_ALL && AdvancedJump.startToward(p, shortcut ? AutowalkClient.session().goal() : routeGoal != null ? routeGoal : AutowalkClient.session().goal(), j.lx(), j.ly(), j.lz(), shortcut)) {
            AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, what, j.lx(), j.ly(), j.lz(), j.margin()) + ", by simulation");
            jump = null;
            return;
        }
        jump = j;
        // walk back for a run-up only if its start is behind; with room ahead (or already running) the run starts from here
        double bx = j.rx() - p.getX(), bz = j.rz() - p.getZ();
        // (and only if the walker is on the jump line already: one planned from a neighbouring block starts with the walk to it)
        boolean onLine = Math.abs(bx * j.uz() - bz * j.ux()) < 0.25;
        phase = Math.hypot(bx, bz) > 0.6 && (!onLine || bx * j.ux() + bz * j.uz() < -0.3) ? Phase.BACK : j.style().standing() ? Phase.EDGE : Phase.RUN;
        lastX = p.getX();
        lastZ = p.getZ();
        stillTicks = 0;
        ticks = 0;
        AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, what, j.lx(), j.ly(), j.lz(), j.margin())
                + (j.style().equals(ParkourJump.Style.RUN) ? "" : " " + (j.style().standing() ? "standing" : "running") + (j.style().release() > 0 ? ", lets go at " + j.style().release() : "")
                        + (j.style().brake() ? ", brakes" : "")));
    }

    /** Client tick while active; false once done (landed, or missed). */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        if (!committed() && (AutoShield.active() || AutoFight.active())) { // they need the hands and the view: the jump can wait
            AutowalkClient.debugLine("parkour: the shield or a fight needs the controls, handing back");
            cancel();
            return false;
        }
        if (AdvancedJump.active()) return AdvancedJump.tick(mc, p);
        if (jump == null) return false;
        if (phase == Phase.NEXT) return next(p);
        ticks++;
        // eyes along the jump line toward the landing (not the landing block's centre: up to ~15 degrees off, and the boost goes where you look)
        Vec3 along = new Vec3(jump.tx() + jump.ux() * 4, jump.ly() + 0.6, jump.tz() + jump.uz() * 4);
        AutowalkClient.lookAt(p, along);
        if (p.getY() < Math.min(feetY, jump.ly()) - 2.5 || ticks > (phase == Phase.AIR ? 120 : 100) || p.isInWater()) { // missed it
            misses++;
            walkMisses++;
            routeFloor = Double.NaN;
            tabu.add(key(jump.lx(), jump.ly(), jump.lz()));
            AutowalkClient.debugLine("parkour: missed the jump (" + (phase == Phase.AIR ? "in the air" : "never got to the take-off: " + phase) + ")");
            jump = null;
            return false;
        }
        if (phase == Phase.AIR && p.onGround() && airTicks > 3) { // came down
            if (jump.style().brake()) {
                phase = Phase.SETTLE;
                settleTicks = 0;
                return true;
            }
            return landed();
        }
        if (phase == Phase.SETTLE && (++settleTicks > 5 || speed < 0.03)) return landed();
        return true;
    }

    private static boolean landed() {
        jumps++;
        AutowalkClient.debugLine("parkour: landed");
        if (!Double.isNaN(routeFloor) && Math.hypot(jump.lx() + 0.5 - (routeGoal.x() + 0.5), jump.lz() + 0.5 - (routeGoal.z() + 0.5)) < routeFloor - 1.0)
            routeFloor = Double.NaN; // landed nearer the goal than the route has been: the path-finder goes on from here
        if (!Double.isNaN(routeFloor)) { // still on the way round: the route's next jump, once stopped (the path-finder stays off meanwhile)
            phase = Phase.NEXT;
            ticks = 0;
            return true;
        }
        jump = null;
        return false;
    }

    /** Movement keys while active (relative to the view, as everything else; the walk loop presses them as real keys). */
    static void movementInput(Input in, LocalPlayer p) {
        if (AdvancedJump.active()) {
            AdvancedJump.movementInput(in, p);
            return;
        }
        if (jump == null) return;
        speed = Math.hypot(p.getX() - lastX, p.getZ() - lastZ); // real displacement (the velocity field is friction-cut at input time)
        lastX = p.getX();
        lastZ = p.getZ();
        double yawRun = Math.toDegrees(Math.atan2(-jump.ux(), jump.uz()));
        float off = Math.abs(Mth.wrapDegrees(p.getYRot() - (float) yawRun));
        boolean facing = off < 6;
        double along = (p.getX() - jump.tx()) * jump.ux() + (p.getZ() - jump.tz()) * jump.uz();
        in.jumping = false;
        switch (phase) {
            case BACK -> { // walk back to the run-up start (facing the jump already, so this is a backstep), slowing down for it (on a pillar)
                double dist = Math.hypot(jump.rx() - p.getX(), jump.rz() - p.getZ());
                if (dist < 0.35 || (dist < 0.5 && speed < 0.02)) {
                    phase = jump.style().standing() ? Phase.EDGE : Phase.RUN;
                    stop(in);
                    break;
                }
                if (dist > speed * 1.6 || speed < 0.02) setKeys(in, p, Math.toDegrees(Math.atan2(-(jump.rx() - p.getX()), jump.rz() - p.getZ())), false);
                else stop(in); // coast the rest of the way
            }
            case RUN -> {
                if (!facing && Math.hypot(jump.tx() - p.getX(), jump.tz() - p.getZ()) < 1.5) { // not lined up yet: wait at the lip
                    stop(in);
                    break;
                }
                // along the line (steering onto it with the keys tapped W / W+A cut the run-up to 0.22-0.27 a tick and jumps came down short;
                // steering with the view instead deadlocked at the lip; the back-step to the run-up start puts the walker on the line)
                setKeys(in, p, yawRun, true);
                if (along > -0.04 && p.onGround()) takeOff(in); // at the very lip (the body may hang 0.29 past the edge and still stand)
            }
            case EDGE -> { // creep to the edge and stop there, then jump from the stop (a short hop, or off a pillar)
                double slide = speed * 1.2; // what the walk carries on after letting go
                if (along < -0.12 - slide || (along < -0.3 && speed < 0.01)) {
                    setKeys(in, p, yawRun, false);
                    stillTicks = 0;
                } else {
                    stop(in);
                    stillTicks = speed < 0.015 ? stillTicks + 1 : 0;
                    if (stillTicks >= 2 && off < 3 && p.onGround()) {
                        setKeys(in, p, yawRun, true);
                        takeOff(in);
                    }
                }
            }
            case AIR -> { // forward (and sprint) held until the planned tick, then let go so the jump comes down shorter
                airTicks++;
                int release = jump.style().release();
                if (release == 0 || airTicks < release) setKeys(in, p, yawRun, true);
                else {
                    stop(in);
                    p.setSprinting(false);
                }
            }
            case SETTLE -> { // back pressed until it stops on the landing
                if (speed > 0.03) setKeys(in, p, yawRun + 180, false);
                else stop(in);
                p.setSprinting(false);
            }
            case NEXT -> { // standing still for the route's next jump
                stop(in);
                p.setSprinting(false);
            }
        }
    }

    private static void takeOff(Input in) {
        in.jumping = true;
        phase = Phase.AIR;
        airTicks = 1;
    }

    private static void stop(Input in) {
        in.forwardImpulse = 0;
        in.leftImpulse = 0;
    }

    private static void setKeys(Input in, LocalPlayer p, double heading, boolean sprint) {
        var c = new Controls((float) heading, true, false, sprint);
        in.forwardImpulse = c.forwardInput(p.getYRot());
        in.leftImpulse = c.leftInput(p.getYRot());
        if (sprint && in.forwardImpulse > 0.7f) p.setSprinting(true);
    }
}
