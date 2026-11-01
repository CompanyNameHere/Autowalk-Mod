package dev.joost.autowalk.backend;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.event.events.PathEvent;
import baritone.api.event.listener.AbstractGameEventListener;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import dev.joost.autowalk.client.AutowalkConfig;
import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.core.RoadBlocks;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Baritone doing the path-finding and walking. We configure it as a pure walker: it never breaks or places blocks,
 * touches the inventory, throws buckets, or parkours, and it moves with "free look" so the camera stays ours.
 */
final class BaritoneSession implements WalkSession {
    /** The event listener is registered once for the whole game; it forwards to whichever session is current. */
    private static BaritoneSession current;
    private static boolean listening;
    private static boolean configured;

    /** A destination with tolerance, like our own arrival rule: within {@code radius} horizontally (and one block vertically if y is given). */
    private record ArrivalGoal(Pos goal, int radius) implements Goal {
        @Override
        public boolean isInGoal(int x, int y, int z) {
            return Math.abs(x - goal.x()) <= radius && Math.abs(z - goal.z()) <= radius
                    && (goal.isAnyY() || Math.abs(y - goal.y()) <= 1);
        }

        @Override
        public double heuristic(int x, int y, int z) {
            double dx = Math.max(0, Math.abs(x - goal.x()) - radius);
            double dz = Math.max(0, Math.abs(z - goal.z()) - radius);
            double base = goal.isAnyY() ? GoalXZ.calculate(dx, dz) : GoalBlock.calculate(dx, y - goal.y(), dz);
            return base * roadHeuristic + undergroundPenalty(x, y, z);
        }

        @Override
        public String toString() {
            return "ArrivalGoal{" + goal + " r" + radius + "}";
        }
    }

    /**
     * "Take paths": moves onto roads cost less (BaritoneRoads, via a mixin on Baritone's A*), and the distance estimate is scaled down to
     * match ({@link RoadBlocks#HEURISTIC_WEIGHT}), or the search never tries a road off the straight line (its discount only shows once walked).
     */
    private static volatile double roadHeuristic = 1.0;

    static void applyPaths(boolean on) {
        dev.joost.autowalk.compat.BaritoneRoads.active = on;
        roadHeuristic = on ? RoadBlocks.HEURISTIC_WEIGHT : 1.0;
    }

    /**
     * Caves and mineshafts are slow, dark, full of cobwebs and monsters that spawn there whatever the time: the route search is steered to the
     * surface by treating positions well below the ground as "further from the goal" (a bias in the heuristic, not a ban: if the only way is
     * underground it still goes). Heights come from the loaded chunks (0 where not loaded) and are cached per column.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Long, Integer> SURFACE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final boolean SURFACE_BIAS = !"0".equals(System.getenv("AUTOWALK_SURFACE")); // (env switch: A/B tests only)

    static double undergroundPenalty(int x, int y, int z) {
        if (!SURFACE_BIAS) return 0;
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level == null) return 0;
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Integer top = SURFACE.get(key);
        if (top == null) {
            var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
            top = chunk == null ? Integer.MIN_VALUE : chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            SURFACE.put(key, top);
        }
        if (top == Integer.MIN_VALUE) return 0;
        int depth = top - y;
        return depth > 4 ? 6.0 * (depth - 4) : 0; // ~1.3 blocks of walking per block of depth below 4
    }

    private static final double NEAR_ENOUGH = 8.0;
    private static final int GIVE_UP_IDLE_TICKS = 40;

    private final IBaritone baritone;
    private final Pos goal;
    private final int radius;
    private final List<String> events = new ArrayList<>();
    private State state = State.RUNNING;
    private String detail = "";
    private int ticks;
    private int replans;
    private int idleTicks;
    private boolean calcFailed;
    /** "No path" is often transient (monsters crowding the avoidance costs, chunks still loading): retry a few times, without mob avoidance, before giving up. */
    private int retries;
    private int restoreAvoidAt;
    /** Last resort when even the retries find no way (a pit it cannot climb out of): dig and build for a while, then back to walker mode. */
    private boolean digTried;
    /** Baritone cannot plan from open deep water: swim toward the goal by hand (staying afloat) and keep asking it again. */
    private int swimTicks, swimRounds, swimBlocked;
    /** Last spot stood on dry land: the way back out of water Baritone cannot plan from. */
    private double landX = Double.NaN, landZ;
    private static final int MAX_SWIM_ROUNDS = 10;
    private int digUntil;
    private static final int MAX_RETRIES = 4;
    /** Mob avoidance by retry stage: strong first; if Baritone then finds no path, weaker and weaker, and off only as the last resort. */
    private static final double[] AVOID_COEF = {Double.parseDouble(System.getenv().getOrDefault("AUTOWALK_AVOID_COEF", "5")), 3, 2, 0, 0}; // (env: A/B tests only)
    private static final int[] AVOID_RADIUS = {Integer.parseInt(System.getenv().getOrDefault("AUTOWALK_AVOID_RADIUS", "14")), 9, 5, 0, 0};

    /** Stage 0 = full strength ... stage 3+ = off. */
    static void applyAvoidance(int stage) {
        Settings s = BaritoneAPI.getSettings();
        int i = Math.min(stage, AVOID_COEF.length - 1);
        s.avoidance.value = AutowalkConfig.avoidMonsters && AVOID_RADIUS[i] > 0;
        s.mobAvoidanceCoefficient.value = Math.max(1.0, AVOID_COEF[i]);
        s.mobAvoidanceRadius.value = Math.max(1, AVOID_RADIUS[i]);
        // From the second retry on, let a search run long enough to find a big detour (a ravine pool whose only way out is back and round:
        // Baritone stopped after its default 2 s and the walk failed 330 blocks short). Back to the defaults once a path works (stage 0).
        s.primaryTimeoutMS.value = stage >= 2 ? 4000L : s.primaryTimeoutMS.defaultValue;
        s.failureTimeoutMS.value = stage >= 2 ? 20000L : s.failureTimeoutMS.defaultValue;
    }
    private boolean stopping;
    private double lastX = Double.NaN, lastZ;
    private float travelHeading = Float.NaN;

    BaritoneSession(Pos goal, int radius) {
        this.goal = goal;
        this.radius = radius;
        configure();
        this.baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (!listening) {
            listening = true;
            baritone.getGameEventHandler().registerEventListener(new AbstractGameEventListener() {
                @Override
                public void onPathEvent(PathEvent event) {
                    if (current != null) current.onPath(event);
                }
            });
        }
        applyAvoidance(0); // follows the menu toggle and starts at full strength
        applyParkour();
        applyPaths(AutowalkConfig.takePaths);
        SURFACE.clear();
        current = this;
        ArrivalGoal g = new ArrivalGoal(goal, radius);
        log("baritone: goal " + g);
        baritone.getCustomGoalProcess().setGoalAndPath(g);
    }

    /**
     * A walker only. Applied once per game launch so that anything changed later with /autowalk setting sticks.
     */
    static void configure() {
        if (configured) return;
        configured = true;
        Settings s = BaritoneAPI.getSettings();
        s.allowBreak.value = false;
        s.allowPlace.value = false;
        s.allowInventory.value = false;
        s.allowWaterBucketFall.value = false;
        s.autoTool.value = false;
        s.allowParkour.value = false;
        s.allowParkourAscend.value = false;
        s.allowParkourPlace.value = false;
        s.freeLook.value = true;           // move without forcing the client camera
        s.blockFreeLook.value = false;
        s.smoothLook.value = false;
        s.chatControl.value = false;       // no '#' commands: this mod has its own
        s.chatControlAnyway.value = false;
        s.prefixControl.value = false;
        s.chatDebug.value = false;
        s.logAsToast.value = false;
        s.desktopNotifications.value = false;
        s.notificationOnPathComplete.value = false;
        s.logger.value = component -> {
            if (current != null) current.log("baritone says: " + component.getString());
        };
        // Route around hostile creatures Baritone can see. Measured on a 26-hunter gauntlet (flat night world, no armor): with this the
        // walker always arrives (9-16 damage); without it, it died every time. Much stronger values make Baritone give up ("no path")
        // when monsters crowd the route, so keep it moderate. Switched by "Avoid monsters" (AutowalkConfig.avoidMonsters).
        applyAvoidance(0);
        // Things that hurt to touch: treat as "avoid" on top of whatever Baritone already knows.
        List<Block> avoid = new ArrayList<>(s.blocksToAvoid.value);
        for (Block b : new Block[] {Blocks.CACTUS, Blocks.SWEET_BERRY_BUSH, Blocks.MAGMA_BLOCK, Blocks.CAMPFIRE,
                Blocks.SOUL_CAMPFIRE, Blocks.WITHER_ROSE, Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.POINTED_DRIPSTONE, Blocks.BAMBOO, Blocks.BAMBOO_SAPLING}) {
            if (!avoid.contains(b)) avoid.add(b);
        }
        s.blocksToAvoid.value = avoid;
        BaritoneOverrides.applyAfterProfile(s);
    }

    /**
     * At the bottom of a pit: walking (1 step up, drops of up to 3, 2 high) gets nowhere further than {@link #PIT_REACH} blocks from here.
     * Seen on a 5000-block night walk: a detour went down a 1-2 wide crack in 2-3 block drops and stood 7 deep with stone on all sides,
     * "no path" in every direction. A player digs or pillars out of that; a walker on open ground with no path does not dig.
     */
    static boolean enclosed(LocalPlayer p) {
        return dev.joost.autowalk.core.Pit.enclosed(new dev.joost.autowalk.mc.McWorldView(p.level()), p.getBlockX(), p.getBlockY(), p.getBlockZ(), PIT_REACH);
    }

    /** (6 was too short: the real crack runs 15+ blocks along its floor, all of it 5-7 below the ground beside it) */
    private static final int PIT_REACH = 16;

    @Override
    public boolean digging() {
        return digUntil > 0;
    }

    /** Digging out needs something to dig with: without a pickaxe in the pack there is no dig mode (and a sealed-in walker simply fails). */
    private static boolean hasPickaxe(LocalPlayer p) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof net.minecraft.world.item.PickaxeItem) return true;
        return false;
    }

    /** Dig mode: Baritone may break and place blocks (and pick tools). Needs a pickaxe, and blocks like cobblestone to build with. */
    private static boolean[] beforeDig;

    private static void setDigging(boolean on) {
        Settings s = BaritoneAPI.getSettings();
        if (on) {
            if (beforeDig == null) beforeDig = new boolean[] {s.allowBreak.value, s.allowPlace.value, s.allowInventory.value, s.autoTool.value};
            s.allowBreak.value = s.allowPlace.value = s.allowInventory.value = s.autoTool.value = true;
        } else if (beforeDig != null) { // back to whatever it was (the walker profile, plus anything the user set)
            s.allowBreak.value = beforeDig[0];
            s.allowPlace.value = beforeDig[1];
            s.allowInventory.value = beforeDig[2];
            s.autoTool.value = beforeDig[3];
            beforeDig = null;
        }
    }

    /** Parkour mode: Baritone's gap jumps (1-4 blocks across, and up a block across a gap) on; off = the plain walker profile. */
    static void applyParkour() {
        Settings s = BaritoneAPI.getSettings();
        s.allowParkour.value = AutowalkConfig.parkour;
        s.allowParkourAscend.value = AutowalkConfig.parkour;
    }

    static void setSprint(boolean allowed) {
        BaritoneAPI.getSettings().allowSprint.value = allowed;
    }

    private static Boolean savedRenderPath, savedRenderGoal;

    static void setOverlays(boolean visible) {
        Settings s = BaritoneAPI.getSettings();
        if (!visible) {
            if (savedRenderPath == null) {
                savedRenderPath = s.renderPath.value;
                savedRenderGoal = s.renderGoal.value;
            }
            s.renderPath.value = false;
            s.renderGoal.value = false;
        } else if (savedRenderPath != null) {
            s.renderPath.value = savedRenderPath;
            s.renderGoal.value = savedRenderGoal;
            savedRenderPath = null;
            savedRenderGoal = null;
        }
    }

    // ---- trapped: no progress although Baritone keeps planning (a partial path to the reachable spot nearest a far goal, inside a pool or a
    // dead-end valley, re-planned forever: Baritone has no dead-end memory). Then: climb out if swimming, and detour 48 blocks to one side. ----
    private Pos detour;
    private int detourUntil, trapCount, bestDistTick, detoursTried;
    /** Detour directions, degrees off the line to the goal, tried in turn (and their distances). */
    private static final int[] DETOUR_ANGLE = {90, -90, 135, -135, 180, 60, -60};
    private static final int[] DETOUR_DIST = {48, 48, 48, 48, 64, 80, 80};
    private double bestDist = Double.MAX_VALUE, bestDistAtDetour = Double.MAX_VALUE, startDist = Double.NaN;

    /** Detours and digging out are for a walker trapped on the way (it got 48+ blocks closer first, and the goal is still 48+ away); one that
     * has nowhere to go from the start (a cliff) or cannot get into the goal (a sealed room) reports "no path" quickly, as before. */
    private boolean madeProgress() {
        // ...and only while the goal is still far (stuck right next to it means the goal itself is closed off), and only for a water trap: in
        // water now or within the last 30 s (the trap seen in the night runs: a pool fallen into). A dry dead end reports "no path" as before.
        return !Double.isNaN(startDist) && startDist - bestDist >= 48 && bestDist > 48 && ticks - lastWetTick < 600;
    }

    private int lastWetTick = -100000;
    private double stillX = Double.NaN, stillZ = Double.NaN;
    private int stillTick;
    /** Not getting this far (blocks) from one spot in {@link #STILL_TICKS} while pathing = stuck. */
    private static final double STILL_RADIUS = 2;
    private static final int STILL_TICKS = 600;
    private boolean detourAfterSwim, trapDigUsed;

    /** What Baritone is walking to right now: the detour point while detouring, otherwise the goal. */
    private ArrivalGoal target() {
        return detour != null ? new ArrivalGoal(detour, 4) : new ArrivalGoal(goal, radius);
    }

    private void startDetour(LocalPlayer p) {
        if (detoursTried >= 2 && !trapDigUsed && digUntil == 0 && !p.isInWater()) {
            // Two detours failed too: walled in (a 12-block fall into a canyon pool that every failed 5000-block run took; nothing a walker
            // can climb). Dig out like a player would: break dirt by hand, stack it to climb. Only here, once per walk, for two minutes.
            trapDigUsed = true;
            log("walled in: digging/building out (2 min)");
            setDigging(true);
            digUntil = ticks + 2400;
            detour = null;
            bestDistTick = ticks;
            baritone.getPathingBehavior().cancelEverything();
            baritone.getCustomGoalProcess().setGoalAndPath(target());
            return;
        }
        int k = detoursTried++ % DETOUR_ANGLE.length;
        double dir = Math.atan2(goal.z() + 0.5 - p.getZ(), goal.x() + 0.5 - p.getX()) + Math.toRadians(DETOUR_ANGLE[k]);
        int wx = (int) Math.floor(p.getX() + DETOUR_DIST[k] * Math.cos(dir)), wz = (int) Math.floor(p.getZ() + DETOUR_DIST[k] * Math.sin(dir));
        detour = Pos.anyY(wx, wz);
        if (detoursTried == 1) bestDistAtDetour = bestDist;
        detourUntil = ticks + 1200;
        log("trapped (no progress): detour via " + wx + "," + wz);
        baritone.getPathingBehavior().cancelEverything();
        baritone.getCustomGoalProcess().setGoalAndPath(target());
    }

    private void endDetour(String why) {
        detour = null;
        bestDistTick = ticks;
        log("detour over (" + why + "), back to the goal");
        baritone.getCustomGoalProcess().setGoalAndPath(target());
    }

    /** "Next segment" calculations that failed in a row (reset by any calculation that works). */
    private int nextFailedRun;
    private boolean freshPlanWanted;

    private void onPath(PathEvent e) {
        if (state != State.RUNNING) return;
        if (e == PathEvent.NEXT_CALC_FAILED) {
            // Baritone at the end of a segment, failing to plan the next one from there every tick while still "pathing": our give-up steps
            // never ran, and a 5000-block walk sat in a ravine pool for 8 minutes (2,470 failures in a row). Ask for a fresh plan from here.
            if (++nextFailedRun == 40) freshPlanWanted = true;
        } else if (e == PathEvent.CALC_FINISHED_NOW_EXECUTING || e == PathEvent.NEXT_SEGMENT_CALC_FINISHED) {
            nextFailedRun = 0;
        }
        switch (e) {
            case CALC_STARTED, NEXT_SEGMENT_CALC_STARTED -> {
                replans++;
                calcFailed = false;
                log("path: " + e);
            }
            case CALC_FAILED -> {
                // One failed calculation is not the end of the walk: Baritone retries, or carries on along the path it has.
                // If it then goes idle we conclude "no path" quickly (see clientTick).
                calcFailed = true;
                log("path: CALC_FAILED");
            }
            case CALC_FINISHED_NOW_EXECUTING -> {
                calcFailed = false;
                swimRounds = 0;
                if (retries > 0) {
                    retries = 0;
                    restoreAvoidAt = ticks + 200; // it worked: mob avoidance comes back after a while of walking
                }
                if (digUntil > 0 && digUntil < Integer.MAX_VALUE / 2 && digUntil - ticks > 1200) digUntil = ticks + 1200; // moving again: dig a little longer, then stop
                log("path: " + e);
            }
            case AT_GOAL -> {
                if (detour != null) {
                    endDetour("reached");
                } else {
                    log("path: AT_GOAL");
                    state = State.ARRIVED;
                }
            }
            case CANCELED -> {
                // Baritone cancels its current path routinely (every replan), and keeps walking on the new one. Not a failure by
                // itself; only a Baritone that stays idle afterwards is (clientTick).
                log("path: CANCELED" + (stopping ? " (by us)" : ""));
            }
            default -> log("path: " + e);
        }
    }

    /** Baritone gave up (or lost control): arrive if we are close enough to a goal that may be unreachable, else fail. */
    private void finishIfStopped(String why) {
        var p = net.minecraft.client.Minecraft.getInstance().player;
        if (p != null) {
            double gap = Math.hypot(p.getX() - (goal.x() + 0.5), p.getZ() - (goal.z() + 0.5));
            if (gap <= NEAR_ENOUGH) {
                detail = String.format("close enough: %.0f blocks from an unreachable goal", gap);
                state = State.ARRIVED;
                return;
            }
            why += String.format(" (%.0f blocks from goal)", gap);
        }
        detail = why;
        state = State.FAILED;
    }

    @Override public String backendName() { return "baritone"; }
    @Override public Pos goal() { return goal; }

    @Override
    public double estimatedSeconds() {
        var t = baritone.getPathingBehavior().estimatedTicksToGoal();
        return t.isPresent() ? t.get() / 20.0 : Double.NaN;
    }
    @Override public State state() { return state; }
    @Override public String detail() { return detail; }

    @Override
    public void clientTick(LocalPlayer p) {
        ticks++;
        // Heading from actual movement, so a follow-camera has something to follow.
        if (!Double.isNaN(lastX)) {
            double dx = p.getX() - lastX, dz = p.getZ() - lastZ;
            if (Math.hypot(dx, dz) > 0.03) {
                travelHeading = (float) Math.toDegrees(Math.atan2(-dx, dz));
            } else {
                travelHeading = Float.NaN;
            }
        }
        lastX = p.getX();
        lastZ = p.getZ();
        boolean active = baritone.getCustomGoalProcess().isActive() || baritone.getPathingBehavior().isPathing();
        if (state == State.FAILED && active && !stopping) { // a premature "failed": Baritone is in fact still going
            log("baritone is still pathing: the earlier failure was premature, resuming");
            state = State.RUNNING;
            detail = "";
            idleTicks = 0;
        }
        if (state != State.RUNNING) return;

        if (goal.isAnyY() ? new ArrivalGoal(goal, radius).isInGoal(p.getBlockX(), 0, p.getBlockZ())
                : new ArrivalGoal(goal, radius).isInGoal(p.getBlockX(), p.getBlockY(), p.getBlockZ())) {
            log("arrived");
            state = State.ARRIVED;
            return;
        }
        // Process finished by itself without reaching the goal (unreachable target): settle it after a short grace period.
        idleTicks = active ? 0 : idleTicks + 1;
        // Idle and not at the goal: Baritone has given up. If its last calculation failed it will not retry, so say so quickly.
        if (restoreAvoidAt > 0 && ticks >= restoreAvoidAt) {
            restoreAvoidAt = 0;
            applyAvoidance(0);
        }
        if (digUntil > 0 && ticks >= digUntil) { // back to being a pure walker
            digUntil = 0;
            setDigging(false);
            log("dig mode over");
        }
        if (p.onGround() && !p.isInWater()) {
            landX = p.getX();
            landZ = p.getZ();
        }
        double dist = Math.hypot(goal.x() + 0.5 - p.getX(), goal.z() + 0.5 - p.getZ());
        if (Double.isNaN(startDist)) startDist = dist;
        if (p.isInWater()) lastWetTick = ticks;
        if (dist < bestDist - 4) {
            bestDist = dist;
            bestDistTick = ticks;
            trapCount = 0;
            if (detour == null && dist < bestDistAtDetour - 32) detoursTried = 0; // clearly past the trap: detours are available again
        }
        if (detour != null && ticks > detourUntil) endDetour("timed out");
        boolean trapped = false;
        if (freshPlanWanted) {
            freshPlanWanted = false;
            nextFailedRun = 0;
            if (++trapCount >= 3 && detour == null && madeProgress()) trapped = true;
            else {
                log("baritone keeps failing to plan the next segment: planning afresh from here");
                baritone.getPathingBehavior().cancelEverything();
                baritone.getCustomGoalProcess().setGoalAndPath(target()); // a fresh failure goes idle -> the usual retries, swim, boat
            }
        }
        if (detour == null && swimTicks <= 0 && ticks - bestDistTick > 1200 && madeProgress()) trapped = true; // a minute without getting 4 blocks closer
        // Standing still although Baritone says it has a path and is following it: stuck on something it thinks it can walk (seen in a
        // swamp at the end of a boat trip, re-planned 25 times in 2 minutes without moving a block). madeProgress() never held there: the
        // session was fresh from the boat. A "no path" spot is not this (it fails, it does not stand "pathing").
        if (Double.isNaN(stillX) || Math.hypot(p.getX() - stillX, p.getZ() - stillZ) > STILL_RADIUS || !active || detour != null || swimTicks > 0 || digUntil > 0) {
            stillX = p.getX();
            stillZ = p.getZ();
            stillTick = ticks;
        } else if (ticks - stillTick > STILL_TICKS) {
            log("not moving although baritone has a path (" + (STILL_TICKS / 20) + " s)");
            stillTick = ticks;
            trapped = true;
        }
        if (trapped) {
            trapCount = 0;
            bestDistTick = ticks;
            if (p.isInWater()) { // out of the water first (Baritone cannot plan the climb), then the detour
                baritone.getPathingBehavior().cancelEverything();
                swimRounds++;
                swimTicks = 200;
                detourAfterSwim = true;
                log("trapped in water: swimming to the nearest bank");
                return;
            }
            startDetour(p);
        }
        if (swimTicks > 0) { // hand-swimming: every couple of seconds see whether Baritone has footing to plan from now
            swimTicks--;
            if (detourAfterSwim && p.onGround() && !p.isInWater()) { // climbed out: now the detour
                swimTicks = 0;
                detourAfterSwim = false;
                startDetour(p);
                return;
            }
            if (active && !detourAfterSwim) { // it is pathing again
                swimTicks = 0;
                log("baritone has a path again, back to it");
            } else if (swimTicks % 50 == 0 && !detourAfterSwim) {
                baritone.getCustomGoalProcess().setGoalAndPath(target());
            }
            idleTicks = 0;
            if (swimTicks > 0) return;
        }
        if (idleTicks >= (calcFailed ? 12 : GIVE_UP_IDLE_TICKS) && retries >= MAX_RETRIES && p.isInWater() && swimRounds < MAX_SWIM_ROUNDS) {
            swimRounds++;
            retries = 0; // a fresh set of retries after each swim
            swimTicks = 150;
            log("no path from open water: swimming toward the goal by hand (round " + swimRounds + ")");
            calcFailed = false;
            idleTicks = 0;
            return;
        }
        if (idleTicks >= (calcFailed ? 12 : GIVE_UP_IDLE_TICKS) && retries >= MAX_RETRIES && !digTried && digUntil == 0 && hasPickaxe(p)
                && (AutowalkConfig.digOut || enclosed(p))) {
            digTried = true;
            log("no way out on foot" + (AutowalkConfig.digOut ? "" : " (in a pit)") + ": digging and building for a while");
            dev.joost.autowalk.client.AutowalkClient.noticeFromBackend("Stuck: digging out");
            setDigging(true);
            digUntil = ticks + 3000; // shortened once it walks again (above)
            calcFailed = false;
            idleTicks = 0;
            baritone.getCustomGoalProcess().setGoalAndPath(target());
            return;
        }
        if (idleTicks >= (calcFailed ? 12 : GIVE_UP_IDLE_TICKS) && retries < MAX_RETRIES) {
            retries++;
            log("baritone gave up; retry " + retries + "/" + MAX_RETRIES + " (mob avoidance radius " + AVOID_RADIUS[Math.min(retries, AVOID_RADIUS.length - 1)] + ")");
            applyAvoidance(retries); // weaker each time; off from the third retry
            calcFailed = false;
            idleTicks = retries == 1 ? 0 : -8 * retries; // later retries wait a little longer (terrain streams in, monsters move off)
            baritone.getCustomGoalProcess().setGoalAndPath(target());
            return;
        }
        if (idleTicks >= (calcFailed ? 12 : GIVE_UP_IDLE_TICKS) && detoursTried < DETOUR_ANGLE.length && !p.isInWater() && madeProgress()) {
            // no way from here (to the goal, or to a detour point): before giving up, try going round another way
            retries = 0;
            idleTicks = 0;
            calcFailed = false;
            detour = null;
            startDetour(p);
            return;
        }
        if (idleTicks >= (calcFailed ? 12 : GIVE_UP_IDLE_TICKS)) {
            log("baritone is idle but we are not at the goal");
            finishIfStopped(calcFailed ? "baritone found no path" : "baritone stopped");
        }
    }

    /** The route position {@code nodes} steps ahead of the player, continuing into the next segment if needed. */
    private baritone.api.utils.BetterBlockPos positionAhead(int nodes) {
        var cur = baritone.getPathingBehavior().getCurrent();
        if (cur == null || cur.getPath() == null) return null;
        List<baritone.api.utils.BetterBlockPos> pos = cur.getPath().positions();
        if (pos.isEmpty()) return null;
        int target = cur.getPosition() + Math.max(1, nodes);
        if (target < pos.size()) return pos.get(target);
        var next = baritone.getPathingBehavior().getNext();
        List<baritone.api.utils.BetterBlockPos> np = next != null && next.getPath() != null ? next.getPath().positions() : List.of();
        return np.isEmpty() ? pos.get(pos.size() - 1) : np.get(Math.min(target - pos.size(), np.size() - 1));
    }

    @Override
    public double[] pointAhead(LocalPlayer p, int nodes) {
        var t = positionAhead(nodes);
        return t == null ? null : new double[] {t.getX() + 0.5, t.getY(), t.getZ() + 0.5};
    }

    /**
     * The direction the camera should face in follow mode: toward the path a few steps ahead (so it leads the body into
     * turns), falling back to the direction we are actually moving.
     */
    @Override
    public float heading(LocalPlayer p) {
        var t = positionAhead(AutowalkConfig.lookAheadNodes);
        if (t != null) {
            double dx = t.getX() + 0.5 - p.getX(), dz = t.getZ() + 0.5 - p.getZ();
            if (Math.hypot(dx, dz) > 1.5) return (float) Math.toDegrees(Math.atan2(-dx, dz));
        }
        return travelHeading;
    }

    private static java.lang.reflect.Field targetField, rotationField;
    private static boolean reflectionFailed;

    /**
     * LookBehavior's private look target and the rotation inside it, found by TYPE, not name: the api jar (the one players install) is
     * obfuscated outside {@code baritone.api}, and there both fields are called "a". The target is the one instance field whose type holds a
     * {@link baritone.api.utils.Rotation} field (the others are rotations themselves, deques and the aim processor).
     */
    private static void findLookFields(Object look) throws NoSuchFieldException {
        for (var f : look.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            for (var g : f.getType().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(g.getModifiers()) || g.getType() != baritone.api.utils.Rotation.class) continue;
                f.setAccessible(true);
                g.setAccessible(true);
                targetField = f;
                rotationField = g;
                org.slf4j.LoggerFactory.getLogger("autowalk").info("Baritone look target: {}.{} ({}.{})", look.getClass().getName(), f.getName(),
                        f.getType().getName(), g.getName());
                return;
            }
        }
        throw new NoSuchFieldException("no look target field in " + look.getClass().getName());
    }

    /** The rotation Baritone moves by this tick (its look target), or null if it has none (it then moves by the player's own rotation). */
    private float[] baritoneRotation() {
        if (reflectionFailed) return null;
        try {
            Object look = baritone.getLookBehavior();
            if (targetField == null) findLookFields(look);
            Object target = targetField.get(look);
            if (target == null) return null;
            var r = (baritone.api.utils.Rotation) rotationField.get(target);
            return r == null ? null : new float[] {r.getYaw(), r.getPitch()};
        } catch (ReflectiveOperationException | RuntimeException e) { // another Baritone build: keep its own free look
            reflectionFailed = true;
            log("human look unavailable (" + e + ")");
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("human look unavailable with this Baritone build: {}", e.toString());
            return null;
        }
    }

    /**
     * Baritone's free look sends the server ITS rotation: the head of a walker on a server snaps to every new path direction, and a shield
     * blocks by that rotation, not by the view. Here the walk direction Baritone wants (its rotation plus the keys it pressed) is kept, the
     * rotation is set to the view's (the follow view turns like a person, {@code core/HumanAim}), and the keys are recomputed relative to it.
     */
    @Override
    public void humanLook(net.neoforged.neoforge.client.event.MovementInputUpdateEvent event) {
        var p = (LocalPlayer) event.getEntity();
        var in = event.getInput();
        float[] r = baritoneRotation();
        float moveYaw = r != null ? r[0] : p.getYRot();
        // remembered for the view: Baritone clears its look target after each tick, so a frame reading it later mostly saw none (and the
        // parkour view then aimed at the route 2 steps on, up to 90 degrees off a jump's direction, swinging back and forth during run-ups)
        intent = r != null ? r[0] : Float.NaN;
        intentTick = p.tickCount;
        float fwd = in.forwardImpulse, left = in.leftImpulse;
        float view = p.getYRot();
        baritone.getLookBehavior().updateTarget(new baritone.api.utils.Rotation(view, p.getXRot()), false);
        double moving = Math.hypot(p.getX() - brakeX, p.getZ() - brakeZ); // (last tick's displacement: the velocity field is friction-cut here)
        // parkour: come down from a jump onto a small landing (an edge just ahead in the direction of travel) at speed and a player taps back
        // to stop on it; Baritone runs on, and slid off a 1x1 pillar it had landed on at a sprint. Before anything else: when Baritone lets go
        // of every key on landing (its path ended, or it is re-planning) the walker still slides (course 4 seed 3: 0.5 off a 1x1 pillar, fell)
        if (dev.joost.autowalk.client.AutowalkConfig.parkour && landingBrake(p, in, view)) return;
        if (Math.abs(fwd) + Math.abs(left) < 0.01f) {
            jumpHold = 0;
            return;
        }
        float heading = moveYaw + (float) Math.toDegrees(Math.atan2(-left, fwd));
        // parkour: a jump's boost goes where the player FACES and sprint needs forward, so a player turns to the gap before jumping it. Baritone
        // jumping with the view still turning made short, sideways jumps (3 falls of 5 on the long course): hold the jump (and the run) until
        // the view is within 12 degrees (at most 15 ticks)
        float off = Math.abs(net.minecraft.util.Mth.wrapDegrees(heading - view));
        // ...and on a small platform a player turns first and then moves: Baritone setting off toward a gap at 90 degrees from a pillar
        // strafed the walker off its edge while the view was still turning (15 of 15 falls at one pillar)
        // (a jump is held only from near a stop: stopping one at the lip at a run turned it into a standing jump without sprint, too short)
        boolean turnFirst = in.jumping ? off > 12 && moving < 0.1 : off > 25 && dropAhead(p, heading);
        if (dev.joost.autowalk.client.AutowalkConfig.parkour && p.onGround() && turnFirst && jumpHold < 15) {
            jumpHold++;
            in.jumping = false;
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            return;
        }
        if (!in.jumping) jumpHold = 0;
        // Steering with the mouse, as a person walks: plain W, the view (turned toward the route by a hand, HumanAim) does the steering.
        // Re-expressing Baritone's tick-by-tick direction as keys relative to a view looking 8 steps on tapped A and D ~100 times a minute
        // (strafe down 38-40% of walking ticks): the body wobbled left and right. Only where Baritone means to go about that way too, and
        // the view is within 30 degrees of it; else its own keys (a sharp turn, centring, backing up).
        boolean ms = dev.joost.autowalk.client.AutowalkClient.mouseSteering(p);
        float steer = ms ? steerYaw(p) : Float.NaN;
        dev.joost.autowalk.client.AutowalkClient.jitter.steer(!ms ? 0 : Float.isNaN(steer) ? 1 : fwd <= 0 ? 2 : Math.abs(net.minecraft.util.Mth.wrapDegrees(heading - steer)) >= 50 ? 3
                : Math.abs(net.minecraft.util.Mth.wrapDegrees(steer - view)) > STEER_CONE ? 4 : 5);
        if (STEER_LOG && ms) System.out.printf(java.util.Locale.ROOT, "[autowalk-steer] t=%d view=%.1f steer=%.1f baritone=%.1f ground=%s water=%s pos=%.2f,%.2f,%.2f%n",
                p.tickCount, net.minecraft.util.Mth.wrapDegrees(view), steer, net.minecraft.util.Mth.wrapDegrees(heading), p.onGround(), p.isInWater(), p.getX(), p.getY(), p.getZ());
        if (!Float.isNaN(steer) && fwd > 0 && Math.abs(net.minecraft.util.Mth.wrapDegrees(heading - steer)) < 50) {
            // within the cone: W alone. Further off (rounding a bend while the hand is still turning the view): ONE steady key combination
            // toward the route, held until the view is round, as a person presses W+A through a corner (Baritone's own keys there were
            // tapped A/D, the view 30+ degrees off on ~20% of ticks on a winding route)
            float rel = net.minecraft.util.Mth.wrapDegrees(steer - view);
            int[] k = Math.abs(rel) <= STEER_CONE ? new int[] {1, 0}
                    : dev.joost.autowalk.core.KeyInput.nearest(Math.cos(Math.toRadians(rel)), -Math.sin(Math.toRadians(rel)));
            in.forwardImpulse = k[0];
            in.leftImpulse = k[1];
            in.up = k[0] > 0;
            in.down = k[0] < 0;
            in.left = k[1] > 0;
            in.right = k[1] < 0;
            return;
        }
        var c = new dev.joost.autowalk.core.Controls(heading, true, in.jumping, false);
        in.forwardImpulse = c.forwardInput(view);
        in.leftImpulse = c.leftInput(view);
        in.up = in.forwardImpulse > 0.01f;
        in.down = in.forwardImpulse < -0.01f;
        in.left = in.leftImpulse > 0.01f;
        in.right = in.leftImpulse < -0.01f;
    }

    /** Parkour: back pressed for up to 3 ticks after landing at speed with an edge just ahead (see humanLook). True if it pressed the keys. */
    private boolean landingBrake(LocalPlayer p, net.minecraft.client.player.Input in, float view) {
        double vx = p.getX() - brakeX, vz = p.getZ() - brakeZ, sp = Math.hypot(vx, vz);
        brakeX = p.getX();
        brakeZ = p.getZ();
        if (!p.onGround()) airborne = true;
        else if (airborne) {
            airborne = false;
            if (sp > 0.12 && dropAhead(p, (float) Math.toDegrees(Math.atan2(-vx, vz)))) brakeTicks = 3;
        }
        if (brakeTicks <= 0 || !p.onGround()) return false;
        brakeTicks = sp < 0.06 ? 0 : brakeTicks - 1;
        if (brakeTicks <= 0 && sp < 0.06) return false;
        var back = new dev.joost.autowalk.core.Controls((float) Math.toDegrees(Math.atan2(vx, -vz)), true, false, false);
        in.forwardImpulse = back.forwardInput(view);
        in.leftImpulse = back.leftInput(view);
        in.jumping = false;
        in.up = in.forwardImpulse > 0.01f;
        in.down = in.forwardImpulse < -0.01f;
        in.left = in.leftImpulse > 0.01f;
        in.right = in.leftImpulse < -0.01f;
        p.setSprinting(false);
        return true;
    }

    @Override
    public void holdLook(LocalPlayer p) {
        // a stopped session's target lingered (free look swaps it in during the tick): the first sprint-jump after our planner took over went
        // 25 degrees off its plan. Clear it, not set it to the view: setting it put a little random look jitter on every tick (1 cm drifts, slower)
        if (reflectionFailed) return;
        try {
            Object look = baritone.getLookBehavior();
            if (targetField == null) findLookFields(look);
            targetField.set(look, null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            reflectionFailed = true;
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("human look unavailable with this Baritone build: {}", e.toString());
        }
    }

    /** Free look: Baritone turns movement and jumps toward its look target in place of the view, so a target set now steers this tick. */
    @Override
    public float steer(LocalPlayer p, float yaw) {
        baritone.getLookBehavior().updateTarget(new baritone.api.utils.Rotation(yaw, p.getXRot()), false);
        return yaw;
    }

    private int[] exit;
    private int exitAge;

    /**
     * Nearest column (within 20 blocks) where a swimmer at the surface can climb out: a solid block at the water line with two free blocks
     * above it (a step up), or failing that one a block higher (a jump out). {x, z} or null.
     */
    private static int[] findExit(LocalPlayer p) {
        var level = p.level();
        int px = p.getBlockX(), pz = p.getBlockZ(), fy = net.minecraft.util.Mth.floor(p.getY() + 0.2);
        int[] best = null;
        double bestCost = Double.MAX_VALUE;
        for (int dx = -20; dx <= 20; dx++) {
            for (int dz = -20; dz <= 20; dz++) {
                double d = Math.hypot(dx, dz);
                if (d > 20 || d + 0 >= bestCost) continue;
                for (int rise = 0; rise <= 1; rise++) {
                    var top = new net.minecraft.core.BlockPos(px + dx, fy + rise, pz + dz);
                    var st = level.getBlockState(top);
                    if (st.getCollisionShape(level, top).isEmpty() || !st.getFluidState().isEmpty()) continue;
                    var a1 = top.above();
                    var a2 = a1.above();
                    if (!level.getBlockState(a1).getCollisionShape(level, a1).isEmpty() || !level.getBlockState(a2).getCollisionShape(level, a2).isEmpty()) continue;
                    if (!level.getFluidState(a1).isEmpty()) continue;
                    double cost = d + rise * 6; // a jump out is harder than a step: prefer a step a few blocks further on
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = new int[] {px + dx, pz + dz};
                    }
                    break;
                }
            }
        }
        return best;
    }

    @Override
    public boolean stuck() {
        // (not in the first half second: the walk was "stuck" on its first tick in a village, before Baritone's first search could finish, and
        // parkour mode spent 8 s jumping about a wall)
        return state == State.RUNNING && ticks >= 10 && (calcFailed || idleTicks >= 6);
    }

    @Override
    public float intendedYaw(LocalPlayer p) {
        if (dev.joost.autowalk.client.AutowalkConfig.parkour) {
            // the move under way, from the block it leaves to the block it goes to (a jump: take-off to landing), as a player looks along a
            // jump. Not Baritone's steering of the moment: centring on a 1x1 pillar that points every which way (15 falls of 15 on a pillar run
            // when the view chased it), and between ticks it is gone (the view then aimed 2 route steps on, swinging during run-ups).
            float m = movementYaw();
            if (!Float.isNaN(m)) return m;
            if (p.tickCount - intentTick <= 1) return intent;
        }
        float[] r = baritoneRotation();
        return r == null ? Float.NaN : r[0];
    }

    private float steerCached = Float.NaN, steerSmooth = Float.NaN;
    private int steerSmoothTick = -100;
    private int steerTick = -1;

    /**
     * Where a person would aim to walk the route: the furthest point along it (block centres joined by straight lines), up to
     * {@link #STEER_AHEAD} blocks on, that a straight walk from here reaches (floor, headroom, nothing harmful, for the whole body width:
     * {@link #walkable}). So it walks the straight line through Baritone's grid zigzags, and a bend is taken as one smooth curve; following the
     * route 2.5 blocks ahead instead traced every zigzag (the view reversed ~60 times a minute). A step up or down ends the route there (the
     * step needs lining up). NaN if there is no path or nothing straight is reachable.
     */
    @Override
    public float steerYaw(LocalPlayer p) {
        if (steerTick == p.tickCount) return steerCached;
        steerTick = p.tickCount;
        steerCached = Float.NaN;
        var cur = baritone.getPathingBehavior().getCurrent();
        if (cur == null || cur.getPath() == null) return steerCached;
        var pos = cur.getPath().positions();
        int i0 = Math.max(0, cur.getPosition());
        if (i0 + 1 >= pos.size()) return steerCached;
        int level = pos.get(i0).getY();
        var xs = new java.util.ArrayList<double[]>();
        for (int k = i0; k < pos.size() && k <= i0 + 12; k++) {
            var b = pos.get(k);
            xs.add(new double[] {b.getX() + 0.5, b.getZ() + 0.5});
            if (b.getY() != level) break;
        }
        boolean stepEnds = pos.get(i0 + xs.size() - 1).getY() != level;
        double px = p.getX(), pz = p.getZ();
        var view = new dev.joost.autowalk.mc.McWorldView(p.level());
        for (double ahead = STEER_AHEAD; ahead >= 1.0; ahead -= 0.5) {
            double[] q = along(xs, px, pz, ahead);
            double dx = q[0] - px, dz = q[1] - pz;
            if (Math.hypot(dx, dz) < 0.5) return steerCached;
            // (to a step: the line up to the step's foot only, the step block itself is not at this level)
            double reach = stepEnds && q == xs.get(xs.size() - 1) ? Math.max(0, Math.hypot(dx, dz) - 0.8) : Math.hypot(dx, dz);
            if (!walkable(view, px, pz, dx, dz, reach, level)) continue;
            float raw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            // eased like a person's intention (the point jumps when a longer straight line opens or closes; the view chased each jump and
            // reversed ~60 times a minute): a quarter of the way there each tick, at once after a gap or a big change
            float d = net.minecraft.util.Mth.wrapDegrees(raw - steerSmooth);
            steerSmooth = Float.isNaN(steerSmooth) || p.tickCount - steerSmoothTick > 3 || Math.abs(d) > 45 ? raw : steerSmooth + d * (dev.joost.autowalk.client.AutowalkClient.RIGID_VIEW ? 0.15f : 0.25f);
            steerSmoothTick = p.tickCount;
            return steerCached = steerSmooth;
        }
        return steerCached;
    }

    /** A straight walk from (x, z) along (dx, dz) for {@code reach} blocks at feet level {@code y}: floor (or water), 2 high, nothing harmful, 0.3 either side. */
    private static boolean walkable(dev.joost.autowalk.mc.McWorldView v, double x, double z, double dx, double dz, double reach, int y) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return true;
        double ux = dx / len, uz = dz / len;
        for (double d = 0.3; d <= reach + 1e-6; d += 0.3) {
            for (double side = -0.3; side <= 0.3 + 1e-6; side += 0.3) {
                int bx = net.minecraft.util.Mth.floor(x + ux * d - uz * side), bz = net.minecraft.util.Mth.floor(z + uz * d + ux * side);
                var feet = v.at(bx, y, bz);
                var head = v.at(bx, y + 1, bz);
                var below = v.at(bx, y - 1, bz);
                boolean open = (feet == dev.joost.autowalk.core.Cell.AIR || feet == dev.joost.autowalk.core.Cell.WATER)
                        && (head == dev.joost.autowalk.core.Cell.AIR || head == dev.joost.autowalk.core.Cell.WATER);
                boolean floor = below == dev.joost.autowalk.core.Cell.SOLID || below == dev.joost.autowalk.core.Cell.SLIPPERY
                        || (feet == dev.joost.autowalk.core.Cell.WATER && below == dev.joost.autowalk.core.Cell.WATER);
                if (!open || !floor) return false;
            }
        }
        return true;
    }

    /** The point {@code ahead} blocks along the polyline from the walker's projection onto its first leg (its end if shorter). */
    private static double[] along(java.util.List<double[]> xs, double px, double pz, double ahead) {
        double[] a = xs.get(0), b = xs.get(1);
        double vx = b[0] - a[0], vz = b[1] - a[1], len = Math.hypot(vx, vz);
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - a[0]) * vx + (pz - a[1]) * vz) / (len * len)));
        double left = ahead + t * len; // measured from the first leg's start
        for (int i = 0; i + 1 < xs.size(); i++) {
            a = xs.get(i);
            b = xs.get(i + 1);
            double l = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (left <= l) return new double[] {a[0] + (b[0] - a[0]) * left / Math.max(l, 1e-9), a[1] + (b[1] - a[1]) * left / Math.max(l, 1e-9)};
            left -= l;
        }
        return xs.get(xs.size() - 1);
    }

    /** How far along the route the steering point may be (blocks). */
    private static final double STEER_AHEAD = dev.joost.autowalk.client.AutowalkClient.RIGID_VIEW ? 9 : 6;

    private static final boolean STEER_LOG = "1".equals(System.getenv("AUTOWALK_STEERLOG"));

    /** Plain W while the view is within this many degrees of the steering direction. */
    private static final float STEER_CONE = 30;

    /** No ground under the feet 0.6 blocks toward {@code yaw} (an edge that way). */
    private static boolean dropAhead(LocalPlayer p, float yaw) {
        double r = Math.toRadians(yaw);
        var pos = net.minecraft.core.BlockPos.containing(p.getX() - Math.sin(r) * 0.6, p.getY() - 0.5, p.getZ() + Math.cos(r) * 0.6);
        return p.level().getBlockState(pos).getCollisionShape(p.level(), pos).isEmpty();
    }

    /** Yaw from source to destination of the current path movement (or the next one that goes sideways), NaN if none. */
    private float movementYaw() {
        var cur = baritone.getPathingBehavior().getCurrent();
        if (cur == null || cur.getPath() == null) return Float.NaN;
        var mv = cur.getPath().movements();
        int from = Math.max(0, cur.getPosition()), to = Math.min(from + 3, mv.size());
        // a jump coming up (a move across 2+ blocks) within the next three: look along it already, as a player sidestepping to a gap keeps
        // their eyes on the gap (turning to a one-block sidestep first left the view 40 degrees off at the lip, and the jump went short)
        for (int k = from; k < to; k++) {
            var a = mv.get(k).getSrc();
            var b = mv.get(k).getDest();
            if (Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ()) >= 2) return (float) Math.toDegrees(Math.atan2(-(b.getX() - a.getX()), b.getZ() - a.getZ()));
        }
        for (int k = from; k < to; k++) {
            var a = mv.get(k).getSrc();
            var b = mv.get(k).getDest();
            if (a.getX() != b.getX() || a.getZ() != b.getZ()) return (float) Math.toDegrees(Math.atan2(-(b.getX() - a.getX()), b.getZ() - a.getZ()));
        }
        return Float.NaN;
    }

    private float intent = Float.NaN;
    private int intentTick = -100, jumpHold, brakeTicks;
    private double brakeX, brakeZ;
    private boolean airborne;

    /** Whether Baritone is following a path right now (false while it is idle, failing or between retries). */
    @Override
    public boolean pathing() {
        return baritone.getPathingBehavior().isPathing();
    }

    @Override
    public void movementInput(net.neoforged.neoforge.client.event.MovementInputUpdateEvent event) {
        if (swimTicks <= 0) return;
        var p = (LocalPlayer) event.getEntity();
        // Toward the goal, or back to the last dry land: every other round, and at once when swimming into a wall (a walker pushed east
        // into an underwater cliff round after round, sank between rounds and drowned). From land Baritone gets a fresh go.
        swimBlocked = p.horizontalCollision ? swimBlocked + 1 : 0;
        boolean back = !Double.isNaN(landX) && (swimRounds % 2 == 0 || swimBlocked > 20);
        if (swimBlocked > 20 && swimRounds % 2 == 1) swimRounds++; // stay on the way back for the rest of this round
        double tx = back ? landX : goal.x() + 0.5, tz = back ? landZ : goal.z() + 0.5;
        // Best of all: the nearest bank a swimmer can climb out onto. Baritone (as a walker) never plans a climb out of water, so a pool with
        // banks above the water line is a trap it walked into and cannot plan out of; a player swims to a low bank and jumps out.
        if (exitAge-- <= 0) {
            exit = findExit(p);
            exitAge = 20;
        }
        if (exit != null) {
            tx = exit[0] + 0.5;
            tz = exit[1] + 0.5;
        }
        double dx = tx - p.getX(), dz = tz - p.getZ();
        var c = new dev.joost.autowalk.core.Controls((float) Math.toDegrees(Math.atan2(-dx, dz)), true, true, true);
        var in = event.getInput();
        float fwd = c.forwardInput(p.getYRot()), left = c.leftInput(p.getYRot());
        in.forwardImpulse = fwd;
        in.leftImpulse = left;
        in.up = fwd > 0.01f;
        in.down = fwd < -0.01f;
        in.left = left > 0.01f;
        in.right = left < -0.01f;
        in.jumping = true; // stay afloat
    }

    @Override
    public void stop() {
        if (digUntil > 0) { // never leave dig mode on behind us
            digUntil = 0;
            setDigging(false);
        }
        stopping = true;
        applyPaths(false);
        baritone.getPathingBehavior().cancelEverything();
        if (current == this) current = null;
    }

    @Override public List<String> events() { return events; }
    @Override public int replans() { return replans; }
    @Override public double maxPlanMillis() { return 0; }

    private void log(String what) {
        if (events.size() < 5000) events.add("t" + ticks + " " + what);
    }

    @Override
    public String progress(LocalPlayer p) {
        String mode = p.isInWater() ? "swimming" : p.isSprinting() ? "sprinting" : p.onGround() ? "walking" : "airborne";
        var eta = baritone.getPathingBehavior().estimatedTicksToGoal();
        return String.format("baritone | %s | at %.0f,%.0f,%.0f | %s | %d path calcs | eta %s ticks | view %.0f",
                mode, p.getX(), p.getY(), p.getZ(), baritone.getPathingBehavior().isPathing() ? "pathing" : "idle",
                replans, eta.isPresent() ? String.format("%.0f", eta.get()) : "?", p.getYRot());
    }
}
