package dev.joost.autowalk.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.backend.BaritoneLoader;
import dev.joost.autowalk.backend.OwnSession;
import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.core.MemoryView;
import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.core.TurnSmoother;
import dev.joost.autowalk.core.WorldView;
import dev.joost.autowalk.mc.McWorldView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * Client glue: owns the active {@link WalkSession} (Baritone or our own planner), ticks it, reports progress and lets
 * any real movement key press cancel the walk. Walking never depends on the camera.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT)
public final class AutowalkClient {
    private static final long VIEW_SEED = System.nanoTime();
    /** A steady view (the default): wider deadbands, no settled micro-twitches. {@code -Dautowalk.view.rigid=false} = the earlier livelier hand. */
    public static final boolean RIGID_VIEW = !"false".equals(System.getProperty("autowalk.view.rigid"));
    private static final dev.joost.autowalk.core.HumanAim yawAim = RIGID_VIEW ? new dev.joost.autowalk.core.HumanAim(VIEW_SEED, 3.5, 0.0)
            : new dev.joost.autowalk.core.HumanAim(VIEW_SEED, 2.0, 0.25);
    private static final dev.joost.autowalk.core.HumanAim pitchAim = RIGID_VIEW ? new dev.joost.autowalk.core.HumanAim(VIEW_SEED ^ 0x9E3779B97F4A7C15L, 3.0, 0.0)
            : new dev.joost.autowalk.core.HumanAim(VIEW_SEED ^ 0x9E3779B97F4A7C15L, 1.5, 0.15);
    private static double viewClock;

    private static WalkSession session;
    private static dev.joost.autowalk.core.Eta eta = new dev.joost.autowalk.core.Eta();
    private static double startDistance = 1;
    private static double remaining;
    private static long arrivedAtNanos;

    // After a walk ends: tread water if it ended afloat, and give everything back the moment the user touches an input.
    private static boolean treadWater;
    private static int dryTicks;
    private static final dev.joost.autowalk.core.MouseCancel mouseWindow = new dev.joost.autowalk.core.MouseCancel(20);
    private static double lastMouseX = Double.NaN, lastMouseY;
    private static int eventsShown;
    private static int debugTicks;
    private static WalkSession.State lastReported = WalkSession.State.RUNNING;

    private AutowalkClient() {}

    /**
     * On by default: while walking, the view glides toward where the route is heading a few steps ahead, the way a person looks where
     * they are going. (Walking itself never depends on the camera.) {@link AutowalkConfig#follow}.
     */
    public static void setFollowView(boolean on) {
        AutowalkConfig.follow = on;
    }

    public static boolean followView() {
        return AutowalkConfig.follow;
    }

    /** Where the current walk is going, or null. */
    static Pos currentGoal() {
        WalkSession s = session;
        return s == null ? null : s.goal();
    }

    /** Walk to {@code goal} (use {@link Pos#anyY} when only x/z are known). */
    public static void start(Pos goal, int radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        start(new MemoryView(new McWorldView(mc.level).preferRoads(AutowalkConfig.takePaths)), goal, radius);
    }

    /** Test seam: walk with a custom (e.g. bounded) view of the world. Only our own planner uses the view. */
    public static void start(WorldView view, Pos goal, int radius) {
        stop();
        AutoBoat.reset();
        AutoBed.reset();
        AutoArmor.reset();
        AutoFight.reset();
        AutoShield.reset();
        ArrowDodge.reset();
        SprintJumper.reset();
        JumpAssist.reset();
        setbacks.clear();
        careful = false;
        if (Minecraft.getInstance().player != null) walkStartTick = Minecraft.getInstance().player.tickCount;
        if (Minecraft.getInstance().player != null) AutoShield.prepare(Minecraft.getInstance(), Minecraft.getInstance().player);
        walkView = view;
        walkRadius = radius;
        session = newSession(view, goal, radius, true);
        lastReported = WalkSession.State.RUNNING;
        eta = new dev.joost.autowalk.core.Eta();
        arrivedAtNanos = 0;
        endNote = null;
        treadWater = false;
        mouseWindow.clear();
        remaining = startDistance = Math.max(1, distanceToGoal(Minecraft.getInstance().player, goal));
        eventsShown = 0;
        debugTicks = 0;
        if (AutowalkConfig.cinematic) CinematicCamera.start();
        debug("started (" + session.backendName() + "): goal " + goal + ", radius " + radius);
    }

    private static WorldView walkView;
    private static int walkRadius = 1;

    private static boolean wrongJarTold;

    private static WalkSession newSession(WorldView view, Pos goal, int radius, boolean chatty) {
        AutowalkConfig.Backend wanted = AutowalkConfig.backend;
        boolean useBaritone = wanted == AutowalkConfig.Backend.BARITONE
                || (wanted == AutowalkConfig.Backend.AUTO && BaritoneLoader.available());
        if (wanted != AutowalkConfig.Backend.OWN && BaritoneLoader.wrongJar() && !wrongJarTold) { // standalone Baritone: tell once
            wrongJarTold = true;
            notice("Wrong Baritone jar (standalone): install " + BaritoneLoader.API_JAR);
        } else if (useBaritone && !BaritoneLoader.available()) {
            if (chatty) notice("Baritone is not installed: using the built-in pathfinder");
        }
        if (!BaritoneLoader.available()) useBaritone = false;
        return useBaritone ? BaritoneLoader.create(goal, radius) : new OwnSession(view, goal, radius);
    }

    /** A boat trip is over: carry on walking to the same goal from wherever we landed (ETA and progress carry on too). */
    private static void resumeAfterBoat() {
        WalkSession old = session;
        if (old == null) return;
        old.stop();
        session = newSession(walkView, old.goal(), walkRadius, false);
        lastReported = WalkSession.State.RUNNING;
        eventsShown = 0;
        debug("walking on (" + session.backendName() + ")");
    }

    /** Guarding the arrival spot (tests). */
    public static boolean guarding() {
        return ArrivalGuard.on();
    }

    /** The current walk only takes the player back to the arrival spot after a fight ({@link ArrivalGuard}): no new arrival note or ETA. */
    private static boolean returning;

    /** After a fight on the arrival spot: walk back to it (the walk's ETA, note and camera orbit carry on). */
    static void returnTo(Pos spot) {
        WalkSession old = session;
        if (old != null) old.stop();
        session = newSession(walkView, spot, 1, false);
        lastReported = WalkSession.State.RUNNING;
        returning = true;
        eventsShown = 0;
    }

    /** The boat reached a goal that lies on the water: the walk is over (a new path-finder session could not plan from a boat). */
    private static void arrivedOnWater() {
        WalkSession old = session;
        if (old == null) return;
        old.stop();
        session = new dev.joost.autowalk.backend.FinishedSession(old, "on the water, still in the boat");
        lastReported = WalkSession.State.RUNNING; // the next tick reports the arrival like any other
    }

    public static void stop() {
        JumpAssist.cancel();
        if (!sprintAllowed && BaritoneLoader.available()) BaritoneLoader.setSprint(true);
        sprintAllowed = true;
        AutoBoat.cancel();
        AutoBed.cancel();
        AutoEat.cancel();
        AutoFight.reset();
        AutoShield.reset();
        ArrivalGuard.end();
        returning = false;
        if (session != null) session.stop();
        session = null;
        CinematicCamera.stop(); // taking over (key, mouse, stop button): the camera is yours again at once
        treadWater = false;
        dryTicks = 0;
        arrivedAtNanos = 0;
        endNote = null;
        noticeText = null;
        walkView = null;
        mouseWindow.clear();
        lastMouseX = Double.NaN;
        lookOverride = null;
        tightTick = -1;
    }

    @SubscribeEvent
    static void onLogout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        stop();
    }

    /** Portals and world changes must not carry a destination or inventory operation into the next level. */
    @SubscribeEvent
    static void onLevelUnload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel) stop();
    }

    @SubscribeEvent
    static void onRespawn(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.Clone event) {
        stop();
    }

    /** True while a boat trip has taken over from the walk. */
    public static boolean boating() {
        return AutoBoat.active();
    }

    /** The active walk, or null. */
    public static WalkSession session() {
        return session;
    }

    private static double distanceToGoal(LocalPlayer p, Pos g) {
        return p == null ? 0 : Math.hypot(p.getX() - (g.x() + 0.5), p.getZ() - (g.z() + 0.5));
    }

    /** The current ETA in seconds (NaN while still working it out). For tests and diagnostics. */
    public static double etaSeconds() {
        return eta.seconds();
    }

    public static double etaSpeedSeconds() { return eta.speedSeconds(); }

    public static double etaPathSeconds() { return eta.pathSeconds(); }

    /** What the corner pill should say right now, or null for nothing. */
    private static final String JOIN_CMD = System.getProperty("autowalk.joincmd");
    /** Run once per game (a respawn makes a new player whose ticks count from 0 again: it re-ran a kit's "clear" after a death). */
    private static final java.util.ArrayDeque<String> joinQueue = JOIN_CMD == null ? null : new java.util.ArrayDeque<>(java.util.List.of(JOIN_CMD.split(";")));
    private static int joinWait, joinWalkTicks, joinDead;

    private static void joinCommands(LocalPlayer p) {
        if (joinWait > 0) {
            joinWait--;
            return;
        }
        while (!joinQueue.isEmpty()) {
            String c = joinQueue.peek().trim();
            if (c.equals("waitwalk")) {
                WalkSession s = session;
                boolean on = s != null && (s.state() == WalkSession.State.RUNNING || JumpAssist.active() || AutoBoat.active());
                if (on && joinWalkTicks++ < 1200) return;
                if (on) stop(); // 60 s: give up on this one
                System.out.println(String.format(java.util.Locale.ROOT, "[autowalk-join] walk ended %s after %d ticks at %.2f,%.2f,%.2f",
                        on ? "TIMEOUT" : s == null ? "none" : s.state(), joinWalkTicks, p.getX(), p.getY(), p.getZ()));
                joinWalkTicks = 0;
            }
            joinQueue.poll();
            if (c.startsWith("wait ")) {
                joinWait = Integer.parseInt(c.substring(5).trim());
                return;
            }
            if (c.equals("quit")) Minecraft.getInstance().stop();
            else if (!c.isEmpty() && !c.equals("waitwalk")) p.connection.sendCommand(c);
        }
    }

    // ---- the server correcting the walk (anticheat setbacks) ----
    private static final dev.joost.autowalk.core.SetbackMeter setbacks = new dev.joost.autowalk.core.SetbackMeter();
    /** This walk moves plainly (no sprint-jumping): the server kept correcting it. */
    private static boolean careful;

    static boolean careful() {
        return careful;
    }

    /** Called (render thread) whenever the server sets the player's position. */
    public static void serverSetback() {
        LocalPlayer p = Minecraft.getInstance().player;
        WalkSession s = session;
        if (p == null || s == null || s.state() != WalkSession.State.RUNNING) return;
        debug("server corrected the position");
        if (setbacks.record(p.tickCount) && !careful) {
            careful = true;
            notice("The server keeps correcting the walk: walking plainly");
            debug("3 server corrections in 10 s: no sprint-jumping for the rest of this walk");
        }
    }

    /** Human look: the rotation the server sees follows the human-aimed view (needs the follow view). {@code AUTOWALK_HUMANLOOK=0}: off (A/B). */
    static boolean humanLook() {
        WalkSession s = session;
        // (not while digging out: breaking a block needs Baritone's own aim on it; with the human view sent instead it never broke one)
        return AutowalkConfig.follow && !"0".equals(System.getenv("AUTOWALK_HUMANLOOK")) && !(s != null && s.digging());
    }

    /** -Dautowalk.mousesteer=false / AUTOWALK_MOUSESTEER=0: Baritone's direction as keys relative to the view instead (A/B). */
    private static final boolean MOUSE_STEER = !"false".equals(System.getProperty("autowalk.mousesteer")) && !"0".equals(System.getenv("AUTOWALK_MOUSESTEER"));

    /**
     * Walk by holding W and steering with the view (a hand on the mouse), not by tapping strafe keys: with the human look on, not in parkour
     * mode, not in a tight thorny spot (there the view aims exactly where the next step goes), not while something else turns the view.
     */
    public static boolean mouseSteering(LocalPlayer p) {
        return MOUSE_STEER && humanLook() && !AutowalkConfig.parkour && !(lookOverride != null && p.tickCount - lookOverrideTick <= 1)
                && !AutoFight.active() && !AutoShield.active() && !AutoBoat.active() && !tight(p);
    }

    /** Where the view should turn instead of along the route this tick (the shield toward a shooter, a fight toward its target), or null. */
    private static float[] lookOverride;
    private static long lookOverrideTick = -1;

    /** Called each tick by whatever needs to look somewhere: the follow view turns there like a person (reaction delay, smooth turn). */
    static void lookAt(LocalPlayer p, net.minecraft.world.phys.Vec3 at) {
        double dx = at.x - p.getX(), dy = at.y - p.getEyeY(), dz = at.z - p.getZ();
        lookOverride = new float[] {(float) Math.toDegrees(Math.atan2(-dx, dz)), (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)))};
        lookOverrideTick = p.tickCount;
    }

    /** As {@link #lookAt}, by angles (a bed is placed facing the way the player looks, not at a point). */
    static void lookAtAngles(LocalPlayer p, float yaw, float pitch) {
        lookOverride = new float[] {yaw, pitch};
        lookOverrideTick = p.tickCount;
    }

    /**
     * Face a point before using or hitting it (placing a boat or bed, sleeping, breaking them): turned like a hand on a mouse when the human
     * look is on (true once the view has arrived within {@code tol} degrees), otherwise set at once. Setting the rotation directly snapped
     * the view in one frame, which other players see and anticheats check.
     */
    static boolean aimAt(LocalPlayer p, net.minecraft.world.phys.Vec3 at, float tol) {
        double dx = at.x - p.getX(), dy = at.y - p.getEyeY(), dz = at.z - p.getZ();
        return aimAtAngles(p, (float) Math.toDegrees(Math.atan2(-dx, dz)), (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))), tol);
    }

    static boolean aimAtAngles(LocalPlayer p, float yaw, float pitch, float tol) {
        if (!humanLook()) {
            p.setYRot(yaw);
            p.yRotO = yaw;
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            p.xRotO = pitch;
            return true;
        }
        lookAtAngles(p, yaw, pitch);
        return facing(p, tol);
    }

    /** Whether the view is close enough to where {@link #lookAt} asked (for blocking/hitting only once actually facing it). */
    static boolean facing(LocalPlayer p, float toleranceDeg) {
        return lookOverride != null && Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - lookOverride[0])) <= toleranceDeg
                && Math.abs(p.getXRot() - lookOverride[1]) <= toleranceDeg * 1.5f;
    }

    /** Whether Baritone's in-world route line and goal pillar are currently allowed (starts "shown": Baritone's own default). */
    private static boolean overlaysShown = true;
    /** Food budget: whether Baritone may sprint right now. */
    private static boolean sprintAllowed = true;
    private static int budgetTicks;
    private static String noticeText;
    private static long noticeAt;

    /** First join with the mod: how to start a walk and how to stop one (a new player otherwise has no way to find the H screen). Once. */
    private static void welcome(LocalPlayer p) {
        AutowalkConfig.welcomed = true;
        AutowalkConfig.save();
        String key = Keys.HOMES.getTranslatedKeyMessage().getString();
        p.displayClientMessage(Msg.line("Press " + key + " to pick a place and walk there, or type /autowalk goto <x> <z>."), false);
        p.displayClientMessage(Msg.line("Any movement key stops the walk. On Xaero's World Map or JourneyMap: right-click, then \"Autowalk here\"."), false);
    }

    /** A short heads-up for the player ("couldn't place the boat"), drawn small above the hotbar instead of in chat. */
    static void notice(String text) {
        noticeText = text;
        noticeAt = System.nanoTime();
        debug(text);
    }

    /** For the backends (they live in another package). */
    public static void noticeFromBackend(String text) {
        notice(text);
    }

    public static String noticeText() {
        return noticeText;
    }

    public static double noticeAgeSeconds() {
        return (System.nanoTime() - noticeAt) / 1e9;
    }

    /** What the corner readout shows after a walk ends (instead of any chat text), and since when. */
    public record EndNote(String text, int rgb, long atNanos) {}

    private static EndNote endNote;

    public static EndNote endNote() {
        return endNote;
    }

    public record EtaView(String time, String distance, double progress, boolean arrived) {}

    public static EtaView etaView() {
        if (!AutowalkConfig.eta) return null;
        WalkSession s = session;
        if (s != null && (s.state() == WalkSession.State.RUNNING || AutoBoat.active() || AutoBed.active())) {
            double progress = Math.max(0, Math.min(1, 1 - remaining / startDistance));
            return new EtaView(dev.joost.autowalk.core.Eta.format(eta.seconds()), dev.joost.autowalk.core.Eta.formatDistance(remaining), progress, false);
        }
        if (arrivedAtNanos != 0 && System.nanoTime() - arrivedAtNanos < 4_000_000_000L) return new EtaView("arrived", "", 1, true);
        return null;
    }

    /** Parkour mode's own jump is under way (tests). */
    public static boolean parkourJumpActive() {
        return JumpAssist.active();
    }

    /** Parkour mode's own jumps this game: {taken as shortcuts, landed, missed} (tests). */
    public static int[] parkourJumps() {
        return new int[] {JumpAssist.shortcuts, JumpAssist.jumps + AdvancedJump.made, JumpAssist.misses + AdvancedJump.missed};
    }

    static void debugLine(String msg) {
        debug(msg);
    }

    private static void debug(String msg) {
        if (!AutowalkConfig.debug) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Msg.debug(msg), false);
        }
        var pl = mc.player;
        org.slf4j.LoggerFactory.getLogger("autowalk").info(pl == null ? msg : msg + " @" + pl.tickCount); // (the log: when, for timelines)
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Pre event) {
        long t0 = dev.joost.autowalk.core.PerfMeter.start();
        try {
            clientTick(event);
        } finally {
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.TICK, t0);
        }
    }

    private static void clientTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        AutowalkConfig.load();
        if (mc.player != null) {
            AutowalkScreen.tickPending(mc);
            if (mc.screen == null) Keys.poll(mc);
        }
        LocalPlayer p = mc.player;
        WalkSession s = session;
        if (p == null || mc.level == null) return;
        if (!p.isAlive()) {
            if (s != null || postWalkEffectsActive()) stop();
            return;
        }
        // -Dautowalk.joincmd="autowalk goto ~300 ~;...": typed 5 s after joining (testing on a server without a hand on the keyboard)
        // "wait N" pauses N ticks, "waitwalk" until the walk is over (prints how it ended; 60 s at most), "quit" closes the game:
        // one launch can run repeated attempts.
        if (JOIN_CMD != null && !joinQueue.isEmpty() && p.isDeadOrDying() && ++joinDead % 40 == 0) p.respawn(); // (a test player saved dead sits on the death screen)
        if (p.tickCount >= 100 && JOIN_CMD != null && !joinQueue.isEmpty()) joinCommands(p);
        if (p.tickCount == 60 && !AutowalkConfig.welcomed) welcome(p);
        boolean overlays = AutowalkConfig.showRoute && !CinematicCamera.active();
        if (overlays != overlaysShown && BaritoneLoader.available()) { // Baritone's route line and goal pillar: off unless asked for
            overlaysShown = overlays;
            BaritoneLoader.setOverlays(overlays);
        }
        double mouse = mouseMovement(mc);
        mouseWindow.push(mc.screen == null ? mouse : 0);
        // A boat trip keeps the walk alive even when the pathfinder itself had given up (it is replaced after the crossing).
        // Also while the pathfinder has just given up and we have not yet decided whether a boat gets us across instead.
        boolean deciding = s != null && s.state() == WalkSession.State.FAILED && lastReported == WalkSession.State.RUNNING && AutowalkConfig.autoBoat;
        boolean walking = s != null && (s.state() == WalkSession.State.RUNNING || AutoBoat.active() || AutoBed.active() || JumpAssist.active() || deciding);

        if (!walking) {
            // The walk is over: the closing orbit, the arrived pill and water-treading all end at once on any input.
            if (postWalkEffectsActive() && userActive(mc, mouse)) releaseAfterWalk();
            else if (ArrivalGuard.on()) ArrivalGuard.tick(mc, p);
            if (treadWater) { // stop treading once we are out of the water
                dryTicks = p.isInWater() ? 0 : dryTicks + 1;
                if (dryTicks > 40) treadWater = false;
            }
            if (s == null) return;
        } else if (AutowalkConfig.keyCancel && manualInput(mc)) {
            stop();
            debug("cancelled (manual input)");
            return;
        } else if (mouseWindow.exceeds(AutowalkConfig.mouseCancelPx)) {
            stop();
            debug("cancelled (you moved the mouse)");
            return;
        }
        { long t1 = dev.joost.autowalk.core.PerfMeter.start(); AutoEat.tick(mc, p, walking); dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.EAT, t1); }
        // (not during our own parkour jumps: a shield raised or a swing at a mob halfway through a script made it land short)
        if (walking && !AutoBoat.active() && !AutoBed.active() && !JumpAssist.active()) {
            long t1 = dev.joost.autowalk.core.PerfMeter.start();
            AutoArmor.tick(mc, p);
            // (not while a parkour jump is being played: a raised shield or a swing slows the body and the jump comes down short)
            if (s.state() == WalkSession.State.RUNNING && !JumpAssist.committed()) AutoShield.tick(mc, p);
            if (s.state() == WalkSession.State.RUNNING && !AutoShield.active() && !JumpAssist.committed()) AutoFight.tick(mc, p); // a raised shield comes first
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.FIGHT, t1);
        } else if (!ArrivalGuard.on() && (AutoFight.active() || AutoShield.active())) {
            AutoFight.reset();
            AutoShield.reset();
        }
        if (walking && AutoBed.active()) {
            if (!AutoBed.tick(mc, p)) resumeAfterBoat();
            remaining = distanceToGoal(p, s.goal());
            eta.update(mc.level.getGameTime() / 20.0, remaining, Double.NaN);
            return;
        }
        if (walking && AutoBed.maybeStart(mc, p)) {
            s.stop(); // Baritone lets go; a fresh session takes over after the night
            return;
        }
        if (walking && AutoBoat.active()) {
            // A boat trip has the controls; the walk waits and picks up again from the far shore.
            if (AutoBoat.rowing(p)) AutoFight.tick(mc, p); // hit back from the boat; rowing waits while it fights
            long tbt = dev.joost.autowalk.core.PerfMeter.start();
            boolean rowing = AutoFight.active() || AutoBoat.tick(mc, p);
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.BOAT, tbt);
            if (!rowing) {
                if (AutoBoat.takeArrivedOnWater()) arrivedOnWater(); else resumeAfterBoat();
            }
            remaining = distanceToGoal(p, s.goal());
            eta.update(mc.level.getGameTime() / 20.0, remaining, Double.NaN);
            return;
        }
        if (walking && AutowalkConfig.parkour) JumpAssist.observe(p);
        if (walking && JumpAssist.active()) { // parkour mode: our own jump has the controls; the walk goes on from the landing
            if (!JumpAssist.tick(mc, p)) resumeAfterBoat();
            remaining = distanceToGoal(p, s.goal());
            return;
        }
        if (walking && AutowalkConfig.parkour && (s.stuck() ? JumpAssist.maybeStart(mc, p, s.goal()) : JumpAssist.maybeShortcut(mc, p, s))) {
            s.stop(); // the path-finder lets go; a fresh session takes over after the jump
            return;
        }
        long tb = dev.joost.autowalk.core.PerfMeter.start();
        boolean boatNow = walking && AutoBoat.maybeStart(mc, p, s);
        dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.BOAT, tb);
        if (boatNow) {
            s.stop(); // Baritone lets go; a fresh session takes over after the crossing
            return;
        }
        { long t1 = dev.joost.autowalk.core.PerfMeter.start(); s.clientTick(p); dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.SESSION, t1); }
        if (walking && s.state() == WalkSession.State.FAILED && AutowalkConfig.autoBoat) {
            if (AutoEat.busy()) return; // finish the meal first: the boat needs the hotbar
            if (AutoBoat.maybeStartDirect(mc, p, s.goal())) {
                s.stop();
                return;
            }
        }
        if (s.state() == WalkSession.State.RUNNING && BaritoneLoader.available() && ++budgetTicks % 20 == 0) {
            boolean threat = !mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, p.getBoundingBox().inflate(12, 6, 12),
                    e -> e instanceof net.minecraft.world.entity.monster.Enemy && e.isAlive()).isEmpty();
            boolean sprint = !AutowalkConfig.saveFood || AutowalkConfig.fast || dev.joost.autowalk.core.FoodBudget.canSprint(p.getFoodData().getFoodLevel(),
                    p.getFoodData().getSaturationLevel(), AutoEat.carriedFood(p), remaining, threat, AutowalkConfig.fast);
            if (sprint != sprintAllowed) {
                sprintAllowed = sprint;
                BaritoneLoader.setSprint(sprint);
                debug(sprint ? "food budget: sprinting" + (threat ? " (monster close)" : "") : "food budget: walking to save food");
            }
        }
        if (s.state() == WalkSession.State.RUNNING && !returning) {
            remaining = distanceToGoal(p, s.goal());
            eta.update(mc.level.getGameTime() / 20.0, remaining, s.estimatedSeconds());
        }

        if (AutowalkConfig.debug) {
            var ev = s.events();
            while (eventsShown < ev.size()) debug(ev.get(eventsShown++));
            if (++debugTicks % 100 == 0 && s.state() == WalkSession.State.RUNNING) debug(s.progress(p) + (AutowalkConfig.fast ? " | " + SprintJumper.jumps + " sprint-jumps" : ""));
        }
        if (s.state() != lastReported) {
            lastReported = s.state();
            if (s.state() != WalkSession.State.RUNNING) {
                CinematicCamera.walkEnded();
                if (returning) { // back on the arrival spot (or as close as it gets): guard on, nothing new to announce
                    returning = false;
                    ArrivalGuard.begin(p);
                } else if (s.state() == WalkSession.State.ARRIVED) {
                    arrivedAtNanos = System.nanoTime();
                    endNote = new EndNote("Arrived", 0x55FF55, arrivedAtNanos);
                    if (!p.isPassenger()) ArrivalGuard.begin(p);
                } else if (s.state() == WalkSession.State.FAILED) {
                    endNote = new EndNote("Couldn't find a way", 0xFF7777, System.nanoTime());
                }
                treadWater = true; // if we ended afloat, keep jumping so we neither sink nor drown
                dryTicks = 0;
            }
            debug(s.state() + (s.detail().isEmpty() ? "" : ": " + s.detail())); // the corner readout says it; chat stays quiet
        }
    }

    /** Pixels the mouse moved since last tick. */
    private static double mouseMovement(Minecraft mc) {
        double x = mc.mouseHandler.xpos(), y = mc.mouseHandler.ypos();
        double d = Double.isNaN(lastMouseX) ? 0 : Math.hypot(x - lastMouseX, y - lastMouseY);
        lastMouseX = x;
        lastMouseY = y;
        return d;
    }

    /** True while something we started after the walk is still showing (so it can be released on input). */
    public static boolean postWalkEffectsActive() {
        return CinematicCamera.active() || treadWater || arrivedAtNanos != 0 || ArrivalGuard.on();
    }

    /** After arriving, any real input counts: keys, jump, mouse buttons, a screen opening, or the mouse moving at all. */
    private static boolean userActive(Minecraft mc, double mousePx) {
        var o = mc.options;
        return manualInput(mc) || o.keyJump.isDown() || o.keyAttack.isDown() || (o.keyUse.isDown() && !AutoEat.holdingUse() && !AutoShield.active()) || o.keySprint.isDown()
                || mc.screen != null || mousePx > 8 || mouseWindow.recent() > 40;
    }

    private static void releaseAfterWalk() {
        ArrivalGuard.end();
        CinematicCamera.stop();
        treadWater = false;
        arrivedAtNanos = 0;
        mouseWindow.clear();
        // the corner readout fades by itself; "arrived" is cut short only by a real input
    }

    /** Real keyboard movement keys cancel the walk. */
    static boolean manualInput(Minecraft mc) {
        var o = mc.options;
        return o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyShift.isDown();
    }

    /**
     * The view turns toward where the route is heading a few steps ahead, the way a person aims: a reaction delay, then a bell-shaped
     * movement (slow start, fast middle, soft landing) that may end slightly off and gets tidied by small corrections ({@link
     * dev.joost.autowalk.core.HumanAim}). Stepped every rendered frame, from where the view is right now: so a nudge of the mouse is gently pulled back (the view fights small movements), and only a deliberate big move
     * (see mousecancel) hands control back.
     */
    @SubscribeEvent
    static void onFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        long t0 = dev.joost.autowalk.core.PerfMeter.start();
        try {
            frame(event);
        } finally {
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.FRAME, t0);
        }
    }

    private static double nextGlance = Double.NaN, glanceUntil;
    private static float glanceYaw;
    private static final java.util.Random glanceRng = new java.util.Random(VIEW_SEED ^ 0x2545F4914F6CDD1DL);

    /** Player tick when the current walk started (the view flicks toward the way in its first second). */
    private static int walkStartTick = -1000;

    /** Ticks since this walk was started. */
    static int walkAge(LocalPlayer p) {
        return p.tickCount - walkStartTick;
    }
    private static boolean tightCached;
    private static int tightTick = -1;

    /** Something that hurts to touch within 2 blocks of the feet (re-checked every 4 ticks). */
    private static boolean tight(LocalPlayer p) {
        if (p.tickCount - tightTick < 4 && tightTick >= 0) return tightCached;
        tightTick = p.tickCount;
        var view = new dev.joost.autowalk.mc.McWorldView(p.level());
        int x0 = p.getBlockX(), y0 = p.getBlockY(), z0 = p.getBlockZ();
        tightCached = false;
        for (int dx = -2; dx <= 2 && !tightCached; dx++)
            for (int dz = -2; dz <= 2 && !tightCached; dz++)
                for (int dy = -1; dy <= 1; dy++) {
                    var c = view.at(x0 + dx, y0 + dy, z0 + dz);
                    if (c == dev.joost.autowalk.core.Cell.CONTACT || c == dev.joost.autowalk.core.Cell.HAZARD) {
                        tightCached = true;
                        break;
                    }
                }
        return tightCached;
    }

    private static void frame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        WalkSession s = session;
        boolean facingSomething = p != null && lookOverride != null && p.tickCount - lookOverrideTick <= 1 && humanLook(); // (the boat/bed aiming at what it uses)
        if (!AutowalkConfig.follow || s == null || p == null || mc.level == null || mc.isPaused() || mc.screen != null || ((AutoBoat.active() || AutoBed.active()) && !facingSomething && !(AutoFight.active() && humanLook())) || ((AutoFight.active() || AutoShield.active()) && !humanLook())) {
            yawAim.reset();
            pitchAim.reset();
            mouseHand.reset();
            return;
        }
        if (AdvancedJump.frozen()) {
            // an advanced jump's script was worked out for exactly this yaw: the hand turns only as the script says (its flick, along a human
            // movement frame by frame), but the eyes are free to go up and down (nothing in the physics reads the pitch): on the landing during
            // a jump, down at the ground ahead while sizing one up, as a parkour player looks
            viewClock += Math.min(0.1, event.getPartialTick().getRealtimeDeltaTicks() / 20.0);
            int cx = AdvancedJump.turnFrame(p, event.getPartialTick().getGameTimeDeltaPartialTick(true));
            double[] at = AdvancedJump.lookPoint();
            double dist = at == null ? 0 : Math.hypot(at[0] - p.getX(), at[2] - p.getZ());
            double pitchTarget = at == null ? SIZING_UP_PITCH : dist < 0.8 ? p.getXRot()
                    : Math.max(-30, Math.min(70, Math.toDegrees(Math.atan2(p.getEyeY() - at[1], dist))));
            pitchAim.setQuick(true);
            double pitch = pitchAim.update(viewClock, p.getXRot(), pitchTarget);
            double step = dev.joost.autowalk.core.MouseHand.degreesPerCount(mc.options.sensitivity().get());
            int[] c = mouseHand.counts(0, pitch - p.getXRot(), step);
            if (cx != 0 || c[1] != 0) p.turn(cx * dev.joost.autowalk.core.MovePlanner.turnStep / 0.15, c[1] * step / 0.15);
            return;
        }
        boolean override = lookOverride != null && p.tickCount - lookOverrideTick <= 1;
        // Tight, thorny spot (berry bushes, cactus, magma, lava within 2 blocks): look exactly where the next step goes, as a person would,
        // so plain W moves precisely. Looking 8 steps ahead there turned the needed direction into a diagonal key press and the walker
        // brushed berry bushes in the marathon's maze (6 hits).
        // (parkour mode: always, a jump's boost goes where the player LOOKS, so the eyes stay on the next block like a parkour player's)
        float precise = !override && (AutowalkConfig.parkour || tight(p)) ? s.intendedYaw(p) : Float.NaN;
        // Parkour, and Baritone has no direction of its own this moment (centring on a 1-block pillar): hold the mouse still. Its small
        // corrections are keys relative to the CURRENT view; a view still turning down the path under them walked a walker off a pillar.
        // ...but only while centring: if the route's next steps lead on (the next jump), look there instead (holding still regardless sent the
        // last jump off the turn in the old direction: 3 of 20 finished).
        float nearYaw = Float.NaN;
        if (!override && AutowalkConfig.parkour && Float.isNaN(precise)) {
            double[] n2 = s.pointAhead(p, 2);
            if (n2 != null && Math.hypot(n2[0] - p.getX(), n2[2] - p.getZ()) > 1.0)
                nearYaw = (float) Math.toDegrees(Math.atan2(-(n2[0] - p.getX()), n2[2] - p.getZ()));
            else nearYaw = p.getYRot(); // centring on the block: hold the mouse still
            precise = nearYaw;
        }
        // walking by the mouse: the view turns toward the steering point (it IS the steering), not 8 steps on
        float steerYaw = !override && Float.isNaN(precise) && mouseSteering(p) ? s.steerYaw(p) : Float.NaN;
        float wanted = override ? lookOverride[0] : !Float.isNaN(precise) ? precise : !Float.isNaN(steerYaw) ? steerYaw : s.heading(p);
        // A flick, not a calm look, for: something to face, a tight step, a big new direction (over 60 degrees), or the first second of a
        // walk (a person setting off flicks the mouse toward where they go; a calm 1.3 s turn there cost the start of every walk ~8 ticks).
        // (steering by the mouse: over 25 degrees already, as a person flicks round a corner; a calm turn there meant strafing meanwhile:
        // 300 blocks east 1904 ticks with it, 2295 without)
        boolean flick = override || !Float.isNaN(precise) || (!Float.isNaN(wanted) && Math.abs(net.minecraft.util.Mth.wrapDegrees(wanted - p.getYRot())) > (Float.isNaN(steerYaw) ? 60 : 25))
                || p.tickCount - walkStartTick < 20;
        yawAim.setQuick(flick);
        pitchAim.setQuick(override);
        float heading = wanted;
        // Now and then a glance aside, as people do when walking: at a nearby animal, or just at the scenery, then back. Only on calm, straight
        // going (nothing to face, no tight step, the view already settled on the way), never in a boat or a fight.
        if (!override && Float.isNaN(precise) && !Float.isNaN(heading)) {
            if (Double.isNaN(nextGlance)) nextGlance = viewClock + 12 + glanceRng.nextDouble() * 18;
            boolean settled = Math.abs(net.minecraft.util.Mth.wrapDegrees(heading - p.getYRot())) < 10;
            if (glanceUntil > viewClock) {
                heading = glanceYaw;
            } else if (viewClock >= nextGlance && settled) {
                var near = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, p.getBoundingBox().inflate(24),
                        e -> Math.abs(net.minecraft.util.Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-(e.getX() - p.getX()), e.getZ() - p.getZ())) - p.getYRot())) < 100);
                glanceYaw = near.isEmpty() ? heading + (glanceRng.nextBoolean() ? 1 : -1) * (25 + glanceRng.nextFloat() * 30)
                        : (float) Math.toDegrees(Math.atan2(-(near.get(0).getX() - p.getX()), near.get(0).getZ() - p.getZ()));
                glanceUntil = viewClock + 0.8 + glanceRng.nextDouble() * 1.0;
                nextGlance = glanceUntil + 12 + glanceRng.nextDouble() * 18;
                heading = glanceYaw;
            }
        }
        if (Float.isNaN(heading)) return; // not moving: leave the view alone
        viewClock += Math.min(0.1, event.getPartialTick().getRealtimeDeltaTicks() / 20.0);
        double yaw = yawAim.update(viewClock, p.getYRot(), heading);
        // like a person walking: gaze slightly below the horizon on the level, up the stairs going up, down the slope going down
        double[] ahead = s.pointAhead(p, AutowalkConfig.lookAheadNodes);
        double pitchTarget = override ? lookOverride[1] : ahead == null ? dev.joost.autowalk.core.LookPitch.LEVEL
                : dev.joost.autowalk.core.LookPitch.toward(p.getEyeY(), ahead[1], Math.hypot(ahead[0] - p.getX(), ahead[2] - p.getZ()));
        double pitch = pitchAim.update(viewClock, p.getXRot(), pitchTarget);
        // Moved like a hand on a mouse: whole mouse counts through the same turn() the game's mouse handler uses (so every rotation is a
        // multiple of the sensitivity step, with a slight wrist arc on sideways sweeps), never set directly.
        double step = dev.joost.autowalk.core.MouseHand.degreesPerCount(mc.options.sensitivity().get());
        int[] c = mouseHand.counts(net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot()), pitch - p.getXRot(), step);
        if (c[0] != 0 || c[1] != 0) p.turn(c[0] * step / 0.15, c[1] * step / 0.15);
    }

    /** Pitch while standing to work out a parkour jump: down at the blocks ahead. */
    private static final double SIZING_UP_PITCH = 28;

    private static final dev.joost.autowalk.core.MouseHand mouseHand = new dev.joost.autowalk.core.MouseHand(VIEW_SEED ^ 0x5DEECE66DL, RIGID_VIEW ? 0.04 : 0.10);

    @SubscribeEvent
    static void onMovementInput(MovementInputUpdateEvent event) {
        long t0 = dev.joost.autowalk.core.PerfMeter.start();
        try {
            movementInput(event);
        } finally {
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.INPUT, t0);
        }
    }

    private static void movementInput(MovementInputUpdateEvent event) {
        WalkSession s = session;
        if (s != null && AutoBed.active()) {
            AutoBed.movementInput(event.getInput(), (LocalPlayer) event.getEntity());
        } else if (s != null && JumpAssist.active()) {
            s.holdLook((LocalPlayer) event.getEntity());
            JumpAssist.movementInput(event.getInput(), (LocalPlayer) event.getEntity());
        } else if (s != null && AutoBoat.active()) {
            AutoBoat.movementInput(event.getInput(), (LocalPlayer) event.getEntity());
            if (AutoFight.active()) AutoFight.movementInput(event.getInput(), (LocalPlayer) event.getEntity());
        } else if (s != null && s.state() == WalkSession.State.RUNNING) {
            s.movementInput(event);
            if (humanLook()) s.humanLook(event); // server-side rotation = the human-aimed view, Baritone's keys re-expressed relative to it
            AutoFight.movementInput(event.getInput(), (LocalPlayer) event.getEntity()); // (its own keys are relative to the view already)
            if (AutoShield.active() && !humanLook()) AutoShield.movementInput(event.getInput(), (LocalPlayer) event.getEntity(), s);
            else if (!AutoFight.active() && !AutoShield.active()) ArrowDodge.apply(Minecraft.getInstance(), (LocalPlayer) event.getEntity(), event.getInput());
            // Never stand on the bottom: with the eyes under water and nothing pressing jump (the path-finder gave up and is retrying), swim up.
            // Two 5000-block runs drowned at the same spot, standing on stone 2 blocks under the surface while Baritone found "no path".
            // And in water with no path being followed, keep to the surface (as holding space does): Baritone plans swimming only from the surface,
            // so each retry started at the bottom of a 2-deep pool failed at once ("no path", 330 blocks short).
            if ((event.getEntity().isUnderWater() || (event.getEntity().isInWater() && !s.pathing())) && !event.getInput().jumping) event.getInput().jumping = true;
            if (!careful && !AutoFight.active() && !AutoFight.collecting() && !AutoFight.hunting() && !AutoShield.active()) { long t1 = dev.joost.autowalk.core.PerfMeter.start(); SprintJumper.apply((LocalPlayer) event.getEntity(), event.getInput(), s); dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.JUMP, t1); }
        } else {
            if (ArrivalGuard.busy()) ArrivalGuard.movementInput(event.getInput(), (LocalPlayer) event.getEntity()); // arrived: fighting off a monster
            if (treadWater && event.getEntity().isInWater()) event.getInput().jumping = true; // arrived in water: keep jumping to stay afloat until the user takes over
        }
        if (s != null) asKeys(event.getInput(), (LocalPlayer) event.getEntity());
        if (SimCheck.ON) {
            if (s != null) SimCheck.step((LocalPlayer) event.getEntity(), event.getInput());
            else SimCheck.forget();
        }
    }

    /** -Dautowalk.simcheck: how well the movement simulation predicted the walk (tests). */
    public static String simCheck() {
        return SimCheck.summary();
    }

    /**
     * Last step: whatever direction was set, press it as keys (each axis -1, 0 or 1, as a keyboard can), the way vanilla's own input does,
     * including the sneak slowdown. An in-between impulse is something no player can produce; a server anticheat (GrimAC) flags it and sets
     * the player back ({@link dev.joost.autowalk.core.KeyInput}). Boats steer with the keys alone already.
     */
    private static final dev.joost.autowalk.core.KeyInput.Dither keyDither = new dev.joost.autowalk.core.KeyInput.Dither();
    private static final dev.joost.autowalk.core.KeyInput.Steady keySteady = new dev.joost.autowalk.core.KeyInput.Steady();

    /** How twitchy the walk looks (tests print it). */
    public static final dev.joost.autowalk.core.JitterMeter jitter = new dev.joost.autowalk.core.JitterMeter();

    /** AUTOWALK_ANALOG=1: skip this (analog input reaches the server): the anticheat's positive control, tests only. */
    private static final boolean ANALOG_CONTROL = "1".equals(System.getenv("AUTOWALK_ANALOG"));

    private static void asKeys(net.minecraft.client.player.Input in, LocalPlayer p) {
        if (p.isPassenger() || ANALOG_CONTROL) return;
        // tapping (exact on average) only where exactness matters: a tight thorny spot, parkour; elsewhere keys held as a person holds them
        boolean exact = AutowalkConfig.parkour || !MOUSE_STEER || JumpAssist.active() || tight(p);
        int[] k = exact ? keyDither.keys(in.forwardImpulse, in.leftImpulse) : keySteady.keys(in.forwardImpulse, in.leftImpulse);
        if (exact) keySteady.reset();
        jitter.tick(k[0], k[1], p.getYRot(), p.getXRot(), p.getX(), p.getZ());
        in.up = k[0] > 0;
        in.down = k[0] < 0;
        in.left = k[1] > 0;
        in.right = k[1] < 0;
        float scale = in.shiftKeyDown ? (float) p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SNEAKING_SPEED) : 1f;
        in.forwardImpulse = k[0] * scale;
        in.leftImpulse = k[1] * scale;
    }

    @SubscribeEvent
    static void onCommands(RegisterClientCommandsEvent event) {
        var root = Commands.literal("autowalk")
                .then(Commands.literal("stop").executes(c -> {
                    stop();
                    return 1;
                }))
                .then(Commands.literal("debug")
                        .executes(c -> setDebug(c.getSource(), !AutowalkConfig.debug))
                        .then(Commands.literal("on").executes(c -> setDebug(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setDebug(c.getSource(), false))))
                .then(Commands.literal("backend")
                        .executes(c -> {
                            c.getSource().sendSuccess(() -> Msg.line("backend " + AutowalkConfig.backend
                                    + " (baritone installed: " + BaritoneLoader.available() + "; auto = baritone when installed)"), false);
                            return 1;
                        })
                        .then(Commands.literal("auto").executes(c -> setBackend(c.getSource(), AutowalkConfig.Backend.AUTO)))
                        .then(Commands.literal("baritone").executes(c -> setBackend(c.getSource(), AutowalkConfig.Backend.BARITONE)))
                        .then(Commands.literal("own").executes(c -> setBackend(c.getSource(), AutowalkConfig.Backend.OWN))))
                .then(Commands.literal("cinematic")
                        .executes(c -> setCinematic(c.getSource(), !AutowalkConfig.cinematic))
                        .then(Commands.literal("on").executes(c -> setCinematic(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setCinematic(c.getSource(), false)))
                        .then(Commands.literal("target")
                                .then(Commands.literal("player").executes(c -> setTarget(c.getSource(), AutowalkConfig.CinematicTarget.PLAYER)))
                                .then(Commands.literal("nearby").executes(c -> setTarget(c.getSource(), AutowalkConfig.CinematicTarget.NEARBY))))
                        .then(Commands.literal("cut").executes(c -> {
                            CinematicCamera.cut(null);
                            return 1;
                        }).then(Commands.argument("shot", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((ctx, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                        java.util.Arrays.stream(dev.joost.autowalk.cinematic.ShotType.values()).map(t -> t.name().toLowerCase(java.util.Locale.ROOT)), b))
                                .executes(c -> {
                                    String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "shot").toUpperCase(java.util.Locale.ROOT);
                                    try {
                                        CinematicCamera.cut(dev.joost.autowalk.cinematic.ShotType.valueOf(n));
                                        return 1;
                                    } catch (IllegalArgumentException e) {
                                        c.getSource().sendSuccess(() -> Msg.line("unknown shot " + n), false);
                                        return 0;
                                    }
                                }))))
                .then(Commands.literal("mousecancel")
                        .then(Commands.argument("pixels", IntegerArgumentType.integer(0, 5000)).executes(c -> {
                            AutowalkConfig.mouseCancelPx = IntegerArgumentType.getInteger(c, "pixels");
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("moving the mouse more than " + AutowalkConfig.mouseCancelPx
                                    + " px in a second " + (AutowalkConfig.mouseCancelPx == 0 ? "(disabled)" : "cancels the walk")), false);
                            return 1;
                        })))
                .then(Commands.literal("parkour")
                        .executes(c -> setParkour(c.getSource(), !AutowalkConfig.parkour))
                        .then(Commands.literal("on").executes(c -> setParkour(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setParkour(c.getSource(), false))))
                .then(Commands.literal("paths")
                        .executes(c -> setPaths(c.getSource(), !AutowalkConfig.takePaths))
                        .then(Commands.literal("on").executes(c -> setPaths(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setPaths(c.getSource(), false))))
                .then(Commands.literal("hunt")
                        .executes(c -> setHunt(c.getSource(), !AutowalkConfig.hunt))
                        .then(Commands.literal("on").executes(c -> setHunt(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setHunt(c.getSource(), false))))
                .then(Commands.literal("shield")
                        .executes(c -> setShield(c.getSource(), !AutowalkConfig.autoShield))
                        .then(Commands.literal("on").executes(c -> setShield(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setShield(c.getSource(), false))))
                .then(Commands.literal("savefood")
                        .executes(c -> setSaveFood(c.getSource(), !AutowalkConfig.saveFood))
                        .then(Commands.literal("on").executes(c -> setSaveFood(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setSaveFood(c.getSource(), false))))
                .then(Commands.literal("route")
                        .executes(c -> setRoute(c.getSource(), !AutowalkConfig.showRoute))
                        .then(Commands.literal("on").executes(c -> setRoute(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setRoute(c.getSource(), false))))
                .then(Commands.literal("eta")
                        .executes(c -> setEta(c.getSource(), !AutowalkConfig.eta))
                        .then(Commands.literal("on").executes(c -> setEta(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setEta(c.getSource(), false))))
                .then(Commands.literal("shotlength")
                        .then(Commands.argument("times", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0.5, 4)).executes(c -> {
                            AutowalkConfig.shotLength = AutowalkConfig.applyLength(com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "times"));
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("cinematic shots are held " + AutowalkConfig.shotLength + "x as long as the base length"), false);
                            return 1;
                        })))
                .then(Commands.literal("animals")
                        .executes(c -> {
                            c.getSource().sendSuccess(() -> Msg.line("never filmed: " + String.join(", ", new java.util.TreeSet<>(AutowalkConfig.ignoredMobs))), false);
                            return 1;
                        })
                        .then(Commands.literal("reset").executes(c -> {
                            AutowalkConfig.resetIgnoredMobs();
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("animal list back to the default"), false);
                            return 1;
                        }))
                        .then(Commands.literal("ignore").then(Commands.argument("type", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                .suggests(AutowalkClient::suggestAnimals).executes(c -> setIgnored(c, true))))
                        .then(Commands.literal("film").then(Commands.argument("type", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                .suggests(AutowalkClient::suggestAnimals).executes(c -> setIgnored(c, false)))))
                .then(Commands.literal("autobed")
                        .executes(c -> setAutoBed(c.getSource(), !AutowalkConfig.autoBed))
                        .then(Commands.literal("on").executes(c -> setAutoBed(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setAutoBed(c.getSource(), false))))
                .then(Commands.literal("autoarmor")
                        .executes(c -> setAutoArmor(c.getSource(), !AutowalkConfig.autoArmor))
                        .then(Commands.literal("on").executes(c -> setAutoArmor(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setAutoArmor(c.getSource(), false))))
                .then(Commands.literal("fightback")
                        .executes(c -> setFightBack(c.getSource(), !AutowalkConfig.fightBack))
                        .then(Commands.literal("on").executes(c -> setFightBack(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setFightBack(c.getSource(), false))))
                .then(Commands.literal("avoid")
                        .executes(c -> setAvoid(c.getSource(), !AutowalkConfig.avoidMonsters))
                        .then(Commands.literal("on").executes(c -> setAvoid(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setAvoid(c.getSource(), false))))
                .then(Commands.literal("keycancel")
                        .executes(c -> setKeyCancel(c.getSource(), !AutowalkConfig.keyCancel))
                        .then(Commands.literal("on").executes(c -> setKeyCancel(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setKeyCancel(c.getSource(), false))))
                .then(Commands.literal("shots")
                        .executes(c -> {
                            StringBuilder sb = new StringBuilder("shot mix (% of cuts, base mix): ");
                            for (var t : dev.joost.autowalk.cinematic.ShotType.values()) {
                                sb.append(t.name().toLowerCase(java.util.Locale.ROOT)).append(' ').append(Math.round(dev.joost.autowalk.cinematic.ShotType.percent(t, null))).append("%, ");
                            }
                            c.getSource().sendSuccess(() -> Msg.line(sb.toString()), false);
                            return 1;
                        })
                        .then(Commands.literal("reset").executes(c -> {
                            dev.joost.autowalk.cinematic.ShotType.resetWeights();
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("shot mix back to the default"), false);
                            return 1;
                        }))
                        .then(Commands.argument("shot", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((ctx, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                        java.util.Arrays.stream(dev.joost.autowalk.cinematic.ShotType.values()).map(t -> t.name().toLowerCase(java.util.Locale.ROOT)), b))
                                .then(Commands.argument("weight", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0, 100)).executes(c -> {
                                    String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "shot").toUpperCase(java.util.Locale.ROOT);
                                    try {
                                        var t = dev.joost.autowalk.cinematic.ShotType.valueOf(n);
                                        t.weight = com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "weight");
                                        AutowalkConfig.save();
                                        c.getSource().sendSuccess(() -> Msg.line(n.toLowerCase(java.util.Locale.ROOT) + " weight " + t.weight + " (about "
                                                + Math.round(dev.joost.autowalk.cinematic.ShotType.percent(t, null)) + "% of cuts)"), false);
                                        return 1;
                                    } catch (IllegalArgumentException e) {
                                        c.getSource().sendSuccess(() -> Msg.line("unknown shot " + n), false);
                                        return 0;
                                    }
                                }))))
                .then(Commands.literal("autoeat")
                        .executes(c -> setAutoEat(c.getSource(), !AutowalkConfig.autoEat))
                        .then(Commands.literal("on").executes(c -> setAutoEat(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setAutoEat(c.getSource(), false)))
                        .then(Commands.literal("at").then(Commands.argument("hunger", IntegerArgumentType.integer(0, 19)).executes(c -> {
                            AutowalkConfig.autoEatAt = IntegerArgumentType.getInteger(c, "hunger");
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("auto-eat eats when the hunger bar is at " + AutowalkConfig.autoEatAt
                                    + "/20 (" + dev.joost.autowalk.core.FoodChoice.describeLevel(AutowalkConfig.autoEatAt) + ") or lower"), false);
                            return 1;
                        }))))
                .then(Commands.literal("fast")
                        .executes(c -> setFast(c.getSource(), !AutowalkConfig.fast))
                        .then(Commands.literal("on").executes(c -> setFast(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setFast(c.getSource(), false))))
                .then(Commands.literal("autoboat")
                        .executes(c -> setAutoBoat(c.getSource(), !AutowalkConfig.autoBoat))
                        .then(Commands.literal("on").executes(c -> setAutoBoat(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setAutoBoat(c.getSource(), false)))
                        .then(Commands.literal("min").then(Commands.argument("blocks", IntegerArgumentType.integer(5, 1000)).executes(c -> {
                            AutowalkConfig.autoBoatMin = IntegerArgumentType.getInteger(c, "blocks");
                            AutowalkConfig.save();
                            c.getSource().sendSuccess(() -> Msg.line("auto-boat rows across water longer than " + AutowalkConfig.autoBoatMin + " blocks"), false);
                            return 1;
                        }))))
                .then(Commands.literal("dev")
                        .executes(c -> setDev(c.getSource(), !AutowalkConfig.devMode))
                        .then(Commands.literal("on").executes(c -> setDev(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> setDev(c.getSource(), false)))
                        .then(Commands.literal("overlay")
                                .executes(c -> setDevOverlay(c.getSource(), !AutowalkConfig.devOverlay))
                                .then(Commands.literal("on").executes(c -> setDevOverlay(c.getSource(), true)))
                                .then(Commands.literal("off").executes(c -> setDevOverlay(c.getSource(), false)))))
                .then(HomeCommands.build())
                .then(Commands.literal("gui").executes(c -> {
                    AutowalkScreen.requestOpen();
                    return 1;
                }))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(Commands.literal("config").executes(c -> config(c.getSource())))
                .then(Commands.literal("goto")
                        // x z, optionally relative ("~500 ~" = 500 blocks east of here), and an optional exact y
                        .then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.ColumnPosArgument.columnPos())
                                .executes(c -> {
                                    var cp = net.minecraft.commands.arguments.coordinates.ColumnPosArgument.getColumnPos(c, "pos");
                                    start(Pos.anyY(cp.x(), cp.z()), 1);
                                    return 1;
                                })
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .executes(c -> {
                                            var cp = net.minecraft.commands.arguments.coordinates.ColumnPosArgument.getColumnPos(c, "pos");
                                            start(new Pos(cp.x(), IntegerArgumentType.getInteger(c, "y"), cp.z()), 1);
                                            return 1;
                                        }))));
        if (BaritoneLoader.available()) root.then(BaritoneLoader.settingsCommand());
        event.getDispatcher().register(root);
    }

    private static int status(net.minecraft.commands.CommandSourceStack src) {
        WalkSession s = session;
        LocalPlayer p = Minecraft.getInstance().player;
        if (s == null || p == null) {
            String last = arrivedAtNanos == 0 ? "" : lastReported == WalkSession.State.ARRIVED ? " The last walk arrived."
                    : lastReported == WalkSession.State.FAILED ? " The last walk found no way there." : "";
            src.sendSuccess(() -> Msg.line("Not walking." + last), false);
            return 1;
        }
        String doing = AutoBed.active() ? "Sleeping" : AutoBoat.active() ? "Rowing" : AutoEat.busy() ? "Eating"
                : s.state() == WalkSession.State.ARRIVED ? "Arrived at" : s.state() == WalkSession.State.FAILED ? "No way found to" : "Walking to";
        var g = s.goal();
        String to = g.x() + (g.y() == dev.joost.autowalk.core.Pos.ANY_Y ? "" : ", " + g.y()) + ", " + g.z();
        double secs = eta.seconds();
        String left = Double.isNaN(secs) || secs <= 0 ? "" : ", about " + dev.joost.autowalk.core.Eta.format(secs) + " left";
        src.sendSuccess(() -> Msg.line(doing + (doing.endsWith("to") || doing.endsWith("at") ? " " + to : "") + ": "
                + dev.joost.autowalk.core.Eta.formatDistance(remaining) + " to go" + left + "."), false);
        if (AutowalkConfig.debug || AutowalkConfig.devMode) // the technical line (backend, its own state) only for those who asked for it
            src.sendSuccess(() -> Msg.debug(s.backendName() + " " + s.state().name().toLowerCase() + (s.detail() == null || s.detail().isBlank() ? "" : " - " + s.detail())), false);
        return 1;
    }

    private static int config(net.minecraft.commands.CommandSourceStack src) {
        String[] lines = {
                "Pathfinder: " + (BaritoneLoader.available() && AutowalkConfig.backend != AutowalkConfig.Backend.OWN ? "Baritone" : "built-in")
                        + (BaritoneLoader.available() ? "" : " (Baritone is not installed)"),
                "Auto-eat " + onOff(AutowalkConfig.autoEat) + " (at hunger " + AutowalkConfig.autoEatAt + " of 20), auto-boat " + onOff(AutowalkConfig.autoBoat)
                        + " (water over " + AutowalkConfig.autoBoatMin + " blocks)",
                "Movie camera " + onOff(AutowalkConfig.cinematic) + " (films " + (AutowalkConfig.cinematicTarget == AutowalkConfig.CinematicTarget.NEARBY ? "you and animals" : "just you")
                        + ", " + (AutowalkConfig.shotLength < 1.25 ? "short" : AutowalkConfig.shotLength < 1.85 ? "normal" : AutowalkConfig.shotLength < 2.6 ? "long" : "very long") + " shots)",
                "Fast mode " + onOff(AutowalkConfig.fast) + ", take paths " + onOff(AutowalkConfig.takePaths) + ", arrival time " + onOff(AutowalkConfig.eta) + ", debug chat " + onOff(AutowalkConfig.debug),
                "Mouse stops walk: " + (AutowalkConfig.mouseCancelPx <= 0 ? "never" : "after " + AutowalkConfig.mouseCancelPx + " px of movement") + ", saved places: " + HomeBook.homes().size()};
        for (String l : lines) src.sendSuccess(() -> Msg.line(l), false);
        return 1;
    }

    private static String onOff(boolean b) {
        return b ? "on" : "off";
    }

    private static int setAutoEat(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.autoEat = on;
        AutowalkConfig.save();
        if (!on) AutoEat.cancel();
        src.sendSuccess(() -> Msg.line("auto-eat " + (on ? "ON: eats safe food from your inventory when hungry while walking" : "OFF")), false);
        return 1;
    }

    private static int setFast(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.fast = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("fast mode " + (on ? "ON: sprint-jumps along straight, level stretches" : "OFF: sprints without jumping")), false);
        return 1;
    }

    private static int setAutoBoat(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.autoBoat = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("auto-boat " + (on ? "ON: rows across water longer than " + AutowalkConfig.autoBoatMin
                + " blocks when you carry a boat, and takes the boat along" : "OFF: swims across")), false);
        return 1;
    }

    private static int setDev(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.devMode = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("developer mode " + (on ? "ON: tweaking tools under Advanced" + (AutowalkConfig.devOverlay ? ", shot readout top-left" : "") : "OFF")), false);
        return 1;
    }

    private static int setDevOverlay(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.devOverlay = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("shot readout " + (on ? "ON" : "OFF") + (AutowalkConfig.devMode ? "" : " (shows once developer mode is on: /autowalk dev on)")), false);
        return 1;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestAnimals(
            com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> ctx, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        return net.minecraft.commands.SharedSuggestionProvider.suggest(AnimalsScreen.animalIds(), b);
    }

    private static int setIgnored(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c, boolean ignore) {
        String id = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "type").trim();
        if (!id.contains(":")) id = "minecraft:" + id;
        if (!AnimalsScreen.animalIds().contains(id)) {
            c.getSource().sendSuccess(() -> Msg.line("no such animal: " + com.mojang.brigadier.arguments.StringArgumentType.getString(c, "type")), false);
            return 0;
        }
        if (ignore) AutowalkConfig.ignoredMobs.add(id);
        else AutowalkConfig.ignoredMobs.remove(id);
        AutowalkConfig.save();
        String shown = id;
        c.getSource().sendSuccess(() -> Msg.line(shown + (ignore ? " is never filmed" : " can be filmed")), false);
        return 1;
    }

    private static int setAutoBed(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.autoBed = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("auto-bed " + (on ? "ON: at night, puts a bed from your inventory down, sleeps, and takes it along (it also sets your spawn point)" : "OFF")), false);
        return 1;
    }

    private static int setAutoArmor(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.autoArmor = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("auto-armor " + (on ? "ON: wears the best armor in your inventory while walking" : "OFF")), false);
        return 1;
    }

    private static int setFightBack(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.fightBack = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("fight back " + (on ? "ON: hits melee monsters that get within reach (best sword or axe you carry)" : "OFF")), false);
        return 1;
    }

    private static int setAvoid(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.avoidMonsters = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("monster avoidance " + (on ? "ON: routes around hostile creatures it can see" : "OFF")), false);
        return 1;
    }

    private static int setKeyCancel(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.keyCancel = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("movement keys " + (on ? "stop the walk" : "no longer stop the walk (use /autowalk stop or the mouse)")), false);
        return 1;
    }

    private static int setPaths(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.takePaths = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line(on ? "take paths on: keeps to roads and village paths where they lead the right way (next walk)" : "take paths off: the shortest way, roads or not"), false);
        return 1;
    }

    private static int setParkour(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.parkour = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line(on ? "parkour on: jumps gaps when that is quicker, never a jump that hurts (next walk)" : "parkour off: walks round gaps"), false);
        return 1;
    }

    private static int setHunt(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.hunt = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line(on ? "hunts cows, pigs, sheep, chickens and rabbits for food when food runs short" : "never attacks animals"), false);
        return 1;
    }

    private static int setShield(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.autoShield = on;
        AutowalkConfig.save();
        if (!on) AutoShield.reset();
        src.sendSuccess(() -> Msg.line(on ? "raises a shield (off hand) when an arrow or a creeper blast is coming" : "never raises a shield"), false);
        return 1;
    }

    private static int setSaveFood(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.saveFood = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line(on ? "sprints only when the food carried pays for it, or to get away from monsters" : "sprints whenever it can"), false);
        return 1;
    }

    private static int setRoute(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.showRoute = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("route line in the world " + (on ? "on" : "off")), false);
        return 1;
    }

    private static int setEta(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.eta = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("ETA display " + (on ? "ON" : "OFF")), false);
        return 1;
    }

    private static int setCinematic(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.cinematic = on;
        AutowalkConfig.save();
        if (on && session != null) CinematicCamera.start();
        if (!on) CinematicCamera.stop();
        src.sendSuccess(() -> Msg.line("cinematic camera " + (on ? "ON (it starts with each walk)" : "OFF")), false);
        return 1;
    }

    private static int setTarget(net.minecraft.commands.CommandSourceStack src, AutowalkConfig.CinematicTarget t) {
        AutowalkConfig.cinematicTarget = t;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("cinematic target: " + (t == AutowalkConfig.CinematicTarget.NEARBY
                ? "the player, with cutaways to nearby creatures" : "the player")), false);
        return 1;
    }

    private static int setDebug(net.minecraft.commands.CommandSourceStack src, boolean on) {
        AutowalkConfig.debug = on;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("debug " + (on ? "ON" : "OFF")), false);
        return 1;
    }

    private static int setBackend(net.minecraft.commands.CommandSourceStack src, AutowalkConfig.Backend b) {
        AutowalkConfig.backend = b;
        AutowalkConfig.save();
        src.sendSuccess(() -> Msg.line("backend " + b + " (baritone installed: " + BaritoneLoader.available() + ")"), false);
        return 1;
    }
}
