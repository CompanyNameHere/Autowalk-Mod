package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.joost.autowalk.core.WaterCrossing.Kind;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Auto-eat choices, water crossings and boat steering. */
class AutoTravelTest {
    // ---- food ----

    private static FoodChoice.Food food(int slot, String name, int n, float sat) {
        return new FoodChoice.Food(slot, name, n, sat, false, false);
    }

    @Test
    void eatsOnlyWhenHungryOrHurtBelowRegen() {
        assertFalse(FoodChoice.shouldEat(20, 10, 20, 14));
        assertFalse(FoodChoice.shouldEat(16, 20, 20, 14)); // full health, above the line
        assertTrue(FoodChoice.shouldEat(14, 20, 20, 14));
        assertTrue(FoodChoice.shouldEat(17, 12, 20, 14));  // hurt and too hungry to heal
        assertFalse(FoodChoice.shouldEat(18, 12, 20, 14)); // already healing
    }

    @Test
    void neverPicksHarmfulOrPreciousFood() {
        var foods = List.of(new FoodChoice.Food(0, "rotten_flesh", 4, 0.8f, true, false),
                new FoodChoice.Food(1, "golden_apple", 4, 9.6f, false, true));
        assertTrue(FoodChoice.pick(foods, 4, false).isEmpty());
        var withBread = new ArrayList<>(foods);
        withBread.add(food(7, "bread", 5, 6f));
        assertEquals("bread", FoodChoice.pick(withBread, 4, false).orElseThrow().name());
    }

    @Test
    void picksTheFoodThatFitsTheGap() {
        var foods = List.of(food(0, "cooked_beef", 8, 12.8f), food(1, "cookie", 2, 0.4f), food(2, "bread", 5, 6f));
        assertEquals("cooked_beef", FoodChoice.pick(foods, 4, false).orElseThrow().name());  // 16 missing: the biggest
        assertEquals("bread", FoodChoice.pick(foods, 14, false).orElseThrow().name());       // 6 missing: steak would waste 2
        assertEquals("cookie", FoodChoice.pick(foods, 17, true).orElseThrow().name());       // hurt top-up: no waste
    }

    // ---- water ----

    /** A map from rows of text: '~' water, '#' land, ' ' unknown. Row = z, column = x. */
    private static WaterCrossing.WaterMap map(String... rows) {
        return (x, z) -> {
            if (z < 0 || z >= rows.length || x < 0 || x >= rows[z].length()) return Kind.UNKNOWN;
            return switch (rows[z].charAt(x)) {
                case '~' -> Kind.WATER;
                case '#' -> Kind.LAND;
                default -> Kind.UNKNOWN;
            };
        };
    }

    private static List<int[]> line(int x0, int x1, int z) {
        List<int[]> out = new ArrayList<>();
        for (int x = x0; x <= x1; x++) out.add(new int[] {x, z});
        return out;
    }

    @Test
    void measuresALakeAlongTheRoute() {
        String row = "###" + "~".repeat(60) + "####";
        var m = map(row, row, row);
        var c = WaterCrossing.measure(line(0, 66, 1), 3, m, 66, 1, 200);
        assertTrue(c.shoreFound());
        assertEquals(63, c.exitX());
        assertEquals(60, c.length(), 0.01);
    }

    @Test
    void marchesOnWhenTheRouteEndsOnWater() {
        String row = "###" + "~".repeat(80) + "##";
        var m = map(row, row, row);
        var c = WaterCrossing.measure(line(0, 20, 1), 3, m, 200, 1, 300); // the planner only got 17 blocks onto the lake
        assertTrue(c.shoreFound());
        assertEquals(83, c.exitX());
        assertEquals(80, c.length(), 1.01);
    }

    @Test
    void openSeaIntoUnloadedTerrainIsNotAShore() {
        String row = "###" + "~".repeat(70);
        var c = WaterCrossing.measure(line(0, 10, 0), 3, map(row), 500, 0, 300);
        assertFalse(c.shoreFound());
        assertTrue(c.length() >= 69, "length " + c.length());
    }

    @Test
    void boatRouteGoesAroundAnIsland() {
        String open = "~".repeat(40);
        String island = "~".repeat(15) + "#".repeat(10) + "~".repeat(15);
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < 6; i++) rows.add(open);
        for (int i = 0; i < 9; i++) rows.add(island);
        for (int i = 0; i < 6; i++) rows.add(open);
        var m = map(rows.toArray(String[]::new));
        var r = WaterCrossing.route(m, 2, 10, 38, 10, 20000);
        assertNotNull(r);
        for (int[] c : r) assertEquals(Kind.WATER, m.at(c[0], c[1]));
        int[] end = r.get(r.size() - 1);
        assertTrue(Math.hypot(end[0] - 38, end[1] - 10) <= 1.5);
    }

    // ---- boat steering, against the vanilla boat model (spin +-1/tick, 0.9 decay, 0.04 forward) ----

    @Test
    void boatReachesATargetWithoutWobbling() {
        double x = 0, z = 0, yaw = 0, spin = 0, vx = 0, vz = 0;
        double tx = 50, tz = -40;
        int flips = 0;
        boolean lastLeft = false, lastRight = false;
        int t;
        double lastYaw = yaw;
        for (t = 0; t < 600 && Math.hypot(tx - x, tz - z) > 2; t++) {
            var s = BoatPilot.steer(yaw, yaw - lastYaw, BoatPilot.yawTo(x, z, tx, tz));
            lastYaw = yaw;
            if ((s.left() && lastRight) || (s.right() && lastLeft)) flips++;
            if (s.left() || s.right()) { lastLeft = s.left(); lastRight = s.right(); }
            spin *= 0.9;
            vx *= 0.9;
            vz *= 0.9;
            if (s.left()) spin -= 1;
            if (s.right()) spin += 1;
            yaw += spin;
            if (s.forward()) {
                vx += Math.sin(Math.toRadians(-yaw)) * 0.04;
                vz += Math.cos(Math.toRadians(yaw)) * 0.04;
            }
            x += vx;
            z += vz;
        }
        assertTrue(Math.hypot(tx - x, tz - z) <= 2, "never arrived: at " + x + "," + z);
        assertTrue(t < 300, "too slow: " + t + " ticks for 64 blocks");
        assertTrue(flips <= 3, "steering wobbled " + flips + " times");
    }

    @Test
    void rottenFleshOnlyWhenStarvingWithNothingElse() {
        var flesh = new FoodChoice.Food(0, "rotten_flesh", 4, 0.8f, true, false, true);
        var eye = new FoodChoice.Food(1, "spider_eye", 2, 3.2f, true, false, false);
        var bread = new FoodChoice.Food(2, "bread", 5, 6f, false, false);
        org.junit.jupiter.api.Assertions.assertEquals("bread", FoodChoice.pick(java.util.List.of(flesh, bread), 4, false).get().name());
        org.junit.jupiter.api.Assertions.assertTrue(FoodChoice.pick(java.util.List.of(flesh, eye), 10, false).isEmpty(), "not hungry enough");
        org.junit.jupiter.api.Assertions.assertEquals("rotten_flesh", FoodChoice.pick(java.util.List.of(flesh, eye), 6, false).get().name());
        org.junit.jupiter.api.Assertions.assertTrue(FoodChoice.pick(java.util.List.of(eye), 2, false).isEmpty(), "poison: never");
        org.junit.jupiter.api.Assertions.assertEquals("rotten_flesh", FoodChoice.pick(java.util.List.of(flesh), 15, true).get().name(), "hurt below 18: eat it to heal");
        org.junit.jupiter.api.Assertions.assertTrue(FoodChoice.pick(java.util.List.of(flesh, bread), 15, true).get().name().equals("bread"), "bread first");
    }

    @Test
    void smallIslandsAreRowedRoundNotLandedOn() {
        // water everywhere except an island x 20..30 (all z): the shore at x 20; water again at x 31
        WaterCrossing.WaterMap island = (x, z) -> x >= 20 && x <= 30 && Math.abs(z) <= 5 ? Kind.LAND : Kind.WATER;
        int[] beyond = WaterCrossing.islandBeyond(island, 20, 0, 200, 0, 40);
        assertNotNull(beyond);
        assertTrue(beyond[0] > 30, "water past the island: " + beyond[0]);
        assertNotNull(WaterCrossing.route(island, 10, 0, beyond[0], beyond[1], 40000), "the boat can go round it");
        // a long coast (land for 100+ blocks): really go ashore
        WaterCrossing.WaterMap coast = (x, z) -> x >= 20 ? Kind.LAND : Kind.WATER;
        assertTrue(WaterCrossing.islandBeyond(coast, 20, 0, 200, 0, 40) == null);
        // the goal is on the shore itself
        assertTrue(WaterCrossing.islandBeyond(island, 20, 0, 21, 0, 40) == null);
    }
}
