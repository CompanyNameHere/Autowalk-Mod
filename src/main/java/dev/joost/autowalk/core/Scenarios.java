package dev.joost.autowalk.core;

import java.util.List;

/** The scenario catalogue. Add a scenario here and all three verification layers pick it up. */
public final class Scenarios {
    private Scenarios() {}

    /** Long-haul arena: far larger than any loaded-chunk window, so the goal starts out unloaded. */
    public static final int LONG_X = 160, LONG_Y = 12, LONG_Z = 64;

    private static Scenario.Builder longHaul(String name) {
        return Scenario.named(name).size(LONG_X, LONG_Y, LONG_Z).from(4, 1, 32).to(150, 1, 32).loadRadius(3);
    }

    public static final List<Scenario> ALL = List.of(
            Scenario.named("flat_straight")
                    .build(),

            Scenario.named("flat_diagonal")
                    .from(2, 1, 2).to(20, 1, 20)
                    .build(),

            Scenario.named("step_up_one")
                    .fill(10, 1, 0, 10, 1, 23, Cell.SOLID) // a 1-high ledge across the whole path
                    .to(20, 2, 2)
                    .build(),

            Scenario.named("wall_with_gap")
                    .fill(10, 1, 0, 10, 4, 23, Cell.SOLID)
                    .fill(10, 1, 14, 10, 4, 15, Cell.AIR) // 2-wide door far off the straight line
                    .timeout(600)
                    .build(),

            Scenario.named("two_high_wall_detour")
                    .fill(10, 1, 0, 10, 2, 8, Cell.SOLID) // needs to go around the end at z=9
                    .timeout(500)
                    .build(),

            Scenario.named("drop_three")
                    .fill(0, 0, 0, 23, 0, 23, Cell.AIR)
                    .fill(0, 0, 0, 23, 0, 23, Cell.AIR)
                    .fill(0, 0, 0, 23, 3, 23, Cell.SOLID) // high plateau...
                    .fill(12, 1, 0, 23, 3, 23, Cell.AIR)  // ...cut down to a 3-lower floor at y=0
                    .fill(12, 0, 0, 23, 0, 23, Cell.SOLID)
                    .from(2, 4, 2).to(20, 1, 2)
                    .timeout(500)
                    .build(),

            Scenario.named("cliff_six_no_path")
                    .fill(0, 1, 0, 11, 6, 23, Cell.SOLID) // start plateau 6 high, goal on the floor, no stairs
                    .from(2, 7, 2).to(20, 1, 2)
                    .expectNoPath()
                    .timeout(400)
                    .build(),

            Scenario.named("lava_moat_avoid")
                    .fill(9, 0, 0, 11, 0, 23, Cell.HAZARD) // lava strip across the floor, bridge at z=18
                    .fill(9, 0, 18, 11, 0, 18, Cell.SOLID)
                    .timeout(700)
                    .build(),

            Scenario.named("sealed_room_no_path")
                    .fill(10, 1, 0, 10, 4, 23, Cell.SOLID) // full wall, no way through
                    .expectNoPath()
                    .timeout(400)
                    .build(),

            // ---- long haul: goal is far outside the loaded window; planner must extend as terrain appears ----
            longHaul("far_flat")
                    .timeout(1100)
                    .build(),

            longHaul("far_wall_detour")
                    .fill(80, 1, 0, 80, 4, 51, Cell.SOLID) // wall with an opening only at the far (z>=52) end
                    .timeout(1700)
                    .build(),

            longHaul("far_deep_pocket")
                    .fill(24, 1, 20, 100, 3, 20, Cell.SOLID) // 3-high walls forming a pocket open to the west...
                    .fill(24, 1, 44, 100, 3, 44, Cell.SOLID)
                    .fill(100, 1, 20, 100, 3, 44, Cell.SOLID) // ...closed at the east end: greedy walk-in is a trap
                    .timeout(2400)
                    .build(),

            longHaul("far_hill_any_y")
                    .fill(50, 1, 0, 110, 1, 63, Cell.SOLID) // terraced hill, 1-high steps up and down
                    .fill(65, 2, 0, 95, 2, 63, Cell.SOLID)
                    .fill(75, 3, 0, 85, 3, 63, Cell.SOLID)
                    .toAnyY(150, 32) // the map only knows x/z
                    .timeout(1400)
                    .build(),

            longHaul("far_sealed_no_path")
                    .fill(80, 1, 0, 80, 5, 63, Cell.SOLID) // edge-to-edge wall
                    .expectNoPath()
                    .timeout(2600)
                    .build(),

            // Needs dead-end memory + frontier exploration: the only door (z=2) is outside the 3-chunk window
            // when the wall is reached at z=32, and the wall is the closest-to-goal spot in the known world.
            longHaul("far_hidden_door")
                    .loadRadius(1)
                    .fill(76, 1, 0, 76, 5, 63, Cell.SOLID)
                    .carve(76, 1, 2, 76, 3, 3)
                    .timeout(3500)
                    .build(),

            // ---- hazards: nothing here may hurt the player ----
            Scenario.named("cactus_gauntlet")
                    .fill(10, 1, 0, 10, 2, 10, Cell.CONTACT) // cactus wall, only the centre of the 3-wide gap is safe
                    .fill(10, 1, 14, 10, 2, 23, Cell.CONTACT)
                    .timeout(500)
                    .build(),

            Scenario.named("chasm_bridge")
                    .below(4)
                    .carve(8, -3, 0, 16, 0, 23)            // 4-deep chasm across the whole arena...
                    .fill(8, 0, 2, 16, 0, 2, Cell.SOLID)   // ...with a 1-wide bridge on the line to the goal
                    .timeout(500)
                    .build(),

            Scenario.named("lake_detour")
                    .fill(8, 0, 0, 14, 0, 16, Cell.WATER)  // pond: no swimming support, so walk around it
                    .timeout(700)
                    .build(),

            // 7-wide, 3-deep river across the whole arena: the only way over is to swim (boats come later)
            Scenario.named("river_swim")
                    .below(3)
                    .fill(8, -2, 0, 14, 0, 23, Cell.WATER)
                    .timeout(700)
                    .build(),

            // The goal is IN deep water: after arriving the player must keep treading water, not sink
            Scenario.named("pool_goal")
                    .below(3)
                    .fill(8, -2, 0, 16, 0, 23, Cell.WATER)
                    .to(12, 0, 8)
                    .timeout(700)
                    .build(),

            Scenario.named("pit_trap_bypass")
                    .below(4)
                    .carve(10, -3, 0, 12, 0, 19)           // 4-deep pit, can't be dropped into safely or climbed out of
                    .timeout(700)
                    .build(),

            // ---- ice: momentum. Never sprint on it, never stand at its edge ----
            Scenario.named("ice_crossing")
                    .fill(6, 0, 0, 16, 0, 23, Cell.SLIPPERY) // an ice strip across the whole arena
                    .timeout(500)
                    .build(),

            // Frozen-ocean shape: start on an ice floe, the way on is across open water to the far shore
            Scenario.named("ice_floe_swim")
                    .below(3)
                    .fill(0, 0, 0, 8, 0, 23, Cell.SLIPPERY)
                    .fill(9, -2, 0, 16, 0, 23, Cell.WATER)
                    .timeout(700)
                    .build(),

            Scenario.named("ice_lava_edge")
                    .fill(4, 0, 0, 19, 0, 23, Cell.SLIPPERY)
                    .fill(4, 0, 19, 19, 0, 23, Cell.HAZARD) // lava lapping the ice field; ice beside it is off limits
                    .fill(12, 1, 8, 12, 3, 17, Cell.SOLID)  // a wall forces a turn on the ice
                    .from(2, 1, 16).to(20, 1, 16)
                    .timeout(700)
                    .build(),

            // ---- caves: roofed, tight, winding, with dead ends and stairs ----
            cave("cave_winding", 2),
            cave("cave_winding_full_view", 0),

            Marathon.build()
    );

    /** Solid mountain with 2x2 tunnels: a tempting dead end, a long detour, a staircase up, a drop-free route to the goal. */
    private static Scenario cave(String name, int loadRadius) {
        Scenario.Builder b = Scenario.named(name).size(80, 14, 40).loadRadius(loadRadius).from(3, 1, 4).to(69, 4, 6).timeout(1800)
                .fill(0, 1, 0, 79, 12, 39, Cell.SOLID)
                .carve(2, 1, 4, 44, 2, 5)      // entrance corridor; ends at x=44, a dead end closest to the goal
                .carve(30, 1, 4, 31, 2, 30)    // the real route: north...
                .carve(30, 1, 29, 62, 2, 30);  // ...then east
        for (int i = 0; i < 4; i++) b.carve(63 + 2 * i, 1 + i, 29, 64 + 2 * i, 3 + i, 30); // 3 high: jumping up a step needs headroom // stairs up, 1 per 2 blocks
        return b.carve(69, 4, 5, 70, 5, 30)   // down the upper corridor to the goal chamber
                .build();
    }

    /** Catalogue filtered by env AUTOWALK_ONLY=name1,name2 (substring match) for fast iteration. */
    public static List<Scenario> selected() {
        String only = System.getenv("AUTOWALK_ONLY");
        if (only == null || only.isBlank()) return ALL;
        String[] names = only.split(",");
        return ALL.stream().filter(s -> {
            for (String n : names) if (s.name().contains(n.trim())) return true;
            return false;
        }).toList();
    }


    public static Scenario byName(String name) {
        return ALL.stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }
}
