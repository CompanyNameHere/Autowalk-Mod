package dev.joost.autowalk.clienttest;

import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.client.AutowalkClient;
import dev.joost.autowalk.core.MemoryView;
import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.core.Pos;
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
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Layer 4 (opt-in, slow): the real client on a real generated overworld (fixed seed). From the world spawn it walks
 * {@code -Dautowalk.distance} (default 1000) blocks along several compass routes to an any-height goal, passing whatever
 * the generator throws in the way: trees, rivers, ravines, cliffs, caves. Pass = arrived and zero health lost.
 * Enable with -Dautowalk.worldtest=true (see the clientWorldTest run); writes build/verify/world.jsonl.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT)
public final class ClientWorldTest {
    static final String LAYER = "world";
    static final boolean ENABLED = Boolean.getBoolean("autowalk.worldtest");
    static final long SEED = Long.getLong("autowalk.seed", 20261016L);
    static final int DISTANCE = Integer.getInteger("autowalk.distance", 1000);
    /** Mean frames per second over the walk (sampled once a second) for the [autowalk-perf] line. */
    private static long fpsSum, fpsSamples;
    private static float lastAimYaw = Float.NaN, lastAimPitch;
    private static int aimMoves, aimOffGrid;
    private static double aimPeak, aimAccelPeak, aimLastDy;
    static final int TIMEOUT = Integer.getInteger("autowalk.timeout", 12000);
    // name, dx, dz (unit vectors)
    static final String[] ROUTES = {"east", "south", "west", "north"};
    static final int[][] DIRS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private enum Phase { BOOT, CREATING, SETUP, SETTLE, WALKING, DONE }

    private static Phase phase = Phase.BOOT;
    private static int route = Integer.getInteger("autowalk.route", 0); // 0 east, 1 south, 2 west, 3 north
    private static int routeCount = Integer.getInteger("autowalk.routes", 2);
    private static int phaseTicks, walkTicks, failures, waitTicks;
    private static double damage, lastPlanMs;
    private static float lastHealth;
    private static BlockPos spawn = BlockPos.ZERO;
    private static List<String> trace;
    private static List<String> events = List.of();
    private static final List<String> damageNotes = new ArrayList<>();
    private static dev.joost.autowalk.core.Cell lastFeetCell;
    private static final java.util.List<double[]> etaSamples = new java.util.ArrayList<>(); // {tick, etaSeconds, remainingBlocks}
    private static final java.util.List<double[]> etaParts = new java.util.ArrayList<>(); // {speed-only, planner}
    private static int shotDueAt = -1;
    /** -Dautowalk.boatroute=true: one route across real water, hungry, with a boat (TravelChecks), near -Dautowalk.boat.from=x,z. */
    static final boolean BOAT = Boolean.getBoolean("autowalk.boatroute");
    /**
     * -Dautowalk.wild=true: the real thing. Normal difficulty with natural mob spawning, a kit like a player would pack (iron armor and
     * sword, food, boats, a bed) and a long walk. {@code -Dautowalk.wild.night=true} holds midnight; {@code -Dautowalk.wild.cycle=true}
     * lets the days pass (auto-bed on). Pass = arrived and alive (damage is reported, not failed).
     */
    static final boolean WILD = Boolean.getBoolean("autowalk.wild");
    static final boolean WILD_NIGHT = Boolean.getBoolean("autowalk.wild.night");
    static final boolean WILD_CYCLE = Boolean.getBoolean("autowalk.wild.cycle");
    /** -Dautowalk.wild.timed=true: walk until the timeout (ticks) and pass only if still alive with ZERO damage and real progress. */
    static final boolean WILD_TIMED = Boolean.getBoolean("autowalk.wild.timed");
    /** -Dautowalk.wild.land=true: of the four compass directions take the one with the least water along the first 1500 blocks. */
    static final boolean WILD_LAND = Boolean.getBoolean("autowalk.wild.land");
    private static int wildDir = -1;
    /** Timed runs end this many ticks (30 s) after the first damage, so a failing setup is analysed fast; or when the walker stands still this long. */
    private static final int AFTER_DAMAGE_TICKS = Integer.getInteger("autowalk.wild.afterdamage", 600), STUCK_TICKS = 600;
    private static int firstDamageTick = -1, stuckSince, undergroundTicks, groundTicks;
    private static double stuckX = Double.NaN, stuckZ;
    private static BlockPos walkStart = BlockPos.ZERO;
    /** "Take paths" measurement: ticks on the ground, and of those on a road / other crafted floor; the same within 80 blocks of the start
     * (a village); every column stood on (for the map). */
    private static int floorTicks, roadTicks, craftedTicks, nearTicks, nearRoadTicks;
    private static final java.util.Set<Long> stoodOn = new java.util.HashSet<>();
    private static volatile BlockPos boatGoal;
    private static volatile String boatNote = "";
    private static TravelChecks travel;
    private static int shotCount;

    private ClientWorldTest() {}

    @SubscribeEvent
    static void onTick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            switch (phase) {
                case BOOT -> {
                    if (mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
                        VerifyReport.reset(LAYER);
                        LevelSettings settings = new LevelSettings("autowalk-world", GameType.SURVIVAL, false,
                                Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
                        mc.createWorldOpenFlows().createFreshLevel("autowalk-world", settings, new WorldOptions(SEED, true, false),
                                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.NORMAL)
                                        .value().createWorldDimensions(), new TitleScreen());
                        phase = Phase.CREATING;
                    }
                    if (++waitTicks > 20 * 120) die("never reached title screen");
                }
                case CREATING -> {
                    if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null) {
                        mc.options.setCameraType(net.minecraft.client.CameraType.valueOf(System.getProperty("autowalk.camera", "FIRST_PERSON")));
                        AutowalkClient.setFollowView(Boolean.parseBoolean(System.getProperty("autowalk.follow", "true")));
                        phase = Phase.SETUP;
                        phaseTicks = 0;
                    }
                    if (++waitTicks > 20 * 400) die("world did not load");
                }
                case SETUP -> {
                    if (++phaseTicks < 100) return; // spawn chunks
                    if (route >= (BOAT ? 1 : routeCount)) {
                        finish();
                        return;
                    }
                    if (BOAT) setupBoatRoute(mc);
                    else teleportToSpawn(mc);
                    phase = Phase.SETTLE;
                    phaseTicks = 0;
                }
                case SETTLE -> {
                    if (++phaseTicks < 60) return;
                    if (BOAT && boatGoal == null) {
                        if (phaseTicks > 20 * 600) die("no water crossing found: " + boatNote);
                        return;
                    }
                    var p = mc.player;
                    if (!(p.onGround() && Math.abs(p.getX() - (spawn.getX() + 0.5)) < 3 && Math.abs(p.getZ() - (spawn.getZ() + 0.5)) < 3)) {
                        if (phaseTicks > 1200) die(String.format(Locale.ROOT, "player never settled at spawn %s: at %.2f,%.2f,%.2f ground=%b water=%b", spawn, p.getX(), p.getY(), p.getZ(), p.onGround(), p.isInWater()));
                        return;
                    }
                    // a start far from spawn (biome / start options): wait until the client has the terrain around it (4 chunks each way)
                    int cx = p.getBlockX() >> 4, cz = p.getBlockZ() >> 4;
                    for (int dx = -4; dx <= 4; dx++)
                        for (int dz = -4; dz <= 4; dz++)
                            if (!mc.level.getChunkSource().hasChunk(cx + dx, cz + dz)) {
                                if (phaseTicks > 2400) die("terrain around the start never loaded");
                                return;
                            }
                    begin(mc);
                    phase = Phase.WALKING;
                }
                case WALKING -> walk(mc);
                case DONE -> { }
            }
        } catch (Throwable t) {
            t.printStackTrace();
            die("exception: " + t);
        }
    }

    private static void teleportToSpawn(Minecraft mc) {
        MinecraftServer server = mc.getSingleplayerServer();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            server.tickRateManager().setTickRate(Float.parseFloat(System.getProperty("autowalk.tickRate", "40")));
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(WILD && WILD_CYCLE, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(WILD && WILD_CYCLE, server);
            server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(WILD, server);
            if (WILD) server.setDifficulty(Difficulty.NORMAL, true);
            level.setDayTime(WILD ? (WILD_NIGHT ? 18000 : 0) : 6000);
            BlockPos sp = level.getSharedSpawnPos();
            level.getChunk(sp.getX() >> 4, sp.getZ() >> 4);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sp.getX(), sp.getZ());
            String start = System.getProperty("autowalk.wild.start", ""); // "x,z": begin exactly there (reproducing a stuck spot)
            if (WILD && !start.isBlank()) {
                String[] xz = start.split(",");
                int sx = Integer.parseInt(xz[0].trim()), sz = Integer.parseInt(xz[1].trim());
                level.getChunk(sx >> 4, sz >> 4);
                spawn = new BlockPos(sx, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz), sz);
                boolean onTop = xz.length > 2 && xz[2].trim().equals("top"); // "x,z,top": stand on whatever is highest (a bamboo stalk, a tree)
                for (int yy = spawn.getY() + 20; yy > level.getMinBuildHeight() && !onTop; yy--) { // first standable spot from the top, bamboo and all
                    BlockPos b = new BlockPos(sx, yy - 1, sz);
                    if (level.getBlockState(b).isFaceSturdy(level, b, net.minecraft.core.Direction.UP) && !level.getBlockState(b).is(net.minecraft.tags.BlockTags.LEAVES)) {
                        spawn = new BlockPos(sx, yy, sz);
                        break;
                    }
                }
            } else {
                spawn = WILD ? groundPos(level, sp.getX(), sp.getZ()) : new BlockPos(sp.getX(), y, sp.getZ());
            }
            // -Dautowalk.biome=forest: start in the nearest biome whose id contains that word (filming the cinematic camera per biome)
            String want = System.getProperty("autowalk.biome", "");
            if (!want.isBlank()) {
                var found = level.findClosestBiome3d(h -> h.unwrapKey().map(k -> k.location().getPath().contains(want)).orElse(false),
                        spawn, 6400, 32, 64);
                if (found != null) {
                    var bp = found.getFirst();
                    spawn = groundPos(level, bp.getX(), bp.getZ());
                    System.out.println("[autowalk-world] biome " + want + " found at " + spawn + " (" + found.getSecond().unwrapKey().map(k -> k.location().getPath()).orElse("?") + ")");
                } else System.out.println("[autowalk-world] biome " + want + " not found near spawn");
            }
            // -Dautowalk.structure=village: start at the nearest structure of that tag (villages: paths, fences, farmland, beds...)
            String struct = System.getProperty("autowalk.structure", "");
            if (!struct.isBlank()) {
                var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.STRUCTURE, net.minecraft.resources.ResourceLocation.withDefaultNamespace(struct));
                BlockPos at = level.findNearestMapStructure(tag, spawn, 100, false);
                if (at != null) {
                    spawn = groundPos(level, at.getX(), at.getZ());
                    System.out.println("[autowalk-world] structure " + struct + " found at " + spawn);
                } else System.out.println("[autowalk-world] structure " + struct + " not found near spawn");
            }
            y = spawn.getY();
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            player.teleportTo(level, spawn.getX() + 0.5, y, spawn.getZ() + 0.5, 0f, 0f);
            player.setDeltaMovement(0, 0, 0);
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            if (WILD) wildKit(player);
        });
    }

    /**
     * Real ground near (x, z): the nearest column where, within 25 blocks of the top, a full solid block that is not leaves or bamboo has two
     * free blocks above it and no water. (The plain heightmap can sit on top of a bamboo stalk or a tree: the walker then falls, and the
     * fall counts as damage; a bamboo column itself cannot be stood in.)
     */
    private static BlockPos groundPos(ServerLevel level, int x0, int z0) {
        for (int r = 0; r <= 10; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = x0 + dx, z = z0 + dz;
                    level.getChunk(x >> 4, z >> 4);
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                    for (int y = top; y > top - 25; y--) {
                        BlockPos below = new BlockPos(x, y - 1, z);
                        var st = level.getBlockState(below);
                        if (st.isFaceSturdy(level, below, net.minecraft.core.Direction.UP) && !st.is(net.minecraft.tags.BlockTags.LEAVES)
                                && !st.is(net.minecraft.world.level.block.Blocks.BAMBOO) && level.getFluidState(below).isEmpty()
                                && level.getBlockState(below.above()).getCollisionShape(level, below.above()).isEmpty() && level.getFluidState(below.above()).isEmpty()
                                && level.getBlockState(below.above(2)).getCollisionShape(level, below.above(2)).isEmpty()) {
                            return new BlockPos(x, y, z);
                        }
                    }
                }
            }
        }
        return new BlockPos(x0, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0, z0), z0);
    }

    /** What a player would pack for a long trip: iron armor (worn by auto-armor), a sword, lots of food, boats, a bed. */
    private static void wildKit(ServerPlayer sp) {
        var inv = sp.getInventory();
        inv.clearContent();
        inv.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
        if ("lite".equals(System.getProperty("autowalk.wild.kit"))) { // -Dautowalk.wild.kit=lite: a light pack, no armor/bed/apples/pickaxe
            inv.offhand.set(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
            inv.setItem(18, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD, 5));
            inv.setItem(27, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
            inv.selected = 0;
            return;
        }
        if (!"1".equals(System.getenv("AUTOWALK_NOARMOR"))) { // (invisibility only works without armor: mobs see the armor)
            inv.setItem(9, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_HELMET));
            inv.setItem(10, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_CHESTPLATE));
            inv.setItem(11, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_LEGGINGS));
            inv.setItem(12, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_BOOTS));
        }
        String fx = System.getenv().getOrDefault("AUTOWALK_EFFECT", ""); // experiment: "invis", "speed" or "invis+speed" for the whole walk
        if (fx.contains("invis")) sp.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.INVISIBILITY, 20 * 60 * 15, 0, false, false));
        if (fx.contains("speed")) sp.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 20 * 60 * 15, 1, false, false));
        inv.setItem(18, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COOKED_BEEF, 64));
        inv.setItem(19, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COOKED_BEEF, 64));
        inv.setItem(20, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD, 64));
        inv.setItem(21, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COOKED_PORKCHOP, 64));
        inv.setItem(27, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(28, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(29, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(30, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(31, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(32, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_BOAT, 1));
        inv.setItem(33, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RED_BED, 1));
        if (!WILD_TIMED) inv.setItem(22, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOLDEN_APPLE, 16)); // (damage-free tests get none: cleaner data)
        inv.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 64)); // to build with, if it ever has to dig out
        inv.setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_PICKAXE));
        inv.selected = 0;
    }

    /** A few friendly animals scattered along the route, so the cinematic camera has something to sit near. */
    private static void spawnAnimals(Minecraft mc, int dx, int dz) {
        MinecraftServer server = mc.getSingleplayerServer();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            var kinds = java.util.List.of(net.minecraft.world.entity.EntityType.SHEEP, net.minecraft.world.entity.EntityType.COW,
                    net.minecraft.world.entity.EntityType.PIG, net.minecraft.world.entity.EntityType.SHEEP, net.minecraft.world.entity.EntityType.COW,
                    net.minecraft.world.entity.EntityType.PIG, net.minecraft.world.entity.EntityType.CHICKEN);
            for (int i = 0; i < kinds.size(); i++) {
                int along = 22 + i * 17, lateral = (i % 2 == 0 ? 1 : -1) * (5 + (i * 3) % 7);
                int x = spawn.getX() + dx * along + dz * lateral, z = spawn.getZ() + dz * along - dx * lateral;
                level.getChunk(x >> 4, z >> 4);
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                var e = kinds.get(i).spawn(level, new BlockPos(x, y, z), net.minecraft.world.entity.MobSpawnType.COMMAND);
                if (e instanceof net.minecraft.world.entity.Mob mob) mob.setPersistenceRequired();
            }
        });
    }

    /**
     * Server thread: from the given point, look along 16 compass directions for the nearest stretch of water 100-450 blocks long
     * (water at the surface), start on land 6 blocks before it, and aim 25 blocks past the far shore.
     */
    private static void setupBoatRoute(Minecraft mc) {
        MinecraftServer server = mc.getSingleplayerServer();
        boatGoal = null;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            server.setDifficulty(Difficulty.EASY, true); // peaceful refills hunger by itself
            // Real speed: a fast server heals the boat between the client's punches (it breaks only above 40 damage, -1 per tick).
            server.tickRateManager().setTickRate(Float.parseFloat(System.getProperty("autowalk.tickRate", "20")));
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            level.setDayTime(6000);
            String[] from = System.getProperty("autowalk.boat.from", "51,1621").split(",");
            int cx = Integer.parseInt(from[0].trim()), cz = Integer.parseInt(from[1].trim());
            int bestEntry = Integer.MAX_VALUE;
            double[] best = null;
            for (int k = 0; k < 16; k++) {
                double a = Math.toRadians(k * 22.5), dx = Math.cos(a), dz = Math.sin(a);
                int runStart = -1;
                for (int d = 0; d <= 700; d += 2) {
                    int x = (int) Math.floor(cx + dx * d), z = (int) Math.floor(cz + dz * d);
                    level.getChunk(x >> 4, z >> 4);
                    int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    boolean wet = level.getFluidState(new BlockPos(x, top - 1, z)).is(net.minecraft.tags.FluidTags.WATER);
                    if (wet && runStart < 0) runStart = d;
                    if (!wet && runStart >= 0) {
                        int len = d - runStart;
                        if (len >= 100 && len <= 450 && runStart >= 8 && runStart < bestEntry) {
                            bestEntry = runStart;
                            best = new double[] {dx, dz, runStart, d};
                        }
                        runStart = -1;
                        if (len >= 100) break;
                    }
                    if (d > bestEntry) break;
                }
            }
            if (best == null) {
                boatNote = "nothing 100-450 blocks long within 700 blocks of " + cx + "," + cz;
                return;
            }
            int sx = (int) Math.floor(cx + best[0] * (best[2] - 6)), sz = (int) Math.floor(cz + best[1] * (best[2] - 6));
            int gx = (int) Math.floor(cx + best[0] * (best[3] + 25)), gz = (int) Math.floor(cz + best[1] * (best[3] + 25));
            level.getChunk(sx >> 4, sz >> 4);
            int sy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
            spawn = new BlockPos(sx, sy, sz);
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            player.teleportTo(level, sx + 0.5, sy, sz + 0.5, 0f, 0f);
            player.setDeltaMovement(0, 0, 0);
            TravelChecks.kit(player, 8);
            boatNote = String.format(Locale.ROOT, "water from %d to %d blocks out (%d long); start %d,%d,%d, goal %d,%d",
                    (int) best[2], (int) best[3], (int) (best[3] - best[2]), sx, sy, sz, gx, gz);
            System.out.println("[autowalk-world] boat route: " + boatNote);
            boatGoal = new BlockPos(gx, 0, gz);
        });
    }

    /** Server thread scan: count water on the surface every 16 blocks along each compass direction; the driest wins. */
    private static int driestDirection(Minecraft mc) {
        MinecraftServer server = mc.getSingleplayerServer();
        return server.submit(() -> {
            ServerLevel level = server.overworld();
            int best = 0, bestWet = Integer.MAX_VALUE;
            for (int k = 0; k < 4; k++) {
                int wet = 0;
                for (int d = 16; d <= 1500; d += 16) {
                    int x = spawn.getX() + DIRS[k][0] * d, z = spawn.getZ() + DIRS[k][1] * d;
                    level.getChunk(x >> 4, z >> 4);
                    int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    if (level.getFluidState(new BlockPos(x, top - 1, z)).is(net.minecraft.tags.FluidTags.WATER)) wet++;
                }
                System.out.println("[autowalk-world] " + ROUTES[k] + ": " + wet + " wet samples of 93");
                if (wet < bestWet) {
                    bestWet = wet;
                    best = k;
                }
            }
            return best;
        }).join();
    }

    private static void begin(Minecraft mc) {
        if (BOAT) {
            walkTicks = 0;
            damage = 0;
            lastHealth = mc.player.getHealth();
            trace = new ArrayList<>();
            mc.player.getInventory().selected = 0;
            phaseTicks = 0;
            travel = new TravelChecks("overworld_seed" + SEED);
            travel.screenshot = "boat_overworld.png";
            AutowalkClient.start(Pos.anyY(boatGoal.getX(), boatGoal.getZ()), 1);
            return;
        }
        walkTicks = 0;
        damage = 0;
        lastHealth = mc.player.getHealth();
        trace = new ArrayList<>();
        trace.add("tick,x,y,z,onGround,health,status");
        firstDamageTick = -1;
        undergroundTicks = groundTicks = 0;
        floorTicks = roadTicks = craftedTicks = nearTicks = nearRoadTicks = 0;
        stoodOn.clear();
        stuckX = Double.NaN;
        if (WILD) {
            dev.joost.autowalk.client.AutowalkConfig.autoBed = WILD_CYCLE;
            dev.joost.autowalk.client.AutowalkConfig.autoBoat = true;
            dev.joost.autowalk.client.AutowalkConfig.autoBoatMin = 20; // sail even short stretches: swimming is slow and drowned with tridents are deadly
            dev.joost.autowalk.client.AutowalkConfig.autoEat = true;
            dev.joost.autowalk.client.AutowalkConfig.hunt = WILD && !"0".equals(System.getenv("AUTOWALK_HUNT")); // the survival runs hunt (opt-in for players)
            dev.joost.autowalk.client.AutowalkConfig.avoidMonsters = Boolean.parseBoolean(System.getProperty("autowalk.avoid", "true")) && !"0".equals(System.getenv("AUTOWALK_AVOID"));
            if ("0".equals(System.getenv("AUTOWALK_FIGHT"))) dev.joost.autowalk.client.AutowalkConfig.fightBack = false;
            dev.joost.autowalk.client.AutowalkConfig.autoArmor = !"1".equals(System.getenv("AUTOWALK_NOARMOR"));
            dev.joost.autowalk.client.AutowalkConfig.autoEatAt = 17; // keep the bar above 17 so health regenerates between hits
        }
        if (WILD && WILD_LAND) wildDir = driestDirection(mc);
        walkStart = mc.player.blockPosition();
        int[] d = DIRS[wildDir >= 0 ? wildDir : route];
        if ((dev.joost.autowalk.client.AutowalkConfig.cinematic && Boolean.parseBoolean(System.getProperty("autowalk.cinematic.animals", "true"))) || "1".equals(System.getenv("AUTOWALK_ANIMALS"))) spawnAnimals(mc, d[0], d[1]); // AUTOWALK_ANIMALS=1: also for hunting tests
        if (!System.getProperty("autowalk.structure", "").isBlank()) captureRoads(mc);
        AutowalkClient.start(Pos.anyY(spawn.getX() + d[0] * DISTANCE, spawn.getZ() + d[1] * DISTANCE), 1);
        dev.joost.autowalk.core.PerfMeter.reset();
        fpsSum = 0;
        fpsSamples = 0;
        System.out.println("[autowalk-world] route " + ROUTES[wildDir >= 0 ? wildDir : route] + " from " + spawn + " seed " + SEED);
    }

    private static void walk(Minecraft mc) {
        WalkSession nav = AutowalkClient.session();
        var p = mc.player;
        if (nav == null) {
            record(mc, "CANCELLED", "navigator cancelled", 0);
            return;
        }
        walkTicks++;
        if (!dev.joost.autowalk.client.CinematicCamera.active()) { // how the view moves: like a mouse? (multiples of the sensitivity step)
            double step = dev.joost.autowalk.core.MouseHand.degreesPerCount(mc.options.sensitivity().get());
            float yr = mc.player.getYRot(), xr = mc.player.getXRot();
            if (!Float.isNaN(lastAimYaw)) {
                double dy = yr - lastAimYaw, dx = xr - lastAimPitch;
                if (Math.abs(dy) > 1e-4 || Math.abs(dx) > 1e-4) {
                    aimMoves++;
                    double ry = dy / step, rx = dx / step;
                    if (Math.abs(ry - Math.round(ry)) > 0.02 || Math.abs(rx - Math.round(rx)) > 0.02) aimOffGrid++;
                    aimPeak = Math.max(aimPeak, Math.abs(dy));
                    aimAccelPeak = Math.max(aimAccelPeak, Math.abs(dy - aimLastDy));
                }
                aimLastDy = dy;
            }
            lastAimYaw = yr;
            lastAimPitch = xr;
        }
        if (walkTicks % 20 == 0) {
            fpsSum += mc.getFps();
            fpsSamples++;
        }
        if (walkTicks % 6000 == 0) System.out.println("[autowalk-perf] t=" + walkTicks + " fps " + (fpsSamples == 0 ? 0 : fpsSum / fpsSamples) + " | " + dev.joost.autowalk.core.PerfMeter.summary());
        if (BOAT) {
            travel.tick(mc);
            boolean over = (nav.state() != WalkSession.State.RUNNING && !AutowalkClient.boating()) || walkTicks >= TIMEOUT || p.isDeadOrDying();
            if (!over) return;
            if (nav.state() != WalkSession.State.RUNNING && ++phaseTicks < 40) return; // let the inventory settle
            String state = nav.state().name();
            String detail = nav.detail();
            events = new ArrayList<>(nav.events());
            AutowalkClient.stop();
            boolean arrived = state.equals("ARRIVED") && Math.hypot(p.getX() - boatGoal.getX(), p.getZ() - boatGoal.getZ()) < 10;
            failures += travel.report(mc, LAYER, arrived, "state " + state + " " + detail
                    + String.format(Locale.ROOT, " at %.0f,%.0f (goal %d,%d); %s", p.getX(), p.getZ(), boatGoal.getX(), boatGoal.getZ(), boatNote));
            if (!arrived) dumpMap(mc);
            VerifyReport.trace(LAYER, "overworld_seed" + SEED + ".events", events);
            route++;
            phase = Phase.SETUP;
            phaseTicks = 0;
            return;
        }
        if (Boolean.getBoolean("autowalk.hudshot") && (walkTicks == 160 || walkTicks == 420)) { // check the HUD on a real frame
            net.minecraft.client.Screenshot.grab(VerifyReport.dir().toFile(), "hud_t" + walkTicks + ".png", mc.getMainRenderTarget(), c -> { });
        }
        String cycle = System.getProperty("autowalk.cinematic.shots", ""); // e.g. OVER_SHOULDER,LEG_TRACK: force these, in turn, for tuning
        if (!cycle.isBlank() && dev.joost.autowalk.client.CinematicCamera.active() && walkTicks % 200 == 20) {
            String[] names = cycle.split(",");
            dev.joost.autowalk.client.CinematicCamera.cut(dev.joost.autowalk.cinematic.ShotType.valueOf(names[(walkTicks / 200) % names.length].trim()));
        }
        if (dev.joost.autowalk.client.CinematicCamera.active()) { // photograph each new shot once it has settled
            if (dev.joost.autowalk.client.CinematicCamera.consumeCut()) shotDueAt = walkTicks + 30;
            var pose = dev.joost.autowalk.client.CinematicCamera.pose();
            if (walkTicks == shotDueAt && pose != null) {
                String name = String.format(Locale.ROOT, "cin_%02d_%s_t%05d.png", shotCount++, pose.shot(), walkTicks);
                net.minecraft.client.Screenshot.grab(VerifyReport.dir().toFile(), name, mc.getMainRenderTarget(), c -> { });
            }
        }
        if (Boolean.parseBoolean(System.getProperty("autowalk.wobble", "false"))) { // camera independence: the view sweeps around while we walk
            float v = 33f + 80f * (float) Math.sin(walkTicks * 0.07);
            mc.player.setYRot(v);
            mc.player.setYHeadRot(v);
        }
        var feetCell = new dev.joost.autowalk.mc.McWorldView(mc.level).at(p.getBlockX(), p.getBlockY(), p.getBlockZ());
        var belowCell = new dev.joost.autowalk.mc.McWorldView(mc.level).at(p.getBlockX(), p.getBlockY() - 1, p.getBlockZ());
        if (feetCell != lastFeetCell && (feetCell == dev.joost.autowalk.core.Cell.WATER || feetCell == dev.joost.autowalk.core.Cell.HAZARD
                || feetCell == dev.joost.autowalk.core.Cell.CONTACT)) {
            String note = "ENTERED " + feetCell + " at " + String.format(Locale.ROOT, "%.1f,%.1f,%.1f", p.getX(), p.getY(), p.getZ())
                    + " below=" + belowCell + " path " + nav.pathAhead();
            System.out.println("[autowalk-world] " + note);
            damageNotes.add("t" + walkTicks + " " + note);
        }
        lastFeetCell = feetCell;
        float hp = p.getHealth();
        if (hp < lastHealth - 1e-3f) {
            damage += lastHealth - hp;
            if (firstDamageTick < 0) firstDamageTick = walkTicks;
            var src = p.getLastDamageSource();
            StringBuilder who = new StringBuilder();
            if (src != null && src.getEntity() != null) who.append(" by ").append(src.getEntity().getType().getDescriptionId().replace("entity.minecraft.", "")).append(String.format(Locale.ROOT, "@%.1f", src.getEntity().distanceTo(p)));
            for (var m : mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, p.getBoundingBox().inflate(24))) who.append(String.format(Locale.ROOT, " [%s %.0f]", m.getType().getDescriptionId().replace("entity.minecraft.", ""), m.distanceTo(p)));
            String what = (src == null ? "?" : src.type().msgId()) + who + " at " + String.format(Locale.ROOT, "%.1f,%.1f,%.1f", p.getX(), p.getY(), p.getZ())
                    + " fall=" + p.fallDistance + " block=" + mc.level.getBlockState(p.blockPosition()).getBlock().getName().getString()
                    + " below=" + mc.level.getBlockState(p.blockPosition().below()).getBlock().getName().getString();
            System.out.println("[autowalk-world] DAMAGE " + what);
            damageNotes.add("t" + walkTicks + " " + what);
        }
        lastHealth = hp;
        if (walkTicks % 10 == 0) {
            trace.add(String.format(Locale.ROOT, "%d,%.2f,%.2f,%.2f,%b,%.1f,%s", walkTicks, p.getX(), p.getY(), p.getZ(),
                    p.onGround(), hp, nav.state()));
        }
        if (walkTicks >= 250 && walkTicks < 262) {
            var c = nav.controls();
            System.out.printf(Locale.ROOT, "[autowalk-world] CTRL t=%d pos=%.2f,%.2f,%.2f yaw=%.0f ground=%b ctrl heading=%.0f move=%b jump=%b sprint=%b delta=%.2f,%.2f%n",
                    walkTicks, p.getX(), p.getY(), p.getZ(), p.getYRot(), p.onGround(), c.heading(), c.move(), c.jump(), c.sprint(),
                    p.getDeltaMovement().x, p.getDeltaMovement().z);
        }
        if (walkTicks == 250 || walkTicks == 600) { // diagnostics: what is around us?
            StringBuilder sb = new StringBuilder("[autowalk-world] AROUND " + p.blockPosition() + " path " + nav.pathAhead() + "\n");
            for (int dy = 2; dy >= -1; dy--) {
                sb.append("  y").append(dy >= 0 ? "+" : "").append(dy).append(": ");
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        sb.append(mc.level.getBlockState(p.blockPosition().offset(dx, dy, dz)).getBlock().getName().getString()).append(dx == 1 ? " | " : ", ");
                sb.append('\n');
            }
            System.out.print(sb);
        }
        if (walkTicks % 100 == 0 && !Double.isNaN(dev.joost.autowalk.client.AutowalkClient.etaSeconds())) {
            int[] dd = DIRS[route];
            double rem = Math.hypot(p.getX() - (spawn.getX() + dd[0] * DISTANCE + 0.5), p.getZ() - (spawn.getZ() + dd[1] * DISTANCE + 0.5));
            etaSamples.add(new double[] {walkTicks, dev.joost.autowalk.client.AutowalkClient.etaSeconds(), rem});
            etaParts.add(new double[] {dev.joost.autowalk.client.AutowalkClient.etaSpeedSeconds(), dev.joost.autowalk.client.AutowalkClient.etaPathSeconds()});
        }
        if (walkTicks % 500 == 0) {
            int food = 0, boats = 0;
            for (int i = 0; i < 36; i++) {
                var st = p.getInventory().getItem(i);
                if (st.getFoodProperties(p) != null) food += st.getCount();
                if (st.getItem() instanceof net.minecraft.world.item.BoatItem) boats += st.getCount();
            }
            System.out.printf(Locale.ROOT, "[autowalk-world] %s t=%d at %.0f,%.0f,%.0f hp=%.0f hunger=%d food=%d boats=%d armor=%d dmg=%.1f time=%d %s%n", ROUTES[route], walkTicks,
                    p.getX(), p.getY(), p.getZ(), hp, p.getFoodData().getFoodLevel(), food, boats, p.getArmorValue(), damage, mc.level.getDayTime() % 24000, nav.state());
        }
        if (p.onGround()) {
            BlockPos under = BlockPos.containing(p.getX(), p.getY() - 0.2, p.getZ());
            var kind = dev.joost.autowalk.core.RoadBlocks.classify(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(under).getBlock()).toString());
            boolean near = Math.hypot(p.getX() - walkStart.getX(), p.getZ() - walkStart.getZ()) <= 80;
            floorTicks++;
            if (kind == dev.joost.autowalk.core.RoadBlocks.Kind.ROAD) roadTicks++;
            if (kind == dev.joost.autowalk.core.RoadBlocks.Kind.CRAFTED) craftedTicks++;
            if (near) {
                nearTicks++;
                if (kind == dev.joost.autowalk.core.RoadBlocks.Kind.ROAD) nearRoadTicks++;
            }
            stoodOn.add(BlockPos.asLong(under.getX(), 0, under.getZ()));
        }
        boolean done = nav.state() != WalkSession.State.RUNNING;
        boolean timedOut = walkTicks >= TIMEOUT;
        if (WILD) { // how long are we underground (more than 4 blocks below the ground height)?
            int top = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getBlockX(), p.getBlockZ());
            groundTicks++;
            if (top - p.getBlockY() > 4) undergroundTicks++;
        }
        if (WILD_TIMED && !timedOut) { // quick verdicts: 30 s after the first damage, or standing still
            if (Double.isNaN(stuckX) || Math.hypot(p.getX() - stuckX, p.getZ() - stuckZ) > 3) {
                stuckX = p.getX();
                stuckZ = p.getZ();
                stuckSince = walkTicks;
            }
            boolean riding = AutowalkClient.boating() || p.isPassenger() || p.isSleeping();
            if (riding) stuckSince = walkTicks;
            if (firstDamageTick >= 0 && walkTicks - firstDamageTick >= AFTER_DAMAGE_TICKS) {
                finishEarly(mc, nav, "DAMAGED", "30 s after the first damage (at tick " + firstDamageTick + ")");
                return;
            }
            if (walkTicks - stuckSince >= STUCK_TICKS) {
                finishEarly(mc, nav, "STUCK", String.format(Locale.ROOT, "no movement for %d ticks at %.1f,%.1f,%.1f", STUCK_TICKS, p.getX(), p.getY(), p.getZ()));
                return;
            }
        }
        if (done || timedOut) {
            lastPlanMs = nav.maxPlanMillis();
            events = new ArrayList<>(nav.events());
            events.addAll(damageNotes);
            damageNotes.clear();
            int replans = nav.replans();
            String status = timedOut && !done && WILD_TIMED ? "TIMEOUT" : nav.state().name();
            String why = timedOut && !done ? "timeout" : nav.detail();
            AutowalkClient.stop();
            record(mc, status, why, replans);
        }
        if (p.isDeadOrDying()) {
            AutowalkClient.stop();
            record(mc, "DIED", "died", 0);
        }
    }

    private static void finishEarly(Minecraft mc, WalkSession nav, String status, String why) {
        events = new ArrayList<>(nav.events());
        events.addAll(damageNotes);
        damageNotes.clear();
        int replans = nav.replans();
        AutowalkClient.stop();
        System.out.println("[autowalk-world] EARLY END " + status + ": " + why);
        System.out.printf(Locale.ROOT, "[autowalk-world] UNDERGROUND %.1f%% of %d ticks%n", 100.0 * undergroundTicks / Math.max(1, groundTicks), groundTicks);
        record(mc, status, why, replans);
    }

    /** Top-down map of how the planner classifies the ground around us (at our feet level, +-1). */
    private static void dumpMap(Minecraft mc) {
        var p = mc.player;
        var view = new dev.joost.autowalk.mc.McWorldView(mc.level);
        int px = p.getBlockX(), py = p.getBlockY(), pz = p.getBlockZ();
        StringBuilder blocks = new StringBuilder("[autowalk-world] BLOCKS around " + p.position() + " (y layers py-1..py+2, x right, z down)\n");
        for (int dy = -1; dy <= 2; dy++) {
            blocks.append("y=").append(py + dy).append('\n');
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    String n = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(new net.minecraft.core.BlockPos(px + dx, py + dy, pz + dz)).getBlock()).getPath();
                    blocks.append(String.format("%-14s", n.length() > 13 ? n.substring(0, 13) : n));
                }
                blocks.append('\n');
            }
        }
        System.out.print(blocks);
        StringBuilder sb = new StringBuilder("[autowalk-world] MAP around " + p.blockPosition() + " (x right, z down; @ = us; legend . walk  ~ water  # lava  c contact  i ice  X wall  ^ step up  v drop  ? unknown)\n");
        for (int dz = -24; dz <= 24; dz++) {
            for (int dx = -40; dx <= 40; dx++) {
                int x = px + dx, z = pz + dz;
                char ch = '?';
                if (dx == 0 && dz == 0) ch = '@';
                else {
                    for (int y = py + 3; y >= py - 4; y--) { // topmost standable-ish surface in this column
                        var c = view.at(x, y, z);
                        var below = view.at(x, y - 1, z);
                        var head = view.at(x, y + 1, z);
                        if (c == dev.joost.autowalk.core.Cell.UNKNOWN) { ch = '?'; break; }
                        if (c == dev.joost.autowalk.core.Cell.WATER) { ch = '~'; break; }
                        if (c == dev.joost.autowalk.core.Cell.HAZARD) { ch = '#'; break; }
                        if (c == dev.joost.autowalk.core.Cell.CONTACT) { ch = 'c'; break; }
                        if (c == dev.joost.autowalk.core.Cell.AIR && head == dev.joost.autowalk.core.Cell.AIR
                                && (below == dev.joost.autowalk.core.Cell.SOLID || below == dev.joost.autowalk.core.Cell.SLIPPERY)) {
                            ch = below == dev.joost.autowalk.core.Cell.SLIPPERY ? 'i' : (y > py ? '^' : y < py ? 'v' : '.');
                            break;
                        }
                        ch = 'X';
                    }
                }
                sb.append(ch);
            }
            sb.append('\n');
        }
        System.out.print(sb);
    }

    /** How good was the ETA? Compare each sample with the time the walk actually still needed. */
    private static void reportEta() {
        double endSec = walkTicks / 20.0;
        List<String> rows = new ArrayList<>(List.of("tick,eta_s,actual_remaining_s,error_pct,remaining_blocks,speed_only_eta_s,planner_eta_s"));
        List<Double> errs = new ArrayList<>();
        for (double[] sm : etaSamples) {
            double actual = endSec - sm[0] / 20.0;
            if (actual < 15) continue; // the last seconds are rounding noise
            double err = 100 * (sm[1] - actual) / actual;
            errs.add(Math.abs(err));
            double[] parts = etaParts.get(etaSamples.indexOf(sm));
            rows.add(String.format(Locale.ROOT, "%.0f,%.0f,%.0f,%.0f,%.0f,%.0f,%.0f", sm[0], sm[1], actual, err, sm[2], parts[0], parts[1]));
        }
        java.util.Collections.sort(errs);
        String sum = errs.isEmpty() ? "no samples" : String.format(Locale.ROOT, "ETA vs reality over %d samples: median error %.0f%%, 90th percentile %.0f%%, worst %.0f%%",
                errs.size(), errs.get(errs.size() / 2), errs.get((int) (errs.size() * 0.9)), errs.get(errs.size() - 1));
        System.out.println("[autowalk-world] " + sum);
        rows.add("# " + sum);
        VerifyReport.trace(LAYER, "seed" + SEED + "_" + ROUTES[route] + ".eta", rows);
        etaSamples.clear();
        etaParts.clear();
    }

    private static void record(Minecraft mc, String status, String why, int replans) {
        var p = mc.player;
        if (!etaSamples.isEmpty() && status.equals("ARRIVED")) reportEta();
        if (!status.equals("ARRIVED")) dumpMap(mc);
        if (dev.joost.autowalk.client.CinematicCamera.stats() != null) {
            String summary = dev.joost.autowalk.client.CinematicCamera.stats().summary(dev.joost.autowalk.client.CinematicCamera.director().cuts());
            summary += "rejected spots: " + dev.joost.autowalk.client.CinematicCamera.director().rejections() + "\n";
            System.out.println("[autowalk-world] CINEMATIC\n" + summary);
            VerifyReport.trace(LAYER, "seed" + SEED + "_" + ROUTES[route] + ".cinematic", java.util.List.of(summary));
        }
        System.out.printf(Locale.ROOT, "[autowalk-world] UNDERGROUND %.1f%% of %d ticks%n", 100.0 * undergroundTicks / Math.max(1, groundTicks), groundTicks);
        System.out.printf(Locale.ROOT, "[autowalk-paths] takePaths=%b ticks=%d on road %.1f%% crafted %.1f%% of %d ground ticks; within 80 of start: road %.1f%% of %d%n",
                dev.joost.autowalk.client.AutowalkConfig.takePaths, walkTicks, 100.0 * roadTicks / Math.max(1, floorTicks), 100.0 * craftedTicks / Math.max(1, floorTicks), floorTicks,
                100.0 * nearRoadTicks / Math.max(1, nearTicks), nearTicks);
        if (!System.getProperty("autowalk.structure", "").isBlank()) roadMap(mc);
        System.out.printf(Locale.ROOT, "[autowalk-aim] view moved on %d ticks; off the mouse grid %d (%.1f%%); peak %.1f deg/tick (%.0f deg/s); peak change %.1f deg/tick^2%n",
                aimMoves, aimOffGrid, 100.0 * aimOffGrid / Math.max(1, aimMoves), aimPeak, aimPeak * 20, aimAccelPeak);
        System.out.println("[autowalk-jitter] " + dev.joost.autowalk.client.AutowalkClient.jitter.summary());
        dev.joost.autowalk.client.AutowalkClient.jitter.reset();
        System.out.println("[autowalk-perf] final t=" + walkTicks + " fps " + (fpsSamples == 0 ? 0 : fpsSum / fpsSamples) + " | " + dev.joost.autowalk.core.PerfMeter.summary());
        boolean moved = Math.hypot(p.getX() - walkStart.getX(), p.getZ() - walkStart.getZ()) >= 300;
        boolean pass = WILD_TIMED ? status.equals("TIMEOUT") && damage == 0 && moved && p.isAlive()
                : status.equals("ARRIVED") && (WILD || damage == 0) && p.isAlive();
        if (!pass) failures++;
        String reason = pass ? (WILD ? String.format(Locale.ROOT, "arrived; damage taken %.1f", damage) : "") : damage > 0 && status.equals("ARRIVED") ? "took damage" : why;
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, "seed" + SEED + "_" + ROUTES[route] + "_" + DISTANCE, pass, status,
                walkTicks, p.getX(), p.getY(), p.getZ(), 0, damage, replans, lastPlanMs, reason));
        VerifyReport.trace(LAYER, "seed" + SEED + "_" + ROUTES[route], trace);
        VerifyReport.trace(LAYER, "seed" + SEED + "_" + ROUTES[route] + ".events", events);
        route++;
        phase = Phase.SETUP;
        phaseTicks = 0;
    }

    /** Top-down map of the first 80 blocks of the walk: '=' road, '+' other crafted floor, '~' water, 'o' where the walker stood ('@' on a road).
     * The terrain is captured when the walk starts (the client unloads it once the walker is far away). */
    private static char[][] roadGrid;
    private static int roadGridX, roadGridZ;
    private static final int ROAD_R = 44;

    private static void captureRoads(Minecraft mc) {
        int[] d = DIRS[route];
        roadGridX = walkStart.getX() + d[0] * 40 - ROAD_R;
        roadGridZ = walkStart.getZ() + d[1] * 40 - ROAD_R;
        roadGrid = new char[2 * ROAD_R + 1][2 * ROAD_R + 1];
        for (int i = 0; i <= 2 * ROAD_R; i++) {
            for (int j = 0; j <= 2 * ROAD_R; j++) {
                int x = roadGridX + j, z = roadGridZ + i;
                // the client only gets the MOTION_BLOCKING heightmap (leaves count): scan down from there past leaves and plants
                var pos = new BlockPos.MutableBlockPos(x, mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1, z);
                var st = mc.level.getBlockState(pos);
                while (pos.getY() > mc.level.getMinBuildHeight() && (st.isAir() || st.is(net.minecraft.tags.BlockTags.LEAVES) || st.getCollisionShape(mc.level, pos).isEmpty() && st.getFluidState().isEmpty())) {
                    pos.move(0, -1, 0);
                    st = mc.level.getBlockState(pos);
                }
                var kind = dev.joost.autowalk.core.RoadBlocks.classify(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString());
                roadGrid[i][j] = kind == dev.joost.autowalk.core.RoadBlocks.Kind.ROAD ? '=' : kind == dev.joost.autowalk.core.RoadBlocks.Kind.CRAFTED ? '+'
                        : st.isAir() ? ' ' : st.getFluidState().isEmpty() ? '.' : '~';
            }
        }
    }

    private static void roadMap(Minecraft mc) {
        if (roadGrid == null) return;
        List<String> rows = new ArrayList<>();
        rows.add(String.format(Locale.ROOT, "# take paths %b, seed %d, %s from %s; x right, z down; = road, + crafted, ~ water, o walked, @ walked on road, S start",
                dev.joost.autowalk.client.AutowalkConfig.takePaths, SEED, ROUTES[route], walkStart));
        for (int i = 0; i < roadGrid.length; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < roadGrid[i].length; j++) {
                int x = roadGridX + j, z = roadGridZ + i;
                char c = roadGrid[i][j];
                if (stoodOn.contains(BlockPos.asLong(x, 0, z))) c = c == '=' ? '@' : 'o';
                if (x == walkStart.getX() && z == walkStart.getZ()) c = 'S';
                sb.append(c);
            }
            rows.add(sb.toString());
        }
        VerifyReport.trace(LAYER, "seed" + SEED + "_" + ROUTES[route] + ".roads", rows);
    }

    private static void finish() {
        phase = Phase.DONE;
        dumpProfile();
        Runtime.getRuntime().halt(failures == 0 ? 0 : 1);
    }

    private static void die(String why) {
        VerifyReport.append(LAYER, VerifyReport.json(LAYER, "_harness", false, "ERROR", 0, 0, 0, 0, 0, 0, 0, 0, why));
        System.err.println("[autowalk-world] FATAL: " + why);
        dumpProfile();
        Runtime.getRuntime().halt(2);
    }

    /** Runtime.halt skips JFR's dump-on-exit: write the -Pautowalk.jfr recording ourselves first. */
    private static void dumpProfile() {
        String path = System.getProperty("autowalk.jfr");
        if (path == null) return;
        try {
            for (var r : jdk.jfr.FlightRecorder.getFlightRecorder().getRecordings()) r.dump(java.nio.file.Path.of(path));
        } catch (Exception e) {
            System.out.println("[autowalk-world] could not write the profile: " + e);
        }
    }
}
