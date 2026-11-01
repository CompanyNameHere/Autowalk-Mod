package dev.joost.autowalk.clienttest;

import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.client.AutowalkClient;
import dev.joost.autowalk.core.BoundedView;
import dev.joost.autowalk.core.Cell;
import dev.joost.autowalk.core.MemoryView;
import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.core.Scenario;
import dev.joost.autowalk.core.Scenarios;
import dev.joost.autowalk.core.WorldView;
import dev.joost.autowalk.mc.McBlocks;
import dev.joost.autowalk.mc.McWorldView;
import dev.joost.autowalk.verify.VerifyReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Layer 3: the real client. Opt-in with -Dautowalk.selftest=true (see the clientSelfTest run).
 * Creates a flat survival world, then for each catalogue scenario builds the arena through the integrated
 * server, teleports the real LocalPlayer, starts AutowalkClient and watches it walk using real input handling.
 * Writes build/verify/client.jsonl and exits the JVM with the failure count.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT)
public final class ClientSelfTest {
    static final String LAYER = "client";
    static final boolean ENABLED = Boolean.getBoolean("autowalk.selftest");
    // Flat world surface is y=-61 (grass); arena floor sits on top of it.
    static final BlockPos ORIGIN = new BlockPos(0, -60, 0);
    static final int SETTLE_TICKS = 30;

    private enum Phase { BOOT, CREATING, JOINING, SETUP, SETTLE, WALKING, HOLD, HOMES, RELEASE, FEATURES, MAPS, PARKOUR, DONE }

    private static Phase phase = Phase.BOOT;
    private static int scenarioIndex;
    private static int phaseTicks;
    private static int failures;
    private static int hazardTicks;
    private static int walkTicks;
    private static List<String> trace;
    private static int worldWaitTicks;
    private static Scenario previous;
    private static double damage;
    private static float lastHealth;
    private static double lastPlanMs;

    private ClientSelfTest() {}

    @SubscribeEvent
    static void onTick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            switch (phase) {
                case BOOT -> {
                    if (mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
                        VerifyReport.reset(LAYER);
                        System.out.println("[autowalk-selftest] baritone loaded: " + net.neoforged.fml.ModList.get().isLoaded("baritoe") + " mods=" + net.neoforged.fml.ModList.get().getMods().stream().map(m -> m.getModId()).toList());
                        createWorld(mc);
                        phase = Phase.CREATING;
                    }
                    if (++worldWaitTicks > 20 * 120) die("never reached title screen");
                }
                case CREATING -> {
                    if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null) {
                        applyCamera(mc);
                        AutowalkClient.setFollowView(Boolean.parseBoolean(System.getProperty("autowalk.follow", "true")));
                        for (String cmd : System.getProperty("autowalk.cmdtest", "").split(";")) if (!cmd.isBlank()) mc.player.connection.sendCommand(cmd.trim());
                        if (Boolean.getBoolean("autowalk.featuretest")) {
                            phase = Phase.FEATURES;
                            phaseTicks = 0;
                            return;
                        }
                        if (Boolean.getBoolean("autowalk.parkourtest")) {
                            phase = Phase.PARKOUR;
                            phaseTicks = 0;
                            return;
                        }
                        if (Boolean.getBoolean("autowalk.maps")) {
                            phase = Phase.MAPS;
                            phaseTicks = 0;
                            return;
                        }
                        if (Boolean.getBoolean("autowalk.homestest") || Boolean.getBoolean("autowalk.releasetest")) {
                            phase = Phase.HOMES;
                            phaseTicks = 0;
                            return;
                        }
                        phase = Phase.SETUP;
                        phaseTicks = 0;
                    }
                    if (++worldWaitTicks > 20 * 240) die("world did not load");
                }
                case HOMES -> homesStep(mc);
                case RELEASE -> {
                    if (dev.joost.autowalk.client.ReleaseChecks.tick(mc)) {
                        failures += dev.joost.autowalk.client.ReleaseChecks.failures();
                        finish();
                    }
                }
                case MAPS -> mapsStep(mc);
                case PARKOUR -> parkourStep(mc);
                case FEATURES -> featureStep(mc);
                case SETUP -> {
                    if (++phaseTicks < 40) return; // let the spawn area finish loading
                    if (scenarioIndex >= Scenarios.selected().size()) {
                        finish();
                        return;
                    }
                    setupScenario(mc, Scenarios.selected().get(scenarioIndex));
                    phase = Phase.SETTLE;
                    phaseTicks = 0;
                }
                case SETTLE -> {
                    if (++phaseTicks < SETTLE_TICKS) return;
                    if (!startReady(mc, Scenarios.selected().get(scenarioIndex))) {
                        if (phaseTicks > 600) die("player never settled at start of " + Scenarios.selected().get(scenarioIndex).name());
                        return;
                    }
                    beginWalk(mc, Scenarios.selected().get(scenarioIndex));
                    phase = Phase.WALKING;
                }
                case WALKING -> walk(mc, Scenarios.selected().get(scenarioIndex));
                case HOLD -> hold(mc);
                case DONE -> { }
            }
        } catch (Throwable t) {
            t.printStackTrace();
            die("exception: " + t);
        }
    }

    /** -Dautowalk.camera=FIRST_PERSON|THIRD_PERSON_BACK|THIRD_PERSON_FRONT: walking must work from every perspective. */
    private static void applyCamera(Minecraft mc) {
        mc.options.setCameraType(net.minecraft.client.CameraType.valueOf(System.getProperty("autowalk.camera", "FIRST_PERSON")));
    }

    private static void createWorld(Minecraft mc) {
        GameRules rules = new GameRules();
        LevelSettings settings = new LevelSettings("autowalk-selftest", GameType.SURVIVAL, false, Difficulty.PEACEFUL,
                true, rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel("autowalk-selftest", settings, new WorldOptions(0L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(),
                new TitleScreen());
    }

    private static void setupScenario(Minecraft mc, Scenario s) {
        MinecraftServer server = mc.getSingleplayerServer();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            server.tickRateManager().setTickRate(Float.parseFloat(System.getProperty("autowalk.tickRate", "100")));
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            level.setDayTime(6000);
            // Undo the previous scenario (just its fills; wiping a whole 1100-long arena would be needless work).
            if (previous != null) {
                for (Scenario.Fill f : previous.fills()) fillBox(level, f, Cell.AIR);
                for (Scenario.Fill f : borders(previous)) fillBox(level, f, Cell.AIR);
            }
            for (Scenario.Fill f : s.fills()) fillBox(level, f, f.cell());
            for (Scenario.Fill f : borders(s)) fillBox(level, f, Cell.SOLID);
            previous = s;
            ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
            sp.teleportTo(level, ORIGIN.getX() + s.start().centerX(), ORIGIN.getY() + s.start().y(),
                    ORIGIN.getZ() + s.start().centerZ(), 0f, 0f);
            sp.setDeltaMovement(0, 0, 0);
            sp.setHealth(sp.getMaxHealth());
        });
    }

    /**
     * Real walls around the arena. Our own planner is told the arena edge is a wall (BoundedView); an outside path-finder
     * such as Baritone sees the real world, so the walls must physically exist or it just walks around the test.
     */
    private static List<Scenario.Fill> borders(Scenario s) {
        int top = s.sizeY() + 1, lo = -s.below();
        return List.of(
                new Scenario.Fill(-1, lo, -1, -1, top, s.sizeZ(), Cell.SOLID),
                new Scenario.Fill(s.sizeX(), lo, -1, s.sizeX(), top, s.sizeZ(), Cell.SOLID),
                new Scenario.Fill(0, lo, -1, s.sizeX() - 1, top, -1, Cell.SOLID),
                new Scenario.Fill(0, lo, s.sizeZ(), s.sizeX() - 1, top, s.sizeZ(), Cell.SOLID));
    }

    private static void fillBox(ServerLevel level, Scenario.Fill f, Cell cell) {
        var state = McBlocks.state(cell);
        for (int x = f.x1(); x <= f.x2(); x++)
            for (int y = f.y1(); y <= f.y2(); y++)
                for (int z = f.z1(); z <= f.z2(); z++)
                    level.setBlock(ORIGIN.offset(x, y, z), state, McBlocks.PLACE_FLAGS);
    }

    private static boolean startReady(Minecraft mc, Scenario s) {
        var p = mc.player;
        BlockPos start = ORIGIN.offset(s.start().x(), s.start().y(), s.start().z());
        return p.onGround() && Math.abs(p.getX() - (start.getX() + 0.5)) < 0.3 && Math.abs(p.getZ() - (start.getZ() + 0.5)) < 0.3
                && Math.abs(p.getY() - start.getY()) < 0.3 && mc.level.hasChunkAt(start)
                && mc.level.getBlockState(start.below()).isSolid();
    }

    private static void beginWalk(Minecraft mc, Scenario s) {
        hazardTicks = 0;
        walkTicks = 0;
        damage = 0;
        lastHealth = mc.player.getHealth();
        trace = new ArrayList<>();
        trace.add("tick,x,y,z,onGround,yaw,status");
        Pos goal = s.goal().isAnyY()
                ? Pos.anyY(ORIGIN.getX() + s.goal().x(), ORIGIN.getZ() + s.goal().z())
                : new Pos(ORIGIN.getX() + s.goal().x(), ORIGIN.getY() + s.goal().y(), ORIGIN.getZ() + s.goal().z());
        WorldView arena = new BoundedView(new MemoryView(new McWorldView(mc.level)), ORIGIN.getX(), ORIGIN.getY() - s.below(), ORIGIN.getZ(),
                ORIGIN.getX() + s.sizeX() - 1, ORIGIN.getY() + s.sizeY() - 1, ORIGIN.getZ() + s.sizeZ() - 1);
        AutowalkClient.start(arena, goal, 1);
    }

    private static void walk(Minecraft mc, Scenario s) {
        WalkSession nav = AutowalkClient.session();
        var p = mc.player;
        if (nav == null) { // cancelled by (unexpected) manual input
            record(s, "CANCELLED", "navigator cancelled");
            return;
        }
        walkTicks++;
        if (Boolean.parseBoolean(System.getProperty("autowalk.wobble", "false"))) { // camera independence: the view sweeps around while we walk
            float v = 33f + 80f * (float) Math.sin(walkTicks * 0.07);
            mc.player.setYRot(v);
            mc.player.setYHeadRot(v);
        }
        trace.add(String.format(Locale.ROOT, "%d,%.3f,%.3f,%.3f,%b,%.1f,%s", walkTicks, p.getX() - ORIGIN.getX(),
                p.getY() - ORIGIN.getY(), p.getZ() - ORIGIN.getZ(), p.onGround(), p.getYRot(), nav.state()));
        float hp = p.getHealth();
        if (hp < lastHealth - 1e-3f) {
            damage += lastHealth - hp;
            var src = p.getLastDamageSource();
            System.out.println(String.format(Locale.ROOT, "[autowalk-damage] t%d at %.2f,%.2f,%.2f hp %.1f -> %.1f from %s", walkTicks,
                    p.getX() - ORIGIN.getX(), p.getY() - ORIGIN.getY(), p.getZ() - ORIGIN.getZ(), lastHealth, hp, src == null ? "?" : src.getMsgId()));
        }
        lastHealth = hp;
        BlockPos feet = p.blockPosition();
        if (new McWorldView(mc.level).at(feet.getX(), feet.getY(), feet.getZ()) == Cell.HAZARD) hazardTicks++;

        boolean arrived = nav.state() == WalkSession.State.ARRIVED;
        boolean failed = nav.state() == WalkSession.State.FAILED;
        boolean timedOut = walkTicks >= s.timeoutTicks();
        if (arrived || failed || timedOut) {
            lastPlanMs = nav.maxPlanMillis();
            // Arrival effects are part of pool_goal: observe them before explicitly stopping.
            if (!(s.name().startsWith("pool") && arrived)) AutowalkClient.stop();
            record(s, nav.state().name(), timedOut && !arrived && !failed ? "timeout" : nav.detail(), nav.replans());
        }
    }

    private static void record(Scenario s, String status, String why) {
        record(s, status, why, 0);
    }

    // --- scenarios that end in deep water: after arriving the player must keep treading water, and any input must release us ---
    private static boolean holdFinished;
    private static String holdProblem = "";
    private static int holdTicks;
    private static double holdMinY;
    private static Scenario pendingScenario;
    private static String pendingStatus, pendingWhy;
    private static int pendingReplans;

    private static void hold(Minecraft mc) {
        var p = mc.player;
        holdTicks++;
        holdMinY = Math.min(holdMinY, p.getY());
        if (holdTicks == 100) mc.options.keyUp.setDown(true); // the user touches the keyboard
        if (holdTicks == 104) {
            boolean released = !AutowalkClient.postWalkEffectsActive();
            mc.options.keyUp.setDown(false);
            double surface = ORIGIN.getY() + 1.0; // top of the local y=0 water block
            if (holdMinY < surface - 1.3) holdProblem = String.format(Locale.ROOT, "sank to y=%.1f (surface %.1f): not treading water", holdMinY, surface);
            else if (!released) holdProblem = "keyboard input did not release the post-walk effects";
            holdFinished = true;
            AutowalkClient.stop();
            record(pendingScenario, pendingStatus, pendingWhy, pendingReplans);
        }
    }

    private static void record(Scenario s, String status, String why, int replans) {
        if (s.name().startsWith("pool") && status.equals("ARRIVED") && !holdFinished) { // observe the aftermath first
            pendingScenario = s;
            pendingStatus = status;
            pendingWhy = why;
            pendingReplans = replans;
            holdTicks = 0;
            holdMinY = 1e9;
            holdProblem = "";
            phase = Phase.HOLD;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        boolean arrived = status.equals("ARRIVED");
        boolean failedClean = status.equals("FAILED");
        boolean pass = hazardTicks == 0 && damage == 0 && holdProblem.isEmpty() && (s.expectArrival() ? arrived : failedClean);
        String reason = pass ? "" : (hazardTicks > 0 ? "stood in hazard" : damage > 0 ? "took damage" : !holdProblem.isEmpty() ? holdProblem : why);
        holdFinished = false;
        holdProblem = "";
        if (!pass) failures++;
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, s.name(), pass, status, walkTicks,
                p.getX() - ORIGIN.getX(), p.getY() - ORIGIN.getY(), p.getZ() - ORIGIN.getZ(), hazardTicks, damage, replans, lastPlanMs, reason));
        VerifyReport.trace(LAYER, s.name(), trace);
        scenarioIndex++;
        phase = Phase.SETUP;
        phaseTicks = 0;
    }

    private static void check(String name, boolean ok, String why) {
        if (!ok) failures++;
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, name, ok, ok ? "OK" : "FAILED", 0, 0, 0, 0, 0, 0, 0, 0, ok ? "" : why));
    }

    private static int mapOffered, hudScale;
    private static ParkourCourse course;
    private static final java.util.ArrayDeque<String> pkTrace = new java.util.ArrayDeque<>();
    private static int pkAttempt, pkTicks, pkBest = -1, pkWins;
    private static float pkHealth, pkDamage;
    private static final java.util.List<String> pkLog = new java.util.ArrayList<>();
    static final int PK_ATTEMPTS = Integer.getInteger("autowalk.parkour.attempts", 12), PK_TIMEOUT = 900;

    /**
     * -Pautowalk.parkourtest=true: the parkour course. Each attempt walks from the start pad to the finish with parkour mode on; a fall into
     * the pool (or a timeout) ends it and the next starts over. Reports, per attempt, the ticks taken or how far it got.
     */
    // course 4 (long, with checkpoints): per obstacle (= pad index) and attempt
    private static int[] p4Falls, p4Stuck, p4Stall, p4Ticks, p4Own;
    private static int p4Respawn = -1, p4Progress, p4Total, p4Spot, p4StallFrom, p4Goal;
    /** -Pautowalk.parkour.goal=ahead: walk to a pad 4 on (moved on as it goes) instead of the finish: jump skill without the path-finder's long-range routing. */
    private static final boolean P4_AHEAD = "ahead".equals(System.getProperty("autowalk.parkour.goal"));
    private static final StringBuilder p4Csv = new StringBuilder("attempt,index,obstacle,ticks,falls,stuck,stall,own_jumps\n");
    private static final java.util.Map<String, int[]> p4Types = new java.util.TreeMap<>(); // type -> tries, clean, falls, stuck, stall, ticks

    /** Course 4: one long run per attempt; a fall respawns on the last pad reached, "no path" or 30 s without progress skips the obstacle. */

    private static void p4Walk(int padIndex) {
        var f = course.pads.get(padIndex);
        AutowalkClient.start(new Pos((f.x1() + f.x2()) / 2, f.y() + 1, (f.z1() + f.z2()) / 2), padIndex == course.pads.size() - 1 ? 1 : 0);
    }

    private static int p4Late;

    private static void p4Teleport(MinecraftServer server, int padIndex) {
        var pad = course.pads.get(padIndex);
        var next = course.pads.get(Math.min(padIndex + 1, course.pads.size() - 1));
        double cx = (pad.x1() + pad.x2() + 1) / 2.0, cz = (pad.z1() + pad.z2() + 1) / 2.0;
        float yaw = (float) Math.toDegrees(Math.atan2(-((next.x1() + next.x2() + 1) / 2.0 - cx), (next.z1() + next.z2() + 1) / 2.0 - cz));
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
            sp.teleportTo(server.overworld(), cx, pad.feet(), cz, yaw, 0f);
            sp.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            sp.fallDistance = 0;
            sp.setHealth(sp.getMaxHealth());
            sp.getFoodData().setFoodLevel(20);
        });
    }

    private static void p4EndObstacle(int attempt, int index) {
        String label = course.pads.get(index).label();
        String type = label.split(" ")[0].replaceAll("[0-9+-]+$", "").replaceAll("x[0-9]+$", "");
        type = label.split(" ")[0];
        p4Csv.append(attempt).append(',').append(index).append(',').append(label.replace(',', ' ')).append(',').append(p4Ticks[index]).append(',')
                .append(p4Falls[index]).append(',').append(p4Stuck[index]).append(',').append(p4Stall[index]).append(',').append(p4Own[index]).append('\n');
        int[] tt = p4Types.computeIfAbsent(type, k -> new int[6]);
        tt[0]++;
        if (p4Falls[index] + p4Stuck[index] + p4Stall[index] == 0) tt[1]++;
        tt[2] += p4Falls[index];
        tt[3] += p4Stuck[index];
        tt[4] += p4Stall[index];
        tt[5] += p4Ticks[index];
    }

    private static void parkour4(Minecraft mc, MinecraftServer server) {
        var p = mc.player;
        int n = course.pads.size();
        if (pkTicks == 0) { // a new attempt
            if (pkAttempt >= PK_ATTEMPTS) {
                StringBuilder sum = new StringBuilder();
                for (var e : p4Types.entrySet()) {
                    int[] v = e.getValue();
                    sum.append(String.format(Locale.ROOT, "%n[autowalk-parkour4]   %-10s tries %3d clean %3d (%3.0f%%) falls %3d stuck %2d stalls %2d avg %4.1f ticks",
                            e.getKey(), v[0], v[1], 100.0 * v[1] / Math.max(1, v[0]), v[2], v[3], v[4], v[5] / (double) Math.max(1, v[0])));
                }
                int[] pj = AutowalkClient.parkourJumps();
                System.out.println("[autowalk-parkour4] " + String.join("; ", pkLog) + " | own jumps landed " + pj[1] + " missed " + pj[2] + sum);
                if (Boolean.getBoolean("autowalk.simcheck")) System.out.println("[autowalk-simcheck] " + AutowalkClient.simCheck());
                try {
                    java.nio.file.Files.writeString(VerifyReport.dir().resolve("parkour4.csv"), p4Csv);
                } catch (java.io.IOException ex) {
                    System.out.println("[autowalk-parkour4] csv: " + ex);
                }
                check("parkour4_finished", pkWins > 0, String.join("; ", pkLog));
                check("parkour4_no_recovery", p4Types.values().stream().allMatch(v -> v[2] + v[3] + v[4] == 0),
                        "the checkpoint course needed a fall recovery, stuck skip, or stall skip");
                finish();
                return;
            }
            p4Falls = new int[n];
            p4Stuck = new int[n];
            p4Stall = new int[n];
            p4Ticks = new int[n];
            p4Own = new int[n];
            pkBest = 0;
            p4Total = 0;
            p4StallFrom = 0; // (kept from the last attempt, a stall there switched the 600-tick stall check off for this one)
            p4Teleport(server, 0);
            p4Respawn = 20;
            p4Progress = 0;
            pkTicks = 1;
            return;
        }
        pkTicks++;
        p4Total++;
        if (p4Respawn > 0) { // waiting after a teleport, then walk on to the finish
            // (a busy machine: the server's teleport can reach the client after the 20 ticks; those ticks do not count, nor as a fall)
            if (p4Respawn == 1 && course.padAt(p.getX(), p.getY(), p.getZ()) != pkBest && p4Late++ < 200) {
                p4Total--;
                return;
            }
            if (--p4Respawn == 0) {
                p4Late = 0;
                p4Goal = P4_AHEAD ? Math.min(pkBest + 4, n - 1) : n - 1;
                p4Walk(p4Goal);
                p4Spot = AutowalkClient.parkourJumps()[1];
            }
            return;
        }
        // (only once the walker has slowed: a new walk started on the landing tick dropped the landing's braking and ran it off a pillar)
        if (P4_AHEAD && p4Goal < n - 1 && pkBest >= p4Goal - 2 && p.onGround() && !AutowalkClient.parkourJumpActive()
                && Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) < 0.06) {
            p4Goal = Math.min(pkBest + 4, n - 1);
            p4Walk(p4Goal);
        }
        { // flight recorder (printed on a fall)
            var in = p.input;
            pkTrace.addLast(String.format(Locale.ROOT, "t%d pos %.2f,%.2f,%.2f g=%b spr=%b yaw=%.0f fwd=%.0f left=%.0f jump=%b",
                    p4Total, p.getX(), p.getY(), p.getZ(), p.onGround(), p.isSprinting(), net.minecraft.util.Mth.wrapDegrees(p.getYRot()),
                    in.forwardImpulse, in.leftImpulse, in.jumping));
            if (pkTrace.size() > 30) pkTrace.removeFirst();
        }
        int at = course.padAt(p.getX(), p.getY(), p.getZ());
        if (at > pkBest) { // progress: the time goes to the obstacle landed on; skipped ones get 0
            int own = AutowalkClient.parkourJumps()[1];
            p4Ticks[at] = p4Total - p4Progress;
            p4Own[at] += own - p4Spot;
            p4Spot = own;
            for (int i = pkBest + 1; i <= at; i++) p4EndObstacle(pkAttempt + 1, i);
            pkBest = at;
            p4Progress = p4Total;
        }
        var s = AutowalkClient.session();
        boolean fell = p.getY() < course.minY() - 2 || p.isInWater();
        boolean failed = s != null && s.state() == dev.joost.autowalk.backend.WalkSession.State.FAILED;
        boolean stalled = p4Total - Math.max(p4Progress, p4StallFrom) > 600;
        boolean done = pkBest >= n - 1;
        if (done || p4Total > n * 200) {
            String what = done ? "finished in " + p4Total + " ticks" : "timeout at obstacle " + (pkBest + 1);
            int falls = 0, stuck = 0, stalls = 0;
            for (int i = 0; i < n; i++) {
                falls += p4Falls[i];
                stuck += p4Stuck[i];
                stalls += p4Stall[i];
            }
            if (done) pkWins++;
            pkLog.add("#" + (pkAttempt + 1) + " " + what + " (falls " + falls + ", stuck " + stuck + ", stalls " + stalls + ")");
            System.out.println("[autowalk-parkour4] attempt " + (pkAttempt + 1) + ": " + pkLog.get(pkLog.size() - 1));
            AutowalkClient.stop();
            pkAttempt++;
            pkTicks = 0;
            pkTrace.clear();
            return;
        }
        if (fell || failed || stalled) {
            int next = Math.min(pkBest + 1, n - 1);
            String label = course.pads.get(next).label();
            if (fell) {
                p4Falls[next]++;
                System.out.println("[autowalk-parkour4] fell at #" + next + " " + label + " (from " + course.pads.get(pkBest).label() + ")");
                pkTrace.forEach(l -> System.out.println("[autowalk-parkour4]   " + l));
            } else if (failed) {
                p4Stuck[next]++;
                System.out.println("[autowalk-parkour4] no path at #" + next + " " + label);
            } else {
                p4Stall[next]++;
                System.out.println("[autowalk-parkour4] stalled at #" + next + " " + label);
            }
            pkTrace.clear();
            AutowalkClient.stop();
            int to = fell ? pkBest : next; // a fall tries again from the last pad; stuck/stalled skips the obstacle
            if (!fell) {
                p4Ticks[next] = p4Total - p4Progress;
                p4EndObstacle(pkAttempt + 1, next);
                pkBest = next;
            }
            if (!fell) p4Progress = p4Total;
            p4StallFrom = p4Total;
            if (fell && p4Falls[next] >= 5) { // five misses: skip it
                p4Stall[next]++;
                p4Ticks[next] = p4Total - p4Progress;
                p4EndObstacle(pkAttempt + 1, next);
                pkBest = next;
                p4Progress = p4Total;
                to = next;
            }
            p4Teleport(server, to);
            p4Respawn = 15;
        }
    }

    private static void parkourStep(Minecraft mc) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        int t = phaseTicks++;
        if (course != null && course.pads.size() > 0 && Integer.getInteger("autowalk.parkour.course", 1) >= 4 && t >= 40) {
            parkour4(mc, server);
            return;
        }
        if (t == 1) {
            int lvl = Integer.getInteger("autowalk.parkour.course", 1);
            course = new ParkourCourse(10, lvl >= 4 ? -30 : -40, 10, lvl);
            server.execute(() -> {
                ServerLevel level = server.overworld();
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(6000);
                course.build(level);
                for (int i = 0; i < course.pads.size(); i++) { var c = course.pads.get(i); System.out.println("[autowalk-parkour4] pad " + i + " " + c.label() + " x" + c.x1() + ".." + c.x2() + " z" + c.z1() + ".." + c.z2() + " y" + c.y()); }
            });
            dev.joost.autowalk.client.AutowalkConfig.parkour = true;
            dev.joost.autowalk.client.AutowalkConfig.fast = Boolean.parseBoolean(System.getProperty("autowalk.fast", "false"));
        }
        if (t < 40) return;
        if (pkTicks == 0) { // (re)start an attempt at the start pad
            if (pkAttempt >= PK_ATTEMPTS) {
                int[] pj = AutowalkClient.parkourJumps();
                String sum = "PARKOUR " + pkWins + "/" + pkAttempt + " finished, damage " + pkDamage + ", own jumps landed " + pj[1] + " (shortcuts "
                        + pj[0] + ") missed " + pj[2] + "; " + String.join("; ", pkLog);
                System.out.println("[autowalk-parkour] " + sum);
                check("parkour_finished_most", pkWins * 2 > pkAttempt, sum);
                if (course.pads.size() > 0 && Integer.getInteger("autowalk.parkour.course", 1) >= 3)
                    check("parkour_shortcuts_no_damage", pkDamage == 0, "damage " + pkDamage);
                finish();
                return;
            }
            server.execute(() -> {
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(server.overworld(), course.x0 - 1.5, course.y0 + 1, course.z0 + 0.5, -90f, 0f);
                sp.setHealth(sp.getMaxHealth());
                sp.getFoodData().setFoodLevel(20);
            });
            pkTicks = 1;
            pkBest = -1;
            return;
        }
        pkTicks++;
        if (pkTicks == 20) {
            var f = course.finish();
            AutowalkClient.start(new Pos((f.x1() + f.x2()) / 2, f.y() + 1, (f.z1() + f.z2()) / 2), 1);
            return;
        }
        if (pkTicks < 20) return;
        if (pkTicks > 22 && p.getHealth() < pkHealth) pkDamage += pkHealth - p.getHealth();
        pkHealth = p.getHealth();
        pkBest = Math.max(pkBest, course.padAt(p.getX(), p.getY(), p.getZ()));
        var s = AutowalkClient.session();
        { // a flight recorder: the last 40 ticks, printed when a jump is missed
            float iy = s == null ? Float.NaN : s.intendedYaw(p);
            var in = p.input;
            pkTrace.addLast(String.format(java.util.Locale.ROOT, "t%d pos %.2f,%.2f,%.2f g=%b spr=%b spd=%.3f yaw=%.0f want=%.0f fwd=%.0f left=%.0f jump=%b",
                    pkTicks, p.getX(), p.getY(), p.getZ(), p.onGround(), p.isSprinting(), Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z),
                    net.minecraft.util.Mth.wrapDegrees(p.getYRot()), Float.isNaN(iy) ? Double.NaN : net.minecraft.util.Mth.wrapDegrees(iy), in.forwardImpulse, in.leftImpulse, in.jumping));
            if (pkTrace.size() > 40) pkTrace.removeFirst();
        }
        boolean fell = p.getY() < course.minY() - 2 || p.isInWater();
        boolean done = s != null && s.state() == dev.joost.autowalk.backend.WalkSession.State.ARRIVED;
        boolean failed = s != null && s.state() == dev.joost.autowalk.backend.WalkSession.State.FAILED;
        if (done || fell || failed || pkTicks > PK_TIMEOUT) {
            String what = done ? "finished in " + (pkTicks - 20) + " ticks" : (fell ? "fell" : failed ? "no path" : "timeout") + " after '"
                    + (pkBest < 0 ? "start" : course.pads.get(pkBest).label()) + "' at tick " + (pkTicks - 20);
            if (done) pkWins++;
            else pkTrace.forEach(l -> System.out.println("[autowalk-parkour]   " + l));
            pkTrace.clear();
            pkLog.add("#" + (pkAttempt + 1) + " " + what);
            System.out.println("[autowalk-parkour] attempt " + (pkAttempt + 1) + ": " + what);
            AutowalkClient.stop();
            pkAttempt++;
            pkTicks = 0;
        }
    }
    private static net.minecraft.core.BlockPos mapTarget;

    /** Press the key bound to {@code name} (a map mod's "open map" key). */
    private static boolean pressKey(Minecraft mc, String name) {
        for (var k : mc.options.keyMappings) {
            if (k.getName().equals(name)) {
                net.minecraft.client.KeyMapping.click(k.getKey());
                return true;
            }
        }
        return false;
    }

    /** A real right-click in the middle of the open screen (press and release). */
    private static void rightClickCentre(Minecraft mc) {
        double x = mc.screen.width / 2.0, y = mc.screen.height / 2.0;
        mc.screen.mouseClicked(x, y, 1);
        mc.screen.mouseReleased(x, y, 1);
    }

    /** -Pautowalk.maps=true: Xaero's World Map and JourneyMap get "Autowalk here" in their right-click menus, and it starts a walk there. */
    private static void mapsStep(Minecraft mc) {
        var cmd = mc.player.connection;
        int t = phaseTicks++;
        java.io.File shots = VerifyReport.dir().toFile();
        int px = mc.player.getBlockX(), pz = mc.player.getBlockZ();
        switch (t) {
            case 40 -> check("xaero_open_key", pressKey(mc, "gui.xaero_open_map"), "no Xaero map key");
            case 100 -> {
                check("xaero_map_opens", mc.screen != null && mc.screen.getClass().getName().equals("xaero.map.gui.GuiMap"), "screen is " + mc.screen);
                mapOffered = dev.joost.autowalk.client.MapWalk.offered;
                if (mc.screen != null) rightClickCentre(mc);
            }
            case 110 -> {
                net.minecraft.client.Screenshot.grab(shots, "map_xaero_menu.png", mc.getMainRenderTarget(), c -> { });
                check("xaero_menu_offers_walk", dev.joost.autowalk.client.MapWalk.offered > mapOffered, "right-click menu built without our option");
                if (dev.joost.autowalk.client.MapWalk.lastOffered != null) dev.joost.autowalk.client.MapWalk.lastOffered.accept(null);
            }
            case 112 -> {
                var s = AutowalkClient.session();
                // the middle of the map is the player: the walk goes to (about) here
                check("xaero_walk_starts", s != null && mc.screen == null && Math.abs(s.goal().x() - px) <= 2 && Math.abs(s.goal().z() - pz) <= 2,
                        "session " + (s == null ? null : s.goal()) + " player " + px + "," + pz + " screen " + mc.screen);
                cmd.sendCommand("autowalk stop");
            }
            case 150 -> check("journeymap_open_key", pressKey(mc, "key.journeymap.map_toggle_alt"), "no JourneyMap key");
            case 200 -> { // the first time, JourneyMap shows its "About" splash instead of the map: close it, open the map again
                if (mc.screen != null && !mc.screen.getClass().getName().equals("journeymap.client.ui.fullscreen.Fullscreen")) {
                    System.out.println("[autowalk-maps] closing " + mc.screen.getClass().getName());
                    mc.setScreen(null);
                    pressKey(mc, "key.journeymap.map_toggle_alt");
                }
            }
            case 260 -> {
                check("journeymap_map_opens", mc.screen != null && mc.screen.getClass().getName().equals("journeymap.client.ui.fullscreen.Fullscreen"), "screen is " + mc.screen);
                mapOffered = dev.joost.autowalk.client.MapWalk.offered;
                if (mc.screen != null) rightClickCentre(mc);
            }
            case 270 -> {
                net.minecraft.client.Screenshot.grab(shots, "map_journeymap_menu.png", mc.getMainRenderTarget(), c -> { });
                check("journeymap_menu_offers_walk", dev.joost.autowalk.client.MapWalk.offered > mapOffered, "popup menu built without our item");
                mapTarget = new net.minecraft.core.BlockPos(px + 30, 64, pz - 20);
                if (dev.joost.autowalk.client.MapWalk.lastOffered != null) dev.joost.autowalk.client.MapWalk.lastOffered.accept(mapTarget);
            }
            case 272 -> {
                var s = AutowalkClient.session();
                check("journeymap_walk_starts", s != null && mc.screen == null && s.goal().x() == mapTarget.getX() && s.goal().z() == mapTarget.getZ(),
                        "session " + (s == null ? null : s.goal()) + " screen " + mc.screen);
                cmd.sendCommand("autowalk stop");
            }
            case 300 -> finish();
            default -> { }
        }
    }

    /** Homes, the GUI and the command twins: scripted by tick, with a screenshot of the HUD and of the screen. */
    private static void homesStep(Minecraft mc) {
        var cmd = mc.player.connection;
        var homes = dev.joost.autowalk.client.HomeBook.homes();
        int t = phaseTicks++;
        java.io.File shots = VerifyReport.dir().toFile();
        switch (t) {
            case 1 -> {
                dev.joost.autowalk.client.HomeBook.useFile(VerifyReport.dir().resolve("homes-test.tsv"));
                dev.joost.autowalk.client.HomeBook.clear();
                cmd.sendCommand("autowalk home set base");
                cmd.sendCommand("autowalk home set farm ~60 ~");
                cmd.sendCommand("autowalk home set mine ~-40 ~ 30");
                cmd.sendCommand("autowalk home set bad!name");
                cmd.sendCommand("autowalk home rename mine shaft");
                cmd.sendCommand("autowalk home list");
                cmd.sendCommand("autowalk config");
                cmd.sendCommand("autowalk status");
            }
            case 10 -> {
                var h = dev.joost.autowalk.client.HomeBook.homes();
                check("homes_set_by_command", h.get("base").isPresent() && h.get("farm").isPresent() && h.get("shaft").isPresent() && h.get("mine").isEmpty(),
                        "homes: " + h.all());
                check("homes_reject_bad_name", h.get("bad!name").isEmpty() && h.size() == 3, "homes: " + h.all());
                check("homes_exact_y", h.get("shaft").map(x -> x.y() == 30).orElse(false), "shaft: " + h.get("shaft"));
                check("homes_saved_to_disk", dev.joost.autowalk.core.Homes.load(VerifyReport.dir().resolve("homes-test.tsv")).size() == 3, "file not written");
                cmd.sendCommand("autowalk home go farm");
            }
            case 40 -> check("home_go_starts_a_walk", AutowalkClient.session() != null, "no session after /autowalk home go");
            case 12 -> net.minecraft.client.Screenshot.grab(shots, "eta_hud_start.png", mc.getMainRenderTarget(), c -> { });
            case 90 -> net.minecraft.client.Screenshot.grab(shots, "eta_hud.png", mc.getMainRenderTarget(), c -> { });
            case 92 -> { hudScale = mc.options.guiScale().get(); mc.options.guiScale().set(4); mc.resizeDisplay(); } // cramped: the readout moves up
            case 95 -> net.minecraft.client.Screenshot.grab(shots, "eta_hud_s4.png", mc.getMainRenderTarget(), c -> { });
            case 96 -> { mc.options.guiScale().set(hudScale); mc.resizeDisplay(); }
            case 100 -> {
                cmd.sendCommand("autowalk status");
                mc.player.connection.sendCommand("autowalk gui");
            }
            case 110 -> check("gui_opens_via_command", mc.screen instanceof dev.joost.autowalk.client.AutowalkScreen, "screen is " + mc.screen);
            case 130 -> net.minecraft.client.Screenshot.grab(shots, "homes_screen.png", mc.getMainRenderTarget(), c -> { });
            case 132 -> ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(1);
            case 134 -> net.minecraft.client.Screenshot.grab(shots, "screen_travel.png", mc.getMainRenderTarget(), c -> { });
            case 135 -> ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).showTravelMore(true);
            case 136 -> {
                net.minecraft.client.Screenshot.grab(shots, "screen_travel_more.png", mc.getMainRenderTarget(), c -> { });
                ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).showTravelMore(false);
                ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(2);
            }
            case 138 -> net.minecraft.client.Screenshot.grab(shots, "screen_camera.png", mc.getMainRenderTarget(), c -> { });
            case 139 -> {
                dev.joost.autowalk.client.AutowalkConfig.devMode = true; // (the screenshot shows the developer tools)
                ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(3);
            }
            case 140 -> {
                net.minecraft.client.Screenshot.grab(shots, "screen_advanced.png", mc.getMainRenderTarget(), c -> { });
                dev.joost.autowalk.client.AutowalkConfig.devMode = false;
                ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(0);
                mc.setScreen(null);
                cmd.sendCommand("autowalk stop");
                cmd.sendCommand("autowalk home remove farm");
                cmd.sendCommand("autowalk home go nowhere");
            }
            case 260 -> {
                check("home_remove", dev.joost.autowalk.client.HomeBook.homes().get("farm").isEmpty() && dev.joost.autowalk.client.HomeBook.homes().size() == 2, "homes: " + dev.joost.autowalk.client.HomeBook.homes().all());
                check("stop_ends_walk", AutowalkClient.session() == null, "session still active");
                // the key opens the screen too
                net.minecraft.client.KeyMapping.click(dev.joost.autowalk.client.Keys.HOMES.getKey());
                dev.joost.autowalk.client.HomeBook.clear();
            }
            case 275 -> {
                check("key_opens_gui", mc.screen instanceof dev.joost.autowalk.client.AutowalkScreen, "screen is " + mc.screen);
                if (Boolean.getBoolean("autowalk.releasetest")) {
                    mc.setScreen(null);
                    phase = Phase.RELEASE;
                } else finish();
            }
            default -> scaleStep(mc, t, cmd, shots);
        }
    }

    /** t 141..259: the menu and its sub-screens at GUI scale 4, 3 and 1 (screenshots screen_*_sN.png). */
    private static void scaleStep(Minecraft mc, int t, net.minecraft.client.multiplayer.ClientPacketListener cmd, java.io.File shots) {
        if (t < 141 || t >= 260) return;
        int k = (t - 141) / 30, at = (t - 141) % 30, sc = new int[] {4, 3, 1}[Math.min(2, k)];
        var main = mc.getMainRenderTarget();
        switch (at) {
            case 0 -> {
                mc.options.guiScale().set(sc);
                mc.resizeDisplay();
                mc.setScreen(null);
                cmd.sendCommand("autowalk gui");
            }
            case 6 -> ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(1);
            case 9 -> net.minecraft.client.Screenshot.grab(shots, "screen_travel_s" + sc + ".png", main, c -> { });
            case 10 -> ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(0);
            case 12 -> net.minecraft.client.Screenshot.grab(shots, "screen_places_s" + sc + ".png", main, c -> { });
            case 13 -> ((dev.joost.autowalk.client.AutowalkScreen) mc.screen).selectTab(3);
            case 15 -> net.minecraft.client.Screenshot.grab(shots, "screen_advanced_s" + sc + ".png", main, c -> { });
            case 16 -> mc.setScreen(new dev.joost.autowalk.client.ShotMixScreen(mc.screen));
            case 19 -> net.minecraft.client.Screenshot.grab(shots, "screen_shotmix_s" + sc + ".png", main, c -> { });
            case 20 -> mc.setScreen(new dev.joost.autowalk.client.AnimalsScreen(null));
            case 23 -> net.minecraft.client.Screenshot.grab(shots, "screen_animals_s" + sc + ".png", main, c -> { });
            case 25 -> {
                mc.setScreen(null);
                if (k == 2) {
                    mc.options.guiScale().set(0);
                    mc.resizeDisplay();
                }
            }
            default -> { }
        }
    }

    // --- auto-eat + auto-boat on a real client (TravelChecks): two simulated crossings, both starting hungry with a boat ---
    //   lake_from_shore: an 80x161 lake, 3 deep, starting on the bank (Baritone swims it rather than walk round).
    //   sea_from_water:  a 220-block sea, 7 deep, walled in, starting while already swimming; the far shore is beyond render distance.
    private static final String[] TRAVEL = {"mobs_zombies", "mobs_creepers", "mobs_skeletons", "mobs_mixed", "mobs_ambush", "mobs_gauntlet", "mobs_pointblank", "mobs_waves", "mobs_bears", "shield_speed", "skel_1_0_0","skel_1_1_0","skel_1_2_0","skel_2_0_0","skel_2_1_0","skel_2_2_0","skel_3_0_0","skel_3_1_0","skel_3_2_0","skel_4_0_0","skel_4_1_0","skel_4_2_0","skel_1_0_1","skel_1_1_1","skel_1_2_1","skel_2_0_1","skel_2_1_1","skel_2_2_1","skel_3_0_1","skel_3_1_1","skel_3_2_1","skel_4_0_1","skel_4_1_1","skel_4_2_1", "creep_1_0_0","creep_1_1_0","creep_1_2_0","creep_2_0_0","creep_2_1_0","creep_2_2_0","creep_3_0_0","creep_3_1_0","creep_3_2_0","creep_4_0_0","creep_4_1_0","creep_4_2_0","creep_1_0_1","creep_1_1_1","creep_1_2_1","creep_2_0_1","creep_2_1_1","creep_2_2_1","creep_3_0_1","creep_3_1_1","creep_3_2_1","creep_4_0_1","creep_4_1_1","creep_4_2_1", "bed_night", "guard_arrival", "guard_skeleton", "guard_skeleton_bare", "pit_dig", "lake_from_shore", "sea_from_water", "waterfall_cliff"};
    // bed_night: flat land at night with a bed in the pack and auto-bed on: it must sleep to morning, take the bed along and arrive.
    private static int bedSleepTicks, bedMaxBlocks;
    private static long bedStartDay;
    private static final int SEA_Z = 400;
    private static int travelIdx;
    private static TravelChecks travel;
    private static int travelFailures, travelSettle;

    private static void featureStep(Minecraft mc) {
        int t = phaseTicks++;
        MinecraftServer server = mc.getSingleplayerServer();
        String name = TRAVEL[travelIdx];
        String only = System.getenv("AUTOWALK_ONLY");
        if (t == 0 && only != null && !only.isBlank() && java.util.Arrays.stream(only.split(",")).noneMatch(tok -> name.contains(tok.trim()))) { // AUTOWALK_ONLY=bed_night runs just that one
            travelIdx++;
            phaseTicks = 0;
            if (travelIdx >= TRAVEL.length) {
                failures += travelFailures;
                finish();
            }
            return;
        }
        if (name.equals("bed_night")) {
            bedStep(mc, t);
            return;
        }
        if (name.equals("pit_dig")) {
            pitStep(mc, t);
            return;
        }
        if (name.startsWith("guard_")) {
            guardStep(mc, t, name);
            return;
        }
        if (name.startsWith("skel_") || name.startsWith("creep_")) {
            skelStep(mc, t, name);
            return;
        }
        if (name.equals("shield_speed")) {
            shieldStep(mc, t);
            return;
        }
        if (name.equals("waterfall_cliff")) {
            cliffStep(mc, t);
            return;
        }
        if (name.startsWith("mobs_")) {
            mobStep(mc, t, name);
            return;
        }
        boolean sea = name.equals("sea_from_water");
        int goalX = sea ? 280 : 115, goalZ = sea ? SEA_Z : 0;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                resetFeatureArena(level);
                server.setDifficulty(Difficulty.EASY, true); // peaceful would refill the hunger bar by itself
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(6000);
                var water = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
                var stone = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                if (!sea) {
                    for (int x = 20; x <= 100; x++)
                        for (int z = -80; z <= 80; z++)
                            for (int y = -63; y <= -61; y++) level.setBlock(new BlockPos(x, y, z), water, 2 | 16);
                    sp.teleportTo(level, 5.5, -60, 0.5, -90f, 0f);
                } else {
                    for (int x = -1; x <= 301; x++) {
                        for (int z = SEA_Z - 41; z <= SEA_Z + 41; z++) {
                            boolean wall = x == -1 || x == 301 || z == SEA_Z - 41 || z == SEA_Z + 41;
                            int top = wall ? -50 : -57;
                            for (int y = -63; y <= top; y++) {
                                boolean wet = !wall && x >= 20 && x <= 240;
                                level.setBlock(new BlockPos(x, y, z), wet ? water : stone, 2 | 16);
                            }
                        }
                    }
                    sp.teleportTo(level, 26.5, -57.4, SEA_Z + 0.5, -90f, 0f); // already swimming, 6 blocks out
                }
                sp.setDeltaMovement(0, 0, 0);
                TravelChecks.kit(sp, 8);
            });
        }
        if (t < 80) return;
        var p = mc.player;
        if (t == 80) {
            p.getInventory().selected = 0;
            travel = new TravelChecks(name);
            travel.screenshot = "boat_" + name + ".png";
            travelSettle = 0;
            AutowalkClient.start(Pos.anyY(goalX, goalZ), 1);
            return;
        }
        var s = AutowalkClient.session();
        travel.tick(mc);
        boolean over = s == null || (s.state() != WalkSession.State.RUNNING && !AutowalkClient.boating()) || travel.ticks() > 5000;
        if (!over || (s != null && s.state() != WalkSession.State.RUNNING && ++travelSettle < 40)) return; // let the inventory settle
        String state = s == null ? "CANCELLED" : s.state().name();
        AutowalkClient.stop();
        boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - goalX, p.getZ() - goalZ) < 4;
        travelFailures += travel.report(mc, LAYER, arrived, "state " + state + (s == null ? "" : " " + s.detail())
                + String.format(Locale.ROOT, " at %.1f,%.1f", p.getX(), p.getZ()));
        travelIdx++;
        phaseTicks = 0;
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    private static void bedStep(Minecraft mc, int t) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                resetFeatureArena(level);
                server.setDifficulty(Difficulty.EASY, true);
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(true, server); // so the night can pass once everyone sleeps
                server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
                level.setDayTime(13000);
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 0.5, -60, 0.5, -90f, 0f);
                var inv = sp.getInventory();
                inv.clearContent();
                inv.setItem(27, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RED_BED, 1));
                inv.selected = 0;
                sp.setHealth(sp.getMaxHealth());
                sp.getFoodData().setFoodLevel(20);
            });
        }
        if (t < 80) return;
        if (t == 80) {
            dev.joost.autowalk.client.AutowalkConfig.autoBed = true;
            bedSleepTicks = 0;
            bedMaxBlocks = 0;
            AutowalkClient.start(Pos.anyY(150, 0), 1);
            return;
        }
        if (p.isSleeping()) bedSleepTicks++;
        var s = AutowalkClient.session();
        boolean over = s == null || (s.state() != WalkSession.State.RUNNING && !AutowalkClient.boating()) || t > 80 + 20 * 120;
        if (!over || (s != null && s.state() != WalkSession.State.RUNNING && t % 40 != 0)) return;
        String state = s == null ? "CANCELLED" : s.state().name();
        AutowalkClient.stop();
        dev.joost.autowalk.client.AutowalkConfig.autoBed = false;
        boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - 150, p.getZ()) < 4;
        int beds = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof net.minecraft.world.item.BedItem) beds += p.getInventory().getItem(i).getCount();
        int bedBlocks = 0;
        BlockPos c = p.blockPosition();
        for (int x = -3; x <= 160; x++) for (int z = -6; z <= 6; z++) for (int y = -62; y <= -57; y++)
            if (mc.level.getBlockState(new BlockPos(x, y, z)).getBlock() instanceof net.minecraft.world.level.block.BedBlock) bedBlocks++;
        boolean day = mc.level.getDayTime() % 24000 < 12000;
        int bad = 0;
        bad += bedCheck("autobed_slept", bedSleepTicks > 40, "slept " + bedSleepTicks + " ticks");
        bad += bedCheck("autobed_woke_in_daytime", day, "time of day " + mc.level.getDayTime() % 24000);
        bad += bedCheck("autobed_took_bed_along", beds == 1 && bedBlocks == 0, "beds in inventory " + beds + ", bed blocks left " + bedBlocks);
        bad += bedCheck("autobed_arrived", arrived, "state " + state + String.format(Locale.ROOT, " at %.1f,%.1f", p.getX(), p.getZ()));
        System.out.println("[autowalk-travel] bed_night: " + (bad == 0 ? "all ok" : bad + " failed"));
        travelFailures += bad;
        travelIdx++;
        phaseTicks = 0;
        server_reset(mc);
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    // waterfall_cliff: a plateau 12 blocks up with a 3-deep pool right below its edge, toward the goal, and a staircase down its side. Straight
    // over the edge is shortest and Baritone takes any fall into water; the water-fall rule (compat/BaritoneWaterFall, one mixin per Baritone
    // jar) makes it take the stairs. Pass = arrived and never fell more than 6 blocks. -Pautowalk.waterfall=false switches the rule off (red).
    private static final int CLIFF_Z = -400;
    private static float cliffMaxFall;

    private static void cliffStep(Minecraft mc, int t) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        int goalX = 70;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                server.setDifficulty(Difficulty.PEACEFUL, true);
                var stone = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                var water = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
                for (int x = 0; x <= 30; x++) // the plateau: top block y -49, 12 above the ground (-61)
                    for (int z = -20; z <= 23; z++)
                        for (int y = -60; y <= -49; y++) level.setBlock(new BlockPos(x, y, CLIFF_Z + z), stone, 2 | 16);
                for (int x = 31; x <= 44; x++) // the pool below the east edge, 3 deep, surface level with the ground
                    for (int z = -20; z <= 18; z++)
                        for (int y = -63; y <= -61; y++) level.setBlock(new BlockPos(x, y, CLIFF_Z + z), water, 2 | 16);
                for (int x = 31; x <= 41; x++) // the stairs down the south-east corner, one block a step
                    for (int z = 21; z <= 23; z++)
                        for (int y = -60; y <= -50 - (x - 31); y++) level.setBlock(new BlockPos(x, y, CLIFF_Z + z), stone, 2 | 16);
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 5.5, -48, CLIFF_Z + 0.5, -90f, 0f);
                sp.setDeltaMovement(0, 0, 0);
                sp.setHealth(sp.getMaxHealth());
            });
        }
        if (t < 80) return;
        if (t == 80) {
            cliffMaxFall = 0;
            AutowalkClient.start(Pos.anyY(goalX, CLIFF_Z), 1);
            return;
        }
        cliffMaxFall = Math.max(cliffMaxFall, p.fallDistance);
        var s = AutowalkClient.session();
        boolean over = s == null || s.state() != WalkSession.State.RUNNING || t > 80 + 3000;
        if (!over) return;
        String state = s == null ? "CANCELLED" : s.state().name();
        AutowalkClient.stop();
        boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - goalX, p.getZ() - CLIFF_Z) < 4;
        boolean ok = arrived && cliffMaxFall <= 6;
        String why = String.format(Locale.ROOT, "state %s at %.1f,%.1f, longest fall %.1f blocks (water-fall rule: %s)", state, p.getX(), p.getZ(),
                cliffMaxFall, dev.joost.autowalk.compat.BaritoneWaterFall.hooked());
        System.out.println("[autowalk-travel] waterfall_cliff: " + (ok ? "ok" : "FAILED") + " - " + why);
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, "waterfall_cliff", ok, state, t - 80, p.getX(), p.getY(), p.getZ(), 0, 0, 0, 0, ok ? "" : why));
        travelFailures += ok ? 0 : 1;
        travelIdx++;
        phaseTicks = 0;
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    // guard_arrival: walk 30 blocks at night with the movie camera on, arrive, then 2 zombies come and the player is shoved 4 blocks off the spot.
    // Pass = zombies dead, back within 1.5 blocks of the arrival spot, the camera left the orbit for the fight and went back to it, alive.
    private static double guardX, guardZ;
    private static int guardArrivedAt, guardSpawnAt;
    private static boolean guardSawOtherShot;

    // pit_dig: standing in a 1x7 slot between stone walls 7 high (a crack a walk went down and could not climb out of), with a stone
    // pickaxe and cobblestone: "no path" on foot, so it must dig/build out and arrive 50 blocks east.
    private static void pitStep(Minecraft mc, int t) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                server.setDifficulty(Difficulty.PEACEFUL, true);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(6000);
                var stone = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                for (int x = 7; x <= 13; x++)
                    for (int z = -3; z <= 9; z++)
                        for (int y = -60; y <= -54; y++)
                            level.setBlock(new BlockPos(x, y, z), x == 10 && z >= 0 && z <= 6 ? air : stone, 2 | 16);
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 10.5, -60, 3.5, -90f, 0f);
                var inv = sp.getInventory();
                inv.clearContent();
                inv.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_PICKAXE));
                inv.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 32));
                inv.selected = 0;
            });
        }
        if (t < 80) return;
        if (t == 80) {
            AutowalkClient.start(Pos.anyY(60, 3), 1);
            return;
        }
        var s = AutowalkClient.session();
        boolean over = s == null || s.state() != WalkSession.State.RUNNING || t > 80 + 20 * 150;
        if (!over) return;
        String state = s == null ? "CANCELLED" : s.state().name();
        boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - 60, p.getZ() - 3) < 4;
        int bad = bedCheckN("pit_dig", "dug_out_and_arrived", arrived, "state " + state + (s == null ? "" : " " + s.detail())
                + String.format(Locale.ROOT, " at %.1f,%.1f,%.1f", p.getX(), p.getY(), p.getZ()));
        System.out.println("[autowalk-travel] pit_dig: " + (bad == 0 ? "all ok" : "FAILED") + " (" + (t - 80) + " ticks)");
        if (bad > 0 && s != null) for (String e : s.events()) if (!e.contains("CANCELED")) System.out.println("[autowalk-pit] " + e);
        AutowalkClient.stop();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (int x = 7; x <= 13; x++) for (int z = -3; z <= 9; z++) for (int y = -60; y <= -50; y++)
                level.setBlock(new BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2 | 16);
        });
        travelFailures += bad;
        travelIdx++;
        phaseTicks = 0;
        server_reset(mc);
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    // guard_skeleton: the same, but a skeleton 9 blocks off the spot (no shove): it must be run at and killed, not blocked for ever.
    private static void guardStep(Minecraft mc, int t, String name) {
        boolean skel = name.startsWith("guard_skeleton"), bare = name.equals("guard_skeleton_bare"); // bare: no sword, armor or shield (as after a death)
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                server.setDifficulty(Difficulty.EASY, true);
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(18000); // midnight: zombies do not burn
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 0.5, -60, 0.5, -90f, 0f);
                var inv = sp.getInventory();
                inv.clearContent();
                if (!bare) {
                    inv.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                    inv.offhand.set(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
                    inv.setItem(9, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_CHESTPLATE));
                }
                inv.setItem(18, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD, 16));
                inv.selected = 0;
                sp.setHealth(sp.getMaxHealth());
                sp.getFoodData().setFoodLevel(20);
            });
        }
        if (t < 80) return;
        if (t == 80) {
            dev.joost.autowalk.client.AutowalkConfig.cinematic = true;
            guardArrivedAt = guardSpawnAt = -1;
            guardSawOtherShot = false;
            mobDamage = 0;
            mobLastHealth = p.getHealth();
            AutowalkClient.start(Pos.anyY(30, 0), 1);
            return;
        }
        if (p.getHealth() < mobLastHealth) mobDamage += mobLastHealth - p.getHealth();
        mobLastHealth = p.getHealth();
        var s = AutowalkClient.session();
        var pose = dev.joost.autowalk.client.CinematicCamera.pose();
        var shot = pose == null ? null : pose.shot();
        if (guardArrivedAt < 0) {
            if (s != null && s.state() == WalkSession.State.ARRIVED) {
                guardArrivedAt = t;
                guardX = p.getX();
                guardZ = p.getZ();
            } else if (t > 80 + 20 * 60) {
                guardEnd(mc, guardCheck(name, "arrived", false, "state " + (s == null ? "none" : s.state())));
            }
            return;
        }
        if (t == guardArrivedAt + 60) {
            int bad = guardCheck(name, "orbit_after_arrival", shot == dev.joost.autowalk.cinematic.ShotType.ORBIT, "shot " + shot)
                    + guardCheck(name, "guarding", AutowalkClient.guarding(), "not guarding");
            if (bad > 0) {
                guardEnd(mc, bad);
                return;
            }
            guardSpawnAt = t;
            double gx = guardX, gz = guardZ;
            server.execute(() -> {
                ServerLevel level = server.overworld();
                if (skel) {
                    spawnMobs(level, net.minecraft.world.entity.EntityType.SKELETON, gx + 9, gz + 2, 1, 1);
                    return;
                }
                spawnMobs(level, net.minecraft.world.entity.EntityType.ZOMBIE, gx + 7, gz + 3, 1, 1);
                spawnMobs(level, net.minecraft.world.entity.EntityType.ZOMBIE, gx - 6, gz - 4, 1, 1);
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, gx + 4, -60, gz, sp.getYRot(), sp.getXRot()); // shoved off the spot
            });
            return;
        }
        if (guardSpawnAt < 0) return;
        if (shot != null && shot != dev.joost.autowalk.cinematic.ShotType.ORBIT) guardSawOtherShot = true;
        int zombies = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, p.getBoundingBox().inflate(32), e -> e.isAlive()).size();
        double off = Math.hypot(p.getX() - guardX, p.getZ() - guardZ);
        boolean done = zombies == 0 && off <= 1.5 && shot == dev.joost.autowalk.cinematic.ShotType.ORBIT && t > guardSpawnAt + 60;
        if (!done && t < guardSpawnAt + 20 * 60 && p.isAlive()) return;
        if (bare) { // bare-handed against a skeleton the honest goal is to live through it (it backs off when hurt), not to win
            int badBare = guardCheck(name, "alive", p.isAlive(), "died")
                    + guardCheck(name, "stayed_near_the_spot", off <= 30, String.format(Locale.ROOT, "%.1f blocks off the spot", off));
            System.out.println("[autowalk-travel] " + name + ": " + (badBare == 0 ? "all ok" : badBare + " failed") + String.format(Locale.ROOT,
                    " (alive after %d ticks, damage %.0f, %d monsters left, %.1f blocks off the spot)", t - guardSpawnAt, mobDamage, zombies, off));
            guardEnd(mc, badBare);
            return;
        }
        int bad = guardCheck(name, "monsters_killed", zombies == 0, zombies + " monsters left")
                + guardCheck(name, "back_on_spot", off <= 1.5, String.format(Locale.ROOT, "%.1f blocks off the spot", off))
                + guardCheck(name, "filmed_the_fight", guardSawOtherShot, "the camera never left the orbit")
                + guardCheck(name, "orbit_again", shot == dev.joost.autowalk.cinematic.ShotType.ORBIT, "shot " + shot)
                + guardCheck(name, "alive", p.isAlive(), "died");
        System.out.println("[autowalk-travel] " + name + ": " + (bad == 0 ? "all ok" : bad + " failed") + String.format(Locale.ROOT,
                " (%d ticks after the zombies came, damage %.0f)", t - guardSpawnAt, mobDamage));
        guardEnd(mc, bad);
    }

    private static int guardCheck(String name, String what, boolean ok, String why) {
        return bedCheckN(name, what, ok, why);
    }

    private static void guardEnd(Minecraft mc, int bad) {
        AutowalkClient.stop();
        dev.joost.autowalk.client.AutowalkConfig.cinematic = false;
        MinecraftServer server = mc.getSingleplayerServer();
        server.execute(() -> server.overworld().getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                new net.minecraft.world.phys.AABB(-100, -70, -100, 200, 0, 100)).forEach(e -> e.discard()));
        travelFailures += bad;
        travelIdx++;
        phaseTicks = 0;
        server_reset(mc);
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    // --- hostile mobs on a flat night world: walk 160 blocks east through them; pass = arrived, zero damage, not dead ---
    private static float mobLastHealth;
    private static double mobDamage, mobMinDist;

    /** Discarding mutates the live entity map; use a snapshot so cleanup cannot skip mobs or corrupt its iterator. */
    private static java.util.List<net.minecraft.world.entity.Entity> entities(ServerLevel level) {
        var snapshot = new java.util.ArrayList<net.minecraft.world.entity.Entity>();
        level.getAllEntities().forEach(snapshot::add);
        return snapshot;
    }

    /** Combat can leave explosion craters. Every feature case starts on its own flat, clean arena. */
    private static void resetFeatureArena(ServerLevel level) {
        for (var e : entities(level)) {
            if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.projectile.AbstractArrow
                    || e instanceof net.minecraft.world.entity.item.ItemEntity || e instanceof net.minecraft.world.entity.vehicle.Boat) e.discard();
        }
        var grass = net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState();
        var dirt = net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState();
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var at = new BlockPos.MutableBlockPos();
        for (int x = -24; x <= 190; x++) for (int z = -48; z <= 48; z++) for (int y = -63; y <= -54; y++) {
            var state = y == -61 ? grass : y < -61 ? dirt : air;
            at.set(x, y, z);
            if (level.getBlockState(at) != state) level.setBlock(at, state, 2 | 16);
        }
    }

    private static void spawnMobs(ServerLevel level, net.minecraft.world.entity.EntityType<? extends net.minecraft.world.entity.Mob> type, double x, double z, int n, double spread) {
        for (int i = 0; i < n; i++) {
            double px = x + (i % 3) * 1.5, pz = z + (i / 3 - n / 6.0) * spread + (i % 2) * 1.0;
            var m = type.spawn(level, BlockPos.containing(px, -60, pz), net.minecraft.world.entity.MobSpawnType.COMMAND);
            if (m != null) m.setPersistenceRequired();
        }
    }

    private static void mobStep(Minecraft mc, int t, String name) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        int goalX = 160;
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                resetFeatureArena(level);
                server.setDifficulty(Difficulty.NORMAL, true);
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(18000);
                for (var e : entities(level)) if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.projectile.AbstractArrow) e.discard();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 5.5, -60, 0.5, -90f, 0f);
                var inv = sp.getInventory();
                inv.clearContent();
                inv.offhand.set(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD)); // auto-shield (AUTOWALK_SHIELD=0: carried, never raised)
                sp.setHealth(sp.getMaxHealth());
                sp.getFoodData().setFoodLevel(20);
                var EZ = net.minecraft.world.entity.EntityType.ZOMBIE;
                var EC = net.minecraft.world.entity.EntityType.CREEPER;
                var ES = net.minecraft.world.entity.EntityType.SKELETON;
                var EP = net.minecraft.world.entity.EntityType.SPIDER;
                switch (name) {
                    case "mobs_zombies" -> {
                        spawnMobs(level, EZ, 45, 0, 5, 3);
                        spawnMobs(level, EZ, 95, 2, 4, 3);
                    }
                    case "mobs_creepers" -> {
                        spawnMobs(level, EC, 50, 0, 4, 4);
                        spawnMobs(level, EC, 110, -3, 3, 4);
                    }
                    case "mobs_skeletons" -> {
                        spawnMobs(level, ES, 60, 12, 3, 4);
                        spawnMobs(level, ES, 60, -12, 3, 4);
                        spawnMobs(level, ES, 110, 0, 3, 4);
                    }
                    case "mobs_ambush" -> { } // spawned during the walk, below
                    case "mobs_waves" -> { } // waves of hunters appear 14-22 blocks away during the walk, below
                    case "mobs_bears" -> { // neutral animals that are angry at the player (a polar bear guarding its cub killed a 5000-block walker)
                        inv.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                        for (double[] at : new double[][] {{9, 1.5}, {9.5, -1.5}, {60, 2}}) {
                            var bear = net.minecraft.world.entity.EntityType.POLAR_BEAR.spawn(level, BlockPos.containing(at[0], -60, at[1]), net.minecraft.world.entity.MobSpawnType.COMMAND);
                            if (bear == null) continue;
                            bear.setPersistenceRequired();
                            bear.setPersistentAngerTarget(sp.getUUID());
                            bear.startPersistentAngerTimer();
                            bear.setTarget(sp);
                            bear.setNoAi(true); // do not attack during the teleport/chunk-settling interval
                        }
                    }
                    case "mobs_pointblank" -> { } // a creeper appears right ahead, during the walk, below
                    case "mobs_gauntlet" -> { // a field of 26 hunters strung along the whole route, all after the player
                        var kinds = new net.minecraft.world.entity.EntityType<?>[] {EZ, ES, EC, EP, EZ, EC, ES};
                        for (int i = 0; i < 26; i++) {
                            double mx = 30 + i * 5.2, mz = ((i * 37) % 13) - 6;
                            var m = (net.minecraft.world.entity.Mob) kinds[i % kinds.length].spawn(level, BlockPos.containing(mx, -60, mz), net.minecraft.world.entity.MobSpawnType.COMMAND);
                            if (m != null) {
                                m.setPersistenceRequired();
                                m.setTarget(sp);
                            }
                        }
                    }
                    default -> {
                        spawnMobs(level, EZ, 40, 0, 4, 3);
                        spawnMobs(level, EC, 65, 2, 3, 4);
                        spawnMobs(level, ES, 85, 10, 3, 4);
                        spawnMobs(level, EP, 110, -2, 3, 4);
                        spawnMobs(level, EZ, 130, 0, 4, 3);
                    }
                }
            });
        }
        if (t < 60) return;
        if (t == 60) {
            if (name.equals("mobs_bears")) server.execute(() -> {
                for (var e : entities(server.overworld())) if (e instanceof net.minecraft.world.entity.animal.PolarBear bear) bear.setNoAi(false);
            });
            mobLastHealth = p.getHealth();
            mobDamage = 0;
            mobMinDist = 1e9;
            dev.joost.autowalk.client.AutowalkConfig.avoidMonsters = !"1".equals(System.getenv("NOAVOID"));
            AutowalkClient.start(Pos.anyY(goalX, 0), 1);
            return;
        }
        if (name.equals("mobs_ambush") && (t - 60) % 70 == 5 && (t - 60) / 70 < 14) { // a hostile appears 13-18 blocks away and hunts the player
            int k = (t - 60) / 70;
            server.execute(() -> {
                ServerLevel level = server.overworld();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                var types = new net.minecraft.world.entity.EntityType<?>[] {net.minecraft.world.entity.EntityType.ZOMBIE, net.minecraft.world.entity.EntityType.SKELETON,
                        net.minecraft.world.entity.EntityType.CREEPER, net.minecraft.world.entity.EntityType.SPIDER, net.minecraft.world.entity.EntityType.ZOMBIE,
                        net.minecraft.world.entity.EntityType.CREEPER, net.minecraft.world.entity.EntityType.SKELETON};
                double ang = Math.toRadians(40 + (k * 83) % 280); // all around, often ahead
                double r = 13 + (k % 4) * 1.7;
                double mx = sp.getX() + Math.cos(ang) * r, mz = sp.getZ() + Math.sin(ang) * r;
                var m = (net.minecraft.world.entity.Mob) types[k % types.length].spawn(level, BlockPos.containing(mx, -60, mz), net.minecraft.world.entity.MobSpawnType.COMMAND);
                if (m != null) {
                    m.setPersistenceRequired();
                    m.setTarget(sp);
                }
            });
        }
        if (name.equals("mobs_pointblank") && (t - 60) % 110 == 30 && (t - 60) / 110 < 5) { // a creeper springs up 6 blocks ahead, awake and hunting
            server.execute(() -> {
                ServerLevel level = server.overworld();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                var m = (net.minecraft.world.entity.Mob) net.minecraft.world.entity.EntityType.CREEPER.spawn(level, BlockPos.containing(sp.getX() + 6, -60, sp.getZ() + 0.5), net.minecraft.world.entity.MobSpawnType.COMMAND);
                if (m != null) {
                    m.setPersistenceRequired();
                    m.setTarget(sp);
                }
            });
        }
        if (name.equals("mobs_waves") && (t - 60) % 90 == 10 && (t - 60) / 90 < 6) { // a wave of three hunters, mostly ahead
            int wave = (t - 60) / 90;
            server.execute(() -> {
                ServerLevel level = server.overworld();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                var types = new net.minecraft.world.entity.EntityType<?>[] {net.minecraft.world.entity.EntityType.ZOMBIE, net.minecraft.world.entity.EntityType.SKELETON,
                        net.minecraft.world.entity.EntityType.CREEPER, net.minecraft.world.entity.EntityType.SPIDER, net.minecraft.world.entity.EntityType.ZOMBIE,
                        net.minecraft.world.entity.EntityType.CREEPER, net.minecraft.world.entity.EntityType.SKELETON, net.minecraft.world.entity.EntityType.ZOMBIE};
                for (int i = 0; i < 3; i++) {
                    int k = wave * 3 + i;
                    double ang = Math.toRadians(((k * 47) % 140) - 70 + (i == 2 ? 180 : 0)); // ahead (+x) within +-70 degrees; one from behind
                    double r = 14 + ((k * 5) % 9);
                    double mx = sp.getX() + Math.cos(ang) * r, mz = sp.getZ() + Math.sin(ang) * r;
                    var m = (net.minecraft.world.entity.Mob) types[k % types.length].spawn(level, BlockPos.containing(mx, -60, mz), net.minecraft.world.entity.MobSpawnType.COMMAND);
                    if (m != null) {
                        m.setPersistenceRequired();
                        m.setTarget(sp);
                    }
                }
            });
        }
        float hp = p.getHealth();
        var around = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, p.getBoundingBox().inflate(40));
        for (var m : around) mobMinDist = Math.min(mobMinDist, m.distanceTo(p));
        if (hp < mobLastHealth - 1e-3f) {
            mobDamage += mobLastHealth - hp;
            StringBuilder near = new StringBuilder();
            for (var m : around) if (m.distanceTo(p) < 20) near.append(String.format(Locale.ROOT, " %s@%.1f", m.getType().getDescriptionId().replace("entity.minecraft.", ""), m.distanceTo(p)));
            System.out.println(String.format(Locale.ROOT, "[mob-damage] %s t%d at x=%.1f hp %.1f -> %.1f; mobs within 20:%s", name, t - 60, p.getX(), mobLastHealth, hp, near));
        }
        mobLastHealth = hp;
        var s = AutowalkClient.session();
        boolean over = s == null || s.state() != WalkSession.State.RUNNING || t > 60 + 20 * 150 || !p.isAlive();
        if (!over) return;
        String state = s == null ? "CANCELLED" : s.state().name();
        boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - goalX, p.getZ()) < 4;
        AutowalkClient.stop();
        int bad = 0;
        bad += bedCheckN(name, "arrived", arrived, "state " + state + String.format(Locale.ROOT, " at %.1f,%.1f", p.getX(), p.getZ()));
        bad += bedCheckN(name, "no_damage", mobDamage == 0, String.format(Locale.ROOT, "damage %.1f (closest monster %.1f blocks)", mobDamage, mobMinDist));
        bad += bedCheckN(name, "alive", p.isAlive(), "died");
        System.out.println("[autowalk-travel] " + name + ": " + (bad == 0 ? "all ok" : bad + " failed") + String.format(Locale.ROOT, ", damage %.1f, closest monster %.1f, %d ticks", mobDamage, mobMinDist, t - 60));
        travelFailures += bad;
        travelIdx++;
        phaseTicks = 0;
        MinecraftServer sv = mc.getSingleplayerServer();
        sv.execute(() -> { for (var e : entities(sv.overworld())) if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.projectile.AbstractArrow) e.discard(); });
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
        if (!p.isAlive()) { // a dead player cannot go on: respawn for the next scenario
            mc.player.respawn();
        }
    }

    // --- arrow sandbox: 1-4 skeletons on a flat night world, walk 110 blocks east past them, count arrow hits (no armor, so every hit shows) ---
    // layouts: 0 = spread along the route on alternating sides, 1 = the same but closer to the line, 2 = all in one cluster ahead.
    private static int skelHits, skelShots;
    private static float skelLastHealth;
    private static final java.util.List<String> skelLog = new java.util.ArrayList<>();
    private static int skelTotalHits, skelTotalShots;
    private static final java.util.Set<Integer> skelSeenArrows = new java.util.HashSet<>();
    private static final java.util.Map<Integer, Integer> skelHitsByN = new java.util.TreeMap<>();

    private static void skelStep(Minecraft mc, int t, String name) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        boolean creepers = name.startsWith("creep_");
        String[] parts = name.split("_");
        int n = Integer.parseInt(parts[1]), layout = Integer.parseInt(parts[2]), rep = Integer.parseInt(parts[3]);
        if (t == 1) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                resetFeatureArena(level);
                server.setDifficulty(Difficulty.NORMAL, true);
                server.tickRateManager().setTickRate(20); // real speed: a faster server skews monsters against the walker (the client cannot keep pace)
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.setDayTime(18000);
                for (var e : entities(level)) if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.projectile.AbstractArrow) e.discard();
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 5.5, -60, 0.5, -90f, 0f);
                sp.getInventory().clearContent();
                sp.getInventory().offhand.set(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD)); // auto-shield (AUTOWALK_SHIELD=0: carried, never raised)
                sp.setHealth(sp.getMaxHealth());
                sp.getFoodData().setFoodLevel(20);
                for (int i = 0; i < n; i++) {
                    double x, z;
                    if (layout == 0) { x = 30 + i * 18 + rep * 4; z = (i % 2 == 0 ? 10 : -10) * (rep == 1 ? -1 : 1); }
                    else if (layout == 1) { x = 30 + i * 18 + rep * 4; z = (i % 2 == 0 ? 5 : -5) * (rep == 1 ? -1 : 1); }
                    else { x = 55 + (i % 2) * 3 + rep * 5; z = (i / 2) * 3 - 1 + rep; }
                    var m = (net.minecraft.world.entity.Mob) (creepers ? net.minecraft.world.entity.EntityType.CREEPER : net.minecraft.world.entity.EntityType.SKELETON).spawn(level, BlockPos.containing(x, -60, z), net.minecraft.world.entity.MobSpawnType.COMMAND);
                    if (m != null) {
                        m.setPersistenceRequired();
                        if (creepers) m.setTarget(sp); // creepers hunt from the start
                    }
                }
            });
        }
        if (t < 60) return;
        if (t == 60) {
            skelHits = 0;
            skelShots = 0;
            skelSeenArrows.clear();
            skelLastHealth = p.getHealth();
            mobDamage = 0;
            AutowalkClient.start(Pos.anyY(110, 0), 1);
            return;
        }
        for (var arrow : mc.level.getEntitiesOfClass(net.minecraft.world.entity.projectile.AbstractArrow.class, p.getBoundingBox().inflate(30))) {
            if (skelSeenArrows.add(arrow.getId())) skelShots++; // each arrow fired at us counts once
        }
        float hp = p.getHealth();
        if (hp < skelLastHealth - 1e-3f) {
            mobDamage += skelLastHealth - hp;
            var src = p.getLastDamageSource();
            if (src != null && src.type().msgId().equals(creepers ? "explosion.player" : "arrow")) skelHits++;
        }
        skelLastHealth = hp;
        var s = AutowalkClient.session();
        boolean over = s == null || s.state() != WalkSession.State.RUNNING || t > 60 + 1500 || !p.isAlive();
        if (!over) return;
        boolean arrived = s != null && s.state() == WalkSession.State.ARRIVED;
        AutowalkClient.stop();
        travelFailures += bedCheckN(name, "arrived", arrived, "sandbox did not arrive");
        travelFailures += bedCheckN(name, "alive", p.isAlive(), "died in sandbox");
        skelHitsByN.merge(n, skelHits, Integer::sum);
        skelTotalHits += skelHits;
        skelTotalShots += skelShots;
        String line = String.format(Locale.ROOT, (creepers ? "creep" : "skel") + " n=%d layout=%d rep=%d: %d of ~%d arrows hit, %s, %d ticks, hp %.0f", n, layout, rep, skelHits, skelShots, arrived ? "arrived" : p.isAlive() ? "NOT arrived" : "DIED", t - 60, p.getHealth());
        skelLog.add(line);
        System.out.println("[autowalk-travel] " + line);
        MinecraftServer sv = mc.getSingleplayerServer();
        sv.execute(() -> { for (var e : entities(sv.overworld())) if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.projectile.AbstractArrow) e.discard(); });
        travelIdx++;
        phaseTicks = 0;
        if (!p.isAlive()) mc.player.respawn();
        if (travelIdx >= TRAVEL.length || !TRAVEL[travelIdx].startsWith("skel_")) {
            System.out.println("[autowalk-travel] SKELETON SANDBOX TOTAL " + skelTotalHits + " hits of " + skelTotalShots + " arrows fired at the walker (" + (100 * skelTotalHits / Math.max(1, skelTotalShots)) + "%); hits by skeleton count " + skelHitsByN);
        }
        if (travelIdx >= TRAVEL.length) {
            failures += travelFailures;
            finish();
        }
    }

    // --- does holding a shield up slow walking? Walk 160 blocks twice (shield down / up) and compare the speed over 100 ticks ---
    private static double shieldBaseX, shieldDown, shieldUp;
    private static int shieldPhase;

    private static void shieldStep(Minecraft mc, int t) {
        MinecraftServer server = mc.getSingleplayerServer();
        var p = mc.player;
        int phaseLen = 200;
        if (t == 1) {
            mobDamage = 0;
            server.execute(() -> {
                ServerLevel level = server.overworld();
                resetFeatureArena(level);
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                server.setDifficulty(Difficulty.EASY, true);
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.teleportTo(level, 5.5, -60, 0.5, -90f, 0f);
                sp.getInventory().clearContent();
                sp.getInventory().offhand.set(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
                sp.getFoodData().setFoodLevel(20);
            });
        }
        if (t < 60) return;
        int rel = t - 60;
        int phase = rel / phaseLen, at = rel % phaseLen;
        if (phase > 1) {
            travelFailures += bedCheckN("shield_speed", "moves_with_shield", shieldDown > 0 && shieldUp > 0 && shieldUp < shieldDown,
                    "down=" + shieldDown + ", up=" + shieldUp);
            System.out.printf(Locale.ROOT, "[autowalk-travel] shield_speed: walking %.2f blocks per 100 ticks, with the shield up %.2f (%.0f%% of normal)%n", shieldDown, shieldUp, 100 * shieldUp / Math.max(1e-9, shieldDown));
            travelIdx++;
            phaseTicks = 0;
            mc.options.keyUse.setDown(false);
            AutowalkClient.stop();
            if (travelIdx >= TRAVEL.length) {
                failures += travelFailures;
                finish();
            }
            return;
        }
        if (at == 0) {
            AutowalkClient.stop();
            mc.getSingleplayerServer().execute(() -> server.getPlayerList().getPlayers().get(0).teleportTo(server.overworld(), 5.5, -60, 0.5, -90f, 0f));
        }
        if (at == 20) AutowalkClient.start(Pos.anyY(400, 0), 1);
        if (at == 40) {
            shieldBaseX = p.getX();
            if (phase == 1) mc.options.keyUse.setDown(true); // raise the shield (offhand) while walking
        }
        if (at == 140) {
            double d = Math.abs(p.getX() - shieldBaseX);
            if (phase == 0) shieldDown = d; else shieldUp = d;
            System.out.printf(Locale.ROOT, "[autowalk-travel] shield phase %d: %.2f blocks in 100 ticks, using item %b%n", phase, d, p.isUsingItem());
            mc.options.keyUse.setDown(false);
        }
    }

    private static int bedCheckN(String scenario, String what, boolean ok, String why) {
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, scenario + ":" + what, ok, ok ? "OK" : "FAILED", 0, 0, 0, 0, 0, mobDamage, 0, 0, ok ? "" : why));
        return ok ? 0 : 1;
    }

    private static void server_reset(Minecraft mc) {
        MinecraftServer server = mc.getSingleplayerServer();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.setDayTime(6000);
        });
    }

    private static int bedCheck(String what, boolean ok, String why) {
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, "bed_night:" + what, ok, ok ? "OK" : "FAILED", 0, 0, 0, 0, 0, 0, 0, 0, ok ? "" : why));
        return ok ? 0 : 1;
    }

    private static void finish() {
        phase = Phase.DONE;
        // Results are already flushed to disk; halt so the exit code carries pass/fail to gradle (Minecraft.stop() would exit 0).
        Runtime.getRuntime().halt(failures == 0 ? 0 : 1);
    }

    private static void die(String why) {
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, "_harness", false, "ERROR", 0, 0, 0, 0, 0, 0, 0, 0, why));
        System.err.println("[autowalk-selftest] FATAL: " + why);
        Runtime.getRuntime().halt(2);
    }
}
