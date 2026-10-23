package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The simulation planner taking over from the path-finder's route only where a jump beats walking it (course 3: pads joined by walkways
 * round every gap), and never across open ground; plus the coast to a standstill a takeover starts with.
 */
class MovePlannerShortcutTest {
    private static BodySim standing(double x, double y, double z, float yaw) {
        var b = new BodySim(x, y, z, yaw);
        b.onGround = true;
        b.vy = -0.0784;
        return b;
    }

    private static void pad(BodySimTest.TestWorld w, int x1, int z1, int x2, int z2, int y) {
        for (int x = x1; x <= x2; x++)
            for (int z = z1; z <= z2; z++) w.solid(x, y, z);
    }

    /**
     * Course 3's first section: a 5x5 start pad (top 65), a 5x5 pad 3 blocks on and a block lower (top 64), and the walkway round the gap
     * on the +z side (out 8, across, back in, stepping down on the way). The route the path-finder walks, {x, feet y, z}.
     */
    private static double[][] section(BodySimTest.TestWorld w) {
        pad(w, -4, -2, 0, 2, 64); // start, feet 65
        pad(w, 4, -2, 8, 2, 63); // the far pad, feet 64
        pad(w, -1, 3, 0, 10, 64); // walkway out
        for (int x = 1; x <= 3; x++) pad(w, x, 10, x, 11, x <= 1 ? 64 : 63); // across, a step down
        pad(w, 4, 3, 5, 10, 63); // walkway back
        List<double[]> r = new ArrayList<>();
        for (int z = 0; z <= 10; z++) r.add(new double[] {0.5, 65, z + 0.5});
        r.add(new double[] {1.5, 65, 10.5});
        r.add(new double[] {2.5, 64, 10.5});
        r.add(new double[] {3.5, 64, 10.5});
        for (int z = 10; z >= 0; z--) r.add(new double[] {4.5, 64, z + 0.5});
        for (int x = 5; x <= 8; x++) r.add(new double[] {x + 0.5, 64, 0.5});
        return r.toArray(double[][]::new);
    }

    @Test
    void jumpsTheGapTheRouteWalksRound() {
        var w = new BodySimTest.TestWorld(0);
        double[][] route = section(w);
        var from = standing(-1.5, 65, 0.5, -90); // facing +x, the gap 1.5 ahead
        List<Double> rt = new ArrayList<>();
        var ts = MovePlanner.shortcutTargets(w, from, route, 0.28, rt);
        assertFalse(ts.isEmpty(), "landings on the far pad, sooner by a jump than round the walkway");
        assertTrue(ts.stream().allMatch(t -> t.by() == 63), "nothing on the start pad's level: " + ts);
        assertTrue(ts.stream().anyMatch(t -> t.bx() >= 4 && t.bz() <= 2), "the far pad among them (not only the walkway back): " + ts);
        var sc = MovePlanner.shortcut(w, from, ts, rt, 3, 2_000_000_000L);
        assertNotNull(sc);
        assertTrue(sc.plan().target().bz() <= 2, "onto the far pad: " + sc);
        System.out.println("shortcut " + sc);
        assertTrue(sc.saved() >= MovePlanner.MIN_SAVED);
        assertEquals(63, sc.plan().target().by());
    }

    @Test
    void neverOnOpenGround() {
        var w = new BodySimTest.TestWorld(64); // flat ground, feet 65
        var from = standing(0.5, 65, 0.5, -90);
        List<double[]> r = new ArrayList<>();
        for (int x = 1; x <= 30; x++) r.add(new double[] {x + 0.5, 65, 0.5}); // straight on
        List<Double> rt = new ArrayList<>();
        assertTrue(MovePlanner.shortcutTargets(w, from, r.toArray(double[][]::new), 0.28, rt).isEmpty(), "a straight route: nothing to weigh");
        // a route that winds round a tree (2 blocks aside): still nothing a jump would win 20 ticks on
        r.clear();
        for (int x = 1; x <= 3; x++) r.add(new double[] {x + 0.5, 65, 0.5});
        for (int z = 1; z <= 2; z++) r.add(new double[] {3.5, 65, z + 0.5});
        for (int x = 4; x <= 6; x++) r.add(new double[] {x + 0.5, 65, 2.5});
        for (int z = 1; z >= 0; z--) r.add(new double[] {6.5, 65, z + 0.5});
        for (int x = 7; x <= 20; x++) r.add(new double[] {x + 0.5, 65, 0.5});
        w.solid(4, 65, 0).solid(4, 66, 0).solid(5, 65, 0).solid(5, 66, 0);
        rt.clear();
        var ts = MovePlanner.shortcutTargets(w, from, r.toArray(double[][]::new), 0.28, rt);
        var sc = ts.isEmpty() ? null : MovePlanner.shortcut(w, from, ts, rt, 3, 2_000_000_000L);
        assertNull(sc, "walking round a tree is as quick as anything");
    }

    @Test
    void walkingDistancesAndTheWalkFilter() {
        var w = new BodySimTest.TestWorld(0);
        section(w);
        var from = standing(-1.5, 65, 0.5, -90);
        var walk = MovePlanner.walkDistances(w, from, 12);
        Double nearSide = walk.get(MovePlanner.walkKey(0, 65, 0)); // a step away on the start pad
        assertNotNull(nearSide);
        assertTrue(nearSide <= 2, "" + nearSide);
        Double far = walk.get(MovePlanner.walkKey(4, 64, 0)); // the far pad's near edge: round the walkway
        assertNotNull(far, "reached round the walkway");
        assertTrue(far > 20, "the long way round: " + far);
        var ts = MovePlanner.targets(w, from, 7, 3, 1);
        var keep = MovePlanner.notWalkable(walk, from, ts, 6);
        assertTrue(keep.stream().noneMatch(t -> t.by() == 64 && t.bx() <= 0 && t.bz() <= 2), "nothing on the start pad");
        assertTrue(keep.stream().anyMatch(t -> t.bx() == 4 && t.by() == 63 && t.bz() <= 2), "the far pad's edge stays");
        // open ground: everything within reach is a short walk
        var flat = new BodySimTest.TestWorld(64);
        var f = standing(0.5, 65, 0.5, 0);
        assertTrue(MovePlanner.notWalkable(MovePlanner.walkDistances(flat, f, 9), f, MovePlanner.targets(flat, f, 7, 3, 1), 6).isEmpty());
    }

    /**
     * Course 3's second section from where the first jump lands (the west end of a 5x5 pad): the next pad is up a block across 3, 8 blocks on.
     * Only a run-up across the whole pad gets there (12 ticks of run do not), and it is beyond the usual 7-block landing reach.
     */
    @Test
    void runUpAcrossAWholePad() {
        var w = new BodySimTest.TestWorld(0);
        pad(w, 14, 8, 18, 12, 63); // the pad landed on, feet 64
        pad(w, 22, 8, 26, 12, 64); // up 1 across 3, feet 65
        var from = standing(15.5, 64, 10.5, -90);
        List<MovePlanner.Target> ts = MovePlanner.targets(w, from, 9, 4, 6).stream().filter(t -> t.bx() >= 22).toList();
        assertTrue(MovePlanner.targets(w, from, 7, 4, 6).stream().noneMatch(t -> t.bx() >= 23), "beyond the usual reach");
        assertNull(MovePlanner.plan(w, from, ts, false, 2_000_000_000L, 38.5, 10.5, 12), "12 ticks of run-up: short");
        long t0 = System.nanoTime();
        var p = MovePlanner.plan(w, from, ts, false, 2_000_000_000L, 38.5, 10.5, MovePlanner.LONG_RUN);
        System.out.println("long run-up " + p + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        assertNotNull(p);
        assertTrue(p.script().run() > 12);
    }

    /** A world with harmful blocks and water on top of the test world (the planner asks the world, as McShapes answers it in the game). */
    private static final class Hazards implements BodySim.World {
        final BodySimTest.TestWorld w;
        final java.util.Set<Long> harmful = new java.util.HashSet<>(), water = new java.util.HashSet<>();

        Hazards(BodySimTest.TestWorld w) {
            this.w = w;
        }

        public void boxes(int x, int y, int z, List<double[]> out) {
            w.boxes(x, y, z, out);
        }

        public boolean climbable(int x, int y, int z) {
            return false;
        }

        public boolean harmful(int x, int y, int z) {
            return harmful.contains(BodySimTest.TestWorld.key(x, y, z));
        }

        public boolean liquid(int x, int y, int z) {
            return water.contains(BodySimTest.TestWorld.key(x, y, z));
        }

        public boolean hurts(BodySim b) {
            for (int x = (int) Math.floor(b.x - 0.31); x <= (int) Math.floor(b.x + 0.31); x++)
                for (int z = (int) Math.floor(b.z - 0.31); z <= (int) Math.floor(b.z + 0.31); z++)
                    for (int y = (int) Math.floor(b.y - 0.01); y <= (int) Math.floor(b.y + 1.8); y++)
                        if (harmful(x, y, z)) return true;
            return false;
        }
    }

    /** The whole-block shortcuts' safety rules hold for the simulated ones too: no landing beside a bush, none across lava, none under water. */
    @Test
    void hazardsRuleALandingOut() {
        var base = new BodySimTest.TestWorld(0);
        var w = new Hazards(base);
        pad(base, -4, -2, 0, 2, 64);
        pad(base, 4, -2, 8, 2, 64);
        var from = standing(-0.5, 65, 0.5, -90);
        var far = new MovePlanner.Target(5, 64, 0, 65, 5.5, 0.5);
        assertTrue(MovePlanner.hazardFree(w, from, far), "clean");
        w.harmful.add(BodySimTest.TestWorld.key(6, 65, 1)); // a berry bush beside the landing, at the feet
        assertFalse(MovePlanner.hazardFree(w, from, far), "a bush within a block of the feet");
        w.harmful.clear();
        for (int x = 1; x <= 3; x++) w.harmful.add(BodySimTest.TestWorld.key(x, 60, 0)); // lava 4 below the gap, nothing above it
        assertFalse(MovePlanner.hazardFree(w, from, far), "lava under the flight line");
        base.solid(2, 62, 0); // a ledge over the lava where the line crosses: the scan stops at it
        base.solid(1, 62, 0);
        base.solid(3, 62, 0);
        assertTrue(MovePlanner.hazardFree(w, from, far), "lava under solid ground is no matter");
        // water over a landing: not a landing at all
        w.water.add(BodySimTest.TestWorld.key(5, 65, 0));
        assertTrue(MovePlanner.targets(w, from, 7, 3, 1).stream().noneMatch(t -> t.bx() == 5 && t.bz() == 0), "a block under water is no landing");
        // a slide that would end in a bush: no standstill there
        var flat = new BodySimTest.TestWorld(64);
        var hw = new Hazards(flat);
        var b = standing(0.5, 65, 0.5, -90);
        for (int i = 0; i < 20; i++) b.tick(flat, 1, 0, false, true, -90);
        hw.harmful.add(BodySimTest.TestWorld.key((int) Math.floor(b.x + 0.6), 65, 0));
        assertNull(MovePlanner.coast(hw, b, 15), "letting go there slides into the bush");
    }

    @Test
    void coastsToAStandstill() {
        var w = new BodySimTest.TestWorld(64);
        var b = standing(0.5, 65, 0.5, -90);
        for (int i = 0; i < 20; i++) b.tick(w, 1, 0, false, true, -90); // sprinting along +x
        var rest = MovePlanner.coast(w, b, 15);
        assertNotNull(rest);
        assertTrue(rest.ticks() >= 5 && rest.ticks() <= 12, "stops in " + rest.ticks());
        assertTrue(rest.body().x > b.x + 0.25 && rest.body().x < b.x + 0.45, "slides on " + (rest.body().x - b.x));
        assertTrue(Math.abs(rest.body().vx) < 0.005);
        // ...and the real body, keys let go, ends exactly there
        var real = b.copy();
        for (int i = 0; i < rest.ticks(); i++) real.tick(w, 0, 0, false, false, -90);
        assertEquals(rest.body().x, real.x, 1e-9);
        // coasting off an edge: no standstill
        var edge = new BodySimTest.TestWorld(0);
        for (int x = -10; x <= 0; x++) edge.solid(x, 64, 0);
        var e = standing(-4.5, 65, 0.5, -90);
        while (e.x < 1.0) e.tick(edge, 1, 0, false, true, -90); // sprinting, on the ground, 0.3 from the end
        assertTrue(e.onGround, "still on the strip when it lets go");
        assertNull(MovePlanner.coast(edge, e, 15), "slides off the end");
    }
}
