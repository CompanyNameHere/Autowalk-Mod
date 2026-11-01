package dev.joost.autowalk.client;

import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.backend.BaritoneLoader;
import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.cinematic.CinematicStats;
import dev.joost.autowalk.cinematic.Pose;
import dev.joost.autowalk.cinematic.ShotDirector;
import dev.joost.autowalk.cinematic.ShotType;
import dev.joost.autowalk.cinematic.Subject;
import dev.joost.autowalk.cinematic.V3;
import dev.joost.autowalk.mc.McOcclusion;
import net.minecraft.ChatFormatting;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * Cinematic camera: a {@link ShotDirector} computes a pose every frame and {@code CameraMixin} applies it to the game's
 * camera. The player stays the camera entity, so walking is untouched, and (third-person) the model is drawn in every shot.
 * NeoForge events handle FOV, the hand and the HUD.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT)
public final class CinematicCamera {
    /** After the walk ends, linger this long (game seconds) on an orbit before handing the view back. */
    private static final double OUTRO_SECONDS = 4.0;

    private static boolean active;
    private static ShotDirector director;
    private static CinematicStats stats;
    private static Pose pose;
    private static CameraType previousCameraType;
    private static boolean previousFollow;
    private static boolean previousBob;
    private static boolean walkEnded;
    private static double endedAt;
    private static boolean cutSinceLastCheck;
    private static double lastT = Double.NaN;
    private static double lastX = Double.NaN, lastZ;
    private static double heading;
    private static boolean headingInit;
    private static long seed = Long.getLong("autowalk.cinematic.seed", 42L);

    // Cutaways to nearby creatures (target = nearby)
    private static final java.util.Random cutawayRng = new java.util.Random(seed ^ 0x5DEECE66DL);
    private static java.util.List<V3> friendly = java.util.List.of();
    private static int frames;
    private static LivingEntity cutaway;
    /** Seconds between cutaways to animals, on average: very rare, a walk film is about the walker (was ~20 s, read as a nature documentary). */
    private static final double CUTAWAY_GAP = 240;
    private static double cutawayEnd;
    private static double nextCutaway;

    private CinematicCamera() {}

    public static boolean active() { return active; }
    public static Pose pose() { return pose; }
    public static ShotDirector director() { return director; }
    public static CinematicStats stats() { return stats; }

    /** True once per cut; tests use it to time screenshots. */
    public static boolean consumeCut() {
        boolean c = cutSinceLastCheck;
        cutSinceLastCheck = false;
        return c;
    }

    public static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (active || mc.level == null || mc.player == null) return;
        previousCameraType = mc.options.getCameraType();
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK); // the player model must be drawn, and no first-person hand
        previousBob = mc.options.bobView().get();
        mc.options.bobView().set(false); // vanilla's walking bob is applied after our pose: a static camera would sway with every step
        previousFollow = AutowalkClient.followView();
        AutowalkClient.setFollowView(true); // the body should face the way it walks, since the view is no longer the player's
        director = new ShotDirector(seed, new McOcclusion(mc.level, mc.player));
        stats = new CinematicStats(new McOcclusion(mc.level, mc.player), 16.0 / 9.0);
        pose = null;
        lastT = Double.NaN;
        lastX = Double.NaN;
        headingInit = false;
        walkEnded = false;
        cutaway = null;
        nextCutaway = Double.NaN;
        active = true;
        say("cinematic camera on");
    }

    public static void stop() {
        if (!active) return;
        Minecraft mc = Minecraft.getInstance();
        active = false;
        pose = null;
        if (previousCameraType != null) mc.options.setCameraType(previousCameraType);
        mc.options.bobView().set(previousBob);
        AutowalkClient.setFollowView(previousFollow);
        say("cinematic camera off");
    }

    /** The walk finished: hold a closing orbit for a few seconds, then give the camera back. */
    public static void walkEnded() {
        if (!active || walkEnded) return;
        walkEnded = true;
        endedAt = lastT;
        if (director != null) {
            director.requestCut(ShotType.ORBIT);
            director.hold(); // the closing 360 degree pan goes on until the player does something
        }
    }

    /** Something to film after the walk after all (a fight on the arrival spot): leave the closing orbit for ordinary shots, until {@link #walkEnded} again. */
    public static void resumeFilming() {
        if (!active || !walkEnded) return;
        walkEnded = false;
        if (director != null) {
            director.unhold();
            director.requestCut(null);
        }
    }

    /** Developer mode: the readout's totals start afresh (a new director keeps the current shot going until the next cut). */
    public static void resetCounts() {
        Minecraft mc = Minecraft.getInstance();
        if (!active || mc.level == null || mc.player == null) return;
        stats = new CinematicStats(new McOcclusion(mc.level, mc.player), 16.0 / 9.0);
        if (director != null) director.resetCounts();
    }

    public static void cut(ShotType specific) {
        if (director != null) director.requestCut(specific);
    }

    private static void say(String msg) {
        if (!AutowalkConfig.debug) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal("[autowalk:debug] " + msg).withStyle(ChatFormatting.GRAY), false);
        }
    }

    /** Travel heading from real movement (steadier than the player's view), held while standing still. */
    @SubscribeEvent
    static void onTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!active || p == null || mc.level == null) return;
        mc.getToasts().clear(); // recipe/advancement pop-ups would sit on top of the picture
        if (!Double.isNaN(lastX)) {
            double dx = p.getX() - lastX, dz = p.getZ() - lastZ;
            if (Math.hypot(dx, dz) > 0.04) {
                double h = Math.toDegrees(Math.atan2(-dx, dz));
                heading = headingInit ? heading + 0.2 * wrap(h - heading) : h;
                headingInit = true;
            }
        }
        lastX = p.getX();
        lastZ = p.getZ();
        if (!headingInit) {
            heading = p.getYRot();
            headingInit = true;
        }
    }

    private static double wrap(double d) {
        d %= 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    @SubscribeEvent
    static void onFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!active) return;
        if (p == null || mc.level == null || !p.isAlive()) {
            stop();
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double t = (mc.level.getGameTime() + partial) / 20.0;
        double dt = Double.isNaN(lastT) ? 1.0 / 60 : t - lastT;
        if (dt <= 0) return;
        lastT = t;


        manageCutaways(mc, p, t);

        Subject subject;
        if (cutaway != null) { // filming a creature: it has no route, so no "ahead" point
            Vec3 ep = cutaway.getPosition(partial);
            subject = new Subject(new V3(ep.x, ep.y, ep.z), cutaway.getYRot(), null, java.util.List.of(), cutaway.isUnderWater(), biome, null, -1);
        } else {
            Vec3 pp = p.getPosition(partial);
            V3 ahead = null;
            WalkSession s = AutowalkClient.session();
            if (s != null) {
                double[] a = s.pointAhead(p, 28);
                if (a != null) ahead = new V3(a[0], a[1], a[2]);
                if (frames % 10 == 0) { // where the walker will be over the next seconds (a planted shot lasts 15-30 s)
                    java.util.List<V3> r = new java.util.ArrayList<>();
                    for (int n = 5; n <= 70; n += 5) { // about 15 s of walking, densely (between sparse samples the walker slipped behind trunks)
                        double[] q = s.pointAhead(p, n);
                        if (q != null) r.add(new V3(q[0], q[1], q[2]));
                    }
                    route = r;
                }
            }
            if (frames % 20 == 0) {
                var key = mc.level.getBiome(p.blockPosition()).unwrapKey();
                biome = dev.joost.autowalk.cinematic.BiomeKind.fromName(key.map(k -> k.location().getPath()).orElse(""));
            }
            if (frames++ % 20 == 0) { // creatures near the walker: planted cameras like to sit near them (daytime only)
                friendly = !mc.level.isDay() ? java.util.List.of() : mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(45),
                                e -> e != p && filmable(e)).stream()
                        .limit(8).map(e -> new V3(e.getX(), e.getY(), e.getZ())).toList();
            }
            subject = new Subject(new V3(pp.x, pp.y, pp.z), heading, ahead, friendly, p.isUnderWater(), biome, sunDir(mc.level), sunEvent(mc.level), route);
        }
        Pose next = director.update(t, dt, subject);
        pose = next;
        // the eye-level shot IS the player's own first-person view (rigid to the head, arm drawn, no HUD): vanilla renders it as is
        CameraType want = firstPerson() ? CameraType.FIRST_PERSON : CameraType.THIRD_PERSON_BACK;
        if (mc.options.getCameraType() != want) mc.options.setCameraType(want);
        if (next.cut()) {
            cutSinceLastCheck = true;
            say("cut -> " + next.shot());
        }
        stats.record(next, subject, dt);
    }

    /**
     * With target = nearby: every so often cut away to a creature that is close by (a planted camera, locked on to it
     * for a few seconds), then return to the player. Hostile mobs are skipped; the walker always gets most of the screen time.
     */
    private static java.util.List<V3> route = java.util.List.of();

    /** A creature the camera may film: alive, visible, friendly, and not on the "never film" list (Advanced > Animals to film). */
    static boolean filmable(LivingEntity e) {
        return e.isAlive() && !e.isInvisible() && !(e instanceof Enemy) && !(e instanceof ArmorStand)
                && !AutowalkConfig.ignoredMobs.contains(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
    }

    private static void manageCutaways(Minecraft mc, LocalPlayer p, double t) {
        if (AutowalkConfig.cinematicTarget != AutowalkConfig.CinematicTarget.NEARBY || walkEnded || !mc.level.isDay()) { // animals only by day
            if (cutaway != null) endCutaway();
            return;
        }
        if (Double.isNaN(nextCutaway)) nextCutaway = t + CUTAWAY_GAP * (0.5 + cutawayRng.nextDouble());
        if (cutaway != null) {
            if (t >= cutawayEnd || !cutaway.isAlive() || cutaway.distanceTo(p) > 48) endCutaway();
            return;
        }
        if (t < nextCutaway) return;
        nextCutaway = t + CUTAWAY_GAP * (0.7 + 0.6 * cutawayRng.nextDouble());
        var near = mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(30),
                e -> e != p && filmable(e) && e.distanceTo(p) > 4);
        if (near.isEmpty()) return;
        cutaway = near.get(cutawayRng.nextInt(near.size()));
        cutawayEnd = t + 4.5 + cutawayRng.nextDouble() * 3;
        ShotType[] planted = {ShotType.FIXED_SIDE, ShotType.FIXED_LOW, ShotType.FIXED_HIGH, ShotType.FIXED_AHEAD};
        director.requestCut(planted[cutawayRng.nextInt(planted.length)]);
        say("cutaway to " + cutaway.getName().getString());
    }

    private static void endCutaway() {
        cutaway = null;
        if (director != null) director.requestCut(null);
    }

    @SubscribeEvent
    static void onFov(ViewportEvent.ComputeFov event) {
        if (active && pose != null && !firstPerson()) event.setFOV(pose.fov());
    }

    @SubscribeEvent
    static void onHand(RenderHandEvent event) {
        if (active && !firstPerson()) event.setCanceled(true); // the first-person hand would float at the camera (the eye-level shot keeps it, as normal play does)
    }

    /** A film frame has no hotbar or crosshair; only chat (debug narration) stays. */
    @SubscribeEvent
    static void onGui(RenderGuiLayerEvent.Pre event) {
        if (!active) return;
        if (event.getName().equals(DevHud.ID)) return; // developer readout: in every shot
        if (firstPerson()) event.setCanceled(true); // the eye-level shot is a clean frame: the arm, but no crosshair, hotbar, chat or readouts
        else if (!event.getName().equals(VanillaGuiLayers.CHAT) && !event.getName().equals(EtaHud.ID)) event.setCanceled(true);
    }

    /** The eye-level shot: the whole GUI pass, so other mods' overlays drawn after the layers (Xaero's minimap) go too. */
    @SubscribeEvent
    static void onGuiPass(net.neoforged.neoforge.client.event.RenderGuiEvent.Pre event) {
        if (firstPerson() && !DevHud.shown()) event.setCanceled(true); // (developer readout on: the layers are hidden one by one instead)
    }

    /** Horizontal unit vector toward the sun while it is rising (east) or setting (west), else null. */
    private static V3 sunDir(net.minecraft.world.level.Level level) {
        if (!level.dimensionType().hasSkyLight() || level.dimensionType().hasFixedTime()) return null;
        long t = level.getDayTime() % 24000;
        if (t >= 23000 || t <= 1200) return new V3(1, 0, 0);
        if (t >= 11000 && t <= 13000) return new V3(-1, 0, 0);
        return null;
    }

    /** Numbers each sunrise and sunset so every one gets at most one sun shot. */
    private static int sunEvent(net.minecraft.world.level.Level level) {
        long dt = level.getDayTime(), t = dt % 24000, day = dt / 24000;
        if (t >= 23000) return (int) (2 * (day + 1));
        if (t <= 1200) return (int) (2 * day);
        if (t >= 11000 && t <= 13000) return (int) (2 * day + 1);
        return -1;
    }

    private static dev.joost.autowalk.cinematic.BiomeKind biome = dev.joost.autowalk.cinematic.BiomeKind.OTHER;

    /** A film frame has no block selection box. */
    @SubscribeEvent
    static void onBlockHighlight(net.neoforged.neoforge.client.event.RenderHighlightEvent.Block event) {
        if (active) event.setCanceled(true);
    }

    /**
     * The blue water tint, fire and in-wall overlays belong to the PLAYER's eyes, not the camera: with the camera on land and the
     * walker swimming, the lens would still be tinted. Keep the water tint only when the camera itself is under water.
     */
    @SubscribeEvent
    static void onScreenOverlay(net.neoforged.neoforge.client.event.RenderBlockScreenEffectEvent event) {
        if (!active) return;
        boolean cameraInWater = Minecraft.getInstance().gameRenderer.getMainCamera().getFluidInCamera() != net.minecraft.world.level.material.FogType.NONE;
        if (event.getOverlayType() != net.neoforged.neoforge.client.event.RenderBlockScreenEffectEvent.OverlayType.WATER || !cameraInWater) {
            event.setCanceled(true);
        }
    }

    /** The through-the-eyes shot is on screen. */
    public static boolean firstPerson() {
        return active && pose != null && pose.shot() == dev.joost.autowalk.cinematic.ShotType.HEAD_CAM;
    }

    /** In the eye-level shot the player's own head would fill the lens, so the model is not drawn (vanilla first person draws only the arm). */
    @SubscribeEvent
    static void onPlayerRender(net.neoforged.neoforge.client.event.RenderPlayerEvent.Pre event) {
        if (firstPerson() && event.getEntity() == Minecraft.getInstance().player) event.setCanceled(true);
    }

    @SubscribeEvent
    static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        active = false;
        pose = null;
    }
}
