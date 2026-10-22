package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Advanced parkour planned by simulation: fence posts, a ladder across a gap, a ladder reached from its side, slabs. */
class MovePlannerTest {
    private static BodySimTest.TestWorld fence(BodySimTest.TestWorld w, int x, int y, int z) {
        return w.box(x, y, z, 0.375, 0, 0.375, 0.625, 1.5, 0.625);
    }

    private static BodySim standing(double x, double y, double z) {
        var b = new BodySim(x, y, z, 0);
        b.onGround = true;
        b.vy = -0.0784; // standing: gravity every tick, cancelled by the floor (as the real player's velocity reads)
        return b;
    }

    private static MovePlanner.Plan planTo(BodySim.World w, BodySim from, int tx, int ty, int tz, boolean ladder) {
        return planTo(w, from, t -> t.bx() == tx && t.by() == ty && t.bz() == tz, ladder);
    }

    private static MovePlanner.Plan planTo(BodySim.World w, BodySim from, java.util.function.Predicate<MovePlanner.Target> which, boolean ladder) {
        List<MovePlanner.Target> ts = MovePlanner.targets(w, from, 7, 4, 6).stream().filter(which).toList();
        assertTrue(!ts.isEmpty(), "target found among the landings");
        long t0 = System.nanoTime();
        var p = MovePlanner.plan(w, from, ts, ladder, 2_000_000_000L, ts.get(0).cx(), ts.get(0).cz());
        System.out.println("plan " + p + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        return p;
    }

    @Test
    void postToPost() {
        var w = new BodySimTest.TestWorld(30);
        fence(w, 0, 64, 0);
        fence(w, 3, 64, 0);
        var p = planTo(w, standing(0.5, 65.5, 0.5), 3, 64, 0, false);
        assertNotNull(p);
    }

    @Test
    void stoneOntoAPostAndOff() {
        var w = new BodySimTest.TestWorld(30);
        for (int x = -4; x <= 0; x++) w.solid(x, 64, 0);
        fence(w, 3, 64, 0);
        assertNotNull(planTo(w, standing(-0.5, 65, 0.5), 3, 64, 0, false), "up 0.5 across 2 onto a post");
        for (int x = 6; x <= 8; x++) w.solid(x, 64, 0);
        assertNotNull(planTo(w, standing(3.5, 65.5, 0.5), 6, 64, 0, false), "down 0.5 off it across 2");
    }

    @Test
    void ladderAcrossAGap() {
        var w = new BodySimTest.TestWorld(30);
        for (int x = -4; x <= 0; x++) w.solid(x, 64, 0);
        for (int y = 64; y <= 67; y++)
            for (int x = 4; x <= 6; x++) w.solid(x, y, 0);
        for (int y = 65; y <= 67; y++) { // ladder against the column's west face
            w.box(3, y, 0, 0.8125, 0, 0, 1, 1, 1);
            w.ladders.add(BodySimTest.TestWorld.key(3, y, 0));
        }
        var p = planTo(w, standing(-0.5, 65, 0.5), t -> t.by() == 67 && t.bx() >= 4, true); // anywhere on the column's top
        assertNotNull(p, "jump onto the ladder, climb, step onto the top (68)");
    }

    @Test
    void ladderFromItsSide() {
        var w = new BodySimTest.TestWorld(30);
        for (int x = 0; x <= 2; x++) w.solid(x, 67, -1); // the platform, feet 68, running +x along z -0.5
        for (int y = 64; y <= 69; y++) w.solid(5, y, 0); // the pillar, top 70
        for (int y = 67; y <= 69; y++) { // ladder on its north face (block z -1, plate against z 0)
            w.box(5, y, -1, 0, 0, 0.8125, 1, 1, 1);
            w.ladders.add(BodySimTest.TestWorld.key(5, y, -1));
        }
        var p = planTo(w, standing(1.5, 68, -0.5), 5, 69, 0, true);
        assertNotNull(p, "along the wall into the ladder, climb, onto the pillar top");
    }

    @Test
    void slabHops() {
        var w = new BodySimTest.TestWorld(30);
        for (int x = -3; x <= 0; x++) w.solid(x, 64, 0);
        w.box(3, 64, 0, 0, 0, 0, 1, 0.5, 1); // bottom slab, top 64.5: down 0.5 across 2
        assertNotNull(planTo(w, standing(-0.5, 65, 0.5), 3, 64, 0, false));
        w.box(6, 65, 0, 0, 0, 0, 1, 0.5, 1); // slab a block up, top 65.5: up 1 across 2
        assertNotNull(planTo(w, standing(3.5, 64.5, 0.5), 6, 65, 0, false));
    }

    @Test
    void downTwoAcrossAGapIsFree() {
        // vanilla does not count the landing tick's drop: down 2 is a fall of 2.7 (course 2: 0 damage in 30 runs); down 3 is 4.0, a heart
        var w = new BodySimTest.TestWorld(30);
        for (int x = -3; x <= 0; x++) w.solid(x, 64, 0);
        w.solid(4, 62, 0);
        w.solid(5, 62, 0);
        assertNotNull(planTo(w, standing(-0.5, 65, 0.5), t -> t.by() == 62, false), "down 2 across 3");
        var w3 = new BodySimTest.TestWorld(30);
        for (int x = -3; x <= 0; x++) w3.solid(x, 64, 0);
        w3.solid(4, 61, 0);
        w3.solid(5, 61, 0);
        List<MovePlanner.Target> ts = MovePlanner.targets(w3, standing(-0.5, 65, 0.5), 7, 4, 6).stream().filter(t -> t.by() == 61).toList();
        assertTrue(MovePlanner.plan(w3, standing(-0.5, 65, 0.5), ts, false, 2_000_000_000L, 4.5, 0.5) == null, "down 3 costs a heart: never");
    }
}
