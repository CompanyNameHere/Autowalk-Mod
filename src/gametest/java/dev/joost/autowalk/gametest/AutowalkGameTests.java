package dev.joost.autowalk.gametest;

import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.core.BoundedView;
import dev.joost.autowalk.core.Controls;
import dev.joost.autowalk.core.LoadRadiusView;
import dev.joost.autowalk.core.MemoryView;
import dev.joost.autowalk.core.Navigator;
import dev.joost.autowalk.core.PlayerState;
import dev.joost.autowalk.core.Scenario;
import dev.joost.autowalk.core.Scenarios;
import dev.joost.autowalk.core.WorldView;
import dev.joost.autowalk.mc.McBlocks;
import dev.joost.autowalk.mc.McWorldView;
import dev.joost.autowalk.verify.VerifyReport;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/**
 * Layer 2: every catalogue scenario on a real server level with a real ServerPlayer under vanilla physics.
 * (The same Navigator code that runs on the client drives it; only the "apply controls" step differs.)
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class AutowalkGameTests {
    static final String LAYER = "gametest";
    private static boolean reporting;
    /**
     * Neighbouring test arenas can share a chunk. A test that finishes early must not un-force a chunk another test is still
     * walking on, so forced chunks are reference-counted.
     */
    private static final java.util.Map<Long, Integer> FORCED = new java.util.HashMap<>();

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    /** Chunks someone else (the GameTest framework, when it placed an arena) had already forced: never ours to un-force. */
    private static final java.util.Set<Long> NOT_OURS = new java.util.HashSet<>();

    private static synchronized void forceChunk(GameTestHelper h, int cx, int cz) {
        long k = key(cx, cz);
        if (FORCED.merge(k, 1, Integer::sum) == 1) {
            // The framework forces every chunk of an arena it places and only starts that test once they are all loaded. Un-forcing one of
            // those because a neighbour sharing it finished left a big arena (marathon, caves) waiting forever (1 run in 3 hung).
            if (h.getLevel().getForcedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(cx, cz))) NOT_OURS.add(k);
            else h.getLevel().setChunkForced(cx, cz, true);
        }
    }

    private static synchronized void releaseChunk(GameTestHelper h, int cx, int cz) {
        Integer n = FORCED.computeIfPresent(key(cx, cz), (k, v) -> v - 1);
        if (n != null && n <= 0) {
            FORCED.remove(key(cx, cz));
            if (!NOT_OURS.remove(key(cx, cz))) h.getLevel().setChunkForced(cx, cz, false);
        }
    }

    private static String template(Scenario s) {
        boolean small = s.sizeX() == 24 && s.sizeY() == 10 && s.sizeZ() == 24;
        return Autowalk.MOD_ID + ":" + (small ? "arena" : "arena_" + s.sizeX() + "x" + s.sizeY() + "x" + s.sizeZ());
    }

    @SubscribeEvent
    static void register(RegisterGameTestsEvent event) {
        event.register(AutowalkGameTests.class);
    }

    @GameTestGenerator
    public static Collection<TestFunction> scenarios() {
        List<TestFunction> out = new ArrayList<>();
        for (Scenario s : Scenarios.selected()) {
            out.add(new TestFunction("autowalk", s.name(), template(s), s.timeoutTicks() + 40, 0L, true, h -> run(h, s)));
        }
        return out;
    }

    private static void run(GameTestHelper h, Scenario s) {
        // Registration also runs in ordinary clients. Reset only when tests actually execute.
        if (!reporting) {
            VerifyReport.reset(LAYER);
            reporting = true;
        }
        // Keep the whole arena loaded; the planner's *view* of it is limited separately (LoadRadiusView).
        BlockPos o = h.absolutePos(BlockPos.ZERO);
        List<long[]> forced = new ArrayList<>();
        for (int cx = o.getX() >> 4; cx <= (o.getX() + s.sizeX()) >> 4; cx++)
            for (int cz = o.getZ() >> 4; cz <= (o.getZ() + s.sizeZ()) >> 4; cz++) {
                forceChunk(h, cx, cz);
                forced.add(new long[] {cx, cz});
            }

        // Materialise the scenario.
        for (Scenario.Fill f : s.fills()) {
            var b = McBlocks.state(f.cell());
            for (int x = f.x1(); x <= f.x2(); x++)
                for (int y = f.y1(); y <= f.y2(); y++)
                    for (int z = f.z1(); z <= f.z2(); z++)
                        h.getLevel().setBlock(h.absolutePos(new BlockPos(x, y, z)), b, McBlocks.PLACE_FLAGS);
        }

        BlockPos origin = h.absolutePos(BlockPos.ZERO);
        LoadRadiusView loaded = s.chunkRadius() > 0 ? new LoadRadiusView(new McWorldView(h.getLevel(), origin), s.chunkRadius()) : null;
        WorldView view = new BoundedView(new MemoryView(loaded != null ? loaded : new McWorldView(h.getLevel(), origin)),
                0, -s.below(), 0, s.sizeX() - 1, s.sizeY() - 1, s.sizeZ() - 1);
        Navigator nav = new Navigator(view, s.goal(), 1, Navigator.DEFAULT_MAX_NODES);

        @SuppressWarnings("removal")
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL); // real damage rules
        player.setHealth(player.getMaxHealth());
        player.teleportTo(h.getLevel(), origin.getX() + s.start().centerX(), origin.getY() + s.start().y(),
                origin.getZ() + s.start().centerZ(), 0f, 0f);

        List<String> trace = new ArrayList<>();
        trace.add("tick,x,y,z,onGround,yaw,fwd,jump,status,hp");
        int[] hazardTicks = {0};
        float[] lastHealth = {player.getMaxHealth()};
        double[] damage = {0};
        int[] tick = {0};
        boolean[] done = {false};

        h.onEachTick(() -> {
            if (done[0]) return;
            Vec3 p = player.position();
            // Local coordinates, same frame the scenario and Navigator use.
            PlayerState st = new PlayerState(p.x - origin.getX(), p.y - origin.getY(), p.z - origin.getZ(), player.onGround(), player.getYRot(), player.isInWater());
            if (loaded != null) loaded.center(st.x(), st.z());
            Controls c = nav.tick(st);
            float hp = player.getHealth();
            if (hp < lastHealth[0] - 1e-3f) damage[0] += lastHealth[0] - hp;
            lastHealth[0] = hp;

            // Camera independence: the view does something unrelated (a slow sweep), travel must not care.
            float viewYaw = 33f + 80f * (float) Math.sin(tick[0] * 0.07);
            player.setYRot(viewYaw);
            player.setYHeadRot(viewYaw);
            player.zza = c.forwardInput(viewYaw);
            player.xxa = c.leftInput(viewYaw);
            player.setJumping(c.jump());
            player.setSprinting(c.sprint());
            player.getFoodData().setFoodLevel(20); // auto-eating is a later feature; don't let starvation pollute damage results
            player.getFoodData().setSaturation(20f);
            Vec3 before = player.position();
            player.doTick(); // the mock player has no live connection, so nothing else ticks it
            // ServerPlayer leaves fall damage to the movement packet handler; do what that handler does.
            Vec3 after = player.position();
            player.doCheckFallDamage(after.x - before.x, after.y - before.y, after.z - before.z, player.onGround());

            trace.add(String.format(java.util.Locale.ROOT, "%d,%.3f,%.3f,%.3f,%b,%.1f,%b,%b,%s,%.1f",
                    tick[0], st.x(), st.y(), st.z(), st.onGround(), c.heading(), c.move(), c.jump(), nav.status(), player.getHealth()));
            if (view.at(st.feetBlock().x(), st.feetBlock().y(), st.feetBlock().z()) == dev.joost.autowalk.core.Cell.HAZARD) {
                hazardTicks[0]++;
            }
            tick[0]++;
            if (s.sizeX() > 500 && tick[0] % 500 == 0) {
                System.out.printf(java.util.Locale.ROOT, "[autowalk-gametest] %s t=%d at %.0f,%.1f,%.0f status=%s inWater=%b chunkLoaded=%b%n", s.name(), tick[0], st.x(), st.y(), st.z(), nav.status(), player.isInWater(), h.getLevel().hasChunkAt(player.blockPosition()));
            }

            boolean arrived = nav.status() == Navigator.Status.ARRIVED;
            boolean failed = nav.status() == Navigator.Status.FAILED;
            boolean timedOut = tick[0] >= s.timeoutTicks();
            if (!(arrived || failed || timedOut)) return;

            done[0] = true;
            boolean pass = hazardTicks[0] == 0 && damage[0] == 0 && (s.expectArrival() ? arrived : failed);
            String reason = pass ? "" : (hazardTicks[0] > 0 ? "stood in hazard" : damage[0] > 0 ? "took damage" : timedOut ? "timeout" : nav.failReason());
            VerifyReport.append(LAYER, VerifyReport.json(LAYER, s.name(), pass, nav.status().name(), tick[0],
                    st.x(), st.y(), st.z(), hazardTicks[0], damage[0], nav.replans(), nav.maxPlanMillis(), reason));
            for (long[] c2 : forced) releaseChunk(h, (int) c2[0], (int) c2[1]);
            VerifyReport.trace(LAYER, s.name(), trace);
            if (pass) h.succeed();
            else h.fail("scenario " + s.name() + ": " + reason + " (status=" + nav.status() + ", pos=" + st.feetBlock() + ")");
        });
    }
}
