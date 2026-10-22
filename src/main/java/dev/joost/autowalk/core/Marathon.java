package dev.joost.autowalk.core;

/**
 * The 1000-block overworld-style trek: rolling hills plus a gauntlet of obstacles spaced along the route.
 * Deterministic and Minecraft-free like every scenario. Heights change by at most 1 between neighbours so the
 * base terrain is always walkable; the obstacles are what make it hard.
 */
public final class Marathon {
    private Marathon() {}

    public static final int SX = 1100, SY = 16, SZ = 64;
    /** x of each feature's centre; terrain is flattened around them. */
    private static final int[] FEATURES = {4, 120, 250, 380, 480, 640, 750, 870, 960, 1050};

    static int height(int x, int z) {
        double a = Math.sin(x / 37.0) * 1.5 + Math.sin(z / 19.0 + x / 61.0) * 1.2 + Math.sin(x / 11.0 + z / 13.0) * 0.5;
        int nearest = Integer.MAX_VALUE;
        for (int f : FEATURES) nearest = Math.min(nearest, Math.abs(x - f));
        double mask = Math.min(1.0, Math.max(0.0, (nearest - 45) / 25.0)); // flat within 45 of a feature
        return (int) Math.max(0, Math.round((a + 1.5) * mask));
    }

    public static Scenario build() {
        Scenario.Builder b = Scenario.named("marathon_1000").size(SX, SY, SZ).loadRadius(3).timeout(9000);

        // Rolling terrain: runs of equal height merged along z.
        for (int x = 0; x < SX; x++) {
            int runStart = 0;
            int runH = height(x, 0);
            for (int z = 1; z <= SZ; z++) {
                int h = z < SZ ? height(x, z) : -1;
                if (h != runH) {
                    if (runH > 0) b.fill(x, 1, runStart, x, runH, z - 1, Cell.SOLID);
                    runStart = z;
                    runH = h;
                }
            }
        }
        // Start and goal need flat ground.
        int top = 6;

        // 1. wall with a detour at the far end (x=120)
        b.fill(120, 1, 0, 120, top, 45, Cell.SOLID);
        // 2. lake (x=250): water fills the floor row, so it is a hole in the walkable surface
        b.fill(245, 0, 0, 258, 0, 42, Cell.WATER);
        // 3. lava pool (x=380)
        b.fill(375, 0, 8, 386, 0, 50, Cell.HAZARD);
        // 4. dead-end pocket opening west (x=440..520, centre z=32), too deep to see the end from the mouth
        b.fill(440, 1, 24, 520, 3, 24, Cell.SOLID).fill(440, 1, 40, 520, 3, 40, Cell.SOLID).fill(520, 1, 24, 520, 3, 40, Cell.SOLID);
        // 5. cactus lattice (x=620..660): cactus on a 4x4 grid leaves 1-wide safe lanes
        for (int x = 620; x <= 660; x += 4) for (int z = 0; z < SZ; z += 4) b.fill(x, 1, z, x, 2, z, Cell.CONTACT);
        // 6. mountain with a winding 2x2 tunnel (x=720..780)
        b.fill(720, 1, 0, 780, 10, SZ - 1, Cell.SOLID)
                .carve(718, 1, 31, 745, 2, 32)    // in
                .carve(744, 1, 20, 745, 2, 32)    // bend north (z decreasing)
                .carve(744, 1, 20, 770, 2, 21)    // east
                .carve(769, 1, 20, 770, 2, 32)    // bend back
                .carve(769, 1, 31, 782, 2, 32);   // out
        // 7. terraced ridge (x=850..890), 1-high steps up to 4 and down again
        for (int i = 0; i < 4; i++) b.fill(850 + i * 3, 1, 0, 889 - i * 3, i + 1, SZ - 1, Cell.SOLID);
        // 8. sealed-off decoy: a long wall with the only opening 25 blocks off the straight line (x=960)
        b.fill(960, 1, 0, 960, top, 56, Cell.SOLID);

        return b.from(4, 1, 32).toAnyY(1050, 32).build();
    }
}
