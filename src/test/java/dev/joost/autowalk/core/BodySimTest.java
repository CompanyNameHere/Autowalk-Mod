package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The movement simulation against vanilla behaviour and numbers measured on the real client. */
class BodySimTest {
    /** A test world: full blocks, plus boxes and ladders added by hand (block coords -> boxes in world coords). */
    static final class TestWorld implements BodySim.World {
        final java.util.Map<Long, List<double[]>> extra = new java.util.HashMap<>();
        final java.util.Set<Long> ladders = new java.util.HashSet<>();
        final java.util.function.IntPredicate floor; // full blocks at y <= floor level (by y)
        final int floorY;

        TestWorld(int floorY) {
            this.floorY = floorY;
            this.floor = y -> y <= floorY;
        }

        static long key(int x, int y, int z) {
            return ((long) x << 40) ^ ((long) (y & 0xfffff) << 20) ^ (z & 0xfffff);
        }

        TestWorld solid(int x, int y, int z) {
            return box(x, y, z, 0, 0, 0, 1, 1, 1);
        }

        TestWorld box(int x, int y, int z, double x0, double y0, double z0, double x1, double y1, double z1) {
            extra.computeIfAbsent(key(x, y, z), k -> new ArrayList<>()).add(new double[] {x + x0, y + y0, z + z0, x + x1, y + y1, z + z1});
            return this;
        }

        public void boxes(int x, int y, int z, List<double[]> out) {
            if (floor.test(y)) out.add(new double[] {x, y, z, x + 1, y + 1, z + 1});
            var e = extra.get(key(x, y, z));
            if (e != null) out.addAll(e);
        }

        public boolean climbable(int x, int y, int z) {
            return ladders.contains(key(x, y, z));
        }
    }

    @Test
    void sprintAndWalkSpeedsOnTheFlat() {
        var w = new TestWorld(63);
        var b = new BodySim(0.5, 64, 0.5, -90); // facing +x
        b.onGround = true;
        double last = 0;
        for (int t = 0; t < 40; t++) {
            double x0 = b.x;
            b.tick(w, 1, 0, false, true, -90);
            last = b.x - x0;
        }
        assertEquals(0.2806, last, 0.002, "sprint");
        assertEquals(64.0, b.y, 1e-9);
        var c = new BodySim(0.5, 64, 0.5, -90);
        c.onGround = true;
        for (int t = 0; t < 40; t++) {
            double x0 = c.x;
            c.tick(w, 1, 0, false, false, -90);
            last = c.x - x0;
        }
        assertEquals(0.2158, last, 0.002, "walk");
    }

    @Test
    void sprintJumpMatchesTheClient() {
        // real client: take-off tick 0.47-0.48, then 0.28-0.29 a tick, back on the level after 12 ticks
        var w = new TestWorld(63);
        var b = new BodySim(0.5, 64, 0.5, -90);
        b.onGround = true;
        for (int t = 0; t < 30; t++) b.tick(w, 1, 0, false, true, -90);
        double x0 = b.x;
        b.tick(w, 1, 0, true, true, -90);
        assertEquals(0.48, b.x - x0, 0.01, "take-off tick");
        assertFalse(b.onGround);
        int air = 1;
        double xs = b.x;
        while (!b.onGround && air < 40) {
            double px = b.x;
            b.tick(w, 1, 0, false, true, -90);
            air++;
            if (air == 4) assertEquals(0.288, b.x - px, 0.005, "air speed");
        }
        assertEquals(12, air, "ticks in the air");
        assertEquals(64.0, b.y, 1e-9);
        assertTrue(b.x - x0 > 3.5 && b.x - x0 < 3.8, "a running sprint-jump covers ~3.6: " + (b.x - x0) + " (from " + xs + ")");
    }

    @Test
    void landsOnAFencePost() {
        var w = new TestWorld(40); // nothing near
        w.box(5, 64, 0, 0.375, 0, 0.375, 0.625, 1.5, 0.625);
        var b = new BodySim(5.5 + 0.35, 66, 0.5, 0); // body overlaps the post by 0.075
        for (int t = 0; t < 20 && !b.onGround; t++) b.tick(w, 0, 0, false, false, 0);
        assertTrue(b.onGround);
        assertEquals(65.5, b.y, 1e-9);
        var miss = new BodySim(5.5 + 0.45, 66, 0.5, 0); // body edge 0.025 past the post's side
        for (int t = 0; t < 20; t++) miss.tick(w, 0, 0, false, false, 0);
        assertTrue(miss.y < 64, "falls past it");
    }

    @Test
    void climbsALadder() {
        var w = new TestWorld(63);
        for (int y = 64; y <= 69; y++) w.solid(6, y, 0); // the wall
        for (int y = 64; y <= 67; y++) {
            w.box(5, y, 0, 0.8125, 0, 0, 1, 1, 1); // ladder plate against the wall (facing west)
            w.ladders.add(TestWorld.key(5, y, 0));
        }
        var b = new BodySim(5.4, 64, 0.5, -90);
        b.onGround = true;
        double y0 = 0;
        for (int t = 0; t < 30; t++) {
            y0 = b.y;
            b.tick(w, 1, 0, false, false, -90);
        }
        assertEquals(0.1176, b.y - y0, 0.001, "climbing speed (2.35 m/s)");
        var off = new BodySim(5.4, 66, 0.5, -90); // let go: slides down slower than falling
        off.tick(w, 0, 0, false, false, -90);
        off.tick(w, 0, 0, false, false, -90);
        double before = off.y;
        off.tick(w, 0, 0, false, false, -90);
        assertTrue(before - off.y <= 0.1501, "slides at most 0.15 a tick: " + (before - off.y));
    }

    @Test
    void stepsUpASlabAndNotAFullBlock() {
        var w = new TestWorld(63);
        w.box(3, 64, 0, 0, 0, 0, 1, 0.5, 1); // bottom slab
        var b = new BodySim(1.5, 64, 0.5, -90);
        b.onGround = true;
        for (int t = 0; t < 20; t++) b.tick(w, 1, 0, false, false, -90);
        assertTrue(b.x > 3.5, "walked onto and over it");
        var c = new TestWorld(63).solid(3, 64, 0);
        var d = new BodySim(1.5, 64, 0.5, -90);
        d.onGround = true;
        for (int t = 0; t < 20; t++) d.tick(c, 1, 0, false, false, -90);
        assertTrue(d.x < 2.71 && d.horizontalCollision, "a full block stops it: " + d.x);
    }

    @Test
    void aCeilingCutsTheJump() {
        var w = new TestWorld(63);
        w.solid(0, 66, 0); // 2 blocks of headroom: the head (1.8) hits at 0.2 up
        var b = new BodySim(0.5, 64, 0.5, 0);
        b.onGround = true;
        double top = 64;
        b.tick(w, 0, 0, true, false, 0);
        for (int t = 0; t < 20; t++) {
            top = Math.max(top, b.y);
            b.tick(w, 0, 0, false, false, 0);
        }
        assertEquals(64.2, top, 1e-6);
    }
}
